import net.celia.gensoptime.core.*;
import java.nio.file.*;
import java.util.*;

/** Pruebas sin dependencias de test (solo Gson). Ejecutar: ver README. */
public class CoreSelfTest {
    static int ok = 0, bad = 0;
    static void check(boolean c, String what) { if (c) ok++; else { bad++; System.out.println("  FALLO: " + what); } }
    static void eq(Object a, Object b, String what) { check(Objects.equals(a, b), what + " -> esperado <" + b + "> obtenido <" + a + ">"); }

    /** Igual que GensOpTimeMod.probeScoreboard: ¿el título normalizado contiene la palabra clave? */
    static boolean probe(String title) { return Norm.of(title).contains("gens op"); }

    static final long T0 = 1_800_000_000_000L;
    static long s(long sec) { return T0 + sec * 1000; }

    static class Rig implements Tracker.Sink {
        Config cfg = new Config();
        Tracker t;
        List<Session> closed = new ArrayList<>();
        List<Session> all = new ArrayList<>();
        Rig() { this("pinchaoo"); }
        Rig(String name) {
            cfg.notifyInChat = false;
            t = new Tracker(cfg, new Detector(cfg, name), this, x -> {}, name, "uuid-1");
        }
        public void onSession(Session x, boolean c) { all.add(x); if (c) closed.add(x); }
        public void notice(String m) {}
        void ticks(long from, long to) { for (long i = from; i <= to; i++) t.onTick(s(i)); }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("# normalización");
        eq(Norm.of("\u00A7aGENS OP \u00A77> \u00A1pinchaoo se uni\u00F3 al servidor!"), "gens op pinchaoo se unio al servidor", "colores/acentos/símbolos");
        eq(Norm.of("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!"), "gens op pinchaoo abandono el servidor", "abandonó");
        eq(Norm.of("\u0262\u1D07\u0274\uA731 \u1D0F\u1D18"), "gens op", "versalitas");
        eq(Norm.of("\uFF27\uFF25\uFF2E\uFF33\u3000\uFF2F\uFF30"), "gens op", "fullwidth");
        eq(Norm.of("(!) EMPERADOR, pinchaoo ha entrado al servidor."), "emperador pinchaoo ha entrado al servidor", "captura");

        System.out.println("# detector");
        Config c = new Config();
        Detector d = new Detector(c, "pinchaoo");
        eq(d.classify("GENS OP > \u00A1pinchaoo se uni\u00F3 al servidor!"), Signal.ENTRY_STRONG, "entrada propia");
        eq(d.classify("GENS OP > \u00A1pinchaoo se unio al servidor!"), Signal.ENTRY_STRONG, "entrada sin acento");
        eq(d.classify("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!"), Signal.EXIT_STRONG, "salida propia");
        eq(d.classify("GENS OP > \u00A1Alex abandon\u00F3 el servidor!"), Signal.NONE, "salida de otro");
        eq(d.classify("GENS OP > \u00A1xpinchaoo abandon\u00F3 el servidor!"), Signal.NONE, "nombre que contiene el mío");
        eq(d.classify("GENS OP | \u00A1Equipaste tu Armadura Gens NAVIDAD+ (Golden)!"), Signal.ENTRY_STRONG, "mensaje personal (captura)");
        eq(d.classify("GENS OP | \u00A1El vuelo de la isla fue autom\u00E1ticamente activado!"), Signal.ENTRY_STRONG, "vuelo (captura)");
        eq(d.classify("RACHAS | ErazoEF reclam\u00F3 el d\u00EDa 5 de Racha..."), Signal.NONE, "RACHAS ignorado");
        eq(d.classify("[Rango] Alex: GENS OP > pinchaoo abandon\u00F3 el servidor!"), Signal.NONE, "suplantación por chat");
        eq(d.classify("(!) EMPERADOR, pinchaoo ha entrado al servidor."), Signal.NONE, "anuncio de red: no inicia sesión");

        eq(d.classify("(!) REY pinchaoo ha entrado al servidor."), Signal.NONE, "anuncio del LOBBY (captura 2): no inicia sesión");
        check(probe("GENS OP (264)\n20/12/2026"), "scoreboard de Gens OP (captura 1)");
        check(!probe("BLURKIT [4]\n20/12/2026"), "scoreboard del lobby (captura 2) no es Gens OP");
        check(probe("\u0262\u1D07\u0274\uA731 \u1D0F\u1D18 (12)"), "título en versalitas también");

        System.out.println("# hosts");
        check(c.hostAllowed("mc.blurkit.net"), "mc.blurkit.net");
        check(c.hostAllowed("MC.Blurkit.net:25565"), "con puerto y mayúsculas");
        check(c.hostAllowed("blurkit.net"), "blurkit.net");
        check(!c.hostAllowed("evilblurkit.net"), "evilblurkit.net no");
        check(!c.hostAllowed("play.otro.net"), "otro servidor no");

        System.out.println("# sesión por chat con heartbeat; salida de otro no cierra");
        Rig r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0));
        r.ticks(1, 2);
        r.t.onChat("GENS OP | \u00A1Equipaste tu Armadura Gens NAVIDAD+ (Golden)!", s(3));
        check(r.t.isInside(), "dentro tras señal personal");
        r.t.onChat("GENS OP | \u00A1Equipaste tu Armadura Gens NAVIDAD+ (Golden)!", s(3));   // duplicado
        r.ticks(4, 49);
        r.t.onChat("GENS OP > \u00A1Alex abandon\u00F3 el servidor!", s(50));
        check(r.t.isInside(), "Alex no cierra mi sesión");
        r.ticks(51, 99);
        r.t.onChat("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!", s(100));
        check(!r.t.isInside(), "mi salida cierra");
        r.t.onChat("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!", s(100));            // duplicado
        eq(r.closed.size(), 1, "una sola sesión pese a duplicados");
        Session x = r.closed.get(0);
        eq((x.endMs - x.startMs) / 1000, 100L, "duración (inicio retrocedido al JOIN)");
        eq(x.endReason, "chat_exit", "motivo");
        check(r.all.stream().filter(q -> !q.isOpen()).count() == 1 && r.all.size() >= 6, "hubo heartbeats (" + r.all.size() + " actualizaciones)");

        System.out.println("# scoreboard: inicio, 'sin scoreboard' no cierra, salida por otra modalidad");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0));
        r.t.onScoreboard(true, s(2));
        check(r.t.isInside(), "inicia por scoreboard");
        r.ticks(3, 60);
        for (int i = 10; i <= 59; i += 5) r.t.onScoreboard(null, s(i));     // el servidor ocultó el scoreboard
        check(r.t.isInside(), "scoreboard oculto no cierra");
        r.t.onScoreboard(true, s(61));
        r.t.onJoin("mc.blurkit.net", s(100));                                 // cambio de servidor por el proxy
        r.t.onScoreboard(false, s(103));                                      // aparece el scoreboard del lobby
        check(!r.t.isInside(), "cierra al ver otra modalidad");
        eq((r.closed.get(0).endMs - r.closed.get(0).startMs) / 1000, 100L, "termina en el JOIN, no 3 s después");
        eq(r.closed.get(0).endReason, "scoreboard_left", "motivo");

        System.out.println("# cambio de servidor dentro de Gens OP (con y sin señal)");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 99);
        r.t.onJoin("mc.blurkit.net", s(100)); r.t.onScoreboard(true, s(102)); r.ticks(100, 200);
        check(r.t.isInside() && r.closed.isEmpty(), "continúa si vuelve a ver Gens OP");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onChat("GENS OP | \u00A1Equipaste tu Armadura Gens X!", s(1)); r.ticks(2, 99);
        r.t.onJoin("mc.blurkit.net", s(100)); r.ticks(100, 130);
        check(!r.t.isInside(), "cierra por falta de señal tras el cambio");
        eq(r.closed.get(0).endMs, s(100), "cierra en el momento del JOIN");
        eq(r.closed.get(0).endReason, "switch_no_signal", "motivo");

        System.out.println("# desconexión, reconexión, servidor ajeno, salto de reloj");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 59);
        r.t.onDisconnect(s(60));
        check(!r.t.isInside(), "desconexión cierra");
        r.t.onJoin("mc.blurkit.net", s(70)); r.t.onScoreboard(true, s(72));
        eq(r.all.stream().map(q -> q.id).distinct().count(), 2L, "la reconexión es otra sesión");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 20);
        r.t.onJoin("play.otro.net", s(30));
        eq(r.closed.get(0).endReason, "other_server", "servidor ajeno cierra");
        r.t.onChat("GENS OP > \u00A1pinchaoo se uni\u00F3 al servidor!", s(31));
        check(!r.t.isInside(), "en servidor ajeno se ignora el chat");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 50);
        r.t.onTick(s(50 + 3600));    // el PC estuvo suspendido una hora
        eq(r.closed.get(0).endMs, s(50), "salto de reloj cierra en el último tick");
        eq(r.closed.get(0).endReason, "gap", "motivo gap");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 40);
        r.t.onShutdown(s(41));
        eq(r.closed.get(0).endReason, "client_closed", "cierre del juego");

        System.out.println("# eco del scoreboard tras 'abandonó' no reabre; tras un JOIN sí");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0)); r.t.onScoreboard(true, s(1)); r.ticks(2, 99);
        r.t.onChat("GENS OP > \u00A1pinchaoo abandon\u00F3 el servidor!", s(100));
        r.t.onScoreboard(true, s(101));
        check(!r.t.isInside(), "sin reapertura por eco");
        r.t.onJoin("mc.blurkit.net", s(105)); r.t.onScoreboard(true, s(106));
        check(r.t.isInside(), "reabre tras un JOIN real");

        System.out.println("# ruta real: lobby -> Gens OP -> lobby, solo con scoreboard (sin mensajes)");
        r = new Rig();
        r.t.onJoin("mc.blurkit.net", s(0));                          // entra al lobby
        r.t.onChat("(!) REY pinchaoo ha entrado al servidor.", s(1));
        for (long i = 1; i <= 40; i++) { r.t.onScoreboard(probe("BLURKIT [4]\n20/12/2026"), s(i)); r.t.onTick(s(i)); }
        check(!r.t.isInside() && r.all.isEmpty(), "40 s en el lobby no cuentan");
        r.t.onJoin("mc.blurkit.net", s(41));                         // el menú lo manda a Gens OP
        r.t.onScoreboard(probe("GENS OP (264)\n20/12/2026"), s(42));
        check(r.t.isInside(), "inicia al ver el scoreboard de Gens OP, estando solo y sin chat");
        for (long i = 43; i <= 3641; i++) { r.t.onScoreboard(probe("GENS OP (" + (200 + i % 90) + ")\n20/12/2026"), s(i)); r.t.onTick(s(i)); }
        check(r.t.isInside(), "el contador de jugadores del título cambia y sigue dentro");
        r.t.onJoin("mc.blurkit.net", s(3642));                       // vuelve al lobby
        r.t.onScoreboard(probe("BLURKIT [4]\n20/12/2026"), s(3644));
        check(!r.t.isInside(), "cierra al ver el scoreboard del lobby");
        eq(r.closed.get(0).startMs, s(41), "entrada = momento de cambiar de servidor");
        eq(r.closed.get(0).endMs, s(3642), "salida = momento de cambiar de servidor");

        System.out.println("# persistencia y recuperación");
        Path dir = Files.createTempDirectory("gensop");
        Outbox box = new Outbox(dir.resolve("state.json"));
        Session o = new Session(); o.id = "abc-123"; o.player = "pinchaoo"; o.uuid = "u"; o.mode = "Gens OP";
        o.startMs = s(0); o.lastSeenMs = s(615); o.rev = 5;
        box.put(o, false);                                       // el juego se "cae" aquí
        Outbox box2 = new Outbox(dir.resolve("state.json"));
        check(box2.recoverOpen(), "detecta sesión abierta");
        Session rec = box2.snapshot(10).get(0);
        eq(rec.endMs, s(615), "se cierra en el último heartbeat");
        eq(rec.endReason, "recovered", "motivo recovered");
        check(!new Outbox(dir.resolve("state.json")).recoverOpen(), "no se recupera dos veces");
        Session v1 = box2.snapshot(10).get(0);
        Session v2 = v1.copy(); v2.rev++;
        box2.put(v2, true);
        box2.ack(List.of(v1));                                   // ack de una versión vieja no borra la nueva
        eq(box2.pending(), 1, "ack de versión antigua conserva la nueva");
        box2.ack(List.of(v2));
        eq(box2.pending(), 0, "ack de la última versión vacía la cola");

        System.out.println(bad == 0 ? "TODO OK (" + ok + " comprobaciones)" : bad + " FALLOS de " + (ok + bad));
        System.exit(bad == 0 ? 0 : 1);
    }
}
