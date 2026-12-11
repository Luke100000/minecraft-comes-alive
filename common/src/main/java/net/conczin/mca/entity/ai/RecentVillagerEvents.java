package net.conczin.mca.entity.ai;

import net.conczin.mca.MCA;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class RecentVillagerEvents {
    public static final String NBT_KEY = "recentVillagerEvents";

    public static final ResourceLocation RELATIVE_DEATH = MCA.locate("relative_death");
    public static final ResourceLocation ATTACKED = MCA.locate("attacked");
    public static final ResourceLocation ZOMBIFIED = MCA.locate("zombified");
    public static final ResourceLocation CURED = MCA.locate("cured");
    public static final ResourceLocation REVIVED = MCA.locate("revived");
    public static final ResourceLocation RAID_SURVIVED = MCA.locate("raid_survived");

    private static final Set<ResourceLocation> REGISTERED = ConcurrentHashMap.newKeySet();

    static {
        REGISTERED.addAll(Set.of(RELATIVE_DEATH, ATTACKED, ZOMBIFIED, CURED, REVIVED, RAID_SURVIVED));
    }

    /** Register an addon-owned gameplay fact before dialogue events and villager saves are loaded. */
    public static void register(ResourceLocation event) {
        Objects.requireNonNull(event, "event");
        if (!REGISTERED.add(event)) {
            throw new IllegalArgumentException("Recent villager event is already registered: " + event);
        }
    }

    private final Map<ResourceLocation, Long> occurrences = new HashMap<>();
    // Preserve malformed known fields across saves, but never treat them as memories.
    @Nullable private CompoundTag unreadableTimestamps;
    @Nullable private ResourceLocation lastRaidDimension;
    private int lastRaidId;

    public boolean hasSurvivedRaid(Raid raid) {
        return raid.getId() == lastRaidId && raid.getLevel().dimension().location().equals(lastRaidDimension);
    }

    public void recordRaidVictory(Raid raid) {
        if (hasSurvivedRaid(raid)) return;
        lastRaidId = raid.getId();
        lastRaidDimension = raid.getLevel().dimension().location();
        record(RAID_SURVIVED, gameTime(raid.getLevel()));
    }

    public void record(ResourceLocation event, long gameTime) {
        Objects.requireNonNull(event, "event");
        if (!REGISTERED.contains(event)) {
            return;
        }
        occurrences.merge(event, gameTime, Math::max);
    }

    public boolean hasOccurred(ResourceLocation event) {
        return REGISTERED.contains(event) && occurrences.containsKey(event);
    }

    public boolean occurredWithin(ResourceLocation event, long gameTime, long withinTicks) {
        Objects.requireNonNull(event, "event");
        if (withinTicks < 0 || !REGISTERED.contains(event)) {
            return false;
        }
        Long occurrence = occurrences.get(event);
        if (occurrence == null) {
            return false;
        }
        long elapsed = gameTime - occurrence;
        return elapsed >= 0 && elapsed <= withinTicks;
    }

    public void writeToNbt(CompoundTag tag) {
        CompoundTag events = unreadableTimestamps == null ? new CompoundTag() : unreadableTimestamps.copy();
        occurrences.forEach((event, gameTime) -> {
            if (REGISTERED.contains(event)) {
                events.putLong(event.toString(), gameTime);
            }
        });
        tag.put(NBT_KEY, events);
        if (lastRaidDimension != null) {
            CompoundTag raid = new CompoundTag();
            raid.putString("Dimension", lastRaidDimension.toString());
            raid.putInt("Id", lastRaidId);
            tag.put("lastSurvivedRaid", raid);
        } else {
            tag.remove("lastSurvivedRaid");
        }
    }

    public void readFromNbt(CompoundTag tag) {
        occurrences.clear();
        unreadableTimestamps = null;
        CompoundTag raid = tag.getCompound("lastSurvivedRaid");
        lastRaidDimension = raid.contains("Id", Tag.TAG_INT) && raid.contains("Dimension", Tag.TAG_STRING)
                ? ResourceLocation.tryParse(raid.getString("Dimension")) : null;
        lastRaidId = raid.getInt("Id");
        CompoundTag events = tag.getCompound(NBT_KEY);
        for (String key : events.getAllKeys()) {
            ResourceLocation event = ResourceLocation.tryParse(key);
            if (event != null && REGISTERED.contains(event)) {
                if (events.contains(key, Tag.TAG_LONG) && events.getLong(key) >= 0) {
                    occurrences.put(event, events.getLong(key));
                } else {
                    if (unreadableTimestamps == null) unreadableTimestamps = new CompoundTag();
                    unreadableTimestamps.put(key, events.get(key).copy());
                }
            }
        }
    }

    public static boolean isRegistered(ResourceLocation event) {
        return REGISTERED.contains(event);
    }

    public static long gameTime(Level level) {
        if (level instanceof ServerLevel serverLevel) {
            return serverLevel.getServer().overworld().getGameTime();
        }
        return level.getGameTime();
    }
}
