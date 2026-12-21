package net.celia.gensoptime;

import net.celia.gensoptime.core.AutoSell;
import net.celia.gensoptime.core.Config;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Muestra un instante (2 s) los valores del AutoSell sobre la barra de inventario, en una sola línea y sin letras. Solo dibuja. */
public final class AutoSellHud {
    private static final int GREEN = 0xFF55FF55;    // dinero
    private static final int GOLD = 0xFFFFAA00;     // experiencia
    private static final int RED = 0xFFFF5555;      // tokens
    private static final int BG = 0x70000000;
    private static final int GAP = 8;

    private final Config cfg;
    private final AutoSell sell;

    public AutoSellHud(Config cfg, AutoSell sell) {
        this.cfg = cfg;
        this.sell = sell;
    }

    public void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("gensoptime", "autosell"), this::render);
    }

    private void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        if (!cfg.sellHud) return;
        if (sell.ageMs(System.currentTimeMillis()) > cfg.sellHudMs) return;

        String[] vals = {sell.money(), sell.xp(), sell.tokens()};
        int[] colors = {GREEN, GOLD, RED};
        Font font = Minecraft.getInstance().font;

        int total = 0;
        int count = 0;
        for (String v : vals) {
            if (v == null) continue;
            total += font.width(v);
            count++;
        }
        if (count == 0) return;
        total += GAP * (count - 1);

        int y = g.guiHeight() - cfg.sellHudOffset;
        int x = (g.guiWidth() - total) / 2;
        g.fill(x - 4, y - 2, x + total + 4, y + 10, BG);
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] == null) continue;
            g.text(font, vals[i], x, y, colors[i]);
            x += font.width(vals[i]) + GAP;
        }
    }
}
