package dev.freshgenerator.compat;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

final class CliffTemplateCacheTest {
    @Test void nestedReadsWithCollidingKeysDoNotReserveTheSameBucket() {
        var cache = new ConcurrentHashMap<String, String>();
        assertEquals("Aa".hashCode(), "BB".hashCode());
        var error = assertThrows(IllegalStateException.class, () ->
                cache.computeIfAbsent("Aa", a -> cache.computeIfAbsent("BB", b -> "inner") + "-outer"));
        assertEquals("Recursive update", error.getMessage());
        var result = CliffTemplateCache.getOrLoad(cache, "Aa", a ->
                CliffTemplateCache.getOrLoad(cache, "BB", b -> "inner") + "-outer");
        assertEquals("inner-outer", result);
        assertEquals("inner", cache.get("BB"));
        assertEquals(result, cache.get("Aa"));
    }

    @Test void aNestedReadOfTheSameKeyHasOneWinner() {
        var cache = new ConcurrentHashMap<String, Object>();
        var winner = new Object();
        var result = CliffTemplateCache.getOrLoad(cache, "village", a -> {
            CliffTemplateCache.getOrLoad(cache, a, b -> winner);
            return new Object();
        });
        assertSame(winner, result);
        assertSame(winner, cache.get("village"));
    }

    @Test void missingTemplatesAreCachedButErrorsAreNot() {
        var cache = new ConcurrentHashMap<String, Optional<String>>();
        assertThrows(IllegalArgumentException.class, () -> CliffTemplateCache.getOrLoad(cache, "x", k -> {
            throw new IllegalArgumentException();
        }));
        assertTrue(cache.isEmpty());
        CliffTemplateCache.getOrLoad(cache, "x", k -> Optional.empty());
        assertEquals(Optional.empty(), CliffTemplateCache.getOrLoad(cache, "x", k -> fail("Already cached")));
    }
}
