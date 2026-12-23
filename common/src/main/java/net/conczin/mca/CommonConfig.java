package net.conczin.mca;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CommonConfig {

    /**
     * If true, MCA villagers push each other while crowding. Disable to let MCA villagers
     * overlap more freely in narrow spaces. Other entities are unaffected.
     */
    public boolean enableVillagerCollisions = true;

    /**
     * If true, arrows fired by MCA archers pass through villagers instead of hitting them.
     */
    public boolean archerArrowsIgnoreVillagers = true;

    /**
     * If true, MCA villagers may path through and open or close fence gates.
     */
    public boolean villagersInteractWithFenceGates = true;

    /**
     * If true, MCA villagers may open or close any DoorBlock. Otherwise,
     * DoorBlocks must be in #minecraft:mob_interactable_doors.
     * Dramatic Doors follows its own interaction rules.
     */
    public boolean villagersInteractWithAnyDoor = false;

    /**
     * If true, binding a villager to a work station of another profession changes
     * its profession, resets its level and re-rolls its trades. If false, an
     * existing profession is kept. Villagers without a profession still adopt one.
     */
    public boolean villagersChangeProfession = true;

    /**
     * If true, a villager called with the whistle also starts following the player.
     */
    public boolean whistleCallMakesVillagersFollow = false;

    /**
     * Time (in ticks) until a baby grows up when held as an item.
     */
    public int babyItemGrowUpTime = 24000;

    /**
     * Maximum villager lifetime in ticks (Time to grow fully up).
     */
    public int villagerMaxAgeTime = 384000;

    /**
     * Permission level required to add or remove skins from the server wide pool.
     * On singleplayer the world owner always has access.
     * Set to 0 to allow everyone.
     */
    public int addContentGloballyPermissionLevel = 3;

    /**
     * Additionally allow non-privileged players to contribute new global skins,
     * without permission to replace or remove existing entries.
     */
    public boolean allowEveryoneToAddContentGlobally = false;

    /**
     * Allow players to modify their size.
     */
    public boolean allowPlayerSizeAdjustment = true;

    /**
     * If true, player hitboxes use MCA size and width genetics.
     * Disable this to keep full vanilla player hitboxes for PvP.
     */
    public boolean scalePlayerHitboxWithSizeAndWidth = false;

    /**
     * Whether body customization (e.g., height, size) is available in the Destiny editor.
     */
    public boolean allowBodyCustomizationInDestiny = true;

    /**
     * Whether trait customization is available in the Destiny editor.
     */
    public boolean allowTraitCustomizationInDestiny = true;

    /**
     * Eye texture resource IDs disabled by the server. This list is synced to clients.
     */
    public List<String> disabledEyeTextures = List.of();

    /**
     * Locations where the Destiny feature can teleport the player.
     * <a href="https://github.com/Luke100000/minecraft-comes-alive/wiki/Custom-Rumors-and-Destiny-Structures">Wiki</a>
     */
    public List<String> destinySpawnLocations = List.of(
            "somewhere",
            "minecraft:shipwreck_beached",
            "minecraft:village_desert",
            "minecraft:village_taiga",
            "minecraft:village_snowy",
            "minecraft:village_plains",
            "minecraft:village_savanna",
            "minecraft:ancient_city"
    );

    /**
     * Automatically adds registered village structures to the Destiny screen.
     * Disable this to use {@link #destinySpawnLocations} as the complete manual list.
     */
    public boolean autoDiscoverDestinyLocations = true;

    /**
     * Removes matching locations from the Destiny screen after manual and automatic locations are combined.
     * Supports simple '*' wildcards, including whole namespaces such as "ctov:*".
     */
    public List<String> destinySpawnLocationBlacklist = List.of();

    /**
     * Restricts dimension-bound Destiny destinations to the Overworld.
     * Dimensionless choices such as "somewhere" remain available.
     */
    public boolean destinyOverworldOnly = false;

    /**
     * Removes Destiny destinations from matching dimensions after Minecraft determines where they can generate.
     * Supports simple '*' wildcards, including whole namespaces such as "some_mod:*".
     */
    public List<String> destinyDimensionBlacklist = List.of();

    /**
     * Maps Destiny locations to translation keys for UI text.
     */
    public Map<String, String> destinyLocationsToTranslationMap = Map.of(
            "default", "destiny.story.travelling",
            "minecraft:shipwreck_beached", "destiny.story.sailing"
    );

    /**
     * Map of enabled traits. Keys are trait IDs, values are true/false.
     */
    public Map<String, Boolean> enabledTraits = new HashMap<>();

}
