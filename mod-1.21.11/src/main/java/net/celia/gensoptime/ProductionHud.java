package net.celia.gensoptime;

import net.celia.gensoptime.core.Config;
import net.celia.gensoptime.core.Production;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

/** Panel "Producción" en pantalla (Items/60s y $/60s) con los datos del último mensaje de venta. Solo dibuja; no envía nada. */
public final class ProductionHud {
    private static final int GREEN = 0xFF55FF55;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BG = 0x90000000;

    private final Config cfg;
    private final Production prod;

    public ProductionHud(Config cfg, Production prod) {
        this.cfg = cfg;
        this.prod = prod;
    }

    public void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("gensoptime", "production"), this::render);
    }

    private void render(GuiGraphics g, DeltaTracker delta) {
        if (!cfg.prodHud) return;
        String items = prod.items();
        String money = prod.money();
        if (items == null || money == null) return;
        if (prod.ageMs(System.currentTimeMillis()) > cfg.prodHudStaleSec * 1000L) return;   // datos viejos (saliste de Gens OP): se oculta

        Font font = Minecraft.getInstance().font;
        String title = "Producción";
        String l1 = "Items/60s: ";
        String l2 = "$/60s: ";
        int w = Math.max(font.width(title), Math.max(font.width(l1 + items), font.width(l2 + money))) + 10;
        int h = 38;
        int x = cfg.prodHudX;
        int y = cfg.prodHudY;

        g.fill(x, y, x + w, y + h, BG);
        g.fill(x, y, x + w, y + 1, GREEN);               // borde verde
        g.fill(x, y + h - 1, x + w, y + h, GREEN);
        g.fill(x, y, x + 1, y + h, GREEN);
        g.fill(x + w - 1, y, x + w, y + h, GREEN);

        g.drawString(font, title, x + 5, y + 5, GREEN);
        g.drawString(font, l1, x + 5, y + 16, GREEN);
        g.drawString(font, items, x + 5 + font.width(l1), y + 16, WHITE);
        g.drawString(font, l2, x + 5, y + 27, GREEN);
        g.drawString(font, money, x + 5 + font.width(l2), y + 27, WHITE);
    }
}
