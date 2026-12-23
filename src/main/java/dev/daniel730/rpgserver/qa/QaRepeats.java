package dev.daniel730.rpgserver.qa;

import java.util.HashMap;
import java.util.Map;

/** Lets the first few of each message through per window, and says how many were left out after it. */
final class QaRepeats {

    private static final int MAX_KEYS = 200;

    private record Seen(long since, int count) { }

    private final long windowMillis;
    private final int allowed;
    private final Map<String, Seen> seen = new HashMap<>();

    QaRepeats(long windowMillis, int allowed) {
        this.windowMillis = windowMillis;
        this.allowed = allowed;
    }

    /** -1: leave this one out. Otherwise write it down; the number is how many were left out since the last. */
    synchronized int admit(String key, long now) {
        Seen last = seen.get(key);
        if (last != null && now - last.since < windowMillis) {
            seen.put(key, new Seen(last.since, last.count + 1));
            return last.count < allowed ? 0 : -1;
        }
        if (seen.size() >= MAX_KEYS) {
            seen.values().removeIf(s -> now - s.since >= windowMillis);
            if (seen.size() >= MAX_KEYS) {
                seen.clear();
            }
        }
        seen.put(key, new Seen(now, 1));
        return last == null ? 0 : Math.max(0, last.count - allowed);
    }
}
