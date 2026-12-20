package net.celia.gensoptime.core;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normaliza texto del chat: sin colores, sin acentos, minúsculas, sin símbolos ni fuentes decorativas. */
public final class Norm {
    private static final Pattern COLOR = Pattern.compile("\u00A7.");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9_]+");
    // Versalitas (ɢᴇɴs ᴏᴘ) que usan muchos servidores: a-z sin la x
    private static final String SMALL_CAPS = "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\uA7AF\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21\u028F\u1D22";
    private static final String PLAIN = "abcdefghijklmnopqrstuvwyz";

    private Norm() {}

    public static String of(String s) {
        if (s == null) return "";
        s = COLOR.matcher(s).replaceAll("");
        s = Normalizer.normalize(s, Normalizer.Form.NFKD);   // también pasa fullwidth y negritas matemáticas a ASCII
        s = MARKS.matcher(s).replaceAll("");
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int k = SMALL_CAPS.indexOf(c);
            sb.append(k >= 0 ? PLAIN.charAt(k) : c);
        }
        return NON_WORD.matcher(sb).replaceAll(" ").trim();
    }
}
