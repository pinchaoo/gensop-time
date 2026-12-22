package net.celia.gensoptime;

import net.celia.gensoptime.core.Config;
import net.celia.gensoptime.core.Norm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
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
 * Abre el juego y entra solo: pantalla principal -> Multijugador -> tu servidor -> pantalla de contraseña
 * (escribe la clave y pulsa "Acceso"). Después sigue el AutoJoin. Es lo mismo que harías a mano.
 * Apagado por defecto: actívalo con "autoLogin": true y tu clave en "autoLoginPassword" del config.json.
 * La clave solo se escribe en servidores de "allowedHosts" y como máximo 2 veces por conexión.
 */
public final class AutoLogin {
    private final Config cfg;
    private final Logger log;
    private final Consumer<String> notice;
    private final boolean enabled;
    private int ticks, multiOpens, loginTries, loginStage;
    private boolean connectedOnce, failedOnce;
    private long titleSeenMs, multiOpenedMs, lastLoginMs, joinedMs, reconnectAt, backPressedMs;
    private int reconnectTries;
    private boolean reconnectStopped;

    public AutoLogin(Config cfg, Logger log, Consumer<String> notice) {
        this.cfg = cfg;
        this.log = log;
        this.notice = notice;
        this.enabled = cfg.autoLogin && cfg.autoLoginPassword != null && !cfg.autoLoginPassword.isBlank();
        if (cfg.autoLogin && !enabled) log.warn("AutoLogin: está activado pero falta autoLoginPassword en el config.json");
    }

    /** Nueva conexión al servidor. */
    public void onJoin() {
        connectedOnce = true;
        reconnectStopped = false;
        joinedMs = System.currentTimeMillis();
        loginTries = 0;
        loginStage = 0;
    }

    public void onTick(Minecraft mc) {
        if (!enabled || ++ticks % 10 != 0) return;   // 2 veces por segundo
        try {
            long now = System.currentTimeMillis();
            Screen s = mc.screen;
            if (mc.level == null) {
                if (s != null && isDisconnected(s)) { onDisconnected(mc, s, now); return; }
                if (s instanceof TitleScreen) {
                    if (connectedOnce || multiOpens >= 2) return;
                    if (titleSeenMs == 0) titleSeenMs = now;
                    if (now - titleSeenMs >= cfg.autoLoginDelaySec * 1000L) {
                        multiOpens++;
                        multiOpenedMs = now;
                        mc.setScreen(new JoinMultiplayerScreen(s));
                    }
                } else if (s instanceof JoinMultiplayerScreen) {
                    if (connectedOnce) return;
                    if (multiOpenedMs == 0) multiOpenedMs = now;
                    if (now - multiOpenedMs >= 1500) joinServer(mc, s);   // da tiempo a cargar la lista
                } else {
                    dialogLogin(mc, s, now);   // por si la pantalla de clave sale antes de cargar el mundo
                }
                return;
            }
            dialogLogin(mc, s, now);
        } catch (Throwable t) {
            fail(t);
        }
    }

    // ------------------------------------------------------------------ reconexión automática
    private boolean isDisconnected(Screen s) {
        if (s.getClass().getSimpleName().contains("Disconnected")) return true;
        String t = Norm.of(s.getTitle().getString());
        return t.contains("conexion perdida") || t.contains("error al conectar");
    }

    private void onDisconnected(Minecraft mc, Screen s, long now) throws Exception {
        if (!cfg.autoReconnect || reconnectStopped) return;

        if (reconnectAt == 0) {   // primera vez que se ve esta pantalla de error
            if (joinedMs > 0 && now - joinedMs > 60_000) reconnectTries = 0;   // estuvo conectado un buen rato
            joinedMs = 0;
            String reason = screenText(s);
            if (containsAny(reason, cfg.autoReconnectStopWords)) {
                reconnectStopped = true;
                log.warn("AutoLogin: NO reintento, el motivo parece grave (contraseña, ban...): " + reason);
                return;
            }
            if (reconnectTries >= cfg.autoReconnectMaxTries) {
                reconnectStopped = true;
                log.warn("AutoLogin: me rindo tras " + reconnectTries + " reintentos");
                return;
            }
            long waitSec = Math.min(120L, (long) cfg.autoReconnectDelaySec << Math.min(reconnectTries, 10));
            reconnectTries++;
            reconnectAt = now + waitSec * 1000L;
            log.info("AutoLogin: desconectado (" + reason + "). Reintento " + reconnectTries + " en " + waitSec + " s");
            return;
        }
        if (now < reconnectAt || now - backPressedMs < 3000) return;

        List<Object> nodes = new ArrayList<>();
        collect(s, nodes, 0);
        for (Object o : nodes) {
            if (o instanceof AbstractWidget w && matchesAny(Norm.of(w.getMessage().getString()), cfg.autoReconnectButtons)) {
                backPressedMs = now;
                press(w);
                reconnectAt = 0;
                connectedOnce = false;     // vuelve a entrar al servidor desde Multijugador
                multiOpens = 0;
                multiOpenedMs = 0;
                titleSeenMs = 0;
                loginTries = 0;
                loginStage = 0;
                return;
            }
        }
    }

    private static boolean matchesAny(String label, List<String> keys) {
        if (label.isEmpty() || keys == null) return false;
        for (String k : keys) {
            String n = Norm.of(k);
            if (!n.isEmpty() && label.contains(n)) return true;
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

    // ------------------------------------------------------------------ Multijugador -> servidor
    private void joinServer(Minecraft mc, Screen s) throws Exception {
        connectedOnce = true;   // un solo intento por ejecución del juego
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
        ServerData target = null;
        int n = (Integer) size.invoke(list);
        for (int i = 0; i < n && target == null; i++) {
            ServerData d = (ServerData) get.invoke(list, i);
            if (Norm.of(d.name).contains(key) || Norm.of(d.ip).contains(key)) target = d;
        }
        if (target == null) {
            log.warn("AutoLogin: no encuentro en tu lista de servidores uno que contenga \"" + cfg.autoLoginServer + "\"");
            return;
        }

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
        log.info("AutoLogin: conectando a " + target.ip);
    }

    // ------------------------------------------------------------------ pantalla de contraseña
    private void dialogLogin(Minecraft mc, Screen s, long now) throws Exception {
        if (s == null || loginTries >= 2) return;
        ServerData sd = mc.getCurrentServer();
        if (sd == null || !cfg.hostAllowed(sd.ip)) return;   // la clave solo va a tu servidor
        if (!containsAny(Norm.of(s.getTitle().getString()), cfg.autoLoginTitleKeywords)) return;
        if (now - lastLoginMs < 4000) return;

        List<Object> nodes = new ArrayList<>();
        collect(s, nodes, 0);
        EditBox box = null;
        for (Object o : nodes) if (o instanceof EditBox e) { box = e; break; }
        AbstractWidget button = null;
        for (Object o : nodes) {
            if (o instanceof AbstractWidget w && !(o instanceof EditBox)
                    && matchesButton(Norm.of(w.getMessage().getString()))) { button = w; break; }
        }
        if (box == null || button == null) return;   // todavía está cargando la pantalla

        if (loginStage == 0) {            // 1.º: escribir la clave
            box.setValue(cfg.autoLoginPassword);
            loginStage = 1;
            return;
        }
        if (!cfg.autoLoginPassword.equals(box.getValue())) { loginStage = 0; return; }
        loginTries++;                     // 2.º: pulsar "Acceso"
        loginStage = 0;
        lastLoginMs = now;
        press(button);
        notice.accept("Contraseña enviada (intento " + loginTries + ").");
    }

    private boolean matchesButton(String label) {
        if (label.isEmpty() || cfg.autoLoginButtons == null) return false;
        for (String k : cfg.autoLoginButtons) {
            String n = Norm.of(k);
            if (!n.isEmpty() && (label.equals(n) || label.contains(n))) return true;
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

    /** Recorre los componentes de la pantalla (por reflexión: children()). */
    private void collect(Object node, List<Object> out, int depth) {
        if (node == null || depth > 6) return;
        out.add(node);
        try {
            Object r = node.getClass().getMethod("children").invoke(node);
            if (r instanceof List<?> l) for (Object c : l) collect(c, out, depth + 1);
        } catch (Throwable ignored) {
            // este componente no tiene hijos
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
        if (failedOnce) return;
        failedOnce = true;
        connectedOnce = true;
        loginTries = 99;
        log.warn("AutoLogin: no pude continuar solo (¿cambió algo en esta versión de Minecraft?): " + t);
    }
}
