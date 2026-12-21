package net.celia.gensoptime.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;

/** Configuración editable (config/gensoptime/config.json). Los patrones se escriben sobre texto YA normalizado. */
public final class Config {
    public String apiUrl = "https://TU-DOMINIO/v1/sessions";
    public String apiToken = "";
    /** Hosts donde el mod actúa (coincide el host exacto o cualquier subdominio). Vacío = cualquier servidor. */
    public List<String> allowedHosts = List.of("blurkit.net");
    public String mode = "Gens OP";

    public int heartbeatSec = 15;
    public int uploadIntervalSec = 20;
    /** Tras cambiar de servidor estando dentro, segundos para ver una señal de Gens OP antes de cerrar. */
    public int switchGraceSec = 20;
    /** Segundos con un scoreboard "de otra modalidad" para dar por terminada la sesión. */
    public int scoreboardMissSec = 25;
    /** Si el reloj salta más que esto (suspensión, congelamiento), la sesión se cierra en el último tick. */
    public int maxGapSec = 120;
    /** Al empezar por señal tardía, la entrada se retrocede al último JOIN si fue hace menos de esto. */
    public int entryBackdateSec = 30;

    /** Palabras (normalizadas) que identifican el título/líneas del scoreboard de Gens OP. Vacío = no usar. */
    public List<String> scoreboardKeywords = List.of("gens op");

    public List<String> entryStrong = List.of(
            "^gens op {name} se unio al servidor$",
            "^gens op equipaste tu armadura gens.*$",
            "^gens op el vuelo de la isla fue automaticamente activado$");
    public List<String> exitStrong = List.of(
            "^gens op {name} abandono el servidor$");

    // ---------------------------------------------------------------- filtros del chat (solo en tu pantalla)
    /** Oculta mensajes del servidor que coincidan con hideChat. Solo afecta a tu juego, no al servidor. */
    public boolean hideEnabled = true;
    /** Regex sobre texto NORMALIZADO (minúsculas, sin acentos ni símbolos). Se busca con find(). */
    public List<String> hideChat = List.of(
            "^pico de mineria .*nivel \\d+",
            "^buscador de xp .*mascota");
    /** Anuncios y avisos repetitivos del servidor que también se ocultan (mismo formato que hideChat). Se añaden aparte para que los configs viejos los reciban. */
    public List<String> hideAds = List.of(
            "^mascotas encontraste un pergamino",
            "^crea una isla e invita a tus amigos",
            "^utiliza is para crear tu isla",
            "^blurkit network \\d{4}$");
    /** Si llega un mensaje que coincida con adHeaders, se ocultan también TODOS los mensajes que lleguen justo después (el resto del anuncio). */
    public List<String> adHeaders = List.of("anuncios automaticos");
    /** Mensaje que marca el final de un anuncio: al verlo se deja de ocultar (también se oculta). */
    public List<String> adFooters = List.of("^blurkit network \\d{4}$");
    /** Milisegundos máximos tras el encabezado durante los que se sigue ocultando, si no llega el final. */
    public int adBurstMs = 1000;
    /** Oculta el título gigante (y subtítulo) cuando llega un mensaje que coincida con titleTriggers. */
    public boolean hideTitles = true;
    public List<String> titleTriggers = List.of("^pico de mineria .*nivel \\d+");
    /** Durante cuántos segundos se borran los títulos tras la señal. */
    public int hideTitlesForSec = 4;
    /** true = borra TODOS los títulos del servidor, sin condición. */
    public boolean hideAllTitles = false;

    // ---------------------------------------------------------------- alerta cuando te nombran
    public boolean alertEnabled = true;
    /** Palabras (normalizadas) que disparan la alerta si aparecen en el CUERPO de un mensaje de chat. */
    public List<String> alertWords = List.of("pinchaoo");
    /** Mensajes que nunca disparan alerta (entradas al servidor, avisos de Gens OP...). */
    public List<String> alertIgnore = List.of(
            "^gens op ",
            "(ha entrado|abandono|se unio) al servidor");
    public boolean alertSound = true;
    public boolean alertInChat = true;

    // ---------------------------------------------------------------- copiar mensajes del chat
    /** Con el chat abierto, Shift + clic izquierdo sobre un mensaje lo copia completo al portapapeles. */
    public boolean copyEnabled = true;
    /** Muestra "[GensTime] Mensaje copiado" en tu chat al copiar. */
    public boolean copyConfirm = true;

    public boolean notifyInChat = true;
    /** Registra en calibration.log (solo local) los mensajes del servidor y señales para ajustar patrones. */
    public boolean calibration = false;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public boolean hostAllowed(String host) {
        if (allowedHosts == null || allowedHosts.isEmpty()) return true;
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT).trim();
        int colon = h.lastIndexOf(':');
        if (colon > 0 && h.indexOf(':') == colon) h = h.substring(0, colon);   // quita :puerto (no toca IPv6)
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        for (String a : allowedHosts) {
            String x = a.toLowerCase(Locale.ROOT);
            if (h.equals(x) || h.endsWith("." + x)) return true;
        }
        return false;
    }

    public String urlProblem() {
        if (apiToken == null || apiToken.isBlank()) return "falta apiToken";
        if (apiUrl == null || apiUrl.contains("TU-DOMINIO")) return "apiUrl sin configurar";
        boolean local = apiUrl.startsWith("http://127.0.0.1") || apiUrl.startsWith("http://localhost");
        if (!apiUrl.startsWith("https://") && !local) return "apiUrl debe ser https://";
        return null;
    }

    public static Config load(Path dir) {
        Path f = dir.resolve("config.json");
        Config c = new Config();
        try {
            Files.createDirectories(dir);
            if (Files.exists(f)) {
                Config read = GSON.fromJson(Files.readString(f), Config.class);
                if (read != null) c = read;
            }
            Files.writeString(f, GSON.toJson(c));   // reescribe con los campos nuevos que falten
        } catch (IOException | RuntimeException e) {
            System.err.println("[gensoptime] config no válida, usando valores por defecto: " + e);
        }
        return c;
    }
}
