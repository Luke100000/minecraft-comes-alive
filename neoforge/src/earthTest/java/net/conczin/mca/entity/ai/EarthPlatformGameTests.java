package net.conczin.mca.entity.ai;

import io.earthplatform.minecraft.cubic.CubicLevel;
import io.earthplatform.minecraft.cubic.ServerCubeWorld;
import io.earthplatform.minecraft.cubic.gen.HighlandsGenerator;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.conczin.mca.server.world.data.VillageManager;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;
import java.util.function.Consumer;

/** Run only in a disposable GameTest world with the Earth Platform NeoForge jar. */
@PrefixGameTestTemplate(false)
public final class EarthPlatformGameTests {
    private static void inRoom(GameTestHelper helper, BlockPos center, Consumer<ServerLevel> check) {
        // GameTestServer builds only the vanilla flat preset. Use its otherwise idle Nether as
        // the carrier for Earth's real store and offline test generator during this synchronous check.
        var level = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.assertTrue(level != null && CubicLevel.of(level) == null, "expected an unused carrier");
        level.getChunk(center);
        var cubes = new ServerCubeWorld(level, new HighlandsGenerator(level.getSeed(), level.registryAccess().registryOrThrow(Registries.BIOME)));
        var carrier = (CubicLevel) level;
        carrier.earthplatform$setCubes(cubes);
        try {
            cubes.loadNow(center.getX() >> 4, center.getY() >> 4, center.getZ() >> 4);
            buildRoom(helper, level, center);
            check.accept(level);
        } finally {
            carrier.earthplatform$setCubes(null);
            cubes.close();
        }
        helper.succeed();
    }

    private static void buildRoom(GameTestHelper helper, ServerLevel level, BlockPos center) {
        helper.assertTrue(level.isLoaded(center) && level.isOutsideBuildHeight(center), "fixture needs a loaded cube beyond carrier height");
        // Fill the entire burial search depth, including support below the lowest candidate.
        for (var pos : BlockPos.betweenClosed(center.offset(-3, -3, -3), center.offset(3, 4, 3))) {
            boolean wall = Math.abs(pos.getX() - center.getX()) == 3 || Math.abs(pos.getZ() - center.getZ()) == 3;
            var block = wall || pos.getY() < center.getY() || pos.getY() == center.getY() + 4 ? Blocks.STONE : Blocks.AIR;
            level.setBlock(pos.immutable(), block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void highBedIsUsableIndoorShelter(GameTestHelper helper) {
        var foot = new BlockPos(8, 809, 8);
        inRoom(helper, foot, level -> checkShelter(helper, foot, level));
    }

    private static void checkShelter(GameTestHelper helper, BlockPos foot, ServerLevel level) {
        var start = Vec3.atCenterOf(foot);
        helper.assertTrue(WorldUtils.isSegmentLoaded(level, start, start.add(1, 0, 0)),
                "trajectory in a loaded high cube was rejected");
        var missing = new BlockPos(foot.getX(), 8, foot.getZ());
        helper.assertTrue(!level.isLoaded(missing), "fixture needs an unloaded cube inside the carrier height");
        var end = Vec3.atCenterOf(missing);
        helper.assertTrue(!WorldUtils.isSegmentLoaded(level, end, end.add(1, 0, 0)),
                "loaded carrier chunk hid a missing cube");
        var head = foot.east();
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
        level.setBlock(foot, bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_ALL);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_ALL);
        var feet = head.south();
        var villager = VillagerFactory.newVillager(level).withAge(0).withPosition(Vec3.atBottomCenterOf(feet)).build();
        villager.setOnGround(true);
        villager.refreshBrain(level);
        helper.assertTrue(level.getPoiManager().exists(head, type -> type.is(PoiTypes.HOME)), "bed did not register a HOME POI");
        helper.assertTrue(villager.getResidency().trySetHome(level, foot), "Set Home rejected the high bed");
        helper.assertTrue(villager.getResidency().getHome().filter(GlobalPos.of(level.dimension(), head)::equals).isPresent(),
                "wrong bed claimed");
        helper.assertTrue(VillageManager.get(level).getIndoorRooms().resolveRoom(head, feet).isPresent(),
                "enclosed bed and bedside floor not recognized as one indoor room");
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void memorialPreservesSolidFloorBelowZero(GameTestHelper helper) {
        var feet = new BlockPos(8, -39, 8);
        inRoom(helper, feet, level -> checkMemorial(helper, feet, level));
    }

    private static void checkMemorial(GameTestHelper helper, BlockPos feet, ServerLevel level) {
        var villager = VillagerFactory.newVillager(level).withPosition(Vec3.atBottomCenterOf(feet)).build();
        FamilyTree.get(level).getOrCreate(UUID.randomUUID(), "Relative", villager.getGenetics().getGender())
                .assignParent(villager.getRelationships().getFamilyEntry());
        villager.getRelationships().onDeath(level.damageSources().generic());
        for (var pos : BlockPos.betweenClosed(feet.offset(-2, -2, -2), feet.offset(2, -1, 2))) {
            helper.assertTrue(level.getBlockState(pos).is(Blocks.STONE), "burial replaced solid floor at " + pos);
        }
        helper.assertTrue(level.getBlockEntity(feet) instanceof TombstoneBlock.Data grave
                && grave.getEntityUuid().filter(villager.getUUID()::equals).isPresent(), "missing villager in cubic tombstone");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(villager.getUUID())
                .filter(GlobalPos.of(level.dimension(), feet)::equals).isPresent(), "memorial did not retain its villager");
    }
}
