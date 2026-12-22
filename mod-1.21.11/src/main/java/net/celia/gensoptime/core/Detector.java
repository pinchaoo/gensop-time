package net.celia.gensoptime.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Clasifica una línea de chat. Los patrones van ANCLADOS (^...$) sobre texto normalizado y {name} se
 * sustituye por el nombre exacto del jugador local, de modo que "Alex abandonó" nunca cierra a pinchaoo
 * y un jugador que escriba esa frase en el chat (llevaría su "Nombre:" delante) tampoco.
 */
public final class Detector {
    private final List<Pattern> entry = new ArrayList<>();
    private final List<Pattern> exit = new ArrayList<>();

    public Detector(Config cfg, String playerName) {
        String name = "(?<![a-z0-9_])" + Pattern.quote(Norm.of(playerName)) + "(?![a-z0-9_])";
        for (String p : cfg.entryStrong) entry.add(Pattern.compile(p.replace("{name}", name)));
        for (String p : cfg.exitStrong) exit.add(Pattern.compile(p.replace("{name}", name)));
    }

    public Signal classify(String raw) {
        String n = Norm.of(raw);
        if (n.isEmpty()) return Signal.NONE;
        for (Pattern p : exit) if (p.matcher(n).find()) return Signal.EXIT_STRONG;
        for (Pattern p : entry) if (p.matcher(n).find()) return Signal.ENTRY_STRONG;
        return Signal.NONE;
    }
}
