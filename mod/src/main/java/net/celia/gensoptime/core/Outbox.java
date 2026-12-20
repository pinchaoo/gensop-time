package net.celia.gensoptime.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Persistencia en disco: la sesión abierta (para recuperarla tras un cierre forzado) y la cola de sesiones
 * pendientes de enviar (una entrada por id: siempre la última versión). Escritura atómica.
 */
public final class Outbox {
    private static final class State {
        Session open;
        List<Session> queue = new ArrayList<>();
    }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private final Path file;
    private final Map<String, Session> queue = new LinkedHashMap<>();
    private Session open;

    public Outbox(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) {
                State st = GSON.fromJson(Files.readString(file), State.class);
                if (st != null) {
                    open = st.open;
                    if (st.queue != null) for (Session s : st.queue) queue.put(s.id, s);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[gensoptime] estado ilegible, se ignora: " + e);
        }
    }

    /** Cierra en su último heartbeat una sesión que quedó abierta (crash, kill, corte de luz). */
    public synchronized boolean recoverOpen() {
        if (open == null || !open.isOpen()) { open = null; return false; }
        open.endMs = Math.max(open.lastSeenMs, open.startMs);
        open.endReason = "recovered"; open.rev++;
        queue.put(open.id, open); open = null;
        persist();
        return true;
    }

    public synchronized void put(Session s, boolean closed) {
        queue.put(s.id, s.copy());
        open = closed ? null : s.copy();
        persist();
    }

    public synchronized List<Session> snapshot(int max) {
        List<Session> out = new ArrayList<>();
        for (Session s : queue.values()) { if (out.size() >= max) break; out.add(s.copy()); }
        return out;
    }

    /** Quita de la cola lo ya enviado, salvo que haya cambiado mientras tanto. Las abiertas no se quitan si siguen vivas. */
    public synchronized void ack(List<Session> sent) {
        for (Session s : sent) {
            Session cur = queue.get(s.id);
            if (cur != null && cur.rev == s.rev) queue.remove(s.id);
        }
        persist();
    }

    public synchronized int pending() { return queue.size(); }

    private void persist() {
        try {
            State st = new State();
            st.open = open;
            st.queue = new ArrayList<>(queue.values());
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(st));
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("[gensoptime] no pude guardar el estado: " + e);
        }
    }
}
