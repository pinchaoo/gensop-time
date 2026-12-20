package net.celia.gensoptime.core;

import com.google.gson.*;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * Envía la cola al backend en segundo plano. Reintenta con espera creciente, nunca bloquea el juego y
 * nunca pierde datos: lo no enviado sigue en disco. El servidor responde qué ids aceptó/rechazó y el mod
 * confirma todo (aceptado o rechazado) para no atascarse con un registro defectuoso.
 */
public final class Uploader implements AutoCloseable {
    private final Config cfg;
    private final Outbox box;
    private final Consumer<String> log;
    private final Consumer<String> notice;
    private final String clientTag;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "gensoptime-uploader");
        t.setDaemon(true);
        return t;
    });
    private int failures;
    private long notBefore;
    private boolean authNoticeShown, configNoticeShown;
    public volatile String lastStatus = "sin envíos todavía";

    public Uploader(Config cfg, Outbox box, String clientTag, Consumer<String> log, Consumer<String> notice) {
        this.cfg = cfg; this.box = box; this.clientTag = clientTag; this.log = log; this.notice = notice;
    }

    public void start() {
        ex.scheduleWithFixedDelay(this::safeRun, 5, Math.max(5, cfg.uploadIntervalSec), TimeUnit.SECONDS);
    }

    /** Para pruebas: permite reintentar sin esperar la espera creciente. */
    public void resetBackoff() { notBefore = 0; }

    public void flushNow() { ex.execute(this::safeRun); }

    /** Intento final al cerrar el juego (espera como mucho ~4 s). */
    public void flushAndClose() {
        try { ex.submit(() -> { notBefore = 0; safeRun(); }).get(4, TimeUnit.SECONDS); } catch (Exception ignored) {}
        ex.shutdownNow();
    }

    @Override public void close() { ex.shutdownNow(); }

    private void safeRun() {
        try { runOnce(); } catch (Throwable t) { log.accept("error inesperado en el envío: " + t); }
    }

    /** Visible para pruebas. Devuelve true si no queda nada pendiente de este lote. */
    public boolean runOnce() throws Exception {
        List<Session> batch = box.snapshot(50);
        if (batch.isEmpty()) return true;
        String problem = cfg.urlProblem();
        if (problem != null) {
            lastStatus = "sin enviar: " + problem;
            if (!configNoticeShown) { configNoticeShown = true; notice.accept("Datos guardados en local, sin enviar: " + problem); }
            return false;
        }
        long now = System.currentTimeMillis();
        if (now < notBefore) return false;

        JsonArray arr = new JsonArray();
        for (Session s : batch) arr.add(toJson(s));
        JsonObject body = new JsonObject();
        body.add("sessions", arr);
        HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.apiUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + cfg.apiToken)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            int code = res.statusCode();
            if (code / 100 == 2) {
                JsonObject r = JsonParser.parseString(res.body()).getAsJsonObject();
                if (r.has("rejected") && r.getAsJsonArray("rejected").size() > 0)
                    log.accept("el servidor rechazó sesiones: " + r.get("rejected"));
                box.ack(batch);
                failures = 0; notBefore = 0; lastStatus = "ok (" + batch.size() + " sesión/es enviadas)";
                return true;
            }
            if (code == 401 || code == 403) {
                lastStatus = "token rechazado (HTTP " + code + ")";
                if (!authNoticeShown) { authNoticeShown = true; notice.accept("El backend rechazó tu token. Pide uno nuevo con /gens registrar."); }
            } else lastStatus = "HTTP " + code;
        } catch (Exception e) {
            lastStatus = "sin conexión con el backend";
            log.accept("envío fallido: " + e);
        }
        failures++;
        notBefore = System.currentTimeMillis() + Math.min(300_000L, 5_000L << Math.min(failures, 6));
        return false;
    }

    private JsonObject toJson(Session s) {
        JsonObject o = new JsonObject();
        o.addProperty("id", s.id);
        o.addProperty("player", s.player);
        o.addProperty("uuid", s.uuid);
        o.addProperty("mode", s.mode);
        o.addProperty("host", s.host);
        o.addProperty("start", Instant.ofEpochMilli(s.startMs).toString());
        o.addProperty("last_seen", Instant.ofEpochMilli(s.lastSeenMs).toString());
        if (s.endMs != 0) {
            o.addProperty("end", Instant.ofEpochMilli(s.endMs).toString());
            o.addProperty("end_reason", s.endReason);
        }
        o.addProperty("client", clientTag);
        return o;
    }
}
