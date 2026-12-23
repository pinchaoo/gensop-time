package net.celia.gensoptime;

import net.celia.gensoptime.core.Config;
import net.celia.gensoptime.core.Norm;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Las barras de evento del servidor (Competencia de Minería / de Cosecha) dejan de salir arriba en el centro
 * y pasan a un panel pegado a la derecha, justo encima del scoreboard, con el título, el tiempo y una barrita.
 * Solo lee y dibuja; no envía nada. Si algo falla al leer las barras, no toca nada (se ven como siempre).
 */
public final class EventHud {
    private static final int BG = 0x55000000;
    private static final int BAR_BG = 0xFF3A0A0A;
    private static final int BAR = 0xFFFF3B3B;
    private static final int WHITE = 0xFFFFFFFF;

    private final Config cfg;
    private final Logger log;
    private Field overlayField, mapField;
    private Method nameM, progressM;
    private boolean failed;

    public EventHud(Config cfg, Logger log) {
        this.cfg = cfg;
        this.log = log;
    }

    public void register() {
        // Barras de jefe de siempre, pero sin las de evento (se vuelven a poner justo después de dibujar).
        HudElementRegistry.replaceElement(VanillaHudElements.BOSS_BAR, original -> (g, dt) -> renderBossBars(original, g, dt));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("gensoptime", "events"), this::renderPanel);
    }

    private void renderBossBars(HudElement original, GuiGraphicsExtractor g, DeltaTracker dt) {
        Map<Object, Object> map = cfg.eventHud ? bossMap() : null;
        List<Map.Entry<Object, Object>> hidden = null;
        if (map != null && !map.isEmpty()) {
            try {
                for (Iterator<Map.Entry<Object, Object>> it = map.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<Object, Object> e = it.next();
                    if (isEvent(e.getValue())) {
                        if (hidden == null) hidden = new ArrayList<>();
                        hidden.add(new AbstractMap.SimpleEntry<>(e.getKey(), e.getValue()));
                        it.remove();
                    }
                }
            } catch (Throwable t) {
                fail(t);
            }
        }
        try {
            original.extractRenderState(g, dt);
        } finally {
            if (hidden != null) for (Map.Entry<Object, Object> e : hidden) map.put(e.getKey(), e.getValue());
        }
    }

    private void renderPanel(GuiGraphicsExtractor g, DeltaTracker dt) {
        if (!cfg.eventHud) return;
        Map<Object, Object> map = bossMap();
        if (map == null || map.isEmpty()) return;

        List<Component> names = new ArrayList<>();
        List<Float> progress = new ArrayList<>();
        try {
            for (Object ev : map.values()) {
                if (!isEvent(ev)) continue;
                names.add(nameOf(ev));
                progress.add(progressOf(ev));
            }
        } catch (Throwable t) {
            fail(t);
            return;
        }
        if (names.isEmpty()) return;

        Font font = Minecraft.getInstance().font;
        int w = cfg.eventHudMinWidth;
        for (Component c : names) w = Math.max(w, font.width(c) + 8);
        int rowH = 17;
        int h = names.size() * rowH + 3;
        // Pegado a la derecha y justo encima del scoreboard (que va centrado en vertical).
        int bottom = g.guiHeight() / 2 - (2 * cfg.eventHudSidebarHeight) / 3 - cfg.eventHudGap;
        int top = bottom - h;
        int x = g.guiWidth() - w;

        g.fill(x, top, x + w, bottom, BG);
        int y = top + 3;
        for (int i = 0; i < names.size(); i++) {
            g.text(font, names.get(i), x + 4, y, WHITE, true);
            int barX = x + 4;
            int barW = w - 8;
            int barY = y + 11;
            float p = Math.max(0f, Math.min(1f, progress.get(i)));
            g.fill(barX, barY, barX + barW, barY + 3, BAR_BG);
            g.fill(barX, barY, barX + Math.round(barW * p), barY + 3, BAR);
            y += rowH;
        }
    }

    /** Texto de todas las barras de arriba (boosters y eventos). */
    public List<String> barTexts() {
        List<String> out = new ArrayList<>();
        Map<Object, Object> map = bossMap();
        if (map == null) return out;
        try {
            for (Object ev : map.values()) out.add(nameOf(ev).getString());
        } catch (Throwable t) {
            fail(t);
        }
        return out;
    }

    private boolean isEvent(Object ev) throws Exception {
        if (cfg.eventBarKeywords == null) return false;
        String n = Norm.of(nameOf(ev).getString());
        for (String k : cfg.eventBarKeywords) {
            String kk = Norm.of(k);
            if (!kk.isEmpty() && n.contains(kk)) return true;
        }
        return false;
    }

    private Component nameOf(Object ev) throws Exception {
        if (nameM == null) nameM = ev.getClass().getMethod("getName");
        return (Component) nameM.invoke(ev);
    }

    private float progressOf(Object ev) throws Exception {
        if (progressM == null) progressM = ev.getClass().getMethod("getProgress");
        return ((Number) progressM.invoke(ev)).floatValue();
    }

    /** El mapa interno de barras de jefe del juego (se busca por tipo, para no depender de nombres). */
    @SuppressWarnings("unchecked")
    private Map<Object, Object> bossMap() {
        if (failed) return null;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (overlayField == null) {
                for (Field f : mc.gui.getClass().getDeclaredFields()) {
                    if (f.getType().getSimpleName().equals("BossHealthOverlay")) { f.setAccessible(true); overlayField = f; break; }
                }
                if (overlayField == null) throw new NoSuchFieldException("BossHealthOverlay dentro de Gui");
            }
            Object overlay = overlayField.get(mc.gui);
            if (overlay == null) return null;
            if (mapField == null) {
                for (Field f : overlay.getClass().getDeclaredFields()) {
                    if (Map.class.isAssignableFrom(f.getType())) { f.setAccessible(true); mapField = f; break; }
                }
                if (mapField == null) throw new NoSuchFieldException("mapa de barras dentro de BossHealthOverlay");
            }
            return (Map<Object, Object>) mapField.get(overlay);
        } catch (Throwable t) {
            fail(t);
            return null;
        }
    }

    private void fail(Throwable t) {
        if (failed) return;
        failed = true;
        log.warn("EventHud: no pude leer las barras de evento, se dejan como vienen: " + t);
    }
}
