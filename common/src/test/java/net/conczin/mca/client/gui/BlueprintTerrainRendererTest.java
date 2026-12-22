package net.conczin.mca.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintTerrainRendererTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void terrainUsesLoadedCubesBeyondCarrierHeight() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.cubic = true;
        sampleFrame(fixture, 0L);
        Object tile = cachedTile(0, 0);
        assertEquals(810, terrainHeight(tile, 49, 49));
        assertEquals(-31, terrainHeight(tile, 50, 49));
        assertEquals(0, fixture.chunk.sampledColumns);
    }

    @Test
    void streamedSurfaceCubeAppearsAtIncompleteRetry() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.cubic = true;
        fixture.level.highSurfaceCubeMissing = true;
        sampleFrame(fixture, 0L);
        assertEquals(-31, terrainHeight(cachedTile(0, 0), 50, 49), "loaded terrain should still render");

        fixture.level.highSurfaceCubeMissing = false;
        sampleFrame(fixture, 20L);
        assertEquals(810, terrainHeight(cachedTile(0, 0), 49, 49),
                "streamed surface must appear on the short incomplete retry, not the stale refresh");
    }

    @Test
    void missingSurfaceCubeDoesNotEraseOldTerrain() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.cubic = true;
        sampleFrame(fixture, 0L);
        fixture.level.highSurfaceCubeMissing = true;
        sampleFrame(fixture, 600L);

        assertEquals(810, renderedTerrainHeight(cachedTile(0, 0), 49, 49),
                "temporarily missing terrain must retain the last rendered height, not fall back");
    }

    private static int renderedTerrainHeight(Object tile, int cellX, int cellZ) throws ReflectiveOperationException {
        Method heightAt = tile.getClass().getDeclaredMethod("heightAt", int.class, int.class, int.class);
        heightAt.setAccessible(true);
        return (int) heightAt.invoke(tile, cellX, cellZ, 64);
    }


    @Test
    void decorativeVegetationRevealsTheGroundColor() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.biome = testBiome();
        fixture.chunk.groundState = Blocks.GRASS_BLOCK.defaultBlockState();
        fixture.chunk.cover = Map.ofEntries(
                Map.entry(49, List.of(Blocks.SHORT_GRASS.defaultBlockState())),
                Map.entry(50, List.of(Blocks.TALL_GRASS.defaultBlockState(), Blocks.TALL_GRASS.defaultBlockState()
                        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))),
                Map.entry(51, List.of(Blocks.FERN.defaultBlockState())),
                Map.entry(52, List.of(Blocks.LARGE_FERN.defaultBlockState(), Blocks.LARGE_FERN.defaultBlockState()
                        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER))),
                Map.entry(53, List.of(Blocks.OAK_LEAVES.defaultBlockState())),
                Map.entry(54, List.of(Blocks.WHEAT.defaultBlockState())),
                Map.entry(55, List.of(Blocks.DANDELION.defaultBlockState())),
                Map.entry(56, List.of(Blocks.BROWN_MUSHROOM.defaultBlockState())),
                Map.entry(57, List.of(Blocks.OAK_SAPLING.defaultBlockState())),
                Map.entry(58, List.of(Blocks.CACTUS.defaultBlockState(), Blocks.CACTUS.defaultBlockState())),
                Map.entry(59, List.of(Blocks.SUGAR_CANE.defaultBlockState())),
                Map.entry(60, List.of(Blocks.BAMBOO.defaultBlockState())),
                Map.entry(61, List.of(Blocks.MELON_STEM.defaultBlockState())),
                Map.entry(62, List.of(Blocks.MOSS_BLOCK.defaultBlockState())),
                Map.entry(63, List.of(Blocks.BAMBOO_BLOCK.defaultBlockState())));

        sampleFrame(fixture, 0L);
        Object tile = cachedTile(0, 0);
        int grassColor = terrainColor(tile, 49, 49);
        // Decorative ground cover retains its own plant tint independently of tree leaves.
        int foliageColor = 0xff004300;
        assertAll(
                () -> assertSubtleGroundCover(grassColor, foliageColor, terrainColor(tile, 50, 49), "short grass"),
                () -> assertSubtleGroundCover(grassColor, foliageColor, terrainColor(tile, 51, 49), "tall grass"),
                () -> assertSubtleGroundCover(grassColor, foliageColor, terrainColor(tile, 52, 49), "fern"),
                () -> assertSubtleGroundCover(grassColor, foliageColor, terrainColor(tile, 53, 49), "large fern"),
                () -> assertEquals(64, terrainHeight(tile, 51, 49), "tall grass does not change ground elevation"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 54, 49), "leaves remain visible"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 55, 49), "crops remain visible"),
                () -> assertEquals(grassColor, terrainColor(tile, 56, 49), "flowers"),
                () -> assertEquals(grassColor, terrainColor(tile, 57, 49), "mushrooms"),
                () -> assertEquals(grassColor, terrainColor(tile, 58, 49), "saplings"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 59, 49), "cactus remains visible"),
                () -> assertEquals(64, terrainHeight(tile, 59, 49), "cactus does not create terrain relief"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 60, 49), "sugar cane remains visible"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 61, 49), "bamboo remains visible"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 62, 49), "crop stems remain visible"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 63, 49), "moss remains visible"),
                () -> assertNotEquals(grassColor, terrainColor(tile, 64, 49), "solid bamboo remains visible"));
    }

    private static void assertSubtleGroundCover(int groundColor, int foliageColor, int coverColor, String description) {
        assertNotEquals(groundColor, coverColor, description + " should add faint texture");
        for (int shift : new int[]{16, 8, 0}) {
            int ground = (groundColor >>> shift) & 255;
            int foliage = (foliageColor >>> shift) & 255;
            int cover = (coverColor >>> shift) & 255;
            assertTrue(Math.abs(ground - cover) <= Math.abs(ground - foliage) / 4.0 + 1,
                    description + " should retain at least three quarters of the ground color");
        }
    }

    @Test
    void spriteAveragePreservesColorChannelsAndWeightsVisiblePixels() {
        try (NativeImage image = new NativeImage(3, 1, true)) {
            image.setPixelRGBA(0, 0, 0xff2814f0);
            image.setPixelRGBA(1, 0, 0x55c86400);
            image.setPixelRGBA(2, 0, 0x00ffffff);

            assertEquals(0xffb42850, BlueprintTerrainRenderer.averageSpriteColor(image));
        }
    }

    @Test
    void transparentSpriteUsesNeutralColor() {
        try (NativeImage image = new NativeImage(1, 1, true)) {
            image.setPixelRGBA(0, 0, 0x00ff0000);
            assertEquals(0xffffffff, BlueprintTerrainRenderer.averageSpriteColor(image));
        }
    }

    @Test
    void leafColorPreservesBiomeHueInsteadOfPureGreen() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.biome = testBiome();
        fixture.chunk.cover = Map.of(49, List.of(Blocks.OAK_LEAVES.defaultBlockState()));
        sampleFrame(fixture, 0L);
        int color = terrainColor(cachedTile(0, 0), 50, 49);
        assertTrue(((color >>> 16) & 255) > 0 && (color & 255) > 0,
                "oak foliage should retain the red and blue components of its biome tint");
    }

    @Test
    void canopySlopeReceivesLightingWithoutCreatingGroundContours() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.biome = testBiome();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState();
        fixture.chunk.cover = Map.of(
                49, List.of(air, air, leaves),
                50, List.of(air, air, air, leaves),
                51, List.of(air, air, air, air, leaves),
                54, List.of(air, air, air, leaves),
                55, List.of(air, air, air, leaves),
                56, List.of(air, air, air, leaves));
        sampleFrame(fixture, 0L);
        Object tile = cachedTile(0, 0);
        assertEquals(64, terrainHeight(tile, 51, 49));
        assertEquals(64, terrainHeight(tile, 56, 49));
        assertEquals(terrainColor(tile, 51, 49), terrainColor(tile, 56, 49));
        Method update = BlueprintTerrainRenderer.class.getDeclaredMethod("updatePixels", tile.getClass(), NativeImage.class,
                BlueprintTerrainRenderer.SampleRegion.class);
        update.setAccessible(true);
        try (NativeImage image = new NativeImage(128, 128, true)) {
            update.invoke(null, tile, image, new BlueprintTerrainRenderer.SampleRegion(50, 48, 56, 49));
            int slopeGreen = (image.getPixelRGBA(50, 48) >>> 8) & 255;
            int flatGreen = (image.getPixelRGBA(55, 48) >>> 8) & 255;
            assertTrue(slopeGreen < flatGreen, "canopy slope should be shaded even on flat ground");
        }
    }

    @Test
    void groundContourStopsAtVisibleLeaves() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.biome = testBiome();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        List<BlockState> raisedCanopy = List.of(stone, stone, leaves);
        fixture.chunk.cover = Map.of(
                49, List.of(air, air, leaves),
                50, raisedCanopy,
                51, raisedCanopy,
                52, raisedCanopy);
        sampleFrame(fixture, 0L);
        Object tile = cachedTile(0, 0);
        assertEquals(64, terrainHeight(tile, 50, 49));
        assertEquals(66, terrainHeight(tile, 51, 49));

        Method update = BlueprintTerrainRenderer.class.getDeclaredMethod("updatePixels", tile.getClass(), NativeImage.class,
                BlueprintTerrainRenderer.SampleRegion.class);
        update.setAccessible(true);
        try (NativeImage image = new NativeImage(128, 128, true)) {
            update.invoke(null, tile, image, new BlueprintTerrainRenderer.SampleRegion(50, 48, 52, 49));
            assertNotEquals(0, image.getPixelRGBA(51, 48), "canopy must be visible");
            assertEquals(image.getPixelRGBA(51, 48), image.getPixelRGBA(50, 48),
                    "leaves at equal canopy height should look alike across the ground contour");
        }
    }

    @Test
    void treeCanopiesAndTrunksRemainVisibleWithoutCreatingTerrainRelief() throws ReflectiveOperationException {
        Map<TagKey<Block>, List<Holder<Block>>> previousTags = new HashMap<>();
        BuiltInRegistries.BLOCK.getTags().forEach(pair ->
                previousTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
        Map<TagKey<Block>, List<Holder<Block>>> tags = new HashMap<>(previousTags);
        Holder<Block> oakLog = BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.OAK_LOG);
        tags.put(BlockTags.OVERWORLD_NATURAL_LOGS, List.of(oakLog));
        tags.put(BlockTags.LOGS, List.of(oakLog, BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.STRIPPED_OAK_LOG),
                BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.OAK_WOOD)));
        tags.put(BlockTags.LEAVES, List.of(BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.OAK_LEAVES)));
        BuiltInRegistries.BLOCK.bindTags(tags);
        try {
            SamplingFixture fixture = samplingFixture();
            fixture.level.biome = testBiome();
            fixture.chunk.cover = Map.of(
                    49, List.of(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(),
                            Blocks.OAK_LEAVES.defaultBlockState()),
                    50, List.of(Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState()),
                    51, List.of(Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                            Blocks.OAK_LEAVES.defaultBlockState()),
                    52, List.of(Blocks.OAK_PLANKS.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState()),
                    53, List.of(Blocks.STONE.defaultBlockState(), Blocks.STONE.defaultBlockState()),
                    54, List.of(Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X)),
                    55, List.of(Blocks.AIR.defaultBlockState(),
                            Blocks.STRIPPED_OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z)),
                    56, List.of(Blocks.AIR.defaultBlockState(), Blocks.OAK_WOOD.defaultBlockState()));
            sampleFrame(fixture, 0L);
            Object tile = cachedTile(0, 0);
            int groundColor = terrainColor(tile, 49, 49);
            assertAll(
                    () -> assertEquals(64, terrainHeight(tile, 50, 49), "tree canopy over trunk"),
                    () -> assertEquals(64, terrainHeight(tile, 51, 49), "exposed trunk"),
                    () -> assertEquals(64, terrainHeight(tile, 52, 49), "overhanging canopy"),
                    () -> assertNotEquals(groundColor, terrainColor(tile, 50, 49), "canopy color"),
                    () -> assertNotEquals(groundColor, terrainColor(tile, 51, 49), "trunk color"),
                    () -> assertEquals(66, terrainHeight(tile, 53, 49), "wooden construction"),
                    () -> assertEquals(66, terrainHeight(tile, 54, 49), "natural rise"),
                    () -> assertNotEquals(groundColor, terrainColor(tile, 55, 49), "fallen log remains visible"),
                    () -> assertEquals(64, terrainHeight(tile, 55, 49), "fallen log does not create terrain relief"),
                    () -> assertEquals(66, terrainHeight(tile, 56, 49), "sideways stripped-log roof retains its height"),
                    () -> assertEquals(66, terrainHeight(tile, 57, 49), "bark-block roof retains its height"));
        } finally {
            BuiltInRegistries.BLOCK.resetTags();
            BuiltInRegistries.BLOCK.bindTags(previousTags);
        }
    }

    @Test
    void hiddenAquaticVegetationPreservesWaterTintAndDepth() throws ReflectiveOperationException {
        Map<TagKey<Fluid>, List<Holder<Fluid>>> previousTags = new HashMap<>();
        BuiltInRegistries.FLUID.getTags().forEach(pair ->
                previousTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
        Map<TagKey<Fluid>, List<Holder<Fluid>>> tags = new HashMap<>(previousTags);
        tags.put(FluidTags.WATER, List.of(BuiltInRegistries.FLUID.wrapAsHolder(Fluids.WATER),
                BuiltInRegistries.FLUID.wrapAsHolder(Fluids.FLOWING_WATER)));
        BuiltInRegistries.FLUID.bindTags(tags);
        try {
            assertAquaticVegetationPreservesWater();
        } finally {
            BuiltInRegistries.FLUID.resetTags();
            BuiltInRegistries.FLUID.bindTags(previousTags);
        }
    }

    private static void assertAquaticVegetationPreservesWater() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.biome = testBiome();
        fixture.chunk.groundSection = new LevelChunkSection(new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY,
                fixture.chunk.groundState, PalettedContainer.Strategy.SECTION_STATES), null);
        fixture.chunk.cover = Map.of(
                48, List.of(Blocks.WATER.defaultBlockState()),
                49, List.of(Blocks.WATER.defaultBlockState(), Blocks.LILY_PAD.defaultBlockState()),
                50, List.of(Blocks.SEAGRASS.defaultBlockState()));

        sampleFrame(fixture, 0L);
        Object tile = cachedTile(0, 0);
        int waterColor = terrainColor(tile, 49, 49);
        int waterTint = waterTint(tile, 49, 49);
        assertNotEquals(-1, waterTint);
        assertAll(
                () -> assertEquals(waterColor, terrainColor(tile, 50, 49), "lily pad ground color"),
                () -> assertEquals(waterTint, waterTint(tile, 50, 49), "lily pad water tint"),
                () -> assertEquals(64, terrainHeight(tile, 50, 49), "lily pad ground height"),
                () -> assertEquals(waterColor, terrainColor(tile, 51, 49), "seagrass ground color"),
                () -> assertEquals(waterTint, waterTint(tile, 51, 49), "seagrass water tint"),
                () -> assertEquals(64, terrainHeight(tile, 51, 49), "seagrass ground height"));
    }

    private static Holder<Biome> testBiome() {
        return Holder.direct(new Biome.BiomeBuilder()
                .temperature(0.8F).downfall(0.4F)
                .specialEffects(new BiomeSpecialEffects.Builder()
                        .fogColor(0).waterColor(0x3F76E4).waterFogColor(0).skyColor(0)
                        .grassColorOverride(0x91BD59).foliageColorOverride(0x538A28).build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY).build());
    }

    @Test
    void terrainSamplingPublishesWholeChunkSizedUnits() {
        BlueprintTerrainRenderer.SampleRegion first = BlueprintTerrainRenderer.sampleRegionBounds(0);
        BlueprintTerrainRenderer.SampleRegion second = BlueprintTerrainRenderer.sampleRegionBounds(1);
        assertEquals(new BlueprintTerrainRenderer.SampleRegion(0, 0, 16, 16), first);
        assertEquals(new BlueprintTerrainRenderer.SampleRegion(16, 0, 32, 16), second);
    }

    @Test
    void terrainSamplingIncludesOneCellHaloAroundCoreTile() {
        assertEquals(new BlueprintTerrainRenderer.SampleRegion(-1, 0, 0, 16),
                BlueprintTerrainRenderer.sampleRegionBounds(64));
        assertEquals(new BlueprintTerrainRenderer.SampleRegion(-1, -1, 0, 0),
                BlueprintTerrainRenderer.sampleRegionBounds(96));
    }

    @Test
    void dirtyTextureBoundsOnlyCoverCompletedChunkAndOnePixelBorder() {
        assertEquals(new BlueprintTerrainRenderer.SampleRegion(15, 15, 33, 33),
                BlueprintTerrainRenderer.dirtyTextureBounds(9));
    }

    @Test
    void terrainSchedulingCostCountsAgainstFrameBudget() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.level.nanosOnGameTimeRead = 2_000_000L;

        sampleFrame(fixture, 0L);

        assertEquals(0, fixture.chunk.sampledColumns,
                "work done before terrain sampling must consume the same frame budget");
    }

    @Test
    void cheapChunksBatchWithinOneFrameAndResumeWithoutResampling() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        sampleFrame(fixture, 0L);
        assertEquals(6 * 256, fixture.chunk.sampledColumns,
                "cheap terrain should fill multiple chunks within the frame budget");
        assertTrue(fixture.chunk.nanos >= 1_500_000L);
        assertTrue(fixture.chunk.nanos < 1_500_000L + 256_000L,
                "sampling must yield between chunks after crossing the budget");

        sampleFrame(fixture, 0L);
        assertEquals(12 * 256, fixture.chunk.sampledColumns);
        assertEquals(12, fixture.chunk.samplingOrder.stream().distinct().count(),
                "the next frame must continue with unsampled chunks");
    }

    @Test
    void expensiveChunkYieldsBeforeStartingAnotherChunk() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunk.nanosPerColumn = 10_000L;
        sampleFrame(fixture, 0L);
        assertEquals(256, fixture.chunk.sampledColumns);
        sampleFrame(fixture, 0L);
        assertEquals(512, fixture.chunk.sampledColumns);
        assertEquals(2, fixture.chunk.samplingOrder.size());
    }

    @Test
    void visibleChunksFillOutwardAcrossTileBoundaries() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.maxChunkX = 15;
        fixture.chunks.maxChunkZ = 15;
        fixture.viewport = viewport(124.0D, 124.0D, 35);
        fixture.chunk.nanosPerColumn = 6_000L;
        for (int frame = 0; frame < 4; frame++) sampleFrame(fixture, 0L);
        assertEquals(List.of(new ChunkPos(7, 7), new ChunkPos(7, 8),
                new ChunkPos(8, 7), new ChunkPos(8, 8)), fixture.chunk.samplingOrder,
                "distance must be compared across tiles rather than finishing one tile first");
    }

    @Test
    void visibleTerrainOutranksCloserOffscreenTerrainAndBorders() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.viewport = viewport(120.0D, 120.0D, 18);
        fixture.chunk.nanosPerColumn = 6_000L;
        for (int frame = 0; frame < 4; frame++) sampleFrame(fixture, 0L);
        assertEquals(List.of(new ChunkPos(7, 7), new ChunkPos(7, 6),
                new ChunkPos(6, 7), new ChunkPos(6, 6)), fixture.chunk.samplingOrder,
                "all available visible chunks must precede border and offscreen samples");
    }

    @Test
    void missingNearestChunkDoesNotConsumeWholeSamplingStep() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.missingTargetChunk = true;
        sampleFrame(fixture, 0L);
        assertEquals(1, fixture.chunks.targetChunkLookups);
        assertTrue(fixture.chunk.sampledColumns > 0,
                "other loaded chunks must still be sampled during the same frame");
    }

    @Test
    void incompleteRetryOnlyResamplesCellsThatFailedPreviousPass() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.missingTargetChunk = true;
        finishInitialSamplingPass(fixture);
        int columnsBeforeRetry = fixture.chunk.sampledColumns;
        int targetLookupsBeforeRetry = fixture.chunks.targetChunkLookups;
        sampleFrame(fixture, 19L);
        assertEquals(targetLookupsBeforeRetry, fixture.chunks.targetChunkLookups,
                "missing chunks must wait for their retry deadline");
        sampleFrame(fixture, 20L);
        assertTrue(fixture.chunks.targetChunkLookups > targetLookupsBeforeRetry);
        assertEquals(columnsBeforeRetry, fixture.chunk.sampledColumns,
                "retrying a missing chunk must preserve already sampled terrain");
    }

    @Test
    void successfulRetryCompletesTerrainWithoutFullRescan() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.missingTargetChunk = true;
        finishInitialSamplingPass(fixture);
        int columnsBeforeRetry = fixture.chunk.sampledColumns;
        fixture.chunks.missingTargetChunk = false;
        sampleFrame(fixture, 20L);
        assertEquals(256, fixture.chunk.sampledColumns - columnsBeforeRetry,
                "recovery should only sample the previously missing chunk");
        assertEquals(64, terrainHeight(cachedTile(0, 0), 49, 49));
    }

    @Test
    void haloRetryRecoversLateNeighborChunkWithoutRescanningCore() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.targetChunkX = -1;
        fixture.chunks.targetChunkZ = 0;
        fixture.chunks.missingTargetChunk = true;
        finishInitialSamplingPass(fixture);
        fixture.chunk.samplingOrder.clear();
        fixture.chunk.lastSampledChunk = null;
        fixture.chunks.missingTargetChunk = false;
        sampleFrame(fixture, 20L);
        assertEquals(64, terrainHeight(cachedTile(0, 0), 0, 1));
        assertTrue(fixture.chunk.samplingOrder.stream().allMatch(pos -> pos.x == -1 && pos.z == 0),
                "border recovery must not restart the successful core samples");
    }

    @Test
    void sampledTerrainRefreshesEvenWhenBorderChunkRemainsMissing() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.targetChunkX = -1;
        fixture.chunks.targetChunkZ = 0;
        fixture.chunks.missingTargetChunk = true;
        finishInitialSamplingPass(fixture);
        assertEquals(64, terrainHeight(cachedTile(0, 0), 1, 1));
        fixture.chunk.surfaceHeight = 68;
        for (int step = 0; step < 140; step++) sampleFrame(fixture, 600L);
        assertEquals(69, terrainHeight(cachedTile(0, 0), 1, 1),
                "an unavailable shading border must not prevent loaded terrain from refreshing");
    }

    @Test
    void unavailableCorePreservesOldPixelsWhileOtherChunksRefresh() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        finishInitialSamplingPass(fixture);
        fixture.chunks.missingTargetChunk = true;
        fixture.chunk.surfaceHeight = 68;
        for (int frame = 0; frame < 30; frame++) sampleFrame(fixture, 600L);
        assertEquals(64, terrainHeight(cachedTile(0, 0), 49, 49),
                "unavailable terrain must retain its previous pixels");
        assertEquals(69, terrainHeight(cachedTile(0, 0), 1, 1),
                "an unavailable core chunk must not prevent neighboring terrain from refreshing");
        fixture.chunks.missingTargetChunk = false;
        sampleFrame(fixture, 620L);
        assertEquals(69, terrainHeight(cachedTile(0, 0), 49, 49));
    }

    @Test
    void refreshingTileEdgeUpdatesNeighborShadingBorderInSameFrame() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.maxChunkX = 15;
        fixture.viewport = viewport(124.0D, 64.0D, 100);
        for (int frame = 0; frame < 50; frame++) sampleFrame(fixture, 0L);
        Object neighbor = cachedTile(128, 0);
        BitSet dirty = (BitSet) readField(neighbor, "dirtyRegions");
        dirty.clear();
        fixture.chunk.surfaceHeight = 68;
        fixture.chunk.nanosPerColumn = 6_000L;
        fixture.viewport = viewport(120.0D, 72.0D, 4);
        sampleFrame(fixture, 600L);
        assertEquals(69, terrainHeight(neighbor, 0, 65),
                "the adjacent tile must shade against the newly sampled boundary height");
        assertFalse(dirty.isEmpty(), "the neighboring texture must publish the changed border");
    }

    @Test
    void unloadedAreasDoNotAllocateTerrainTiles() throws ReflectiveOperationException {
        SamplingFixture fixture = samplingFixture();
        fixture.chunks.loadedChunk = null;
        sampleFrame(fixture, 0L);
        assertTrue(((Map<?, ?>) readStaticField("tiles")).isEmpty());
    }

    @Test
    void levelChangeDiscardsPreviousTerrainSamples() throws ReflectiveOperationException {
        SamplingFixture first = samplingFixture();
        sampleFrame(first, 0L);
        SamplingFixture second = samplingFixture();
        second.chunk.surfaceHeight = 68;
        sampleFrame(second, 0L);
        assertEquals(69, terrainHeight(cachedTile(0, 0), 49, 49));
    }

    private static SamplingFixture samplingFixture() throws ReflectiveOperationException {
        FlatStoneChunk chunk = allocate(FlatStoneChunk.class);
        chunk.surfaceHeight = 63;
        chunk.groundState = Blocks.STONE.defaultBlockState();
        chunk.cover = Map.of();
        chunk.nanosPerColumn = 1_000L;
        chunk.samplingOrder = new ArrayList<>();
        CountingClientChunkCache chunks = allocate(CountingClientChunkCache.class);
        chunks.loadedChunk = chunk;
        chunks.targetChunkX = 3;
        chunks.targetChunkZ = 3;
        chunks.maxChunkX = 7;
        chunks.maxChunkZ = 7;
        CountingClientLevel level = allocate(CountingClientLevel.class);
        level.chunks = chunks;
        return new SamplingFixture(level, chunks, chunk, viewport(64.0D, 64.0D, 64));
    }

    private static BlueprintMapViewport viewport(double centerX, double centerZ, int halfSize) {
        return BlueprintMapViewport.create(0, 0, halfSize, centerX, centerZ, 1.0F);
    }

    private static void sampleFrame(SamplingFixture fixture, long gameTime) {
        fixture.level.gameTime = gameTime;
        BlueprintTerrainRenderer.sampleTerrain(
                fixture.level,
                fixture.viewport,
                () -> fixture.level.nanos + fixture.chunk.nanos
        );
    }

    private static void finishInitialSamplingPass(SamplingFixture fixture) {
        for (int frame = 0; frame < 140; frame++) {
            int sampledColumns = fixture.chunk.sampledColumns;
            sampleFrame(fixture, 0L);
            if (fixture.chunk.sampledColumns == sampledColumns) return;
        }
        throw new AssertionError("initial terrain pass did not settle within the expected number of frames");
    }

    private static Object cachedTile(int minX, int minZ) throws ReflectiveOperationException {
        Map<?, ?> tiles = (Map<?, ?>) readStaticField("tiles");
        for (Object tile : tiles.values()) {
            if ((int) readField(tile, "minX") == minX && (int) readField(tile, "minZ") == minZ) return tile;
        }
        throw new AssertionError("terrain tile was not sampled: " + minX + ", " + minZ);
    }

    private static Object readStaticField(String name) throws ReflectiveOperationException {
        Field field = BlueprintTerrainRenderer.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static int terrainHeight(Object tile, int cellX, int cellZ) throws ReflectiveOperationException {
        Method height = tile.getClass().getDeclaredMethod("height", int.class, int.class);
        height.setAccessible(true);
        return (int) height.invoke(tile, cellX, cellZ);
    }

    private static int terrainColor(Object tile, int cellX, int cellZ) throws ReflectiveOperationException {
        Method color = tile.getClass().getDeclaredMethod("terrainColor", int.class, int.class);
        color.setAccessible(true);
        return (int) color.invoke(tile, cellX, cellZ);
    }

    private static int waterTint(Object tile, int cellX, int cellZ) throws ReflectiveOperationException {
        Method tint = tile.getClass().getDeclaredMethod("waterTint", int.class, int.class);
        tint.setAccessible(true);
        return (int) tint.invoke(tile, cellX, cellZ);
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static final class CountingClientLevel extends ClientLevel {
        private CountingClientChunkCache chunks;
        private Holder<Biome> biome;
        private long gameTime;
        private long nanos;
        private long nanosOnGameTimeRead;
        private boolean cubic;
        private boolean highSurfaceCubeMissing;

        private CountingClientLevel() {
            super(null, null, null, null, 0, 0, emptyProfiler(), null, false, 0L);
        }

        private static Supplier<ProfilerFiller> emptyProfiler() {
            return () -> null;
        }

        @Override
        public ClientChunkCache getChunkSource() {
            return chunks;
        }

        @Override
        public Holder<Biome> getBiome(BlockPos pos) {
            return biome;
        }

        @Override
        public int getMinBuildHeight() {
            return cubic ? 0 : -64;
        }

        @Override
        public int getHeight() {
            return cubic ? 16 : 384;
        }

        @Override
        public boolean isInWorldBounds(BlockPos pos) {
            return cubic || super.isInWorldBounds(pos);
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return cubic ? !(highSurfaceCubeMissing && surface(pos.getX()) == 809)
                    && (pos.getY() >> 4) == (surface(pos.getX()) >> 4) : super.isLoaded(pos);
        }

        private int surface(int x) {
            return x == 49 ? -32 : 809;
        }

        @Override
        public int getHeight(Heightmap.Types type, int x, int z) {
            return cubic ? surface(x) + 1 : super.getHeight(type, x, z);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (!cubic) return super.getBlockState(pos);
            assertTrue(isLoaded(pos));
            return Blocks.STONE.defaultBlockState();
        }

        @Override
        public long getGameTime() {
            nanos += nanosOnGameTimeRead;
            return gameTime;
        }
    }

    private static final class CountingClientChunkCache extends ClientChunkCache {
        private int targetChunkLookups;
        private int targetChunkX;
        private int targetChunkZ;
        private int maxChunkX;
        private int maxChunkZ;
        private boolean missingTargetChunk;
        private LevelChunk loadedChunk;

        private CountingClientChunkCache() {
            super(null, 0);
        }

        @Override
        public LevelChunk getChunk(int chunkX, int chunkZ, ChunkStatus status, boolean create) {
            assertFalse(create, "terrain sampling must never request loading a client chunk");
            if (chunkX == targetChunkX && chunkZ == targetChunkZ) {
                targetChunkLookups++;
                return missingTargetChunk ? null : loadedChunk;
            }
            return chunkX >= 0 && chunkX <= maxChunkX && chunkZ >= 0 && chunkZ <= maxChunkZ
                    ? loadedChunk : null;
        }
    }

    private static final class FlatStoneChunk extends LevelChunk {
        private int surfaceHeight;
        private BlockState groundState;
        private Map<Integer, List<BlockState>> cover;
        private LevelChunkSection groundSection;
        private int sampledColumns;
        private long nanos;
        private long nanosPerColumn;
        private ChunkPos lastSampledChunk;
        private List<ChunkPos> samplingOrder;

        private FlatStoneChunk() {
            super((Level) null, new ChunkPos(0, 0));
        }

        @Override
        public int getHeight(Heightmap.Types type, int x, int z) {
            if (type == Heightmap.Types.WORLD_SURFACE) {
                sampledColumns++;
                ChunkPos pos = new ChunkPos(Math.floorDiv(x, 16), Math.floorDiv(z, 16));
                if (!pos.equals(lastSampledChunk)) {
                    samplingOrder.add(pos);
                    lastSampledChunk = pos;
                }
                return surfaceHeight + cover.getOrDefault(x, List.of()).size();
            }
            List<BlockState> states = cover.getOrDefault(x, List.of());
            for (int index = states.size() - 1; index >= 0; index--) {
                if (type.isOpaque().test(states.get(index))) return surfaceHeight + index + 1;
            }
            return surfaceHeight;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public LevelChunkSection getSection(int index) {
            return groundSection;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            nanos += nanosPerColumn;
            if (pos.getY() <= surfaceHeight) return groundState;
            List<BlockState> states = cover.getOrDefault(pos.getX(), List.of());
            int index = pos.getY() - surfaceHeight - 1;
            return index < states.size() ? states.get(index) : Blocks.AIR.defaultBlockState();
        }
    }

    private static final class SamplingFixture {
        private final CountingClientLevel level;
        private final CountingClientChunkCache chunks;
        private final FlatStoneChunk chunk;
        private BlueprintMapViewport viewport;

        private SamplingFixture(CountingClientLevel level, CountingClientChunkCache chunks,
                                FlatStoneChunk chunk, BlueprintMapViewport viewport) {
            this.level = level;
            this.chunks = chunks;
            this.chunk = chunk;
            this.viewport = viewport;
        }
    }
}
