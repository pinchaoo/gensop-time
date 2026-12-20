"""Servidor de pruebas independiente (sin Discord):
    python dev_server.py registrar pinchaoo     -> imprime el token del jugador
    python dev_server.py                        -> arranca en 127.0.0.1:8000
En Celia no se usa: ahí basta con app.include_router(router) (ver README)."""
import sys
import uvicorn
from fastapi import FastAPI
from gensop_api import init_db, router

db = init_db("gensop.db")
app = FastAPI(title="gensop-dev")
app.include_router(router)

if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "registrar":
        print(db.register(sys.argv[2]))
    else:
        uvicorn.run(app, host="127.0.0.1", port=8000)
