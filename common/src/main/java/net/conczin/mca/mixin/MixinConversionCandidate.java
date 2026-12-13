package net.conczin.mca.mixin;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import net.conczin.mca.ducks.ConversionCandidate;
import net.conczin.mca.server.SpawnQueue;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({Villager.class, Zombie.class})
abstract class MixinConversionCandidate implements ConversionCandidate {
    @Unique private static final String MCA_CONVERSION = "mca:conversion";
    // One tag in two on-disk forms: a pending request, or a completed attempt.
    @Unique private static final Codec<Either<CompoundTag, Boolean>> MCA_CONVERSION_CODEC =
            Codec.either(CompoundTag.CODEC, Codec.BOOL);
    @Unique private EntitySpawnReason mca$pending;
    @Unique private boolean mca$explicit;
    @Unique private boolean mca$attempted;

    @Override
    public void mca$requestConversion(EntitySpawnReason reason, boolean explicit) {
        if (explicit || (!mca$attempted && mca$pending == null)) {
            mca$pending = reason;
            mca$explicit = explicit;
        }
    }

    @Override
    public boolean mca$hasPendingConversion() {
        return mca$pending != null;
    }

    @Override
    public void mca$runPendingConversion() {
        if (mca$pending == null) return;
        EntitySpawnReason reason = mca$pending;
        mca$pending = null;
        mca$attempted = true;
        SpawnQueue.getInstance().attempt((Mob) (Object) this, reason, mca$explicit);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void mca$writeConversion(ValueOutput output, CallbackInfo ci) {
        if (mca$pending != null) {
            ValueOutput pending = output.child(MCA_CONVERSION);
            pending.putString("reason", mca$pending.name());
            if (mca$explicit) pending.putBoolean("explicit", true);
        } else if (mca$attempted) {
            output.putBoolean(MCA_CONVERSION, true);
        }
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void mca$readConversion(ValueInput input, CallbackInfo ci) {
        mca$pending = null;
        mca$explicit = false;
        var saved = input.read(MCA_CONVERSION, MCA_CONVERSION_CODEC);
        mca$attempted = saved.flatMap(value -> value.right()).orElse(false);
        saved.flatMap(value -> value.left()).ifPresent(pending -> {
            try {
                String reason = pending.getStringOr("reason", "");
                mca$pending = "SPAWN_EGG".equals(reason) ? EntitySpawnReason.SPAWN_ITEM_USE : EntitySpawnReason.valueOf(reason);
                mca$explicit = pending.getBooleanOr("explicit", false);
            } catch (IllegalArgumentException unknownReason) {
                // A version we can't interpret is not permission to replace a living mob.
                mca$attempted = true;
            }
        });
    }
}
