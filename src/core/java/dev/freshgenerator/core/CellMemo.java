package dev.freshgenerator.core;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Lock-free direct-mapped 2D cell memo backed by a bounded {@link ConcurrentHashMap} with bijective key mixing.
 * <p>Replaces the duplicate {@code Slot}/{@code fast}/{@code map} caches across coast-form models and avoids the
 * {@code ci ^ cj} diagonal hash collision of unmixed packed {@code (ci, cj)} {@code Long} keys. */
public final class CellMemo<T> {
    @FunctionalInterface
    public interface Builder<T> {
        T build(int ci, int cj);
    }

    private static final Object NONE = new Object();
    private record Slot(int ci, int cj, Object value) { }

    private final int bits, mask, limit;
    private final AtomicReferenceArray<Slot> fast;
    private final ConcurrentHashMap<Long, Object> map = new ConcurrentHashMap<>();

    public CellMemo() { this(6, 4096); }

    public CellMemo(int bits, int limit) {
        this.bits = bits;
        this.mask = (1 << bits) - 1;
        this.limit = limit;
        this.fast = new AtomicReferenceArray<>(1 << (2 * bits));
    }

    @SuppressWarnings("unchecked")
    public T get(int ci, int cj, Builder<T> builder) {
        int slot = (ci & mask) | ((cj & mask) << bits);
        Slot e = fast.getAcquire(slot);
        if (e != null && e.ci == ci && e.cj == cj) return e.value == NONE ? null : (T) e.value;
        long key = mix(ci, cj);
        Object v = map.get(key);
        if (v == null) {
            if (map.size() > limit) map.clear();
            T built = builder.build(ci, cj);
            Object next = built == null ? NONE : built;
            Object prior = map.putIfAbsent(key, next);
            v = prior != null ? prior : next;
        }
        fast.setRelease(slot, new Slot(ci, cj, v));
        return v == NONE ? null : (T) v;
    }

    private static long mix(int ci, int cj) {
        long k = ((long) ci << 32) | (cj & 0xffffffffL);
        k *= 0x9E3779B97F4A7C15L;
        return k ^ (k >>> 29);
    }
}
