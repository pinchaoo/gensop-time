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
            "^renacimiento el jugador .* ha desbloqueado",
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
            "^evento finalizado");
    /** Mensaje que marca el final de un anuncio: al verlo se deja de ocultar (también se oculta). */
    public List<String> adFooters = List.of("^blurkit network \\d{4}$");
    /** Milisegundos máximos tras el encabezado durante los que se sigue ocultando, si no llega el final. */
    public int adBurstMs = 500;
    /** Oculta el título gigante (y subtítulo) cuando llega un mensaje que coincida con titleTriggers. */
    public boolean hideTitles = true;
    public
