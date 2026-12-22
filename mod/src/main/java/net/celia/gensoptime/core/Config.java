package net.celia.gensoptime.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;

/** Configuración editable (config/gensoptime/config.json). Los patrones se escriben sobre texto YA normalizado. */
public final class Config {
    public String apiUrl = "https://TU-DOMINIO/v1/sessions";
    public String apiToken = "";
    /** Hosts donde el mod actúa (coincide el host exacto o cualquier subdominio). Vacío = cualquier servidor. */
    public List<String> allowedHosts = List.of("blurkit.net");
    public String mode = "Gens OP";

    public int heartbeatSec = 15;
    public int uploadIntervalSec = 20;
    /** Tras cambiar de servidor estando dentro, segundos para ver una señal de Gens OP antes de cerrar. */
    public int switchGraceSec = 20;
    /** Segundos con un scoreboard "de otra modalidad" para dar por terminada la sesión. */
    public int scoreboardMissSec = 25;
    /** Si el reloj salta más que esto (suspensión, congelamiento), la sesión se cierra en el último tick. */
    public int maxGapSec = 120;
    /** Al empezar por señal tardía, la entrada se retrocede al último JOIN si fue hace menos de esto. */
    public int entryBackdateSec = 30;

    /** Palabras (normalizadas) que identifican el título/líneas del scoreboard de Gens OP. Vacío = no usar. */
    public List<String> scoreboardKeywords = List.of("gens op");

    public List<String> entryStrong = List.of(
            "^gens op {name} se unio al servidor$",
            "^gens op equipaste tu armadura gens.*$",
            "^gens op el vuelo de la isla fue automaticamente activado$");
    public List<String> exitStrong = List.of(
            "^gens op {name} abandono el servidor$");

    // ---------------------------------------------------------------- filtros del chat (solo en tu pantalla)
    /** Oculta mensajes del servidor que coincidan con hideChat. Solo afecta a tu juego, no al servidor. */
    public boolean hideEnabled = true;
    /** Regex sobre texto NORMALIZADO (minúsculas, sin acentos ni símbolos). Se busca con find(). */
    public List<String> hideChat = List.of(
            "^pico de mineria .*nivel \\d+",
            "^buscador de xp .*mascota");
    /** Anuncios y avisos repetitivos del servidor que también se ocultan (mismo formato que hideChat). Se añaden aparte para que los configs viejos los reciban. */
    public List<String> hideAds = List.of(
            "^mascotas encontraste un pergamino",
            "^crea una isla e invita a tus amigos",
            "^utiliza is para crear tu isla",
            "^blurkit network \\d{4}$",
            "^mega lootbox el jugador",
            "^caja gens el jugador",
            "^renacimiento ",
            "^prestigio ",
            "^blurkit ",
            "^limpieza los objetos en el suelo",
            "^rachas .* reclamo el dia \\d+ de racha",
            "^gens op the player .* teleported to the island warp");
    /** Mensajes repetitivos que se ocultan (mismo formato). Lista aparte para que los configs ya creados reciban estos valores. */
    public List<String> hideSpam = List.of(
            "^mascotas encontraste una caja de mascota comun",
            "^booster personal",
            "^gens op has vendido un total de",
            "^[a-z ]{3,30} felicidades tu .{1,25} ha alcanzado el nivel \\d+");
    /** Si llega un mensaje que coincida con adHeaders, se ocultan también TODOS los mensajes que lleguen justo después (el resto del anuncio). */
    public List<String> adHeaders = List.of(
            "anuncios automaticos",
            "^autosell completado",
            "^competencia de mineria",
            "^competencia de cosecha",
            "^gens op .* abrio \\d+x .*mega lootbox");
    /** Encabezados de anuncios de evento. Se ocultan SALVO que el texto tenga alguna palabra de eventKeep. */
    public List<String> eventStart = List.of(
            "^nuevo evento iniciado",
            "^evento finalizado");
    /** Eventos que SÍ quieres ver (se busca en el texto del anuncio). */
    public List<String> eventKeep = List.of(
            "mega descuento",
            "ventas suprema");
    /** Mensaje que marca el final de un anuncio: al verlo se deja de ocultar (también se oculta). */
    public List<String> adFooters = List.of("^blurkit network \\d{4}$");
    /** Milisegundos máximos tras el encabezado durante los que se sigue ocultando, si no llega el final. */
    public int adBurstMs = 500;
    /** Oculta el título gigante (y subtítulo) cuando llega un mensaje que coincida con titleTriggers. */
    public boolean hideTitles = true;
    public List<String> titleTriggers = List.of(
            "^pico de mineria .*nivel \\d+",
            "^[a-z ]{3,30} felicidades tu .{1,25} ha alcanzado el nivel \\d+");
    /** Durante cuántos segundos se borran los títulos tras la señal. */
    public int hideTitlesForSec = 6;
    /** true = borra TODOS los títulos del servidor, sin condición. */
    public boolean hideAllTitles = false;

    // ---------------------------------------------------------------- alerta cuando te nombran
    public boolean alertEnabled = true;
    /** Palabras (normalizadas) que disparan la alerta si aparecen en el CUERPO de un mensaje de chat. */
    public List<String> alertWords = List.of("pinchaoo");
    /** Mensajes que nunca disparan alerta (entradas al servidor, avisos de Gens OP...). */
    public List<String> alertIgnore = List.of(
            "^gens op ",
            "(ha entrado|abandono|se unio) al servidor");
    public boolean alertSound = true;
    /** Línea dorada en el chat al nombrarte (apagada por defecto: ya sale el título). */
    public boolean alertInChat = false;
    /** Título en pantalla "Usuario te ha mencionado" cuando alguien te nombra. */
    public boolean mentionTitle = true;
    /** Cuánto dura el título (en ticks; 20 ticks = 1 segundo). */
    public int mentionTitleTicks = 40;

    // ---------------------------------------------------------------- copiar mensajes del chat
    /** Con el chat abierto, Shift + clic izquierdo sobre un mensaje lo copia completo al portapapeles. */
    public boolean copyEnabled = true;
    /** Muestra "[GensTime] Mensaje copiado" en tu chat al copiar. */
    public boolean copyConfirm = true;

    // ---------------------------------------------------------------- panel "Producción" (reemplaza al mensaje de venta)
    /** Muestra en pantalla Items/60s y $/60s con los datos del último mensaje de venta de Gens OP. */
    public boolean prodHud = true;
    /** Posición del panel en píxeles de la interfaz (desde la esquina superior izquierda). */
    public int prodHudX = 6;
    public int prodHudY = 120;
    /** Si pasan más segundos sin mensaje de venta (saliste de Gens OP), el panel se oculta. */
    public int prodHudStaleSec = 180;

    // ---------------------------------------------------------------- valores del AutoSell sobre la barra de inventario
    /** Muestra Dinero / Experiencia / Tokens del resumen de AutoSell, en una línea, un instante. */
    public boolean sellHud = true;
    /** Cuántos milisegundos se muestra. */
    public int sellHudMs = 2000;
    /** Distancia (en píxeles de la interfaz) desde el borde de abajo de la pantalla. Más grande = más arriba. */
    public int sellHudOffset = 66;

    // ---------------------------------------------------------------- barras de evento (Competencia de Minería / Cosecha)
    /** Mueve esas barras a un panel encima del scoreboard (en vez de arriba en el centro). */
    public boolean eventHud = true;
    /** Palabras (normalizadas) del nombre de la barra para que cuente como evento. */
    public List<String> eventBarKeywords = List.of("competencia");
    /** Alto aproximado del scoreboard, para colocar el panel justo encima. Sube o baja este número para ajustarlo. */
    public int eventHudSidebarHeight = 138;
    /** Ancho mínimo del panel (parecido al del scoreboard). */
    public int eventHudMinWidth = 125;
    /** Separación entre el panel y el scoreboard. */
    public int eventHudGap = 4;

    // ---------------------------------------------------------------- entrar solo a la modalidad
    /** En el lobby: brújula (clic derecho) + clic en la modalidad del menú. Se apaga con "autoJoin": false o /gensoptime autojoin. */
    public boolean autoJoin = true;
    /** Palabras del título del scoreboard del lobby (normalizadas). Solo se actúa si el scoreboard las tiene. */
    public List<String> lobbyKeywords = List.of("blurkit");
    /** Palabras del título del menú de modalidades. */
    public List<String> menuTitleKeywords = List.of("modalidades");
    /** Nombre del ítem del menú al que se hace clic (se compara el comienzo del nombre, sin símbolos). */
    public String autoJoinTarget = "gens op";
    /** Segundos de espera tras entrar al servidor antes de intentarlo. */
    public int autoJoinDelaySec = 3;
    /** Intentos máximos de abrir el menú por cada entrada al servidor. */
    public int autoJoinMaxTries = 3;

    /** Sube este número cuando cambian los filtros de fábrica: al cargar un config con número menor se reponen. */
    // ---------------------------------------------------------------- abrir el juego y entrar solo (con contraseña)
    /** Apagado por defecto. La clave queda en TU config.json en texto plano: no lo subas a GitHub ni lo compartas. */
    public boolean autoLogin = false;
    public String autoLoginPassword = "";
    /** Texto que debe contener el nombre o la IP del servidor en tu lista de Multijugador. */
    public String autoLoginServer = "blurkit";
    public int autoLoginDelaySec = 3;
    /** Segundos de espera ANTES de cada paso (pulsar un botón, escribir la clave...), contados desde que aparece la pantalla. */
    public int autoLoginStepSec = 5;
    /** true = cada vez que aparezca la pantalla principal vuelve a pulsar Multijugador y a entrar. false = solo la 1.ª vez. */
    public boolean autoLoginEveryTime = true;
    /** Freno: máximo de entradas seguidas que fallan o duran menos de 1 minuto. */
    public int autoLoginMaxEntries = 10;
    public List<String> autoLoginMultiplayerButtons = List.of("multijugador", "multiplayer");
    public List<String> autoLoginJoinButtons = List.of("entrar al servidor", "join server");
    public List<String> autoLoginTitleKeywords = List.of("contrasena", "password", "clave");
    public List<String> autoLoginButtons = List.of("acceso", "iniciar sesion", "login", "entrar");

    /** Si te echan o falla la conexión (pantalla "Volver a la lista de servidores"), vuelve a entrar solo. Requiere autoLogin. */
    public boolean autoReconnect = true;
    /** Espera antes del 1.er reintento; se duplica en cada intento (15, 30, 60, 120 s...) hasta un máximo de 120 s. */
    public int autoReconnectDelaySec = 15;
    public int autoReconnectMaxTries = 8;
    /** Si el motivo de la desconexión contiene alguna de estas palabras (sin acentos), NO se reintenta. */
    public List<String> autoReconnectStopWords = List.of(
            "contrasena", "password", "baneado", "banned", "expulsado permanentemente", "lista blanca", "whitelist");
    public List<String> autoReconnectButtons = List.of("volver a la lista de servidores", "back to server list");

    public static final int PATTERNS_VERSION = 4;
    public int patternsVersion = 0;

    public boolean notifyInChat = true;
    /** Registra en calibration.log (solo local) los mensajes del servidor y señales para ajustar patrones. */
    public boolean calibration = false;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public boolean hostAllowed(String host) {
        if (allowedHosts == null || allowedHosts.isEmpty()) return true;
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT).trim();
        int colon = h.lastIndexOf(':');
        if (colon > 0 && h.indexOf(':') == colon) h = h.substring(0, colon);   // quita :puerto (no toca IPv6)
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        for (String a : allowedHosts) {
            String x = a.toLowerCase(Locale.ROOT);
            if (h.equals(x) || h.endsWith("." + x)) return true;
        }
        return false;
    }

    public String urlProblem() {
        if (apiToken == null || apiToken.isBlank()) return "falta apiToken";
        if (apiUrl == null || apiUrl.contains("TU-DOMINIO")) return "apiUrl sin configurar";
        boolean local = apiUrl.startsWith("http://127.0.0.1") || apiUrl.startsWith("http://localhost");
        if (!apiUrl.startsWith("https://") && !local) return "apiUrl debe ser https://";
        return null;
    }

    public static Config load(Path dir) {
        Path f = dir.resolve("config.json");
        Config c = new Config();
        try {
            Files.createDirectories(dir);
            if (Files.exists(f)) {
                Config read = GSON.fromJson(Files.readString(f), Config.class);
                if (read != null) c = read;
            }
            if (c.patternsVersion < PATTERNS_VERSION) {   // filtros de fábrica nuevos (una sola vez)
                Config d = new Config();
                c.hideChat = d.hideChat;
                c.hideAds = d.hideAds;
                c.hideSpam = d.hideSpam;
                c.adHeaders = d.adHeaders;
                c.adFooters = d.adFooters;
                c.adBurstMs = d.adBurstMs;
                c.eventStart = d.eventStart;
                c.eventKeep = d.eventKeep;
                c.alertInChat = d.alertInChat;
                c.titleTriggers = d.titleTriggers;
                c.hideTitlesForSec = d.hideTitlesForSec;
                c.patternsVersion = PATTERNS_VERSION;
            }
            Files.writeString(f, GSON.toJson(c));   // reescribe con los campos nuevos que falten
        } catch (IOException | RuntimeException e) {
            System.err.println("[gensoptime] config no válida, usando valores por defecto: " + e);
        }
        return c;
    }
}
