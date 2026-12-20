import time
from datetime import datetime, timezone, timedelta
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
import gensop_api as g


@pytest.fixture()
def env(tmp_path):
    db = g.init_db(tmp_path / "t.db")
    app = FastAPI(); app.include_router(g.router)
    tok = db.register("pinchaoo", "111")
    return db, TestClient(app), {"Authorization": f"Bearer {tok}"}


def iso(t): return datetime.fromtimestamp(t, timezone.utc).isoformat()
def sess(id_, start, last, end=None, player="pinchaoo", uuid="u-1"):
    d = dict(id=id_, player=player, uuid=uuid, mode="Gens OP", host="mc.blurkit.net",
             start=iso(start), last_seen=iso(last), client="test")
    if end: d["end"] = iso(end)
    return d


def test_auth(env):
    _, c, h = env
    assert c.get("/v1/ping").status_code == 401
    assert c.get("/v1/ping", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert c.get("/v1/ping", headers=h).json()["player"] == "pinchaoo"


def test_upsert_is_idempotent_and_monotonic(env):
    db, c, h = env
    t = time.time() - 3600
    # heartbeat, luego cierre, luego un heartbeat atrasado y un reenvío duplicado
    for body in (sess("s-0001-aaaa", t, t + 15), sess("s-0001-aaaa", t, t + 600, t + 600),
                 sess("s-0001-aaaa", t, t + 30), sess("s-0001-aaaa", t, t + 600, t + 600)):
        assert c.post("/v1/sessions", json={"sessions": [body]}, headers=h).json()["accepted"] == ["s-0001-aaaa"]
    pid = db.player_by_name("pinchaoo")["id"]
    assert round(db.total_seconds(pid)) == 600


def test_overlapping_sessions_not_double_counted(env):
    db, c, h = env
    t = time.time() - 7200
    c.post("/v1/sessions", headers=h, json={"sessions": [
        sess("s-0002-aaaa", t, t + 1000, t + 1000), sess("s-0003-aaaa", t + 500, t + 1500, t + 1500)]})
    assert round(db.total_seconds(db.player_by_name("pinchaoo")["id"])) == 1500


def test_open_session_counts_until_last_seen_and_online(env):
    db, c, h = env
    t = time.time()
    c.post("/v1/sessions", headers=h, json={"sessions": [sess("s-0004-aaaa", t - 300, t - 5)]})
    assert db.online_now()[0][0] == "pinchaoo"
    assert round(db.total_seconds(db.player_by_name("pinchaoo")["id"])) == 295


def test_rejections(env):
    db, c, h = env
    t = time.time() - 100
    r = c.post("/v1/sessions", headers=h, json={"sessions": [
        sess("s-0005-aaaa", t, t + 10, player="Alex"),
        sess("s-0007-aaaa", t, t - 50),
        sess("s-0008-aaaa", time.time() + 99999, time.time() + 99999)]}).json()
    reasons = {x["id"]: x["reason"] for x in r["rejected"]}
    assert reasons["s-0005-aaaa"] == "player_mismatch"
    assert reasons["s-0007-aaaa"] == "bad_range"
    assert reasons["s-0008-aaaa"] == "future_time"
    c.post("/v1/sessions", headers=h, json={"sessions": [sess("s-0009-aaaa", t, t + 10, t + 10, uuid="u-1")]})
    r2 = c.post("/v1/sessions", headers=h, json={"sessions": [sess("s-0010-aaaa", t, t + 10, uuid="u-2")]}).json()
    assert r2["rejected"][0]["reason"] == "uuid_mismatch"


def test_ranking_and_revoke(env):
    db, c, h = env
    other = db.register("Alex")
    t = time.time() - 4000
    c.post("/v1/sessions", headers=h, json={"sessions": [sess("s-0011-aaaa", t, t + 3000, t + 3000)]})
    c.post("/v1/sessions", headers={"Authorization": f"Bearer {other}"},
           json={"sessions": [sess("s-0012-aaaa", t, t + 100, t + 100, player="Alex", uuid="u-9")]})
    rk = db.ranking()
    assert [n for n, _ in rk] == ["pinchaoo", "Alex"]
    db.revoke("pinchaoo")
    assert c.get("/v1/ping", headers=h).status_code == 401


def test_format():
    assert g.fmt_duration(4 * 3600 + 16 * 60 + 53) == "4 h 16 min 53 s"
