package net.celia.gensoptime;

import net.celia.gensoptime.core.Norm;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cálculos sin Minecraft: cantidades con sufijo, boosters, mensaje de ORBES y proyección. */
public final class Gens {
    private static final String[] SUF = {"", "K", "M", "B", "T", "Q", "Qi"};
    private static final Pattern NUM = Pattern.compile("^\\s*([\\d]+(?:[.,]\\d+)?)\\s*(Qi|[KMBTQqab]?)(?![A-Za-z0-9])");
    private static final Pattern ORBS = Pattern.compile("ganado\\s+([\\d.,]+)(Qi|[KMBTQqab]?)\\s+Orbes");
    private static final Pattern BONUS = Pattern.compile("\\+\\s*([\\d.,]+)(Qi|[KMBTQqab]?)\\s+Bonus");
    private static final Pattern MULT = Pattern.compile("(?<![a-z0-9])(\\d+(?:_\\d+)?)x(?![a-z])");
    private static final Pattern TIME = Pattern.compile("(?:(\\d+)h )?(?:(\\d+)m )?(\\d+)s(?![a-z])");

    /** "93.880a" -> número. -1 si no se entiende. */
    public static double parse(String s) {
        if (s == null) return -1;
        Matcher m = NUM.matcher(s);
        if (!m.find()) return -1;
        String suf = m.group(2);
        if (suf.equals("a") || suf.equals("q")) suf = "Q";   // así puede salir en el scoreboard
        if (suf.equals("b")) suf = "B";
        for (int i = 0; i < SUF.length; i++)
            if (SUF[i].equals(suf)) return Double.parseDouble(m.group(1).replace(',', '.')) * Math.pow(1000, i);
        return -1;
    }

    public static String format(double v) {
        int i = 0;
        while (v >= 999.995 && i < SUF.length - 1) { v /= 1000; i++; }
        return String.format(java.util.Locale.ROOT, "%.2f%s", v, SUF[i]);
    }

    public static String strip(String s) { return s.replaceAll("\u00A7.", ""); }

    /** Orbes ganados en 60 s (base + bonus), o -1 si el mensaje no es el de ORBES. */
    public static double orbs(String raw) {
        String s = strip(raw);
        if (!s.contains("60 segundos")) return -1;
        Matcher m = ORBS.matcher(s);
        if (!m.find()) return -1;
        double total = parse(m.group(1) + m.group(2));
        Matcher b = BONUS.matcher(s);
        if (total >= 0 && b.find()) total += Math.max(0, parse(b.group(1) + b.group(2)));
        return total;
    }

    public enum Kind { GLOBAL, PERSONAL, EVENT }
    public record Bar(Kind kind, double mult, long seconds, String text) {}

    /** Entiende las barras BOOSTER GLOBAL, BOOSTER PERSONAL y EVENTO; null si es otra cosa. */
    public static Bar bar(String raw) {
        String n = Norm.of(raw.replaceAll("(?<=\\d)[.,](?=\\d)", "_"));
        Kind k = n.contains("booster global") ? Kind.GLOBAL : n.contains("booster personal") ? Kind.PERSONAL
                : n.startsWith("evento") ? Kind.EVENT : null;
        if (k == null) return null;
        long sec = 0;
        Matcher t = TIME.matcher(n);
        while (t.find()) sec = num(t.group(1)) * 3600 + num(t.group(2)) * 60 + num(t.group(3));
        Matcher m = MULT.matcher(n);
        double mult = m.find() ? Double.parseDouble(m.group(1).replace('_', '.')) : 1;
        String text = strip(raw).replace("\u231B", "").replace("\u23F3", "").trim();
        if (k == Kind.GLOBAL && !n.contains("orbes")) mult = 1;
        return new Bar(k, mult, sec, text);
    }

    private static long num(String s) { return s == null ? 0 : Long.parseLong(s); }

    public static String time(long s) {
        return s >= 3600 ? String.format("%dh %02dm", s / 3600, s / 60 % 60) : String.format("%dm %02ds", s / 60, s % 60);
    }

    /** Orbes en los próximos "minutes": con el booster mientras dure y sin él después. */
    public static double project(double perMin, double mult, long boostSec, double minutes) {
        double boosted = Math.min(minutes, boostSec / 60.0);
        return perMin * boosted + perMin / Math.max(1, mult) * (minutes - boosted);
    }
}
