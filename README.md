# Gens OP Time — mod de cliente + backend + comandos para Celia

Mide **tiempo conectado dentro de Gens OP** (AFK cuenta) de cada jugador y lo suma en el bot de Discord.

```
Mod Fabric (cada jugador) ──HTTPS + token──▶ FastAPI (/v1/sessions) ──▶ SQLite ◀── cog de Celia (/gens ...)
   detecta, guarda en disco, reintenta          dentro de Celia                    ranking, tiempo, ahora
```

## Qué hay aquí
| Carpeta | Contenido | Probado |
|---|---|---|
| `mod/src/.../core/` | Detector, máquina de estados, almacenamiento en disco, envío. Java puro, sin Minecraft. | 51 pruebas (`mod/run_selftests.sh`) + prueba de extremo a extremo contra el backend |
| `mod/src/.../GensOpTimeMod.java` | Adaptador Fabric 26.1.2 (única clase que toca Minecraft). | Firmas de Fabric API verificadas contra su código; **no compilado** (ver abajo) |
| `backend/gensop_api.py` | Router FastAPI + SQLite + consultas. | 7 pruebas (`pytest backend`) |
| `backend/gensop_cog.py` | Slash commands `/gens ranking · tiempo · ahora · registrar · revocar`. | Importa bien; no probado contra Discord |

## 1. Backend (en el PC donde corre Celia)
```python
# en el archivo principal de Celia
from gensop_api import router as gensop_router, init_db
init_db("gensop.db")
app.include_router(gensop_router)                 # el FastAPI que ya tienes
# en setup_hook del bot:
await bot.load_extension("gensop_cog"); await bot.tree.sync()
```
`host="127.0.0.1"` **se queda como está**: no abras puertos. Publica el backend con un túnel saliente
(Cloudflare Tunnel con dominio propio, Tailscale Funnel o ngrok con dominio fijo; revisa los límites del plan gratuito
vigente) y pon esa URL https en `GENSOP_PUBLIC_URL`. Si tu PC está apagado, los mods guardan y envían después: no se pierde nada.

Sin Discord, para probar: `python backend/dev_server.py registrar pinchaoo` (imprime el token) y `python backend/dev_server.py`.

## 2. Registrar jugadores
En Discord (admin): `/gens registrar minecraft:pinchaoo usuario:@pinchaoo` → el bot responde, solo a ti, con el token y
el fragmento de `config.json` para ese jugador. Un token por jugador; `/gens revocar` lo anula.

## 3a. Compilar sin instalar nada (GitHub Actions) — la vía fácil
1. Crea un repositorio en github.com (puede ser privado) y sube todo el contenido de esta carpeta, incluida `.github/workflows/build.yml`
   (si la web no sube la carpeta oculta `.github`, crea ese archivo a mano con "Add file → Create new file" y pega su contenido).
2. Pestaña **Actions** → "Compilar mod" → **Run workflow**. En unos minutos termina.
3. Entra a la ejecución y baja **gensoptime-jar** (un zip con el `.jar`). Si falla, copia el error del log y envíaselo a quien te ayuda.

## 3b. Compilar en tu PC (Fabric, Minecraft 26.1.2, Java 25)
1. Copia `gradlew`, `gradlew.bat` y la carpeta `gradle/` de https://github.com/FabricMC/fabric-example-mod (rama de tu versión) dentro de `mod/`.
2. Confirma versiones vigentes en https://fabricmc.net/develop y ajusta `mod/gradle.properties`.
3. `cd mod && ./gradlew build` → `mod/build/libs/gensoptime-0.1.0.jar` (no el `-sources`).
4. Cada jugador: Fabric Loader + Fabric API + este `.jar` en `mods/`, abre el juego una vez y edita `config/gensoptime/config.json` (`apiUrl`, `apiToken`).

Si el compilador protesta por algún nombre de Minecraft, solo puede ser en `GensOpTimeMod.java` (líneas con `Minecraft`,
`ServerData`, `Scoreboard`/`Objective`): son ~10 llamadas.

## 4. Calibración (haz esto antes de confiar en los números)
No sabemos qué emite el servidor en cada una de las 3 rutas de entrada. Con `"calibration": true` el mod escribe
`config/gensoptime/calibration.log` **solo en tu PC**: eventos JOIN/DISCONNECT, título del scoreboard, mensajes del servidor
y las decisiones del detector. Entra a Gens OP por cada ruta, sal por cada ruta (menú, lobby, otra modalidad, cerrar el juego)
y revisa qué señal aparece primero. Ajusta `entryStrong`, `exitStrong` y `scoreboardKeywords` (texto normalizado: minúsculas, sin
acentos ni símbolos; `{name}` = tu nombre). **Revisa el archivo antes de compartirlo**: incluye mensajes del servidor, que pueden contener nombres de otros jugadores.

**Ya confirmado con capturas:** el scoreboard de Gens OP tiene el título `GENS OP (264)` y el del lobby `BLURKIT [4]` (el número es
el contador de jugadores y cambia, por eso se busca la palabra, no el texto completo). Y `(!) RANGO nombre ha entrado al servidor`
aparece también en el lobby, así que **no** es señal de Gens OP (el mod lo ignora).

Preguntas que aún responde la calibración: ¿el scoreboard de Gens OP aparece igual en las 3 rutas de entrada? ¿el cambio de modalidad
por Velocity dispara `JOIN`, `DISCONNECT` o ambos? ¿recibes tu propio “abandonó el servidor”?

## Qué datos salen del PC del jugador (transparencia)
Por sesión: nombre de usuario, UUID, modalidad, host del servidor, hora de inicio/último latido/fin, motivo de cierre, versión del mod.
**No se envía** contenido del chat, coordenadas, inventario ni nada más. El mod no envía nada al servidor de Minecraft. Se avisa en el
chat local al abrir/cerrar sesión (`notifyInChat`) y `/gensoptime` muestra el estado.

## Cómo decide (resumen)
- **Entrada**: mensaje fuerte propio (`GENS OP > ¡yo se unió…`, o mensajes personales como “Equipaste tu Armadura Gens…”) o scoreboard de Gens OP. Inicio retrocedido al `JOIN` si fue hace ≤30 s.
- **Salida**: `GENS OP > ¡yo abandonó…` · desconexión · cambio de servidor sin volver a ver Gens OP en 20 s · scoreboard de otra modalidad 25 s · cambio a otro host · salto de reloj >120 s (suspensión) · cierre del juego.
- **Anti-confusión**: patrones anclados con tu nombre exacto; solo mensajes de *sistema* (nunca el chat de jugadores); `Alex abandonó` o `xpinchaoo abandonó` no cierran tu sesión.
- **Robustez**: latido cada 15 s a disco (escritura atómica); al reabrir el juego, una sesión huérfana se cierra en su último latido (error ≤15 s); cola con reintentos y espera creciente; el servidor deduplica por `id` de sesión y calcula totales con la *unión* de intervalos (sin doble conteo).
- **No se usa `latest.log`**: contiene los mismos mensajes que el mod ya recibe directamente; no aporta una señal independiente. Se puede añadir si la calibración muestra mensajes que el hook no ve.

## Otras versiones de Minecraft
Los mods de 1.21.11 **no funcionan** en 26.1+ (y viceversa), así que hay un jar por versión; el formato hacia el backend es el mismo.
Para 1.21.11: Java 21, plugin `net.fabricmc.fabric-loom-remap`, mappings oficiales de Mojang, `ClientCommands`→`ClientCommandManager`, `minecraft: ~1.21.11` y `java: >=21`; `core/` no cambia.
Lo más simple: que los 13 jugadores usen la misma versión.

## Límites conocidos
- Quien edite su `config.json` o el backend puede falsear su propio tiempo (modelo de confianza entre amigos; el token solo vincula el envío a ese nombre y UUID).
- Pérdida de internet: la desconexión se nota al vencer el *timeout* del cliente (~30 s), y esa hora se usa como fin.
- Las pruebas del núcleo usan un reloj simulado; el comportamiento real del proxy del servidor solo se confirma con la calibración.
