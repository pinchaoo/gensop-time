package net.celia.gensoptime;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.List;

/** Los cuadros movibles: día, boosters/eventos, orbes y objetivo. */
public final class Boxes {
    public static final String[] IDS = {"day", "boost", "orbs", "goal"};
    public static final String[] ECONOMIES = {"Esencia", "Tokens", "Orbes", "Perlas"};
    public record Line(String text, int color) {}

    private static final int GRAY = 0xFFAAAAAA, GOLD = 0xFFFFAA00, GREEN = 0xFF55FF55,
            RED = 0xFFFF5555, PINK = 0xFFFF55FF, WHITE = 0xFFFFFFFF;

    private final Ui ui;
    private final DayHud day;
    private final EventHud events;
    private double orbsMin, orbsMult = 1;
    private long orbsAt;
    private List<Gens.Bar> bars = List.of();
    private long barsAt;

    public Boxes(Ui ui, DayHud day, EventHud events) {
        this.ui = ui;
        this.day = day;
        this.events = events;
    }

    public void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("gensoptime", "boxes"), (g, dt) -> {
            if (Minecraft.getInstance().screen instanceof SettingsScreen) return;
            for (String id : IDS) if (ui.on(id + ".on", true)) draw(g, id, lines(id));
        });
    }

    /** Devuelve true si era el mensaje de ORBES. */
    public boolean offer(String raw) {
        double v = Gens.orbs(raw);
        if (v < 0) return false;
        orbsMin = v;
        orbsAt = System.currentTimeMillis();
        Gens.Bar global = find(Gens.Kind.GLOBAL);
        orbsMult = global == null ? 1 : global.mult();
        return true;
    }

    private List<Gens.Bar> bars() {
        long now = System.currentTimeMillis();
        if (now - barsAt > 500) {
            List<Gens.Bar> found = new ArrayList<>();
            for (String name : events.barTexts()) {
                Gens.Bar b = Gens.bar(name);
                if (b != null) found.add(b);
            }
            bars = found;
            barsAt = now;
        }
        return bars;
    }

    private Gens.Bar find(Gens.Kind k) {
        for (Gens.Bar b : bars()) if (b.kind() == k) return b;
        return null;
    }

    /** Lee "Esencia: 93.880a" etc. del scoreboard. */
    private double balance(String economy) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return -1;
        Scoreboard sb = mc.level.getScoreboard();
        Objective obj = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (obj == null) return -1;
        for (PlayerScoreEntry e : sb.listPlayerScores(obj)) {
            PlayerTeam team = sb.getPlayersTeam(e.owner());
            String text = Gens.strip(PlayerTeam.formatNameForTeam(team, e.ownerName()).getString());
            int i = text.indexOf(economy + ":");
            if (i >= 0) return Gens.parse(text.substring(i + economy.length() + 1));
        }
        return -1;
    }

    List<Line> lines(String id) {
        List<Line> out = new ArrayList<>();
        Gens.Bar global = find(Gens.Kind.GLOBAL);
        boolean fresh = System.currentTimeMillis() - orbsAt < 180_000;
        // ritmo actual, corregido si el booster cambió desde el último mensaje
        double mult = global == null ? 1 : global.mult();
        double rate = fresh ? orbsMin / orbsMult * mult : 0;
        long left = global == null ? 0 : global.seconds();
        switch (id) {
            case "day" -> {
                out.add(new Line(day.date(), GRAY));
                out.add(new Line("Sesión hoy", GOLD));
                out.add(new Line(day.total(), GREEN));
            }
            case "boost" -> {
                if (global != null) out.add(new Line("Booster x" + trim(global.mult()) + "  " + Gens.time(global.seconds()), PINK));
                for (Gens.Bar b : bars()) {
                    if (b.kind() == Gens.Kind.PERSONAL)
                        out.add(new Line("Personal " + trim(b.mult()) + "x  " + Gens.time(b.seconds()),
                                global == null ? WHITE : b.seconds() < global.seconds() ? RED : GREEN));
                    if (b.kind() == Gens.Kind.EVENT) out.add(new Line(b.text(), WHITE));
                }
            }
            case "orbs" -> {
                if (!fresh) break;
                out.add(new Line("Orbes (estimado)", PINK));
                String[] names = {"x min: ", "x hora: ", "x 10h: ", "x 24h: "};
                int[] mins = {1, 60, 600, 1440};
                for (int i = 0; i < 4; i++) out.add(new Line(names[i] + Gens.format(Gens.project(rate, mult, left, mins[i])), WHITE));
            }
            case "goal" -> {
                String eco = ui.get("goal.eco", "Orbes");
                double goal = Gens.parse(ui.get("goal.value", ""));
                double have = balance(eco);
                if (goal <= 0 || have < 0) break;
                out.add(new Line("Objetivo " + eco + ": " + Gens.format(goal), GOLD));
                out.add(new Line("Tienes " + Gens.format(have) + " (" + (int) Math.min(100, have * 100 / goal) + "%)", WHITE));
                out.add(new Line(have >= goal ? "¡Conseguido!" : "Falta " + Gens.format(goal - have), GREEN));
                if (eco.equals("Orbes") && rate > 0 && have < goal) {
                    double boostMin = left / 60.0, inBoost = rate * boostMin, need = goal - have;
                    double min = need <= inBoost ? need / rate : boostMin + (need - inBoost) / (rate / mult);
                    out.add(new Line(min > 100000 ? "Más de 1600 h" : "En unas " + Gens.time((long) (min * 60)), GRAY));
                }
            }
            default -> { }
        }
        return out;
    }

    private static String trim(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }

    private Component styled(String text) {
        String font = ui.get("font", "default");
        if (font.equals("default")) return Component.literal(text);
        return Component.literal(text).withStyle(s -> s.withFont(
                new FontDescription.Resource(Identifier.withDefaultNamespace(font))));
    }

    /** {x, y, ancho, alto} en pantalla, ya con la escala. */
    int[] bounds(String id, List<Line> lines, int sw, int sh) {
        Font font = Minecraft.getInstance().font;
        int w = 40;
        for (Line l : lines) w = Math.max(w, font.width(styled(l.text())) + 8);
        int h = lines.size() * 10 + 5;
        float scale = ui.num(id + ".scale", 1);
        int sw2 = Math.round(w * scale), sh2 = Math.round(h * scale);
        Minecraft mc = Minecraft.getInstance();
        double pct = mc.screen instanceof ChatScreen ? mc.options.chatHeightFocused().get() : mc.options.chatHeightUnfocused().get();
        int aboveChat = sh - 40 - (int) ((pct * 160 + 20) * mc.options.chatScale().get()) - sh2 - 2;
        int x = (int) ui.num(id + ".x", id.equals("day") ? 2 : id.equals("boost") ? 2 : id.equals("orbs") ? 110 : 220);
        int y = (int) ui.num(id + ".y", id.equals("day") ? aboveChat : 4);
        return new int[] {Math.max(0, Math.min(x, sw - sw2)), Math.max(0, Math.min(y, sh - sh2)), sw2, sh2};
    }

    void draw(GuiGraphicsExtractor g, String id, List<Line> lines) {
        if (lines.isEmpty()) return;
        int[] b = bounds(id, lines, g.guiWidth(), g.guiHeight());
        float scale = ui.num(id + ".scale", 1);
        g.pose().pushMatrix();
        g.pose().translate(b[0], b[1]);
        g.pose().scale(scale, scale);
        g.fill(0, 0, Math.round(b[2] / scale), Math.round(b[3] / scale), 0x90000000);
        for (int i = 0; i < lines.size(); i++)
            g.text(Minecraft.getInstance().font, styled(lines.get(i).text()), 4, 3 + i * 10, lines.get(i).color());
        g.pose().popMatrix();
    }
}
