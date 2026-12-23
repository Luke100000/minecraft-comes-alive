package net.conczin.mca.client.render;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** A render type may resolve its texture by name long after extraction. */
final class DeferredTextureRetirement {
    private final List<Entry> pending = new ArrayList<>();
    private boolean frameInProgress;

    void beginFrame() {
        frameInProgress = true;
    }

    void endFrame(Function<Identifier, AbstractTexture> lookup, Consumer<Identifier> release, Consumer<Identifier> finished) {
        frameInProgress = false;
        for (Entry entry : pending) {
            entry.releaseIfOwned(lookup, release, finished);
        }
        pending.clear();
    }

    void retire(Identifier id, AbstractTexture texture, Function<Identifier, AbstractTexture> lookup,
                Consumer<Identifier> release, Consumer<Identifier> finished) {
        Entry entry = new Entry(id, texture);
        if (frameInProgress) {
            pending.add(entry);
        } else {
            entry.releaseIfOwned(lookup, release, finished);
        }
    }

    private record Entry(Identifier id, AbstractTexture texture) {
        void releaseIfOwned(Function<Identifier, AbstractTexture> lookup, Consumer<Identifier> release,
                            Consumer<Identifier> finished) {
            if (lookup.apply(id) == texture) {
                release.accept(id);
            }
            finished.accept(id);
        }
    }
}
