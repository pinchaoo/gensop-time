package net.celia.gensoptime;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.BooleanSupplier;

/** Menú de ajustes. Arrastra un cuadro para moverlo y usa la rueda encima para agrandarlo o achicarlo. */
public final class SettingsScreen extends Screen {
    public record Toggle(String name, BooleanSupplier get, Runnable flip) {}

    private final Screen parent;
    private final Ui ui;
    private final Boxes boxes;
    private final List<Toggle> toggles;
    private String dragging;
    private double dx, dy;

    public SettingsScreen(Screen parent, Ui ui, Boxes boxes, List<Toggle> toggles) {
        super(Component.literal("Ajustes GensTime"));
        this.parent = parent;
        this.ui = ui;
        this.boxes = boxes;
        this.toggles = toggles;
    }

    @Override
    protected void init() {
        for (int i = 0; i < toggles.size(); i++) {
            Toggle t = toggles.get(i);
            button(width / 2 - 154 + (i % 2) * 156, 40 + (i / 2) * 22, t.name() + ": " + (t.get().getAsBoolean() ? "SÍ" : "NO"), t.flip());
        }
        int y = 42 + ((toggles.size() + 1) / 2) * 22;
        String font = ui.get("font", "default");
        button(width / 2 - 154, y, "Letra: " + (font.equals("uniform") ? "fina" : font.equals("alt") ? "galáctica" : "normal"),
                () -> ui.set("font", font.equals("default") ? "uniform" : font.equals("uniform") ? "alt" : "default"));
        String eco = ui.get("goal.eco", "Orbes");
        button(width / 2 + 2, y, "Objetivo de: " + eco, () -> {
            int i = List.of(Boxes.ECONOMIES).indexOf(eco);
            ui.set("goal.eco", Boxes.ECONOMIES[(i + 1) % Boxes.ECONOMIES.length]);
        });
        EditBox goal = new EditBox(font(), width / 2 - 154, y + 22, 152, 20, Component.literal("Meta"));
        goal.setValue(ui.get("goal.value", ""));
        goal.setHint(Component.literal("Meta, ej. 200Q"));
        goal.setResponder(v -> ui.set("goal.value", v));
        addRenderableWidget(goal);
        button(width / 2 + 2, y + 22, "Listo", this::onClose);
    }

    private net.minecraft.client.gui.Font font() { return font; }

    private void button(int x, int y, String label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            if (minecraft.screen == this) rebuildWidgets();
        }).bounds(x, y, 152, 20).build());
    }

    private List<Boxes.Line> preview(String id) {
        List<Boxes.Line> lines = boxes.lines(id);
        return lines.isEmpty() ? List.of(new Boxes.Line("Cuadro " + (id.equals("boost") ? "boosters" : id.equals("orbs") ? "orbes" : "objetivo"), 0xFFFFFFFF)) : lines;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.centeredText(font, "Arrastra los cuadros; rueda del mouse para cambiar el tamaño", width / 2, 26, 0xFFFFFFFF);
        for (String id : Boxes.IDS) if (ui.on(id + ".on", true)) boxes.draw(g, id, preview(id));
    }

    private String at(double mx, double my) {
        for (String id : Boxes.IDS) {
            if (!ui.on(id + ".on", true)) continue;
            int[] b = boxes.bounds(id, preview(id), width, height);
            if (mx >= b[0] && mx < b[0] + b[2] && my >= b[1] && my < b[1] + b[3]) return id;
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (super.mouseClicked(event, doubled)) return true;
        dragging = at(event.x(), event.y());
        if (dragging == null) return false;
        int[] b = boxes.bounds(dragging, preview(dragging), width, height);
        dx = event.x() - b[0];
        dy = event.y() - b[1];
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (dragging == null) return super.mouseDragged(event, deltaX, deltaY);
        ui.set(dragging + ".x", (int) (event.x() - dx));
        ui.set(dragging + ".y", (int) (event.y() - dy));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        String id = at(mx, my);
        if (id == null) return super.mouseScrolled(mx, my, sx, sy);
        ui.set(id + ".scale", Math.max(0.5f, Math.min(3f, ui.num(id + ".scale", 1) + (float) Math.signum(sy) * 0.1f)));
        return true;
    }

    @Override
    public void onClose() {
        ui.save();
        minecraft.setScreen(parent);
    }
}
