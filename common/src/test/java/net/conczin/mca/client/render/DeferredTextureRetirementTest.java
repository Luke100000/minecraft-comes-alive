package net.conczin.mca.client.render;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeferredTextureRetirementTest {
    @Test
    void retiringOldTextureDoesNotReleaseSameIdReplacement() {
        var retirement = new DeferredTextureRetirement();
        Identifier id = Identifier.parse("test:eye");
        Identifier missing = Identifier.parse("test:missing");
        var old = new TrackedTexture();
        var replacement = new TrackedTexture();
        Map<Identifier, AbstractTexture> registered = new HashMap<>();
        registered.put(id, old);
        retirement.beginFrame();
        retirement.retire(id, old, registered::get, key -> registered.remove(key).close(), key -> {});
        retirement.retire(missing, new TrackedTexture(), registered::get, key -> registered.remove(key).close(), key -> {});

        // A deferred draw can still look up the old generation before the frame completes.
        assertSame(old, registered.get(id));
        assertFalse(old.closed);
        retirement.endFrame(registered::get, key -> registered.remove(key).close(), key -> {});
        assertTrue(old.closed);
        assertFalse(registered.containsKey(missing));

        registered.put(id, old);
        retirement.beginFrame();
        retirement.retire(id, old, registered::get, key -> registered.remove(key).close(), key -> {});
        registered.put(id, replacement);
        retirement.endFrame(registered::get, key -> registered.remove(key).close(), key -> {});
        assertSame(replacement, registered.get(id));
        assertFalse(replacement.closed);
    }

    private static final class TrackedTexture extends AbstractTexture {
        private boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }
}
