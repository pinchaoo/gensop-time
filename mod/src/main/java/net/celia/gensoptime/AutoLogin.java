package net.celia.gensoptime;

import net.celia.gensoptime.core.Config;
import net.celia.gensoptime.core.Norm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Abre el juego y entra solo, pulsando los botones como lo harías tú, con una espera entre paso y paso:
 * pantalla principal -> Multijugador -> tu servidor -> pantalla de contraseña (clic en el cuadro, escribe la
 * clave, pulsa "Acceso"). Después sigue el AutoJoin. Si te echan, vuelve a entrar (salvo motivos graves).
 * Apagado por defecto: "autoLogin": true y tu clave en "autoLoginPassword" del config.json.
 * La clave solo se escribe en servidores de "allowedHosts" y como máximo 2 veces por conexión.
 */
public final class AutoLogin {
    private final Config cfg;
    private final Logger log;
    private final Consumer<String> notice;
    private final boolean enabled;
    private int ticks, entryTries, joinTries, loginTries, loginStage, reconnectTries;
    private boolean connectedOnce, banned;
    private int badPassword;
    private long lastActionMs, screenSeenMs, joinedMs, reconnectAt;
    private Class<?> lastScreenClass;
    private volatile boolean insideMode;

    public AutoLogin(Config cfg, Logger log, Consumer<String> notice) {
        this.cfg = cfg;
        this.log = log;
        this.notice = notice;
        this.enabled = cfg.autoLoginPassword != null && !cfg.autoLoginPassword.isBlank();
        if (cfg.autoLogin && !enabled) log.warn("AutoLogin: está activado pero falta autoLoginPassword en el config.json");
        if (enabled && cfg.autoLogin) log.info("AutoLogin v3: activo (espera 3 s entre pasos)");
    }

    /** Nueva conexión al servidor. */
    public void setInside(boolean inside) { insideMode = inside; }

    public void onJoin() {
        connectedOnce = true;
        joinedMs = System.currentTimeMillis();
        loginTries = 0;
        loginStage = 0;
    }

    public void onTick(Minecraft mc) {
        if (!enabled || !cfg.autoLogin || ++ticks % 10 != 0) return;   // 2 veces por segundo
        try {
            long now = System.currentTimeMillis();
            Screen s = mc.screen;
            Class<?> cur = s == null ? null : s.getClass();
            if (cur != lastScreenClass) {   // apareció una pantalla nueva: la espera de 5 s empieza aquí
                lastScreenClass = cur;
                screenSeenMs = now;
                if (cur != null) log.info("AutoLogin: pantalla " + cur.getSimpleName());
            }

            if (mc.level == null) {
                if (s != null && isDisconnected(s)) { onDisconnected(mc, s, now); return; }
                if (s instanceof TitleScreen) { onTitle(mc, s, now); return; }
                if (s instanceof JoinMultiplayerScreen) { onMultiplayer(mc, s, now); return; }
            }
            // Menú de pausa abierto 5 s: "Volver al juego" para que sigan los demás pasos
            if (s instanceof PauseScreen) {
                if (!insideMode && now - screenSeenMs >= 5000 && pressByLabel(s, List.of("volver al juego", "back to game"), false)) {
                    log.info("AutoLogin: pulsé Volver al juego");
                }
                return;
            }
            dialogLogin(mc, s, now);
        } catch (Throwable t) {
            fail(t);
        }
    }

    private boolean ready(long now) {
        return now - Math.max(lastActionMs, screenSeenMs) >= Math.min(cfg.autoLoginStepSec, 3) * 1000L;
    }

    private void acted(long now) { lastActionMs = now; }

    // ------------------------------------------------------------------ pantalla principal -> Multijugador
    private void onTitle(Minecraft mc, Screen s, long now) throws Exception {
        if (joinedMs > 0 && now - joinedMs > 60_000) { entryTries = 0; joinedMs = 0; }   // estuvo conectado un buen rato
        if (badPassword >= 2 || banned || !ready(now)) return;
        entryTries++;
        joinTries = 0;
        if (pressByLabel(s, cfg.autoLoginMultiplayerButtons, false)) {
            log.info("AutoLogin: pulsé Multijugador");
        } else {
            log.info("AutoLogin: no vi el botón Multijugador, abro la pantalla directamente");
            mc.setScreen(new JoinMultiplayerScreen(s));
        }
        acted(now);
    }

    // ------------------------------------------------------------------ Multijugador -> servidor
    private void onMultiplayer(Minecraft mc, Screen s, long now) throws Exception {
        if (badPassword >= 2 || banned || !ready(now)) return;
        joinTries++;
        acted(now);

        ServerData target = findServer(s);
        if (target == null) {
            log.warn("AutoLogin: no encuentro en tu lista de servidores uno que contenga \"" + cfg.autoLoginServer + "\"");
            return;
        }
        try {
            invokeJoin(s, target);
            log.info("AutoLogin: conectando a " + target.ip);
        } catch (Throwable t) {
            log.info("AutoLogin: no pude llamar a join directo (" + t + "); selecciono el servidor y pulso el botón");
            selectAndPress(s, target);
        }
    }

    private ServerData findServer(Screen s) throws Exception {
        Object list = null;
        for (Class<?> c = s.getClass(); c != null && list == null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getSimpleName().equals("ServerList")) { f.setAccessible(true); list = f.get(s); break; }
            }
        }
        if (list == null) throw new NoSuchFieldException("ServerList en la pantalla Multijugador");
        Method size = list.getClass().getMethod("size");
        Method get = list.getClass().getMethod("get", int.class);
        String key = Norm.of(cfg.autoLoginServer);
        int n = (Integer) size.invoke(list);
        for (int i = 0; i < n; i++) {
            ServerData d = (ServerData) get.invoke(list, i);
            if (Norm.of(d.name).contains(key) || Norm.of(d.ip).contains(key)) return d;
        }
        return null;
    }

    private void invokeJoin(Screen s, ServerData target) throws Exception {
        Method join = null;
        for (Class<?> c = s.getClass(); c != null && join == null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0] == ServerData.class && m.getReturnType() == void.class) {
                    if (join == null || m.getName().equals("join")) join = m;
                }
            }
        }
        if (join == null) throw new NoSuchMethodException("join(ServerData)");
        join.setAccessible(true);
        join.invoke(s, target);
    }

    /** Plan B: marca el servidor en la lista (como un clic) y pulsa "Entrar al servidor". */
    private void selectAndPress(Screen s, ServerData target) throws Exception {
        Object list = null;
        for (Class<?> c = s.getClass(); c != null && list == null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType().getSimpleName().contains("SelectionList")) { f.setAccessible(true); list = f.get(s); break; }
            }
        }
        if (list == null) throw new NoSuchFieldException("lista de servidores");
        Object entry = null;
        Object kids = list.getClass().getMethod("children").invoke(list);
        if (kids instanceof List<?> l) {
            for (Object e : l) {
                try {
                    Object d = e.getClass().getMethod("getServerData").invoke(e);
                    if (d instanceof ServerData sd && sd.ip.equals(target.ip)) { entry = e; break; }
                } catch (Throwable ignored) {
                    // esta fila no es un servidor (red local, buscando...)
                }
            }
        }
        if (entry == null) throw new IllegalStateException("no encuentro la fila del servidor");
        for (Method m : list.getClass().getMethods()) {
            if (m.getName().equals("setSelected") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(entry)) {
                m.invoke(list, entry);
                break;
            }
        }
        if (!pressByLabel(s, cfg.autoLoginJoinButtons, true)) throw new IllegalStateException("no vi el botón Entrar al servidor");
        log.info("AutoLogin: seleccioné el servidor y pulsé Entrar");
    }

    // ------------------------------------------------------------------ pantalla de contraseña
    private void dialogLogin(Minecraft mc, Screen s, long now) throws Exception {
        if (s == null || loginTries >= 2) return;
        ServerData sd = mc.getCurrentServer();
        if (sd == null || !cfg.hostAllowed(sd.ip)) return;   // la clave solo va a tu servidor
        if (!containsAny(Norm.of(s.getTitle().getString()), cfg.autoLoginTitleKeywords)) return;
        if (!ready(now)) return;

        List<Object> nodes = new ArrayList<>();
        collect(s, nodes, 0);
        EditBox box = null;
        for (Object o : nodes) if (o instanceof EditBox e) { box = e; break; }
        AbstractWidget button = null;
        for (Object o : nodes) {
            if (o instanceof AbstractButton w
                    && matchesAny(Norm.of(w.getMessage().getString()), cfg.autoLoginButtons)) { button = w; break; }
        }
        if (box == null || button == null) {   // todavía cargando, o la pantalla cambió
            log.info("AutoLogin: no veo " + (box == null ? "el cuadro de la clave" : "el botón Acceso"));
            acted(now);
            return;
        }

        if (loginStage == 0) {            // 1.º: clic en el cuadro y escribir la clave
            box.setFocused(true);
            try { s.setFocused(box); } catch (Throwable ignored) { /* el foco del cuadro ya está puesto */ }
            box.setMaxLength(256);
            box.setValue(cfg.autoLoginPassword);
            loginStage = 1;
            acted(now);
            log.info("AutoLogin: hice clic en el cuadro y escribí la clave");
            return;
        }
        if (box.getValue().isEmpty()) { loginStage = 0; return; }
        loginTries++;                     // 2.º: pulsar "Acceso"
        loginStage = 0;
        acted(now);
        // Clic izquierdo de verdad en el centro del botón; si la pantalla no lo recoge, se pulsa directamente
        MouseButtonEvent click = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0,
                button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(0, 0));
        if (!s.mouseClicked(click, false)) press(button);
        log.info("AutoLogin: pulsé Acceso (intento " + loginTries + ")");
        notice.accept("Contraseña enviada (intento " + loginTries + ").");
    }

    // ------------------------------------------------------------------ reconexión automática
    private boolean isDisconnected(Screen s) {
        if (s.getClass().getSimpleName().contains("Disconnected")) return true;
        String t = Norm.of(s.getTitle().getString());
        return t.contains("conexion perdida") || t.contains("error al conectar");
    }

    private void onDisconnected(Minecraft mc, Screen s, long now) throws Exception {
        if (!cfg.autoReconnect) return;

        if (reconnectAt == 0) {   // primera vez que se ve esta pantalla de error
            if (joinedMs > 0 && now - joinedMs > 60_000) badPassword = 0;
            joinedMs = 0;
            String reason = screenText(s);
            log.info("AutoLogin: desconectado (" + reason + ")");
            if (reason.contains("incorrect")) badPassword++;
            if (containsAny(reason, List.of("baneado", "banned", "permanentemente", "lista blanca", "whitelist"))) banned = true;
            if (badPassword >= 2) log.warn("AutoLogin: clave incorrecta 2 veces, revisa autoLoginPassword y reinicia el juego");
            reconnectAt = now + cfg.autoLoginStepSec * 1000L;
            return;
        }
        if (now < reconnectAt) return;
        if (pressByLabel(s, cfg.autoReconnectButtons, false)) {
            reconnectAt = 0;
            loginTries = 0;
            loginStage = 0;
            acted(now);
            log.info("AutoLogin: pulsé Volver a la lista de servidores");
        }
    }

    // ------------------------------------------------------------------ utilidades
    private static boolean matchesAny(String label, List<String> keys) {
        if (label.isEmpty() || keys == null) return false;
        for (String k : keys) {
            String n = Norm.of(k);
            if (!n.isEmpty() && label.contains(n)) return true;
        }
        return false;
    }

    private static boolean containsAny(String text, List<String> keys) {
        if (keys == null) return false;
        for (String k : keys) {
            String n = Norm.of(k);
            if (!n.isEmpty() && text.contains(n)) return true;
        }
        return false;
    }

    /** Busca un botón por su texto y lo pulsa. Con onlyActive ignora los botones apagados (grises). */
    private boolean pressByLabel(Screen s, List<String> keys, boolean onlyActive) throws Exception {
        List<Object> nodes = new ArrayList<>();
        collect(s, nodes, 0);
        for (Object o : nodes) {
            if (o instanceof AbstractWidget w && !(o instanceof EditBox)
                    && matchesAny(Norm.of(w.getMessage().getString()), keys)) {
                if (onlyActive && !w.active) continue;
                press(w);
                return true;
            }
        }
        return false;
    }

    /** Texto de la pantalla de error (título, botones y motivo) ya normalizado. */
    private String screenText(Screen s) {
        StringBuilder sb = new StringBuilder(Norm.of(s.getTitle().getString()));
        List<Object> nodes = new ArrayList<>();
        collect(s, nodes, 0);
        for (Object o : nodes) if (o instanceof AbstractWidget w) sb.append(' ').append(Norm.of(w.getMessage().getString()));
        for (Class<?> c = s.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(s);
                    if (v instanceof Component comp) {
                        sb.append(' ').append(Norm.of(comp.getString()));
                    } else if (v != null && v.getClass().getSimpleName().equals("DisconnectionDetails")) {
                        Object r = v.getClass().getMethod("reason").invoke(v);
                        if (r instanceof Component rc) sb.append(' ').append(Norm.of(rc.getString()));
                    }
                } catch (Throwable ignored) {
                    // campo que no se puede leer: se salta
                }
            }
        }
        return sb.toString().trim();
    }

    /** Recorre los componentes de la pantalla, incluidos los que van dentro de contenedores con scroll. */
    private void collect(Object node, List<Object> out, int depth) {
        if (node == null || depth > 12) return;
        out.add(node);
        // Llamada directa: por reflexión fallaba en los contenedores privados (el cuadro de la clave está en uno)
        if (node instanceof ContainerEventHandler parent) {
            for (Object child : parent.children()) collect(child, out, depth + 1);
        }
    }

    /** Pulsa un botón llamando a su onPress(...) (con un "input" vacío si hace falta). */
    private void press(AbstractWidget w) throws Exception {
        Method m = null;
        for (Class<?> c = w.getClass(); c != null && m == null; c = c.getSuperclass()) {
            for (Method x : c.getDeclaredMethods()) {
                if (x.getName().equals("onPress") && x.getParameterCount() <= 1) { m = x; break; }
            }
        }
        if (m == null) throw new NoSuchMethodException("onPress del botón");
        m.setAccessible(true);
        if (m.getParameterCount() == 0) { m.invoke(w); return; }
        Class<?> pt = m.getParameterTypes()[0];
        Object arg = null;
        if (pt.isInterface()) {
            arg = Proxy.newProxyInstance(pt.getClassLoader(), new Class<?>[] {pt}, (proxy, method, args) -> {
                Class<?> r = method.getReturnType();
                if (r == boolean.class) return false;
                if (r == int.class) return 0;
                if (r == long.class) return 0L;
                if (r == double.class) return 0.0;
                if (r == float.class) return 0f;
                return null;
            });
        }
        m.invoke(w, arg);
    }

    private void fail(Throwable t) {
        lastActionMs = System.currentTimeMillis();   // espera y vuelve a probar
        log.warn("AutoLogin: falló un paso, lo reintento: " + t);
    }
}
