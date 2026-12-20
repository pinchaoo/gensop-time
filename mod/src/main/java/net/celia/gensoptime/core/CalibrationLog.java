package net.celia.gensoptime.core;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalTime;

/** Registro local (solo en el PC del jugador) para descubrir qué mensajes/scoreboard emite cada ruta de entrada. */
public final class CalibrationLog {
    private final Path file;
    private final boolean enabled;

    public CalibrationLog(Path dir, boolean enabled) {
        this.file = dir.resolve("calibration.log");
        this.enabled = enabled;
    }

    public synchronized void log(String kind, String text) {
        if (!enabled) return;
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, LocalTime.now() + " [" + kind + "] " + text + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }
}
