"""
gensop_cog.py - Comandos de Discord para el tiempo en Gens OP (grupo /gens).

Carga en Celia:   await bot.load_extension("gensop_cog")     (dentro de setup_hook)
y recuerda sincronizar los slash commands:  await bot.tree.sync()

Variables de entorno opcionales:
  GENSOP_PUBLIC_URL  URL pública del backend (se muestra al registrar un jugador)
  GENSOP_TZ          zona horaria para "hoy/semana/mes" (por defecto America/Bogota)
"""
from __future__ import annotations

import os
import time
from datetime import datetime, timedelta
from typing import Optional
from zoneinfo import ZoneInfo

import discord
from discord import app_commands
from discord.ext import commands

from gensop_api import fmt_duration, get_db

TZ = ZoneInfo(os.getenv("GENSOP_TZ", "America/Bogota"))
PUBLIC_URL = os.getenv("GENSOP_PUBLIC_URL", "https://TU-DOMINIO")
PERIODOS = [app_commands.Choice(name=n, value=n) for n in ("hoy", "semana", "mes", "total")]
MEDALS = ["🥇", "🥈", "🥉"]


def period_start(periodo: str) -> Optional[float]:
    now = datetime.now(TZ)
    day = now.replace(hour=0, minute=0, second=0, microsecond=0)
    if periodo == "hoy":
        return day.timestamp()
    if periodo == "semana":
        return (day - timedelta(days=day.weekday())).timestamp()
    if periodo == "mes":
        return day.replace(day=1).timestamp()
    return None


class GensOp(commands.Cog):
    gens = app_commands.Group(name="gens", description="Tiempo conectado en Gens OP")

    def __init__(self, bot: commands.Bot):
        self.bot = bot

    @gens.command(name="ranking", description="Ranking de tiempo conectado en Gens OP")
    @app_commands.choices(periodo=PERIODOS)
    async def ranking(self, itx: discord.Interaction, periodo: app_commands.Choice[str] = None):
        p = periodo.value if periodo else "total"
        rows = get_db().ranking(since=period_start(p))
        lines = []
        for i, (name, secs) in enumerate(rows):
            tag = MEDALS[i] if i < 3 else f"`{i + 1:>2}.`"
            lines.append(f"{tag} **{name}** — {fmt_duration(secs)}")
        total = sum(s for _, s in rows)
        emb = discord.Embed(title=f"Gens OP · ranking ({p})", description="\n".join(lines) or "Sin datos todavía.",
                            color=0x2ECC71)
        emb.set_footer(text=f"Total del grupo: {fmt_duration(total)}")
        await itx.response.send_message(embed=emb)

    @gens.command(name="tiempo", description="Tu tiempo (o el de otro jugador) en Gens OP")
    @app_commands.describe(jugador="Nombre de Minecraft; si lo omites, usa tu cuenta vinculada")
    async def tiempo(self, itx: discord.Interaction, jugador: Optional[str] = None):
        db = get_db()
        p = db.player_by_name(jugador) if jugador else db.player_by_discord(str(itx.user.id))
        if p is None:
            await itx.response.send_message("No encuentro ese jugador. Pide que te registren con `/gens registrar`.",
                                            ephemeral=True)
            return
        emb = discord.Embed(title=f"Gens OP · {p['name']}", color=0x3498DB)
        for per in ("hoy", "semana", "mes", "total"):
            emb.add_field(name=per.capitalize(),
                          value=fmt_duration(db.total_seconds(p["id"], since=period_start(per))), inline=True)
        online = dict(db.online_now()).get(p["name"])
        emb.set_footer(text=f"En Gens OP ahora ({fmt_duration(online)})" if online is not None else "Fuera de Gens OP")
        await itx.response.send_message(embed=emb)

    @gens.command(name="ahora", description="Quién está ahora en Gens OP")
    async def ahora(self, itx: discord.Interaction):
        rows = get_db().online_now()
        txt = "\n".join(f"🟢 **{n}** — lleva {fmt_duration(s)}" for n, s in rows) or "Nadie del grupo está conectado."
        await itx.response.send_message(embed=discord.Embed(title="Gens OP · en línea", description=txt, color=0xF1C40F))

    @gens.command(name="registrar", description="(Admin) Registra a un jugador y genera su token")
    @app_commands.default_permissions(administrator=True)
    async def registrar(self, itx: discord.Interaction, minecraft: str, usuario: discord.Member):
        token = get_db().register(minecraft, str(usuario.id))
        cfg = f'{{\n  "apiUrl": "{PUBLIC_URL}/v1/sessions",\n  "apiToken": "{token}"\n}}'
        await itx.response.send_message(
            f"Token de **{minecraft}** (se muestra una sola vez; si se pierde, vuelve a registrar):\n"
            f"Pégalo en `config/gensoptime/config.json` del jugador:\n```json\n{cfg}\n```", ephemeral=True)

    @gens.command(name="revocar", description="(Admin) Invalida el token de un jugador")
    @app_commands.default_permissions(administrator=True)
    async def revocar(self, itx: discord.Interaction, minecraft: str):
        ok = get_db().revoke(minecraft)
        await itx.response.send_message("Token revocado." if ok else "Jugador no encontrado.", ephemeral=True)


async def setup(bot: commands.Bot):
    await bot.add_cog(GensOp(bot))
