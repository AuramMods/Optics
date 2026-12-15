package art.arcane.portalforge;

import java.util.LinkedHashMap;
import java.util.function.ToIntFunction;

final class PortalMeshQueue<Key> {
    private static final long QUIET = 180_000_000L, MAX_DELAY = 400_000_000L, AGE_STEP = 250_000_000L;
    private final LinkedHashMap<Key, Ticket> tickets = new LinkedHashMap<>();

    private static final class Ticket {
        final long since;
        long due;
        boolean immediate;

        Ticket(long now) { since = now; }
    }

    void changed(Key key, boolean direct, long now) {
        var ticket = tickets.computeIfAbsent(key, ignored -> new Ticket(now));
        ticket.immediate |= direct;
        ticket.due = ticket.immediate ? now : Math.min(now + QUIET, ticket.since + MAX_DELAY);
    }

    Key poll(long now, ToIntFunction<Key> rank) {
        Key best = null;
        long bestScore = Long.MAX_VALUE;
        for (var entry : tickets.entrySet()) {
            var ticket = entry.getValue();
            if (ticket.due > now) continue;
            long score = rank.applyAsInt(entry.getKey()) * AGE_STEP - (now - ticket.since);
            if (score < bestScore) {
                bestScore = score;
                best = entry.getKey();
            }
        }
        if (best != null) tickets.remove(best);
        return best;
    }

    void remove(Key key) { tickets.remove(key); }
    int size() { return tickets.size(); }
    void clear() { tickets.clear(); }
}
