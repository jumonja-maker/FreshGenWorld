package dev.freshgenerator.compat;

import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

public final class CliffTemplateCache {
    private CliffTemplateCache() {}

    public static <K, V> V getOrLoad(ConcurrentMap<K, V> cache, K key, Function<? super K, ? extends V> load) {
        V cached = cache.get(key);
        if (cached != null) return cached;

        // Data fixing can run another chunk task on this thread while waiting for a future.
        // Never hold a map reservation across that nested template read. Concurrent misses
        // may both read the template, but all callers receive the winning instance.
        V loaded = load.apply(key);
        if (loaded == null) return null;
        V winner = cache.putIfAbsent(key, loaded);
        return winner == null ? loaded : winner;
    }
}
