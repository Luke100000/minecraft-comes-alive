package net.conczin.mca.server.world.data.villageComponents;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.util.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class VillageMarriageManager {
    private final Village village;

    public VillageMarriageManager(Village village) {
        this.village = village;
    }

    private record Candidate(VillagerEntityMCA villager, int hearts) {
    }

    public void marry(ServerLevel world) {
        if (world.getRandom().nextFloat() >= Config.getInstance().marriageChancePerMinute) {
            return;
        }

        List<VillagerEntityMCA> allVillagers = village.getResidents(world);
        List<VillagerEntityMCA> availableVillagers = allVillagers.stream()
                .filter(v -> !v.isBaby())
                .filter(v -> !v.getRelationships().isMarried())
                .filter(v -> !v.getRelationships().isEngaged())
                .filter(v -> !v.getRelationships().isPromised())
                .toList();

        if (availableVillagers.size() <= 1 || availableVillagers.size() <= allVillagers.size() * (1.0 - village.getMarriageThreshold())) {
            return;
        }

        List<Candidate> candidates = new ArrayList<>(availableVillagers.size());
        for (VillagerEntityMCA villager : availableVillagers) {
            var family = villager.getRelationships().getFamilyEntry();
            int hearts = villager.getVillagerBrain().getMemories().values().stream()
                    .filter(memory -> !family.isRelative(memory.getPlayerUUID()))
                    .mapToInt(Memories::getHearts).max().orElse(0);
            candidates.add(new Candidate(villager, hearts));
        }
        // Stable sorting preserves the shuffled order among equally ranked villagers.
        Util.shuffle(candidates, world.getRandom());
        candidates.sort(Comparator.comparingInt(Candidate::hearts));

        // Attraction and kinship are mutual, so each pair only needs one check.
        for (int i = 0; i < candidates.size() - 1; i++) {
            VillagerEntityMCA suitor = candidates.get(i).villager();
            for (int j = i + 1; j < candidates.size(); j++) {
                VillagerEntityMCA mate = candidates.get(j).villager();
                if (!suitor.canBeAttractedTo(mate) || suitor.getRelationships().getFamilyEntry().isRelative(mate.getUUID())) {
                    continue;
                }

                suitor.getRelationships().marry(mate);
                mate.getRelationships().marry(suitor);
                if (Config.getInstance().villagerMarriageNotification) {
                    village.broadCastMessage(world, "events.marry", suitor, mate);
                }
                village.getCivilRegistry().ifPresent(r -> r.addText(Component.translatable("events.marry", suitor.getName(), mate.getName())));
                return;
            }
        }
    }
}
