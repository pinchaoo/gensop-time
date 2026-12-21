package net.celia.gensoptime.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lee el resumen "AUTOSELL COMPLETADO" (Dinero / Experiencia / Tokens) y guarda solo los valores,
 * para mostrarlos un momento sobre la barra de inventario. Funciona igual si el servidor lo manda como
 * un solo mensaje de varias líneas o como un mensaje por línea. Java puro (sin Minecraft).
 */
public final class AutoSell {
    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern HEADER = Pattern.compile("autosell\\s+completado", F);
    private static final Pattern MONEY = Pattern.compile("dinero:\\s*(\\S+)", F);
    private static final Pattern XP = Pattern.compile("experiencia:\\s*(\\S+)", F);
    private static final Pattern TOKENS = Pattern.compile("tokens:\\s*(\\S+)", F);
    /** Tras el encabezado, durante cuánto tiempo se aceptan líneas sueltas con los valores. */
    private static final long LINES_WINDOW_MS = 1500;

    private volatile String money, xp, tokens;
    private volatile long updatedMs;
    private long windowUntil;

    /** true si el mensaje era parte del resumen de AutoSell. */
    public boolean offer(String raw, long nowMs) {
        if (raw == null) return false;
        boolean header = HEADER.matcher(raw).find();
        if (header) {
            money = null;
            xp = null;
            tokens = null;
            windowUntil = nowMs + LINES_WINDOW_MS;
        } else if (nowMs > windowUntil) {
            return false;
        }
        boolean found = false;
        String v;
        if ((v = grab(MONEY, raw)) != null) { money = v; found = true; }
        if ((v = grab(XP, raw)) != null) { xp = v; found = true; }
        if ((v = grab(TOKENS, raw)) != null) { tokens = v; found = true; }
        if (found) updatedMs = nowMs;
        return header || found;
    }

    private static String grab(Pattern p, String raw) {
        Matcher m = p.matcher(raw);
        if (!m.find()) return null;
        String s = m.group(1).replaceAll("[^A-Za-z0-9$.,%]+$", "");   // quita símbolos pegados al final (como ♦)
        return s.isEmpty() ? null : s;
    }

    public String money() { return money; }
    public String xp() { return xp; }
    public String tokens() { return tokens; }
    public long ageMs(long nowMs) { return updatedMs == 0 ? Long.MAX_VALUE : nowMs - updatedMs; }
}
