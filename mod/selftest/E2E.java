import net.celia.gensoptime.core.*;
import java.nio.file.*;

/** Prueba de extremo a extremo contra el backend real: args = urlBueno token */
public class E2E {
    public static void main(String[] a) throws Exception {
        String good = a[0], token = a[1];
        Config cfg = new Config();
        cfg.apiToken = token; cfg.apiUrl = "http://127.0.0.1:9/v1/sessions"; cfg.notifyInChat = false;   // puerto muerto: "sin internet"
        Path dir = Files.createTempDirectory("gensop-e2e");
        Path file = dir.resolve("state.json");
        Outbox box = new Outbox(file);
        Uploader up = new Uploader(cfg, box, "selftest", m -> {}, m -> {});
        long base = System.currentTimeMillis() - 7_200_000;

        Tracker.Sink sink = new Tracker.Sink() {
            public void onSession(Session s, boolean c) { box.put(s, c); }
            public void notice(String m) {}
        };
        // Sesión A: 1 h, completa, mientras no hay conexión con el backend
        Tracker t = new Tracker(cfg, new Detector(cfg, "pinchaoo"), sink, x -> {}, "pinchaoo", "uuid-1");
        t.onJoin("mc.blurkit.net", base);
        t.onChat("GENS OP > \u00A1pinchaoo se uni\u00F3 al servidor!", base + 1000);
        for (long ms = base + 2000; ms <= base + 3_600_000; ms += 1000) t.onTick(ms);
        t.onChat("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!", base + 3_600_000);
        System.out.println("sin red -> runOnce=" + up.runOnce() + " pendientes=" + box.pending() + " estado=" + up.lastStatus);

        // Sesión B: empieza, se envía el heartbeat y el juego "se cae" (kill -9) a los 600 s
        t = new Tracker(cfg, new Detector(cfg, "pinchaoo"), sink, x -> {}, "pinchaoo", "uuid-1");
        long b0 = base + 4_000_000;
        t.onJoin("mc.blurkit.net", b0);
        t.onScoreboard(true, b0 + 1000);
        for (long ms = b0 + 2000; ms <= b0 + 601_000; ms += 1000) t.onTick(ms);
        Outbox after = new Outbox(file);                 // reinicio del juego: relee el disco
        System.out.println("recuperada=" + after.recoverOpen());
        Uploader up2 = new Uploader(cfg, after, "selftest", m -> {}, m -> {});
        cfg.apiUrl = good;                               // vuelve internet
        System.out.println("con red -> runOnce=" + up2.runOnce() + " pendientes=" + after.pending() + " estado=" + up2.lastStatus);
        System.out.println("con red (2.º envío idempotente) -> pendientes=" + after.pending());
        System.out.println("EXPECTED 3600+601=4201");
    }
}
