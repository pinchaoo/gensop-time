package net.celia.gensoptime;


import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Cuadro encima del chat con la fecha y el tiempo TOTAL en Gens OP del día. Se guarda en disco. */
public final class DayHud {
    private final Path file;
    private LocalDate day = LocalDate.now();
    private long totalMs, lastTickMs, lastSaveMs;

    public DayHud(Path dir) {
        file = dir.resolve("dia.txt");
        try {
            String[] p = Files.readString(file).trim().split(" ");
            if (day.toString().equals(p[0])) totalMs = Long.parseLong(p[1]);
        } catch (IOException | RuntimeException e) {
            // primera vez (o archivo dañado): se empieza de cero
        }
    }

    /** Se llama en cada tick. Solo suma mientras estás dentro de Gens OP. */
    public void tick(boolean inside) {
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now();
        if (!today.equals(day)) { day = today; totalMs = 0; }
        if (inside && lastTickMs > 0) totalMs += Math.min(now - lastTickMs, 5000);
        lastTickMs = inside ? now : 0;
        if (now - lastSaveMs >= 5000) save();
    }

    public void save() {
        lastSaveMs = System.currentTimeMillis();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, day + " " + totalMs);
        } catch (IOException e) {
            // si no se puede escribir, se reintenta en 5 s
        }
    }

    public String date() { return day.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")); }

    public String total() {
        long s = totalMs / 1000;
        return String.format("%dh %02dm %02ds", s / 3600, s / 60 % 60, s % 60);
    }
}
