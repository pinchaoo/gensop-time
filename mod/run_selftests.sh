#!/usr/bin/env bash
# Prueba el núcleo (sin Minecraft) y, opcionalmente, el contrato mod <-> backend.  Requiere JDK 21+ y gson.jar
set -e
GSON=${GSON:-/usr/share/java/gson.jar}      # en Windows/macOS descarga gson-2.10.1.jar de Maven Central y exporta GSON=ruta
OUT=$(mktemp -d)
javac -encoding UTF-8 --release 21 -cp "$GSON" -d "$OUT" src/main/java/net/celia/gensoptime/core/*.java selftest/*.java
java -cp "$GSON:$OUT" CoreSelfTest
