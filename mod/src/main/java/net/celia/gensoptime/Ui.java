package net.celia.gensoptime;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Ajustes del menú (ui.properties). Va aparte de config.json para no tocar tus claves. */
public final class Ui {
    private final Path file;
    private final Properties p = new Properties();

    public Ui(Path dir) {
        file = dir.resolve("ui.properties");
        try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
        catch (IOException | IllegalArgumentException e) { /* primera vez */ }
    }

    public String get(String k, String def) { return p.getProperty(k, def); }
    public boolean on(String k, boolean def) { return Boolean.parseBoolean(p.getProperty(k, String.valueOf(def))); }
    public float num(String k, float def) {
        try { return Float.parseFloat(p.getProperty(k, String.valueOf(def))); }
        catch (NumberFormatException e) { return def; }
    }
    public void set(String k, Object v) { p.setProperty(k, String.valueOf(v)); }
    public void save() {
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file)) { p.store(w, "gensoptime"); }
        } catch (IOException e) { System.err.println("[gensoptime] no pude guardar ui.properties: " + e); }
    }
}
