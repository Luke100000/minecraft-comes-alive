package net.conczin.mca.server.world.data.villageComponents;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.registry.TagsMCA;
import net.conczin.mca.resources.Names;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.level.BlockGetter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

public class VillageInnManager {
    private final Village village;

    public VillageInnManager(Village village) {
        this.village = village;
    }

    public void updateInn(ServerLevel world) {
        village.getBuildingsOfType("inn").forEach(b -> {
            if (world.getRandom().nextFloat() < Config.getInstance().adventurerAtInnChancePerMinute) {
                List<BlockPos> values = new ArrayList<>(village.getEffectiveBlocks(b).values().stream().flatMap(Collection::stream).map(BlockPos::above).toList());
                if (values.stream().noneMatch(p -> world.isPositionEntityTicking(p) && doesNotSuffocateAt(world, p))) {
                    // Low ceilings leave no room on top of the furniture.
                    values = new ArrayList<>(village.getEffectiveFloorCells(b));
                    values.removeIf(p -> !hasFloorSupport(world, p));
                }
                Collections.shuffle(values);
                for (BlockPos p : values) {
                    if (trySpawnAdventurer(world, p)) {
                        break;
                    }
                }
            }
        });
    }

    private boolean hasFloorSupport(ServerLevel world, BlockPos pos) {
        if (!world.isPositionEntityTicking(pos)) return false;
        BlockPos below = pos.below();
        var state = WorldUtils.getLoadedBlockState(world, below);
        return state != null && state.isFaceSturdy(world, below, Direction.UP);
    }

    private boolean doesNotSuffocateAt(BlockGetter world, BlockPos pos) {
        for (BlockPos blockPos : BlockPos.betweenClosed(pos, pos.above())) {
            if (world.getBlockState(blockPos).getCollisionShape(world, blockPos).isEmpty()) continue;
            return false;
        }
        return true;
    }

    private boolean trySpawnAdventurer(ServerLevel world, BlockPos blockPos) {
        if (!world.isPositionEntityTicking(blockPos)) {
            // Indexed furnishings can outlast their chunk's ticking status.
            return false;
        }

        String name = null;
        if (this.doesNotSuffocateAt(world, blockPos)) {
            int i = world.getRandom().nextInt(10);
            if (i == 0 && Config.getInstance().innSpawnsWanderingTraders) {
                Entity visitor = BuiltInRegistries.ENTITY_TYPE.getRandomElementOf(TagsMCA.EntityTypes.SPAWN_AT_INN, world.getRandom())
                        .map(Holder::value)
                        .map(type -> type.spawn(world, blockPos, EntitySpawnReason.EVENT))
                        .orElse(null);
                if (visitor != null) {
                    name = visitor.getName().getString();
                    if (visitor instanceof WanderingTrader trader) {
                        trader.setDespawnDelay(Config.getInstance().adventurerStayTime);
                    }
                }
            } else if (i == 1 && Config.getInstance().innSpawnsCultists) {
                VillagerEntityMCA adventurer = spawnInnVillager(world, blockPos, Gender.getRandom());
                if (adventurer != null) {
                    name = adventurer.getName().getString();
                    adventurer.setProfession(ProfessionsMCA.CULTIST);
                    adventurer.setDespawnDelay(Config.getInstance().adventurerStayTime);
                }
            } else if (Config.getInstance().innSpawnsAdventurers) {
                VillagerEntityMCA adventurer = spawnInnVillager(world, blockPos, Gender.getRandom());
                if (adventurer != null) {
                    name = adventurer.getName().getString();
                    adventurer.setProfession(ProfessionsMCA.ADVENTURER);
                    adventurer.setDespawnDelay(Config.getInstance().adventurerStayTime);
                }
            }

            if (name != null) {
                if (Config.getInstance().innArrivalNotification) {
                    village.broadCastMessage(world, "events.arrival.inn", name);
                }
                return true;
            }
        }
        return false;
    }

    private VillagerEntityMCA spawnInnVillager(ServerLevel world, BlockPos blockPos, Gender gender) {
        VillagerEntityMCA adventurer = gender.getVillagerType().spawn(world, blockPos, EntitySpawnReason.EVENT);
        if (adventurer != null) {
            adventurer.setCustomName(Component.literal(Names.pickCitizenName(gender)));
        }
        return adventurer;
    }
}
