package net.conczin.mca.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;

/** One synchronous MCA conversion, scoped to the exact candidate submitted to the normal loader hooks. */
public final class VillagerReplacement {
    private record Pending(Mob source, Mob replacement, Runnable retire) {}

    private static final ThreadLocal<Pending> CURRENT = new ThreadLocal<>();

    private VillagerReplacement() {
    }

    static boolean admit(Mob source, Mob replacement, Runnable retire) {
        if (!(source.level() instanceof ServerLevel level)) return false;
        var owner = level.getEntity(source.getUUID());
        if (owner == null) {
            // A tombstone cures a detached zombie. There is no live UUID to release.
            if (!level.addFreshEntity(replacement)) return false;
            retire.run();
            return true;
        }
        if (owner != source) return false;

        var previous = CURRENT.get();
        if (previous != null && previous.source == source) return false;
        CURRENT.set(new Pending(source, replacement, retire));
        try {
            return level.addFreshEntity(replacement);
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    /** Called after join vetoes, just before vanilla claims the UUID in its entity manager. */
    public static boolean beforeUuidRegistration(Mob replacement) {
        var pending = CURRENT.get();
        if (pending == null || pending.replacement != replacement) return true;
        Mob source = pending.source;
        if (!(source.level() instanceof ServerLevel level) || replacement.level() != level
                || replacement.isRemoved() || source.isRemoved() || !source.getUUID().equals(replacement.getUUID())
                || level.getEntity(source.getUUID()) != source) return false;
        pending.retire.run();
        return true;
    }
}
