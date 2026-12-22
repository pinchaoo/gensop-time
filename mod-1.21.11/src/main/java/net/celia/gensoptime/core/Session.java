package net.celia.gensoptime.core;

/** Una sesión dentro de Gens OP. endMs == 0 significa "abierta". Se envía al backend como upsert por id. */
public final class Session {
    public String id;
    public String player;
    public String uuid;
    public String mode;
    public String host;
    public long startMs;
    public long lastSeenMs;
    public long endMs;
    public String endReason;
    public int rev;          // sube en cada cambio; permite saber si lo enviado sigue siendo lo último

    public Session copy() {
        Session s = new Session();
        s.id = id; s.player = player; s.uuid = uuid; s.mode = mode; s.host = host;
        s.startMs = startMs; s.lastSeenMs = lastSeenMs; s.endMs = endMs; s.endReason = endReason; s.rev = rev;
        return s;
    }

    public boolean isOpen() { return endMs == 0; }
}
