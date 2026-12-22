package net.celia.gensoptime;

import net.celia.gensoptime.core.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * ÚNICA clase que toca Minecraft/Fabric. Todo lo demás (core/) es Java puro y compartido entre versiones.
 * Para portar a otra versión de Minecraft solo hay que revisar esta clase (ver README, sección "Otras versiones").
 *
 * Qué lee (todo local, solo lectura): mensajes de sistema del servidor, eventos de conexión y el título del
 * scoreboard lateral. Solo si activas autoJoin (ver AutoJoin) hace clic en la brújula y en el menú del lobby,
 * igual que lo harías a mano; el resto no envía nada al servidor de Minecraft.
 */
public final class GensOpTimeMod implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("gensoptime");

    private Config cfg;
    private Outbox box;
    private Uploader uploader;
    private CalibrationLog calib;
    private volatile Tracker tracker;
    private Tracker.Sink sink;
    private int ticks;
    private String lastSidebarTitle = "";
    private Filter filter;
    private final Production production = new Production();
    private final AutoSell autoSell = new AutoSell();
    private AutoJoin autoJoin;
    private AutoLogin autoLogin;
    private volatile long hideTitlesUntil;
    private volatile long mentionTitleUntil;
    private boolean titleWarned;
    private boolean mentionWarned;

    @Override
    public void onInitializeClient() {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("gensoptime");
        cfg = Config.load(dir);
        calib = new CalibrationLog(dir, cfg.calibration);
        filter = new Filter(cfg);
        new ChatCopy(cfg, LOG).register();   // Shift + clic en un mensaje del chat = copiarlo
        new ProductionHud(cfg, production).register();   // panel "Producción" en pantalla
        new AutoSellHud(cfg, autoSell).register();       // valores del AutoSell sobre la barra de inventario
        new EventHud(cfg, LOG).register();               // barras de evento (minería/cosecha) en un panel sobre el scoreboard
        autoLogin = new AutoLogin(cfg, LOG, this::chatNotice);   // abrir el juego y entrar solo al servidor
        autoJoin = new AutoJoin(cfg, LOG, this::chatNotice);   // entrar solo a la modalidad desde el lobby
        box = new Outbox(dir.resolve("state.json"));
        if (box.recoverOpen()) LOG.info("Sesión que quedó abierta en la ejecución anterior: cerrada en su último heartbeat");

        String modVer = FabricLoader.getInstance().getModContainer("gensoptime")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        String mcVer = FabricLoader.getInstance().getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
        uploader = new Uploader(cfg, box, "gensoptime/" + modVer + " mc" + mcVer, LOG::info, this::chatNotice);
        uploader.start();

        sink = new Tracker.Sink() {
            @Override public void onSession(Session s, boolean closed) {
                box.put(s, closed);
                if (closed) uploader.flushNow();
            }
            @Override public void notice(String msg) { chatNotice(msg); }
        };

        // Entrada/cambio de servidor. Con un proxy (Velocity) el cambio de modalidad vuelve a disparar JOIN.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            String name = client.getUser().getName();
            if (tracker == null) {
                String uuid = client.player != null ? client.player.getUUID().toString() : "";
                tracker = new Tracker(cfg, new Detector(cfg, name), sink, this::trace, name, uuid);
            }
            ServerData sd = client.getCurrentServer();
            String host = sd != null ? sd.ip : "";
            calib.log("JOIN", "host=" + host);
            autoJoin.onJoin(System.currentTimeMillis());
            autoLogin.onJoin();
            tracker.onJoin(host, System.currentTimeMillis());
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            calib.log("DISCONNECT", "");
            if (tracker != null) tracker.onDisconnect(System.currentTimeMillis());
        });

        // Solo mensajes de SISTEMA (los que envía el servidor). El chat de otros jugadores no pasa por aquí.
        // ALLOW_GAME en vez de GAME: permite ocultar mensajes. El detector de sesiones lo ve ANTES de ocultar.
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (overlay) return true;   // barra de acción: no se toca
            String raw = message.getString();
            calib.log("CHAT", raw);
            long now = System.currentTimeMillis();
            if (tracker != null) tracker.onChat(raw, now);
            production.offer(raw, now);   // guarda Items/60s y $/60s del mensaje de venta (aunque se oculte)
            autoSell.offer(raw, now);     // guarda Dinero/Experiencia/Tokens del AutoSell (aunque se oculte)

            if (cfg.hideTitles && filter.triggersTitleHide(raw)) hideTitlesUntil = now + cfg.hideTitlesForSec * 1000L;
            if (filter.shouldHide(raw)) return false;   // no aparece en tu chat

            String word = filter.alertWord(raw);
            if (word != null) alert(raw);
            return true;
        });

        // Borra el título gigante mientras dure la ventana (o siempre, con hideAllTitles).
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            long t = System.currentTimeMillis();
            if ((cfg.hideAllTitles || t < hideTitlesUntil) && t >= mentionTitleUntil) clearTitles(client);
        });

        ClientTickEvents.END_CLIENT_TICK.register(autoLogin::onTick);
        ClientTickEvents.END_CLIENT_TICK.register(autoJoin::onTick);

        // Sondeo 1 vez por segundo: scoreboard + latido + temporizadores
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 20 != 0 || tracker == null) return;
            long now = System.currentTimeMillis();
            if (client.player != null) tracker.onScoreboard(probeScoreboard(client), now);
            tracker.onTick(now);
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (tracker != null) tracker.onShutdown(System.currentTimeMillis());
            uploader.flushAndClose();
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("gensoptime")
                        .executes(ctx -> { ctx.getSource().sendFeedback(Component.literal(status())); return 1; })
                        .then(ClientCommands.literal("autojoin").executes(ctx -> {
                            boolean on = autoJoin.toggle();
                            ctx.getSource().sendFeedback(Component.literal("[GensTime] Entrar solo a la modalidad: " + (on ? "activado" : "desactivado")));
                            return 1;
                        }))
                        .then(ClientCommands.literal("flush").executes(ctx -> {
                            uploader.resetBackoff(); uploader.flushNow();
                            ctx.getSource().sendFeedback(Component.literal("Enviando pendientes..."));
                            return 1;
                        }))));
    }

    /** true = scoreboard de Gens OP, false = scoreboard de otra cosa, null = no hay scoreboard. */
    private Boolean probeScoreboard(Minecraft mc) {
        if (cfg.scoreboardKeywords == null || cfg.scoreboardKeywords.isEmpty() || mc.level == null) return null;
        Scoreboard sb = mc.level.getScoreboard();
        Objective obj = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (obj == null) return null;
        String title = obj.getDisplayName().getString();
        if (!title.equals(lastSidebarTitle)) {
            lastSidebarTitle = title;
            calib.log("SIDEBAR", title);
        }
        String n = Norm.of(title);
        for (String k : cfg.scoreboardKeywords) if (n.contains(Norm.of(k))) return Boolean.TRUE;
        return Boolean.FALSE;
    }

    /** Sonido + aviso en tu chat cuando alguien te nombra. */
    private void alert(String raw) {
        Minecraft mc = Minecraft.getInstance();
        if (cfg.alertSound) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2F));
        if (cfg.mentionTitle) showMentionTitle(mc, raw);
        if (cfg.alertInChat && mc.player != null) {
            String t = raw.length() > 120 ? raw.substring(0, 120) + "…" : raw;
            mc.gui.getChat().addClientSystemMessage(
                    Component.literal("[GensTime] 🔔 Te nombraron: " + t).withStyle(ChatFormatting.GOLD));
        }
    }

    /** Título grande "Usuario te ha mencionado". Usa el sistema de títulos del juego (por reflexión, tolerante a cambios). */
    private void showMentionTitle(Minecraft mc, String raw) {
        try {
            Component title = Component.literal(filter.senderOf(raw)).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal(" te ha mencionado").withStyle(ChatFormatting.WHITE));
            Class<?> c = mc.gui.getClass();
            c.getMethod("setTimes", int.class, int.class, int.class).invoke(mc.gui, 5, cfg.mentionTitleTicks, 10);
            c.getMethod("setSubtitle", Component.class).invoke(mc.gui, Component.empty());
            c.getMethod("setTitle", Component.class).invoke(mc.gui, title);
            mentionTitleUntil = System.currentTimeMillis() + (15L + cfg.mentionTitleTicks) * 50L;
        } catch (Throwable t) {
            if (!mentionWarned) { mentionWarned = true; LOG.warn("No pude mostrar el título de mención: " + t); }
        }
    }

    /** Borra título y subtítulo en pantalla. Se llama por reflexión: si el nombre cambia en otra versión, solo avisa en el log. */
    private void clearTitles(Minecraft mc) {
        try {
            Method m = mc.gui.getClass().getMethod("clearTitles");
            m.invoke(mc.gui);
        } catch (Throwable t) {
            if (!titleWarned) { titleWarned = true; LOG.warn("No pude borrar el título (¿cambió el nombre del método?): " + t); }
        }
    }

    private void trace(String msg) {
        LOG.debug(msg);
        calib.log("TRACKER", msg);
    }

    private void chatNotice(String msg) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null)
                mc.gui.getChat().addClientSystemMessage(Component.literal("[GensTime] " + msg).withStyle(ChatFormatting.GRAY));
        });
    }

    private String status() {
        Tracker t = tracker;
        Session cur = t == null ? null : t.current();
        String problem = cfg.urlProblem();
        return "[GensTime] " + (cur == null ? "fuera de " + cfg.mode
                : "dentro de " + cfg.mode + " desde hace " + Tracker.fmt((System.currentTimeMillis() - cur.startMs) / 1000))
                + " | pendientes de enviar: " + box.pending()
                + " | envío: " + (problem != null ? "sin configurar (" + problem + ")" : uploader.lastStatus);
    }
}
