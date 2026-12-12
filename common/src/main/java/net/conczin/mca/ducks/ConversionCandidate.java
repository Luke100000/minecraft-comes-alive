package net.conczin.mca.ducks;

import net.minecraft.world.entity.MobSpawnType;

/** The living source, not a process-wide queue, owns work awaiting replacement. */
public interface ConversionCandidate {
    void mca$requestConversion(MobSpawnType reason, boolean explicit);
    boolean mca$hasPendingConversion();
    void mca$runPendingConversion();
}
