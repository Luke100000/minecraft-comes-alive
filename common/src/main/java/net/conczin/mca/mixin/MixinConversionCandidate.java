package net.conczin.mca.mixin;

import net.conczin.mca.ducks.ConversionCandidate;
import net.conczin.mca.server.SpawnQueue;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mob.class)
abstract class MixinConversionCandidate implements ConversionCandidate {
    @Unique private static final String MCA_CONVERSION = "mca:conversion";
    @Unique private MobSpawnType mca$pending;
    @Unique private boolean mca$explicit;
    @Unique private boolean mca$attempted;

    @Override
    public void mca$requestConversion(MobSpawnType reason, boolean explicit) {
        if (explicit || (!mca$attempted && mca$pending == null)) {
            mca$pending = reason;
            mca$explicit = explicit;
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void mca$scheduleWhenLoaded(CallbackInfo ci) {
        Mob mob = (Mob) (Object) this;
        if (mca$pending != null && !mob.isRemoved() && mob.level() instanceof ServerLevel level) {
            SpawnQueue.getInstance().schedule(level, mob);
        }
    }

    @Override
    public void mca$runPendingConversion() {
        if (mca$pending == null) return;
        MobSpawnType reason = mca$pending;
        mca$pending = null;
        mca$attempted = true;
        SpawnQueue.getInstance().attempt((Mob) (Object) this, reason, mca$explicit);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void mca$writeConversion(CompoundTag tag, CallbackInfo ci) {
        if (mca$pending != null) {
            var pending = new CompoundTag();
            pending.putString("reason", mca$pending.name());
            if (mca$explicit) pending.putBoolean("explicit", true);
            tag.put(MCA_CONVERSION, pending);
        } else if (mca$attempted) {
            tag.putBoolean(MCA_CONVERSION, true);
        }
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void mca$readConversion(CompoundTag tag, CallbackInfo ci) {
        mca$pending = null;
        mca$explicit = false;
        mca$attempted = tag.getBoolean(MCA_CONVERSION);
        if (tag.contains(MCA_CONVERSION, Tag.TAG_COMPOUND)) {
            var pending = tag.getCompound(MCA_CONVERSION);
            try {
                mca$pending = MobSpawnType.valueOf(pending.getString("reason"));
                mca$explicit = pending.getBoolean("explicit");
            } catch (IllegalArgumentException unknownReason) {
                // A version we can't interpret is not permission to replace a living mob.
                mca$attempted = true;
            }
        }
    }
}
