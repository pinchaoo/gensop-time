package net.celia.gensoptime.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lee el mensaje "¡Has vendido un total de 2,09k Items y acabas de ganar 7,45T$ en los últimos 60 segundos!"
 * y guarda los dos valores tal cual salen (para mostrarlos en el panel de Producción). Java puro.
 */
public final class Production {
    private static final Pattern SOLD = Pattern.compile(
            "vendido\\s+un\\s+total\\s+de\\s+(\\S+)\\s+items?\\s+y\\s+acabas\\s+de\\s+ganar\\s+(\\S+)\\s+en\\s+los",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    private volatile String items;
    private volatile String money;
    private volatile long atMs;

    /** true si el mensaje era de venta (y actualizó los valores). */
    public boolean offer(String raw, long nowMs) {
        if (raw == null) return false;
        Matcher m = SOLD.matcher(raw);
        if (!m.find()) return false;
        items = m.group(1);
        money = m.group(2);
        atMs = nowMs;
        return true;
    }

    public String items() { return items; }
    public String money() { return money; }
    public long ageMs(long nowMs) { return atMs == 0 ? Long.MAX_VALUE : nowMs - atMs; }
}
