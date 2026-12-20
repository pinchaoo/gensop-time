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
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * ÚNICA clase que toca Minecraft/Fabric. Todo lo demás (core/) es Java puro y compartido entre versiones.
 * Para portar a otra versión de Minecraft solo hay que revisar esta clase (ver README, sección "Otras versiones").
 *
 * Qué lee (todo local, solo lectura): mensajes de sistema del servidor, eventos de conexión y el título del
 * scoreboard lateral. No envía nada al servidor de Minecraft.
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

    @Override
    public void onInitializeClient() {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("gensoptime");
        cfg = Config.load(dir);
        calib = new CalibrationLog(dir, cfg.calibration);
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
            tracker.onJoin(host, System.currentTimeMillis());
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            calib.log("DISCONNECT", "");
            if (tracker != null) tracker.onDisconnect(System.currentTimeMillis());
        });

        // Solo mensajes de SISTEMA (los que envía el servidor). El chat de otros jugadores no pasa por aquí.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;   // barra de acción
            String raw = message.getString();
            calib.log("CHAT", raw);
            if (tracker != null) tracker.onChat(raw, System.currentTimeMillis());
        });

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
