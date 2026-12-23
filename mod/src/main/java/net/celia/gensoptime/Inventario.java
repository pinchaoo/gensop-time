package net.celia.gensoptime;

import net.celia.gensoptime.core.Norm;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Ordenar, pasar al cofre o soltar. Nunca toca la barra rápida ni la armadura. Un clic cada 2 ticks. */
public final class Inventario {
    private record Click(int slot, int button, ContainerInput type) {}

    private final ArrayDeque<Click> queue = new ArrayDeque<>();
    private AbstractContainerMenu menu;
    private int ticks;
    private long confirmUntil;

    public void addButtons(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?> s)) return;
        int y = 4;
        if (screen instanceof InventoryScreen) {
            add(screen, 4, y, "Ordenar", () -> sort(s.getMenu()));
            add(screen, 4, y + 22, "Soltar todo", () -> {
                if (System.currentTimeMillis() < confirmUntil) { confirmUntil = 0; all(s.getMenu(), 1, ContainerInput.THROW); }
                else {
                    confirmUntil = System.currentTimeMillis() + 3000;
                    Minecraft.getInstance().gui.getChat().addClientSystemMessage(
                            Component.literal("[GensTime] Pulsa otra vez \"Soltar todo\" para confirmar (no toca la barra rápida)"));
                }
            });
        } else {
            String title = Norm.of(screen.getTitle().getString());
            if (title.contains("cofre") || title.contains("chest"))   // nunca en menús del servidor (tienda, /ah...)
                add(screen, 4, y, "Todo al cofre", () -> all(s.getMenu(), 0, ContainerInput.QUICK_MOVE));
        }
    }

    private void add(Screen screen, int x, int y, String label, Runnable action) {
        Screens.getWidgets(screen).add(Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, 80, 20).build());
    }

    private static List<Slot> main(AbstractContainerMenu m) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : m.slots)
            if (s.container instanceof Inventory && s.getContainerSlot() >= 9 && s.getContainerSlot() < 36) out.add(s);
        return out;
    }

    private void all(AbstractContainerMenu m, int button, ContainerInput type) {
        queue.clear();
        menu = m;
        for (Slot s : main(m)) if (s.hasItem()) queue.add(new Click(s.index, button, type));
    }

    private static String key(ItemStack s) {
        return s.isEmpty() ? "~" : BuiltInRegistries.ITEM.getKey(s.getItem()) + "|" + s.getHoverName().getString();
    }

    private void sort(AbstractContainerMenu m) {
        queue.clear();
        menu = m;
        List<Slot> slots = main(m);
        List<String> keys = new ArrayList<>();
        for (Slot s : slots) keys.add(key(s.getItem()));
        for (int i = 0; i < keys.size(); i++) {
            int min = i;
            for (int j = i + 1; j < keys.size(); j++) if (keys.get(j).compareTo(keys.get(min)) < 0) min = j;
            if (min == i || keys.get(min).equals(keys.get(i))) continue;
            pick(slots.get(min).index);
            pick(slots.get(i).index);
            if (!keys.get(i).equals("~")) pick(slots.get(min).index);
            String t = keys.get(i);
            keys.set(i, keys.get(min));
            keys.set(min, t);
        }
    }

    private void pick(int slot) { queue.add(new Click(slot, 0, ContainerInput.PICKUP)); }

    public void tick(Minecraft mc) {
        if (queue.isEmpty()) return;
        if (mc.player == null || mc.player.containerMenu != menu) { queue.clear(); return; }
        if (++ticks % 2 != 0) return;
        Click c = queue.poll();
        mc.gameMode.handleContainerInput(menu.containerId, c.slot(), c.button(), c.type(), mc.player);
    }
}
