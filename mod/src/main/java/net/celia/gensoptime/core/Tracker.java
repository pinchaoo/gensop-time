package net.celia.gensoptime.core;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Máquina de estados FUERA/DENTRO de Gens OP. No depende de Minecraft: recibe eventos con su hora (ms epoch),
 * así se puede probar con un reloj falso. Combina varias señales; ninguna sola es imprescindible:
 *   entrada : chat propio (fuerte) | scoreboard de Gens OP
 *   salida  : "abandonó" con mi nombre | desconexión | cambio de servidor sin señal de Gens OP
 *             | scoreboard de otra modalidad | salto de reloj (suspensión) | cierre del juego
 */
public final class Tracker {
    public interface Sink {
        void onSession(Session s, boolean closed);   // guardar + (eventualmente) enviar
        void notice(String msg);                     // aviso al jugador en el chat local
    }

    private final Config cfg;
    private final Detector det;
    private final Sink sink;
    private final Consumer<String> trace;
    private final String player, uuid;

    private Session open;
    private boolean connected;
    private String host = "";
    private long joinedAt, pendingExitAt, lastTick, lastBeat, sbMissSince, lastExitAt;
    private boolean sbSeen;

    public Tracker(Config cfg, Detector det, Sink sink, Consumer<String> trace, String player, String uuid) {
        this.cfg = cfg; this.det = det; this.sink = sink; this.trace = trace; this.player = player; this.uuid = uuid;
    }

    public synchronized boolean isInside() { return open != null; }
    public synchronized Session current() { return open == null ? null : open.copy(); }

    // ---------------------------------------------------------------- eventos
    /** Evento JOIN de Minecraft: nuevo mundo cargado (conexión inicial O cambio de servidor tras el proxy). */
    public synchronized void onJoin(String host, long now) {
        this.host = host == null ? "" : host;
        joinedAt = now; sbMissSince = 0;
        connected = cfg.hostAllowed(this.host);
        trace.accept("JOIN host=" + this.host + " permitido=" + connected + " dentro=" + (open != null));
        if (open == null) return;
        if (!connected) close(now, "other_server");
        else if (pendingExitAt == 0) pendingExitAt = now;   // ¿sigue en Gens OP? hay que verlo en switchGraceSec
    }

    public synchronized void onDisconnect(long now) {
        trace.accept("DISCONNECT dentro=" + (open != null));
        connected = false;
        if (open != null) close(now, "disconnect");
    }

    public synchronized void onChat(String raw, long now) {
        if (!connected) return;
        Signal sig = det.classify(raw);
        if (sig == Signal.NONE) return;
        trace.accept("CHAT " + sig + " :: " + raw);
        if (sig == Signal.ENTRY_STRONG) {
            if (open == null) start(now, "chat"); else confirm(now);
        } else if (open != null) {
            close(now, "chat_exit");
        }
    }

    /** match: true = el scoreboard es de Gens OP, false = es de otra cosa, null = no hay scoreboard (sin información). */
    public synchronized void onScoreboard(Boolean match, long now) {
        if (!connected || match == null) return;
        if (match) {
            sbMissSince = 0;
            if (open == null) {
                if (now - lastExitAt < 8000 && joinedAt < lastExitAt) return;   // eco del scoreboard tras "abandonó"
                start(now, "scoreboard");
            } else confirm(now);
            sbSeen = true;
        } else if (open != null && sbSeen) {
            if (pendingExitAt != 0) { close(pendingExitAt, "scoreboard_left"); return; }
            if (sbMissSince == 0) sbMissSince = now;
            else if (now - sbMissSince >= cfg.scoreboardMissSec * 1000L) close(sbMissSince, "scoreboard_left");
        }
    }

    /** Llamar ~1 vez por segundo. */
    public synchronized void onTick(long now) {
        if (open != null && lastTick != 0 && now - lastTick > cfg.maxGapSec * 1000L) close(lastTick, "gap");
        lastTick = now;
        if (open == null) return;
        if (pendingExitAt != 0 && now - pendingExitAt >= cfg.switchGraceSec * 1000L) {
            close(pendingExitAt, "switch_no_signal");
            return;
        }
        if (now - lastBeat >= cfg.heartbeatSec * 1000L) {
            open.lastSeenMs = now; open.rev++; lastBeat = now;
            sink.onSession(open.copy(), false);
        }
    }

    public synchronized void onShutdown(long now) {
        if (open != null) close(now, "client_closed");
    }

    // ---------------------------------------------------------------- internos
    private void confirm(long now) {
        pendingExitAt = 0; sbMissSince = 0;
    }

    private void start(long now, String signal) {
        long anchor = (joinedAt > 0 && now - joinedAt <= cfg.entryBackdateSec * 1000L) ? joinedAt : now;
        Session s = new Session();
        s.id = UUID.randomUUID().toString();
        s.player = player; s.uuid = uuid; s.mode = cfg.mode; s.host = host;
        s.startMs = anchor; s.lastSeenMs = now; s.rev = 1;
        open = s; lastBeat = now; pendingExitAt = 0; sbMissSince = 0; sbSeen = false;
        trace.accept("START por " + signal + " (inicio retrocedido " + (now - anchor) + " ms)");
        sink.onSession(s.copy(), false);
        if (cfg.notifyInChat) sink.notice("Sesión de " + cfg.mode + " iniciada (" + signal + ")");
    }

    private void close(long endAt, String reason) {
        Session s = open;
        s.endMs = Math.max(endAt, s.startMs);
        s.lastSeenMs = s.endMs; s.endReason = reason; s.rev++;
        open = null; pendingExitAt = 0; sbMissSince = 0; sbSeen = false;
        if (reason.equals("chat_exit")) lastExitAt = endAt;
        trace.accept("END por " + reason + " duración=" + (s.endMs - s.startMs) / 1000 + " s");
        sink.onSession(s, true);
        if (cfg.notifyInChat) sink.notice("Sesión cerrada: " + fmt((s.endMs - s.startMs) / 1000) + " (" + reason + ")");
    }

    public static String fmt(long sec) {
        long h = sec / 3600, m = sec % 3600 / 60, s = sec % 60;
        return h > 0 ? h + " h " + m + " min " + s + " s" : m > 0 ? m + " min " + s + " s" : s + " s";
    }
}
