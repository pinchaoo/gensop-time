"""
gensop_api.py - Backend de sesiones de Gens OP para Celia.

- Router FastAPI (/v1/sessions, /v1/ping) que reciben los mods de cada jugador.
- Base SQLite con jugadores, tokens (solo se guarda el hash) y sesiones.
- Funciones de consulta (totales, ranking, "en línea") que usa el cog de Discord.

Diseño: el mod envía *sesiones* con id único (upsert idempotente), no eventos sueltos.
Así los reintentos, los duplicados y los mensajes fuera de orden no corrompen los totales.
"""
from __future__ import annotations

import hashlib
import secrets
import sqlite3
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

from fastapi import APIRouter, Header, HTTPException
from pydantic import BaseModel, Field

STALE_OPEN_S = 90        # sesión abierta sin heartbeat > 90 s: se cuenta hasta su last_seen
ONLINE_WITHIN_S = 60     # "en línea ahora" = abierta y con heartbeat en los últimos 60 s
MAX_SESSION_S = 30 * 86400
MAX_FUTURE_S = 600

_SCHEMA = """
CREATE TABLE IF NOT EXISTS players(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  name_lc TEXT NOT NULL UNIQUE,
  mc_uuid TEXT,
  discord_id TEXT,
  token_hash TEXT UNIQUE,
  created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS sessions(
  id TEXT PRIMARY KEY,
  player_id INTEGER NOT NULL REFERENCES players(id),
  mode TEXT NOT NULL,
  host TEXT,
  start_ts REAL NOT NULL,
  last_seen_ts REAL NOT NULL,
  end_ts REAL,
  end_reason TEXT,
  client TEXT,
  updated_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_player ON sessions(player_id, start_ts);
"""


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def fmt_duration(seconds: float) -> str:
    s = int(max(0, seconds))
    h, rem = divmod(s, 3600)
    m, sec = divmod(rem, 60)
    if h:
        return f"{h} h {m} min {sec} s"
    if m:
        return f"{m} min {sec} s"
    return f"{sec} s"


def union_seconds(intervals: list[tuple[float, float]]) -> float:
    """Longitud de la unión de intervalos (solapes y duplicados no se cuentan dos veces)."""
    total, cur_s, cur_e = 0.0, None, None
    for s, e in sorted(i for i in intervals if i[1] > i[0]):
        if cur_e is None or s > cur_e:
            if cur_e is not None:
                total += cur_e - cur_s
            cur_s, cur_e = s, e
        else:
            cur_e = max(cur_e, e)
    if cur_e is not None:
        total += cur_e - cur_s
    return total


class GensDB:
    def __init__(self, path: str | Path = "gensop.db"):
        self.path = str(path)
        self._lock = threading.Lock()
        with self._conn() as c:
            c.executescript(_SCHEMA)

    def _conn(self) -> sqlite3.Connection:
        c = sqlite3.connect(self.path, timeout=10)
        c.row_factory = sqlite3.Row
        c.execute("PRAGMA journal_mode=WAL")
        c.execute("PRAGMA foreign_keys=ON")
        return c

    # ---------- jugadores ----------
    def register(self, mc_name: str, discord_id: Optional[str] = None) -> str:
        """Crea (o rota el token de) un jugador. Devuelve el token en claro, una sola vez."""
        token = secrets.token_urlsafe(32)
        with self._lock, self._conn() as c:
            row = c.execute("SELECT id FROM players WHERE name_lc=?", (mc_name.lower(),)).fetchone()
            if row:
                c.execute("UPDATE players SET token_hash=?, discord_id=COALESCE(?, discord_id) WHERE id=?",
                          (_hash(token), discord_id, row["id"]))
            else:
                c.execute("INSERT INTO players(name,name_lc,discord_id,token_hash,created_at) VALUES(?,?,?,?,?)",
                          (mc_name, mc_name.lower(), discord_id, _hash(token), time.time()))
        return token

    def revoke(self, mc_name: str) -> bool:
        with self._lock, self._conn() as c:
            cur = c.execute("UPDATE players SET token_hash=NULL WHERE name_lc=?", (mc_name.lower(),))
            return cur.rowcount > 0

    def player_by_token(self, token: str) -> Optional[sqlite3.Row]:
        with self._conn() as c:
            return c.execute("SELECT * FROM players WHERE token_hash=?", (_hash(token),)).fetchone()

    def player_by_name(self, name: str) -> Optional[sqlite3.Row]:
        with self._conn() as c:
            return c.execute("SELECT * FROM players WHERE name_lc=?", (name.lower(),)).fetchone()

    def player_by_discord(self, discord_id: str) -> Optional[sqlite3.Row]:
        with self._conn() as c:
            return c.execute("SELECT * FROM players WHERE discord_id=?", (str(discord_id),)).fetchone()

    def all_players(self) -> list[sqlite3.Row]:
        with self._conn() as c:
            return c.execute("SELECT * FROM players ORDER BY name_lc").fetchall()

    def bind_uuid(self, player_id: int, uuid: str) -> bool:
        """La primera UUID que llega queda ligada al jugador; otra distinta se rechaza."""
        with self._lock, self._conn() as c:
            row = c.execute("SELECT mc_uuid FROM players WHERE id=?", (player_id,)).fetchone()
            if row["mc_uuid"] is None:
                c.execute("UPDATE players SET mc_uuid=? WHERE id=?", (uuid, player_id))
                return True
            return row["mc_uuid"] == uuid

    # ---------- sesiones ----------
    def upsert_session(self, player_id: int, s: dict) -> None:
        """Idempotente y monótono: last_seen solo avanza, el primer 'end' gana, start solo retrocede."""
        with self._lock, self._conn() as c:
            c.execute(
                """INSERT INTO sessions(id,player_id,mode,host,start_ts,last_seen_ts,end_ts,end_reason,client,updated_at)
                   VALUES(:id,:player_id,:mode,:host,:start,:last_seen,:end,:end_reason,:client,:now)
                   ON CONFLICT(id) DO UPDATE SET
                     start_ts=MIN(sessions.start_ts, excluded.start_ts),
                     last_seen_ts=MAX(sessions.last_seen_ts, excluded.last_seen_ts),
                     end_ts=COALESCE(sessions.end_ts, excluded.end_ts),
                     end_reason=COALESCE(sessions.end_reason, excluded.end_reason),
                     updated_at=excluded.updated_at
                   WHERE sessions.player_id=excluded.player_id""",
                {**s, "player_id": player_id, "now": time.time()},
            )

    def _intervals(self, since: Optional[float], until: float, player_id: Optional[int] = None):
        q = "SELECT player_id,start_ts,last_seen_ts,end_ts FROM sessions"
        args: list = []
        if player_id is not None:
            q += " WHERE player_id=?"
            args.append(player_id)
        out: dict[int, list[tuple[float, float]]] = {}
        with self._conn() as c:
            for r in c.execute(q, args):
                end = r["end_ts"] if r["end_ts"] is not None else r["last_seen_ts"]
                s, e = r["start_ts"], min(max(end, r["start_ts"]), until)
                if since is not None:
                    s = max(s, since)
                if e > s:
                    out.setdefault(r["player_id"], []).append((s, e))
        return out

    def total_seconds(self, player_id: int, since: Optional[float] = None, until: Optional[float] = None) -> float:
        until = until or time.time()
        return union_seconds(self._intervals(since, until, player_id).get(player_id, []))

    def ranking(self, since: Optional[float] = None, until: Optional[float] = None):
        """[(nombre, segundos)] de mayor a menor. Incluye a los jugadores con 0 s."""
        until = until or time.time()
        iv = self._intervals(since, until)
        res = [(p["name"], union_seconds(iv.get(p["id"], []))) for p in self.all_players()]
        return sorted(res, key=lambda x: -x[1])

    def online_now(self):
        """[(nombre, segundos_de_la_sesion_actual)] de quienes tienen heartbeat reciente."""
        now = time.time()
        with self._conn() as c:
            rows = c.execute(
                """SELECT p.name, s.start_ts, s.last_seen_ts FROM sessions s JOIN players p ON p.id=s.player_id
                   WHERE s.end_ts IS NULL AND ?-s.last_seen_ts<=?""", (now, ONLINE_WITHIN_S)).fetchall()
        return sorted(((r["name"], r["last_seen_ts"] - r["start_ts"]) for r in rows), key=lambda x: -x[1])


# ------------------------------------------------------------------ FastAPI
_db: Optional[GensDB] = None


def init_db(path: str | Path = "gensop.db") -> GensDB:
    global _db
    _db = GensDB(path)
    return _db


def get_db() -> GensDB:
    if _db is None:
        raise RuntimeError("Llama a init_db() antes de usar gensop_api")
    return _db


class SessionIn(BaseModel):
    id: str = Field(min_length=8, max_length=64)
    player: str = Field(min_length=1, max_length=32)
    uuid: Optional[str] = Field(default=None, max_length=40)
    mode: str = Field(default="Gens OP", max_length=40)
    host: Optional[str] = Field(default=None, max_length=100)
    start: datetime
    last_seen: datetime
    end: Optional[datetime] = None
    end_reason: Optional[str] = Field(default=None, max_length=40)
    client: Optional[str] = Field(default=None, max_length=80)


class Batch(BaseModel):
    sessions: list[SessionIn] = Field(max_length=100)


def _ts(d: datetime) -> float:
    return (d if d.tzinfo else d.replace(tzinfo=timezone.utc)).timestamp()


router = APIRouter(prefix="/v1")


def _auth(authorization: Optional[str]):
    if not authorization or not authorization.lower().startswith("bearer "):
        raise HTTPException(401, "token requerido")
    p = get_db().player_by_token(authorization[7:].strip())
    if p is None:
        raise HTTPException(401, "token inválido o revocado")
    return p


@router.get("/ping")
def ping(authorization: Optional[str] = Header(default=None)):
    return {"ok": True, "player": _auth(authorization)["name"]}


@router.post("/sessions")
def post_sessions(batch: Batch, authorization: Optional[str] = Header(default=None)):
    p = _auth(authorization)
    db, now = get_db(), time.time()
    accepted, rejected = [], []
    for s in batch.sessions:
        start, last, end = _ts(s.start), _ts(s.last_seen), _ts(s.end) if s.end else None
        reason = None
        if s.player.lower() != p["name_lc"]:
            reason = "player_mismatch"
        elif start > now + MAX_FUTURE_S or last > now + MAX_FUTURE_S or (end and end > now + MAX_FUTURE_S):
            reason = "future_time"
        elif last < start or (end is not None and end < start) or (end or last) - start > MAX_SESSION_S:
            reason = "bad_range"
        elif s.uuid and not db.bind_uuid(p["id"], s.uuid):   # al final: una sesión inválida no liga la UUID
            reason = "uuid_mismatch"
        if reason:
            rejected.append({"id": s.id, "reason": reason})
            continue
        db.upsert_session(p["id"], dict(id=s.id, mode=s.mode, host=s.host, start=start, last_seen=last,
                                        end=end, end_reason=s.end_reason, client=s.client))
        accepted.append(s.id)
    return {"ok": True, "accepted": accepted, "rejected": rejected}
