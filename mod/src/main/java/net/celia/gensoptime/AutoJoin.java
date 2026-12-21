package net.celia.gensoptime;

import net.celia.gensoptime.core.Config;
import net.celia.gensoptime.core.Norm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * Entra solo a la modalidad: en el lobby usa la brújula (clic derecho), espera el menú "Modalidades"
 * y hace clic en "Gens OP". Es lo mismo que harías a mano. Se puede apagar con /gensoptime autojoin
 * o con "autoJoin": false en el config.json.
 */
public final class AutoJoin {
    private enum State { IDLE, DONE }

    private final Config cfg;
    private final Logger log;
    private final Consumer<String> notice;
    private volatile boolean enabled;
    private State state = State.IDLE;
    private long joinedAtMs, lastTryMs;
    private int tries, menuTicks;
    private boolean failedOnce;
    private Method useItemM, clickM;

    public AutoJoin(Config cfg, Logger log, Consumer<String> notice) {
        this.cfg = cfg;
        this.log = log;
        this.notice = notice;
        this.enabled = cfg.autoJoin;
    }

    /** Enciende/apaga mientras el juego está abierto. Devuelve el estado nuevo. */
    public boolean toggle() {
        enabled = !enabled;
        reset();
        return enabled;
    }

    public void onJoin(long nowMs) {
        reset();
        joinedAtMs = nowMs;
    }

    private void reset() {
        state = State.IDLE;
        tries = 0;
        menuTicks = 0;
        lastTryMs = 0;
    }

    public void onTick(Minecraft mc) {
        if (!enabled || state == State.DONE || mc.player == null || mc.level == null || mc.gameMode == null) return;
        long now = System.currentTimeMillis();
        if (now - joinedAtMs < cfg.autoJoinDelaySec * 1000L) return;

        String sidebar = sidebar(mc);
        if (sidebar.contains(Norm.of(cfg.mode))) { state = State.DONE; return; }   // ya estás en la modalidad
        if (!isLobby(sidebar)) return;
        ServerData sd = mc.getCurrentServer();
        if (!cfg.hostAllowed(sd != null ? sd.ip : "")) return;

        Screen s = mc.screen;
        if (s != null) {
            if (isMenu(s)) clickTarget(mc);
            else menuTicks = 0;
            return;   // hay otra pantalla abierta (chat, etc.): esperar
        }
        menuTicks = 0;
        if (tries >= cfg.autoJoinMaxTries || now - lastTryMs < 5000) return;
        lastTryMs = now;
        tries++;
        openMenu(mc);
    }

    private String sidebar(Minecraft mc) {
        Objective obj = mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        return obj == null ? "" : Norm.of(obj.getDisplayName().getString());
    }

    private boolean isLobby(String sidebar) {
        if (cfg.lobbyKeywords == null) return false;
        for (String k : cfg.lobbyKeywords) {
            String n = Norm.of(k);
            if (!n.isEmpty() && sidebar.contains(n)) return true;
        }
        return false;
    }

    private boolean isMenu(Screen s) {
        if (!(s instanceof AbstractContainerScreen<?>) || cfg.menuTitleKeywords == null) return false;
        String title = Norm.of(s.getTitle().getString());
        for (String k : cfg.menuTitleKeywords) {
            String n = Norm.of(k);
            if (!n.isEmpty() && title.contains(n)) return true;
        }
        return false;
    }

    /** Selecciona la brújula de la barra de acceso y hace clic derecho. */
    private void openMenu(Minecraft mc) {
        Inventory inv = mc.player.getInventory();
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.getItem() == Items.COMPASS) { slot = i; break; }
        }
        if (slot < 0) { log.info("AutoJoin: no hay brújula en la barra de acceso rápido"); return; }
        try {
            inv.setSelectedSlot(slot);
            useItem(mc);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Con el menú abierto: busca el ítem de la modalidad (por nombre) y hace clic. */
    private void clickTarget(Minecraft mc) {
        if (++menuTicks < 4) return;   // dar tiempo a que lleguen los ítems del menú
        AbstractContainerMenu menu = mc.player.containerMenu;
        int menuSize = menu.slots.size() - 36;   // sin el inventario del jugador
        if (menuSize <= 0) menuSize = menu.slots.size();
        String target = Norm.of(cfg.autoJoinTarget);
        for (int i = 0; i < menuSize; i++) {
            Slot slot = menu.slots.get(i);
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            if (Norm.of(st.getHoverName().getString()).startsWith(target)) {
                state = State.DONE;
                try {
                    clickSlot(mc, menu.containerId, slot.index);
                    notice.accept("Entrando a " + cfg.mode + "...");
                } catch (Throwable t) {
                    fail(t);
                }
                return;
            }
        }
        if (menuTicks > 60) {   // ~3 segundos sin encontrarlo
            state = State.DONE;
            notice.accept("No encontré \"" + cfg.autoJoinTarget + "\" en el menú. Elígelo tú.");
        }
    }

    // Por reflexión y buscando por tipo de parámetros, para no depender del nombre exacto del método en cada versión.
    private void useItem(Minecraft mc) throws Exception {
        if (useItemM == null) {
            for (Method m : mc.gameMode.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("useItem") && p.length == 2 && p[1] == InteractionHand.class) { useItemM = m; break; }
            }
            if (useItemM == null) throw new NoSuchMethodException("useItem(Player, InteractionHand)");
        }
        useItemM.invoke(mc.gameMode, mc.player, InteractionHand.MAIN_HAND);
    }

    private void clickSlot(Minecraft mc, int containerId, int slotIndex) throws Exception {
        if (clickM == null) {
            for (Method m : mc.gameMode.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 5 && p[0] == int.class && p[1] == int.class && p[2] == int.class
                        && p[3] == ContainerInput.class) { clickM = m; break; }
            }
            if (clickM == null) throw new NoSuchMethodException("clic de contenedor (int,int,int,ContainerInput,Player)");
        }
        clickM.invoke(mc.gameMode, containerId, slotIndex, 0, ContainerInput.PICKUP, mc.player);
    }

    private void fail(Throwable t) {
        state = State.DONE;
        if (failedOnce) return;
        failedOnce = true;
        log.warn("AutoJoin: no pude entrar solo a la modalidad: " + t);
        notice.accept("No pude entrar solo a la modalidad (revisa latest.log). Entra tú a mano.");
    }
}
