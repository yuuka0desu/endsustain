package com.endsustain.assistant;

import java.util.UUID;
import java.util.WeakHashMap;

/** Main-thread only. A preview may be replaced, cancelled, or consumed exactly once. */
final class GuideOrders<P, V> {
    static final int TTL = 20 * 60 * 2;
    private record Entry<V>(String token, int tick, V value) {}
    private final WeakHashMap<P, Entry<V>> entries = new WeakHashMap<>();

    String issue(P player, int tick, V value) {
        String token = UUID.randomUUID().toString();
        entries.put(player, new Entry<>(token, tick, value));
        return token;
    }
    String current(P player) {
        var entry = entries.get(player);
        return entry == null ? "" : entry.token;
    }
    void clear(P player) { entries.remove(player); }
    V consume(P player, String token, int now) {
        var entry = entries.get(player);
        if (entry == null || !entry.token.equals(token)) return null;
        entries.remove(player);
        int age = now - entry.tick;
        return age >= 0 && age < TTL ? entry.value : null;
    }
}
