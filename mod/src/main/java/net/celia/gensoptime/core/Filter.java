package net.celia.gensoptime.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Decide qué hacer con cada mensaje del servidor: ocultarlo, usarlo como señal para borrar el título
 * gigante, o avisar de que alguien te nombró. Java puro (sin Minecraft), así se puede probar aparte.
 * Todo se evalúa sobre texto normalizado (ver {@link Norm}). Un patrón mal escrito se ignora, no rompe el mod.
 */
public final class Filter {
    private final boolean hideOn, alertOn;
    private final List<Pattern> hide = new ArrayList<>();
    private final List<Pattern> titleTriggers = new ArrayList<>();
    private final List<Pattern> alertIgnore = new ArrayList<>();
    private final List<Pattern> words = new ArrayList<>();
    private final List<Pattern> adStart = new ArrayList<>();
    private final List<Pattern> adEnd = new ArrayList<>();
    private final List<Pattern> eventStart = new ArrayList<>();
    private final List<Pattern> eventKeep = new ArrayList<>();
    private final long adBurstMs;
    private volatile long adUntil;
    private volatile long keepUntil;

    public Filter(Config cfg) {
        hideOn = cfg.hideEnabled;
        alertOn = cfg.alertEnabled;
        compile(cfg.hideChat, hide);
        compile(cfg.hideAds, hide);
        compile(cfg.hideSpam, hide);
        compile(cfg.adHeaders, adStart);
        compile(cfg.adFooters, adEnd);
        compile(cfg.eventStart, eventStart);
        compile(cfg.eventKeep, eventKeep);
        adBurstMs = Math.max(0, cfg.adBurstMs);
        compile(cfg.titleTriggers, titleTriggers);
        compile(cfg.alertIgnore, alertIgnore);
        if (cfg.alertWords != null) {
            for (String w : cfg.alertWords) {
                String n = Norm.of(w);
                if (n.isEmpty()) continue;
                words.add(Pattern.compile("(?<![a-z0-9_])" + Pattern.quote(n) + "(?![a-z0-9_])"));
            }
        }
    }

    private static void compile(List<String> src, List<Pattern> out) {
        if (src == null) return;
        for (String p : src) {
            try { out.add(Pattern.compile(p)); }
            catch (PatternSyntaxException e) { System.err.println("[gensoptime] patrón ignorado '" + p + "': " + e.getMessage()); }
        }
    }

    private static boolean any(List<Pattern> ps, String n) {
        for (Pattern p : ps) if (p.matcher(n).find()) return true;
        return false;
    }

    /** ¿Este mensaje se oculta del chat? */
    public boolean shouldHide(String raw) {
        if (!hideOn) return false;
        String n = Norm.of(raw);
        long now = System.currentTimeMillis();
        boolean text = !n.isEmpty();
        // Evento que SÍ quieres ver (Mega Descuento, Ventas Suprema...): se deja pasar entero.
        if (text && any(eventKeep, n) && (now < adUntil || any(eventStart, n))) {
            adUntil = 0;
            keepUntil = now + adBurstMs;
            return false;
        }
        // Encabezado de un anuncio o de un evento: se oculta él y lo que venga pegado.
        if (text && (any(adStart, n) || any(eventStart, n))) {
            adUntil = now + adBurstMs;
            keepUntil = 0;
            return true;
        }
        if (now < keepUntil) return false;
        if (now < adUntil) {                     // resto del anuncio (incluidas las líneas de adorno sin texto)
            if (text && any(adEnd, n)) adUntil = 0;
            return true;
        }
        return text && any(hide, n);
    }

    /** ¿Este mensaje indica que viene un título que hay que borrar? */
    public boolean triggersTitleHide(String raw) {
        String n = Norm.of(raw);
        return !n.isEmpty() && any(titleTriggers, n);
    }

    /** Nombre de quien escribió el mensaje: la última palabra antes del primer "»", ">" o ":". */
    public String senderOf(String raw) {
        if (raw == null) return "Alguien";
        int cut = -1;
        for (char sep : new char[] {'\u00BB', '>', ':'}) {
            int i = raw.indexOf(sep);
            if (i >= 0 && (cut < 0 || i < cut)) cut = i;
        }
        if (cut <= 0) return "Alguien";
        String before = raw.substring(0, cut).strip();
        int sp = before.lastIndexOf(' ');
        String name = (sp >= 0 ? before.substring(sp + 1) : before).replaceAll("[^A-Za-z0-9_]", "");
        return name.isEmpty() ? "Alguien" : name;
    }

    /**
     * Devuelve la palabra que te nombra, o null. Solo cuenta si hay un remitente: se busca en lo que va
     * DESPUÉS del primer "»", ">" o ":" (así tus propios mensajes, donde tu nombre va antes, no avisan).
     */
    public String alertWord(String raw) {
        if (!alertOn || words.isEmpty() || raw == null) return null;
        String n = Norm.of(raw);
        if (n.isEmpty() || any(alertIgnore, n)) return null;
        int cut = -1;
        for (char sep : new char[] {'\u00BB', '>', ':'}) {
            int i = raw.indexOf(sep);
            if (i >= 0 && (cut < 0 || i < cut)) cut = i;
        }
        if (cut < 0) return null;
        String body = Norm.of(raw.substring(cut + 1));
        for (Pattern w : words) {
            if (w.matcher(body).find()) return w.pattern();
        }
        return null;
    }
}
