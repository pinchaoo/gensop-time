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
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;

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
    private DayHud dayHud;
    private Ui ui;
    private Boxes boxes;
    private final Inventario inventario = new Inventario();
    private volatile long hideTitlesUntil;
    private volatile long mentionTitleUntil;
    private boolean titleWarned;
    private boolean mentionWarned;

    @Override
    public void onInitializeClient() {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("gensoptime");
        cfg = Config.load(dir);
        ui = new Ui(dir);
        cfg.hideTitles = ui.on("titles", cfg.hideTitles);
        cfg.copyEnabled = ui.on("copy", cfg.copyEnabled);
        cfg.prodHud = ui.on("prod", cfg.prodHud);
        cfg.sellHud = ui.on("sell", cfg.sellHud);
        cfg.eventHud = ui.on("event", cfg.eventHud);
        cfg.autoJoin = ui.on("join", cfg.autoJoin);
        cfg.autoLogin = ui.on("login", cfg.autoLogin);
        calib = new CalibrationLog(dir, cfg.calibration);
        filter = new Filter(cfg);
        cfg.hideEnabled = ui.on("hide", cfg.hideEnabled);
        cfg.alertEnabled = ui.on("alert", cfg.alertEnabled);
        new ChatCopy(cfg, LOG).register();   // Shift + clic en un mensaje del chat = copiarlo
        new ProductionHud(cfg, production).register();   // panel "Producción" en pantalla
        new AutoSellHud(cfg, autoSell).register();       // valores del AutoSell sobre la barra de inventario
        EventHud eventHud = new EventHud(cfg, LOG);      // barras de evento (minería/cosecha) en un panel sobre el scoreboard
        eventHud.register();
        autoLogin = new AutoLogin(cfg, LOG, this::chatNotice);   // abrir el juego y entrar solo al servidor
        dayHud = new DayHud(dir);   // cuadro con el total del día, encima del chat
        boxes = new Boxes(ui, dayHud, eventHud);
        boxes.register();
        registerScreens();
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
            boolean orbsMessage = boxes.offer(raw);
            if (orbsMessage && ui.on("hideOrbs", false)) return false;
            if (cfg.hideEnabled && filter.shouldHide(raw)) return false;   // no aparece en tu chat

            String word = filter.alertWord(raw);
            if (cfg.alertEnabled && word != null) alert(raw);
            return true;
        });

        // Borra el título gigante mientras dure la ventana (o siempre, con hideAllTitles).
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            long t = System.currentTimeMillis();
            if ((cfg.hideAllTitles || t < hideTitlesUntil) && t >= mentionTitleUntil) clearTitles(client);
        });

        ClientTickEvents.END_CLIENT_TICK.register(autoLogin::onTick);
        ClientTickEvents.END_CLIENT_TICK.register(autoJoin::onTick);

        ClientTickEvents.END_CLIENT_TICK.register(client ->
{
            boolean inside = client.level != null && tracker != null && tracker.isInside();
            dayHud.tick(inside);
            autoLogin.setInside(inside);
            inventario.tick(client);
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
            dayHud.save();
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("gensoptime")
                        .executes(ctx -> {
                            boolean on = !ui.on("day.on", true);
                            ui.set("day.on", on);
                            ui.save();
                            ctx.getSource().sendFeedback(Component.literal("[GensTime] Cuadro del día: " + (on ? "visible" : "oculto")));
                            return 1;
                        })
                        .then(ClientCommands.literal("estado").executes(ctx -> {
                            ctx.getSource().sendFeedback(Component.literal(status()));
                            return 1;
                        }))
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

    /** Botón "GensTime" en el menú de Esc y botones del inventario. */
    private void registerScreens() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            inventario.addButtons(screen);
            if (!(screen instanceof PauseScreen)) return;
            int x = width / 2 + 106, y = height / 4 + 8;
            for (AbstractWidget w : Screens.getWidgets(screen)) {
                if (Norm.of(w.getMessage().getString()).contains("volver al juego")) {
                    x = w.getX() + w.getWidth() + 4;
                    y = w.getY();
                }
            }
            Screens.getWidgets(screen).add(Button.builder(Component.literal("GensTime"),
                    b -> client.setScreen(new SettingsScreen(screen, ui, boxes, toggles()))).bounds(x, y, 70, 20).build());
        });
    }

    private List<SettingsScreen.Toggle> toggles() {
        List<SettingsScreen.Toggle> t = new ArrayList<>();
        t.add(toggle("Cuadro del día", "day.on", () -> ui.on("day.on", true), v -> { }));
        t.add(toggle("Cuadro boosters", "boost.on", () -> ui.on("boost.on", true), v -> { }));
        t.add(toggle("Cuadro orbes", "orbs.on", () -> ui.on("orbs.on", true), v -> { }));
        t.add(toggle("Cuadro objetivo", "goal.on", () -> ui.on("goal.on", true), v -> { }));
        t.add(toggle("Ocultar msj ORBES", "hideOrbs", () -> ui.on("hideOrbs", false), v -> { }));
        t.add(toggle("Filtro del chat", "hide", () -> cfg.hideEnabled, v -> cfg.hideEnabled = v));
        t.add(toggle("Ocultar títulos", "titles", () -> cfg.hideTitles, v -> cfg.hideTitles = v));
        t.add(toggle("Aviso de mención", "alert", () -> cfg.alertEnabled, v -> cfg.alertEnabled = v));
        t.add(toggle("Copiar chat", "copy", () -> cfg.copyEnabled, v -> cfg.copyEnabled = v));
        t.add(toggle("Panel producción", "prod", () -> cfg.prodHud, v -> cfg.prodHud = v));
        t.add(toggle("AutoSell", "sell", () -> cfg.sellHud, v -> cfg.sellHud = v));
        t.add(toggle("Panel eventos", "event", () -> cfg.eventHud, v -> cfg.eventHud = v));
        t.add(toggle("Entrar a Gens OP", "join", () -> cfg.autoJoin, v -> cfg.autoJoin = autoJoin.toggle()));
        t.add(toggle("Auto inicio", "login", () -> cfg.autoLogin, v -> cfg.autoLogin = v));
        return t;
    }

    private SettingsScreen.Toggle toggle(String name, String key, BooleanSupplier get, Consumer<Boolean> set) {
        return new SettingsScreen.Toggle(name, get, () -> {
            boolean v = !get.getAsBoolean();
            ui.set(key, v);
            set.accept(v);
            ui.save();
        });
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
