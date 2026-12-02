package net.conczin.mca.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.AttachedStemBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.util.*;
import java.util.function.LongSupplier;

/** Owns world-derived Blueprint terrain sampling, texture creation and cache lifecycle. */
final class BlueprintTerrainRenderer {
    private static final int TILE_BLOCK_SIZE = 128;
    private static final int TERRAIN_GRID_SIZE = TILE_BLOCK_SIZE + 2;
    private static final int SAMPLE_REGION_BLOCK_SIZE = 16;
    private static final int SAMPLE_REGIONS_PER_AXIS = TILE_BLOCK_SIZE / SAMPLE_REGION_BLOCK_SIZE;
    private static final int CORE_SAMPLE_REGION_COUNT = SAMPLE_REGIONS_PER_AXIS * SAMPLE_REGIONS_PER_AXIS;
    private static final int HALO_EDGE_REGION_COUNT = SAMPLE_REGIONS_PER_AXIS * 4;
    private static final int SAMPLE_REGION_COUNT = CORE_SAMPLE_REGION_COUNT + HALO_EDGE_REGION_COUNT + 4;
    private static final int MAX_CACHED_TILES = 96;
    private static final long INCOMPLETE_TILE_RETRY_TICKS = 20L;
    private static final long TERRAIN_REGION_STALE_TICKS = 600L;
    private static final long TERRAIN_SAMPLE_BUDGET_NANOS = 1_500_000L;
    private static final int TERRAIN_ALPHA = 0xff;
    private static final int CONTOUR_COLOR = 0x40000000;
    private static final int CONTOUR_INTERVAL = 2;
    private static final float BASE_BRIGHTNESS = MapColor.Brightness.NORMAL.modifier / 255.0f;
    private static final float SLOPE_BRIGHTNESS_PER_BLOCK = 0.08f;
    private static final float MIN_BRIGHTNESS = 0.58f;
    private static final float MAX_BRIGHTNESS = 1.15f;
    private static final float LEAF_COLOR_BRIGHTNESS = 0.85f;
    private static final float GROUND_COVER_BLEND = 0.22f;
    private static final float WATER_BLEND = 0.80f;
    private static final int NO_WATER_TINT = -1;

    private static final LinkedHashMap<TileKey, TerrainTile> tiles = new LinkedHashMap<>(16, 0.75f, true);
    private static Object cacheLevelIdentity;
    private static BlockStateModelSet modelGeneration;
    private static final Map<BlockState, LeafAppearance> leafAppearances = new IdentityHashMap<>();
    private static final Map<SpriteContents, Integer> spriteColors = new IdentityHashMap<>();

    void render(GuiGraphicsExtractor context, BlueprintMapViewport viewport) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;

        BlockStateModelSet currentGeneration = minecraft.getModelManager().getBlockStateModelSet();
        if (modelGeneration != currentGeneration) {
            modelGeneration = currentGeneration;
            leafAppearances.clear();
            spriteColors.clear();
            clearCache();
        }
        sampleTerrain(minecraft.level, viewport, System::nanoTime);

        int centerBlockX = (int) Math.floor(viewport.mapCenterX());
        int centerBlockZ = (int) Math.floor(viewport.mapCenterZ());
        int radius = samplingRadius(viewport);
        for (int minX = tileMin(centerBlockX - radius); minX <= centerBlockX + radius; minX += TILE_BLOCK_SIZE) {
            for (int minZ = tileMin(centerBlockZ - radius); minZ <= centerBlockZ + radius; minZ += TILE_BLOCK_SIZE) {
                TerrainTile tile = tiles.get(new TileKey(minX, minZ));
                if (tile != null) {
                    updateTexture(tile);
                    renderTile(context, tile);
                }
            }
        }
        trimCache();
    }

    private static int samplingRadius(BlueprintMapViewport viewport) {
        return Math.max(1, (int) Math.ceil((viewport.halfSize() - 1) / viewport.scale()) + 1);
    }

    /** Uses one frame's sampling budget; texture publication stays in the render path. */
    static void sampleTerrain(ClientLevel level, BlueprintMapViewport viewport, LongSupplier nanoTime) {
        onClientLevelChanged(level);
        long startedAt = nanoTime.getAsLong();

        int centerBlockX = (int) Math.floor(viewport.mapCenterX());
        int centerBlockZ = (int) Math.floor(viewport.mapCenterZ());
        int radius = samplingRadius(viewport);
        int visibleMinX = centerBlockX - radius;
        int visibleMaxX = centerBlockX + radius;
        int visibleMinZ = centerBlockZ - radius;
        int visibleMaxZ = centerBlockZ + radius;
        int samplingMinX = visibleMinX - TILE_BLOCK_SIZE;
        int samplingMaxX = visibleMaxX + TILE_BLOCK_SIZE;
        int samplingMinZ = visibleMinZ - TILE_BLOCK_SIZE;
        int samplingMaxZ = visibleMaxZ + TILE_BLOCK_SIZE;

        long gameTime = level.getGameTime();
        List<TerrainWork> work = new ArrayList<>();

        for (int minX = tileMin(samplingMinX); minX <= samplingMaxX; minX += TILE_BLOCK_SIZE) {
            for (int minZ = tileMin(samplingMinZ); minZ <= samplingMaxZ; minZ += TILE_BLOCK_SIZE) {
                TileKey key = new TileKey(minX, minZ);
                TerrainTile tile = tiles.get(key);
                for (int regionIndex = 0; regionIndex < SAMPLE_REGION_COUNT; regionIndex++) {
                    if (tile != null && !tile.isRegionReady(regionIndex, gameTime)) continue;

                    SampleRegion region = sampleRegionBounds(regionIndex);
                    boolean core = regionIndex < CORE_SAMPLE_REGION_COUNT;
                    if (tile == null && !core) continue;
                    boolean visible = region.intersects(minX, minZ,
                            visibleMinX, visibleMaxX, visibleMinZ, visibleMaxZ);
                    if (!core && !region.intersects(minX, minZ,
                            visibleMinX - 1, visibleMaxX + 1, visibleMinZ - 1, visibleMaxZ + 1)) continue;

                    boolean sampled = tile != null && tile.regionSampledAtGameTimes[regionIndex] != Long.MIN_VALUE;
                    int priority = core ? (visible ? 0 : 4) : 2;
                    if (sampled) priority++;
                    double deltaX = minX + (region.minX() + region.maxX()) * 0.5D - viewport.mapCenterX();
                    double deltaZ = minZ + (region.minZ() + region.maxZ()) * 0.5D - viewport.mapCenterZ();
                    work.add(new TerrainWork(key, regionIndex, priority, deltaX * deltaX + deltaZ * deltaZ));
                }
            }
        }

        work.sort(Comparator.comparingInt(TerrainWork::priority).thenComparingDouble(TerrainWork::distanceSq));
        for (TerrainWork next : work) {
            if (nanoTime.getAsLong() - startedAt >= TERRAIN_SAMPLE_BUDGET_NANOS) break;
            TerrainTile tile = tiles.get(next.key());
            // A neighboring core sample may already have supplied this border during the batch.
            if (tile != null && !tile.isRegionReady(next.regionIndex(), gameTime)) continue;

            SampleRegion region = sampleRegionBounds(next.regionIndex());
            int chunkX = SectionPos.blockToSectionCoord(next.key().minX() + region.minX());
            int chunkZ = SectionPos.blockToSectionCoord(next.key().minZ() + region.minZ());
            LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (tile != null) {
                    tile.regionRetryAfterGameTimes[next.regionIndex()] = gameTime + INCOMPLETE_TILE_RETRY_TICKS;
                }
                continue;
            }
            if (tile == null) {
                tile = new TerrainTile(next.key().minX(), next.key().minZ());
                tiles.put(next.key(), tile);
            }
            tile.sampleRegion(level, chunk, next.regionIndex(), gameTime);
        }
    }

    static int tileMin(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, TILE_BLOCK_SIZE) * TILE_BLOCK_SIZE;
    }

    static SampleRegion sampleRegionBounds(int regionIndex) {
        if (regionIndex < 0 || regionIndex >= SAMPLE_REGION_COUNT) {
            throw new IllegalArgumentException("regionIndex out of range: " + regionIndex);
        }
        if (regionIndex < CORE_SAMPLE_REGION_COUNT) {
            int regionX = regionIndex % SAMPLE_REGIONS_PER_AXIS;
            int regionZ = regionIndex / SAMPLE_REGIONS_PER_AXIS;
            int minX = regionX * SAMPLE_REGION_BLOCK_SIZE;
            int minZ = regionZ * SAMPLE_REGION_BLOCK_SIZE;
            return new SampleRegion(minX, minZ,
                    minX + SAMPLE_REGION_BLOCK_SIZE,
                    minZ + SAMPLE_REGION_BLOCK_SIZE);
        }

        int haloIndex = regionIndex - CORE_SAMPLE_REGION_COUNT;
        if (haloIndex < SAMPLE_REGIONS_PER_AXIS) {
            int minZ = haloIndex * SAMPLE_REGION_BLOCK_SIZE;
            return new SampleRegion(-1, minZ, 0, minZ + SAMPLE_REGION_BLOCK_SIZE);
        }
        haloIndex -= SAMPLE_REGIONS_PER_AXIS;
        if (haloIndex < SAMPLE_REGIONS_PER_AXIS) {
            int minZ = haloIndex * SAMPLE_REGION_BLOCK_SIZE;
            return new SampleRegion(TILE_BLOCK_SIZE, minZ, TILE_BLOCK_SIZE + 1, minZ + SAMPLE_REGION_BLOCK_SIZE);
        }
        haloIndex -= SAMPLE_REGIONS_PER_AXIS;
        if (haloIndex < SAMPLE_REGIONS_PER_AXIS) {
            int minX = haloIndex * SAMPLE_REGION_BLOCK_SIZE;
            return new SampleRegion(minX, -1, minX + SAMPLE_REGION_BLOCK_SIZE, 0);
        }
        haloIndex -= SAMPLE_REGIONS_PER_AXIS;
        if (haloIndex < SAMPLE_REGIONS_PER_AXIS) {
            int minX = haloIndex * SAMPLE_REGION_BLOCK_SIZE;
            return new SampleRegion(minX, TILE_BLOCK_SIZE, minX + SAMPLE_REGION_BLOCK_SIZE, TILE_BLOCK_SIZE + 1);
        }

        return switch (haloIndex - SAMPLE_REGIONS_PER_AXIS) {
            case 0 -> new SampleRegion(-1, -1, 0, 0);
            case 1 -> new SampleRegion(TILE_BLOCK_SIZE, -1, TILE_BLOCK_SIZE + 1, 0);
            case 2 -> new SampleRegion(-1, TILE_BLOCK_SIZE, 0, TILE_BLOCK_SIZE + 1);
            case 3 -> new SampleRegion(TILE_BLOCK_SIZE, TILE_BLOCK_SIZE, TILE_BLOCK_SIZE + 1, TILE_BLOCK_SIZE + 1);
            default -> throw new IllegalArgumentException("regionIndex out of range: " + regionIndex);
        };
    }

    static SampleRegion dirtyTextureBounds(int regionIndex) {
        SampleRegion region = sampleRegionBounds(regionIndex);
        return new SampleRegion(
                Math.max(0, region.minX() - 1),
                Math.max(0, region.minZ() - 1),
                Math.min(TILE_BLOCK_SIZE, region.maxX() + 1),
                Math.min(TILE_BLOCK_SIZE, region.maxZ() + 1));
    }

    private void renderTile(GuiGraphicsExtractor context, TerrainTile tile) {
        if (tile.terrainTextureLocation == null) return;

        context.blit(RenderPipelines.GUI_TEXTURED, tile.terrainTextureLocation, tile.minX, tile.minZ,
                0.0F, 0.0F, TILE_BLOCK_SIZE, TILE_BLOCK_SIZE,
                TILE_BLOCK_SIZE, TILE_BLOCK_SIZE);
    }

    private void updateTexture(TerrainTile tile) {
        if (tile.dirtyRegions.isEmpty()) return;

        if (tile.terrainTexture == null) {
            NativeImage terrainImage = new NativeImage(TILE_BLOCK_SIZE, TILE_BLOCK_SIZE, true);
            for (int regionIndex = tile.dirtyRegions.nextSetBit(0);
                 regionIndex >= 0;
                 regionIndex = tile.dirtyRegions.nextSetBit(regionIndex + 1)) {
                updatePixels(tile, terrainImage, dirtyTextureBounds(regionIndex));
            }

            Identifier terrainTextureLocation = Identifier.fromNamespaceAndPath(
                    "mca", "dynamic/blueprint_terrain/" + tile.minX + "_" + tile.minZ);
            DynamicTexture terrainTexture = new DynamicTexture(terrainTextureLocation::toString, terrainImage);
            tile.terrainTexture = terrainTexture;
            tile.terrainTextureLocation = terrainTextureLocation;
            Minecraft.getInstance().getTextureManager().register(terrainTextureLocation, terrainTexture);
            tile.dirtyRegions.clear();
            return;
        }

        NativeImage terrainImage = tile.terrainTexture.getPixels();
        if (terrainImage == null) return;

        for (int regionIndex = tile.dirtyRegions.nextSetBit(0);
             regionIndex >= 0;
             regionIndex = tile.dirtyRegions.nextSetBit(regionIndex + 1)) {
            updatePixels(tile, terrainImage, dirtyTextureBounds(regionIndex));
        }
        tile.terrainTexture.upload();
        tile.dirtyRegions.clear();
    }

    private static void updatePixels(TerrainTile tile, NativeImage terrainImage, SampleRegion bounds) {
        for (int pixelX = bounds.minX(); pixelX < bounds.maxX(); pixelX++) {
            for (int pixelZ = bounds.minZ(); pixelZ < bounds.maxZ(); pixelZ++) {
                int cellX = pixelX + 1;
                int cellZ = pixelZ + 1;

                if (!tile.isCellValid(cellX, cellZ)) {
                    terrainImage.setPixel(pixelX, pixelZ, 0);
                    continue;
                }

                int height = tile.height(cellX, cellZ);
                int northHeight = tile.heightAt(cellX, cellZ - 1, height);
                int southHeight = tile.heightAt(cellX, cellZ + 1, height);
                int westHeight = tile.heightAt(cellX - 1, cellZ, height);
                int eastHeight = tile.heightAt(cellX + 1, cellZ, height);
                int surfaceHeight = tile.shadingHeight(cellX, cellZ);
                float brightness = hillshadeBrightness(westHeight, eastHeight, northHeight, southHeight);
                if (surfaceHeight != height) {
                    brightness = hillshadeBrightness(
                            tile.shadingHeightAt(cellX - 1, cellZ, surfaceHeight),
                            tile.shadingHeightAt(cellX + 1, cellZ, surfaceHeight),
                            tile.shadingHeightAt(cellX, cellZ - 1, surfaceHeight),
                            tile.shadingHeightAt(cellX, cellZ + 1, surfaceHeight));
                }
                boolean northContour = Math.floorDiv(height, CONTOUR_INTERVAL)
                        != Math.floorDiv(northHeight, CONTOUR_INTERVAL);
                boolean westContour = Math.floorDiv(height, CONTOUR_INTERVAL)
                        != Math.floorDiv(westHeight, CONTOUR_INTERVAL);

                int color = composeTerrainAndWater(
                        tile.terrainColor(cellX, cellZ), tile.waterTint(cellX, cellZ), brightness,
                        !tile.hasVisibleLeaves(cellX, cellZ) && (northContour || westContour));
                terrainImage.setPixel(pixelX, pixelZ, color);
            }
        }
    }

    private static int blendContour(int baseColor) {
        int overlayAlpha = (CONTOUR_COLOR >>> 24) & 0xff;
        int inverseAlpha = 255 - overlayAlpha;
        int red = ((((CONTOUR_COLOR >> 16) & 0xff) * overlayAlpha)
                + (((baseColor >> 16) & 0xff) * inverseAlpha)) / 255;
        int green = ((((CONTOUR_COLOR >> 8) & 0xff) * overlayAlpha)
                + (((baseColor >> 8) & 0xff) * inverseAlpha)) / 255;
        int blue = (((CONTOUR_COLOR & 0xff) * overlayAlpha)
                + ((baseColor & 0xff) * inverseAlpha)) / 255;
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    static float hillshadeBrightness(int westHeight, int eastHeight, int northHeight, int southHeight) {
        float slopeDelta = ((westHeight - eastHeight) + (northHeight - southHeight)) * 0.25f;
        float brightness = BASE_BRIGHTNESS + slopeDelta * SLOPE_BRIGHTNESS_PER_BLOCK;
        return Math.max(MIN_BRIGHTNESS, Math.min(MAX_BRIGHTNESS, brightness));
    }

    static int multiplyTint(int baseColor, int tintColor) {
        int red = (((baseColor >> 16) & 0xff) * ((tintColor >> 16) & 0xff)) / 255;
        int green = (((baseColor >> 8) & 0xff) * ((tintColor >> 8) & 0xff)) / 255;
        int blue = ((baseColor & 0xff) * (tintColor & 0xff)) / 255;
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    private record LeafAppearance(int color, int tintIndex) {
    }

    private static LeafAppearance leafAppearance(Minecraft minecraft, BlockState state) {
        BlockStateModelSet models = minecraft.getModelManager().getBlockStateModelSet();
        BlockStateModel model = models.get(state);
        if (model == models.missingModel()) {
            return new LeafAppearance(0xffffffff, 0);
        }
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42), parts);
        BakedQuad quad = firstQuad(parts, Direction.UP);
        if (quad == null) {
            quad = firstQuad(parts, null);
        }
        SpriteContents sprite = (quad == null ? model.particleMaterial().sprite() : quad.materialInfo().sprite()).contents();
        int color = spriteColors.computeIfAbsent(sprite, contents -> averageSpriteColor(contents.originalImage));
        return new LeafAppearance(color, quad == null ? 0 : quad.materialInfo().tintIndex());
    }

    private static BakedQuad firstQuad(List<BlockStateModelPart> parts, Direction face) {
        for (BlockStateModelPart part : parts) {
            List<BakedQuad> quads = part.getQuads(face);
            if (!quads.isEmpty()) {
                return quads.getFirst();
            }
        }
        return null;
    }

    static int averageSpriteColor(NativeImage image) {
        long red = 0;
        long green = 0;
        long blue = 0;
        long weight = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getPixel(x, y);
                int alpha = pixel >>> 24;
                red += (long) ARGB.red(pixel) * alpha;
                green += (long) ARGB.green(pixel) * alpha;
                blue += (long) ARGB.blue(pixel) * alpha;
                weight += alpha;
            }
        }
        if (weight == 0) return 0xffffffff;
        return 0xff000000 | ((int) (red / weight) << 16)
                | ((int) (green / weight) << 8) | (int) (blue / weight);
    }

    static int waterColor(int groundColor, int biomeWaterColor) {
        return blendOpaque(groundColor, biomeWaterColor, WATER_BLEND);
    }

    static int composeTerrainAndWater(int terrainColor,
                                      int biomeWaterColor,
                                      float brightness,
                                      boolean contour) {
        int color = shadeColor(terrainColor, brightness);
        if (contour) {
            color = blendContour(color);
        }
        return biomeWaterColor == NO_WATER_TINT
                ? color
                : waterColor(color, biomeWaterColor);
    }

    static int dryTerrainHeight(int noLeavesHeight, int surfaceHeight, int minBuildHeight) {
        return noLeavesHeight > minBuildHeight ? noLeavesHeight : surfaceHeight;
    }

    private static boolean isWater(BlockState state) {
        return state.getFluidState().is(FluidTags.WATER);
    }

    private static boolean isDecorativeVegetation(BlockState state) {
        Block block = state.getBlock();
        return block instanceof VegetationBlock && !state.is(BlockTags.LEAVES)
                && !(block instanceof CropBlock) && !state.is(BlockTags.CROPS)
                && !(block instanceof StemBlock) && !(block instanceof AttachedStemBlock)
                && !(block instanceof PitcherCropBlock) && !(block instanceof NetherWartBlock)
                && !(block instanceof SweetBerryBushBlock);
    }

    private static boolean isNaturalTrunk(BlockState state) {
        return state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
                || state.is(Blocks.CRIMSON_STEM) || state.is(Blocks.WARPED_STEM);
    }

    private static boolean isLeaves(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.getBlock() instanceof LeavesBlock;
    }

    private static boolean isTopographyVegetation(BlockState state) {
        Block block = state.getBlock();
        return isNaturalTrunk(state) || isLeaves(state) || block instanceof VegetationBlock
                || block instanceof CactusBlock || block instanceof SugarCaneBlock
                || block instanceof BambooStalkBlock;
    }

    private static int blendOpaque(int baseColor, int overlayColor, float opacity) {
        float inverse = 1.0f - opacity;
        int red = Math.round(((baseColor >> 16) & 0xff) * inverse
                + ((overlayColor >> 16) & 0xff) * opacity);
        int green = Math.round(((baseColor >> 8) & 0xff) * inverse
                + ((overlayColor >> 8) & 0xff) * opacity);
        int blue = Math.round((baseColor & 0xff) * inverse
                + (overlayColor & 0xff) * opacity);
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    private static int shadeColor(int baseColor, float brightness) {
        int red = Math.min(255, Math.round(((baseColor >> 16) & 0xff) * brightness));
        int green = Math.min(255, Math.round(((baseColor >> 8) & 0xff) * brightness));
        int blue = Math.min(255, Math.round((baseColor & 0xff) * brightness));
        return (TERRAIN_ALPHA << 24) | (red << 16) | (green << 8) | blue;
    }

    private void trimCache() {
        Iterator<Map.Entry<TileKey, TerrainTile>> iterator = tiles.entrySet().iterator();
        while (tiles.size() > MAX_CACHED_TILES && iterator.hasNext()) {
            Map.Entry<TileKey, TerrainTile> eldest = iterator.next();
            releaseTexture(eldest.getValue());
            iterator.remove();
        }
    }

    private static void releaseTexture(TerrainTile tile) {
        if (tile.terrainTextureLocation != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getTextureManager() != null) {
                mc.getTextureManager().release(tile.terrainTextureLocation);
            } else if (tile.terrainTexture != null) {
                tile.terrainTexture.close();
            }
            tile.terrainTextureLocation = null;
            tile.terrainTexture = null;
        } else if (tile.terrainTexture != null) {
            tile.terrainTexture.close();
            tile.terrainTexture = null;
        }
    }

    private static void clearCache() {
        tiles.values().forEach(BlueprintTerrainRenderer::releaseTexture);
        tiles.clear();
        cacheLevelIdentity = null;
    }

    static void onClientLevelChanged(Object levelIdentity) {
        if (cacheLevelIdentity == levelIdentity) return;
        clearCache();
        cacheLevelIdentity = levelIdentity;
    }

    private record TileKey(int minX, int minZ) {
    }

    private record TerrainWork(TileKey key, int regionIndex, int priority, double distanceSq) {
    }

    record SampleRegion(int minX, int minZ, int maxX, int maxZ) {
        private boolean intersects(int tileMinX, int tileMinZ, int minX, int maxX, int minZ, int maxZ) {
            return tileMinX + this.minX <= maxX && tileMinX + this.maxX > minX
                    && tileMinZ + this.minZ <= maxZ && tileMinZ + this.maxZ > minZ;
        }
    }

    private static final class TerrainTile {
        private static final int FALLBACK_COLOR = 0x6f766f;

        private final int minX;
        private final int minZ;
        private final int[] heights = new int[TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE];
        private final int[] shadingHeights = new int[TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE];
        private final int[] terrainColors = new int[TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE];
        private final int[] waterTints = new int[TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE];
        private final BitSet visibleLeaves = new BitSet(TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE);
        private final boolean[] validCells = new boolean[TERRAIN_GRID_SIZE * TERRAIN_GRID_SIZE];
        private final BitSet dirtyRegions = new BitSet(SAMPLE_REGION_COUNT);
        private final long[] regionSampledAtGameTimes = new long[SAMPLE_REGION_COUNT];
        private final long[] regionRetryAfterGameTimes = new long[SAMPLE_REGION_COUNT];
        private DynamicTexture terrainTexture;
        private Identifier terrainTextureLocation;

        private TerrainTile(int minX, int minZ) {
            this.minX = minX;
            this.minZ = minZ;
            java.util.Arrays.fill(regionSampledAtGameTimes, Long.MIN_VALUE);
            java.util.Arrays.fill(regionRetryAfterGameTimes, Long.MIN_VALUE);
        }

        private int heightAt(int x, int z, int fallbackHeight) {
            return isCellValid(x, z) ? heights[cellIndex(x, z)] : fallbackHeight;
        }

        private int shadingHeightAt(int x, int z, int fallbackHeight) {
            return isCellValid(x, z) ? shadingHeight(x, z) : fallbackHeight;
        }

        private boolean isCellValid(int x, int z) {
            return x >= 0 && z >= 0 && x < TERRAIN_GRID_SIZE && z < TERRAIN_GRID_SIZE
                    && validCells[cellIndex(x, z)];
        }

        private int height(int x, int z) {
            return heights[cellIndex(x, z)];
        }

        private int shadingHeight(int x, int z) {
            return shadingHeights[cellIndex(x, z)];
        }

        private boolean hasVisibleLeaves(int x, int z) {
            return visibleLeaves.get(cellIndex(x, z));
        }

        private int terrainColor(int x, int z) {
            return terrainColors[cellIndex(x, z)];
        }

        private int waterTint(int x, int z) {
            return waterTints[cellIndex(x, z)];
        }

        private int cellIndex(int x, int z) {
            return x * TERRAIN_GRID_SIZE + z;
        }

        private void clearCell(int x, int z) {
            validCells[cellIndex(x, z)] = false;
        }

        private void setCell(int x, int z, int height, int shadingHeight, int terrainColor, int waterTint, boolean leaves) {
            int index = cellIndex(x, z);
            heights[index] = height;
            shadingHeights[index] = shadingHeight;
            terrainColors[index] = terrainColor;
            waterTints[index] = waterTint;
            visibleLeaves.set(index, leaves);
            validCells[index] = true;
        }

        private boolean isRegionReady(int regionIndex, long gameTime) {
            long retryAfter = regionRetryAfterGameTimes[regionIndex];
            if (retryAfter != Long.MIN_VALUE && gameTime < retryAfter) return false;
            long sampledAt = regionSampledAtGameTimes[regionIndex];
            return sampledAt == Long.MIN_VALUE || gameTime - sampledAt >= TERRAIN_REGION_STALE_TICKS;
        }

        private void sampleRegion(ClientLevel level, LevelChunk chunk, int regionIndex, long gameTime) {
            SampleRegion region = sampleRegionBounds(regionIndex);
            int minBuildHeight = level.getMinY();
            BlockPos.MutableBlockPos surfacePos = new BlockPos.MutableBlockPos();
            for (int pixelX = region.minX(); pixelX < region.maxX(); pixelX++) {
                for (int pixelZ = region.minZ(); pixelZ < region.maxZ(); pixelZ++) {
                    sampleCell(level, chunk, pixelX + 1, pixelZ + 1, minBuildHeight, surfacePos);
                }
            }
            regionSampledAtGameTimes[regionIndex] = gameTime;
            regionRetryAfterGameTimes[regionIndex] = Long.MIN_VALUE;
            dirtyRegions.set(regionIndex);

            if (regionIndex < CORE_SAMPLE_REGION_COUNT) {
                int regionX = regionIndex % SAMPLE_REGIONS_PER_AXIS;
                int regionZ = regionIndex / SAMPLE_REGIONS_PER_AXIS;
                if (regionX == 0) {
                    copyBorderToNeighbor(minX - TILE_BLOCK_SIZE, minZ,
                            CORE_SAMPLE_REGION_COUNT + SAMPLE_REGIONS_PER_AXIS + regionZ, gameTime);
                }
                if (regionX == SAMPLE_REGIONS_PER_AXIS - 1) {
                    copyBorderToNeighbor(minX + TILE_BLOCK_SIZE, minZ,
                            CORE_SAMPLE_REGION_COUNT + regionZ, gameTime);
                }
                if (regionZ == 0) {
                    copyBorderToNeighbor(minX, minZ - TILE_BLOCK_SIZE,
                            CORE_SAMPLE_REGION_COUNT + SAMPLE_REGIONS_PER_AXIS * 3 + regionX, gameTime);
                }
                if (regionZ == SAMPLE_REGIONS_PER_AXIS - 1) {
                    copyBorderToNeighbor(minX, minZ + TILE_BLOCK_SIZE,
                            CORE_SAMPLE_REGION_COUNT + SAMPLE_REGIONS_PER_AXIS * 2 + regionX, gameTime);
                }
            }
        }

        /** Shares freshly sampled edge columns so adjacent textures shade the same boundary. */
        private void copyBorderToNeighbor(int neighborMinX, int neighborMinZ, int regionIndex, long gameTime) {
            TerrainTile neighbor = tiles.get(new TileKey(neighborMinX, neighborMinZ));
            if (neighbor == null) return;
            SampleRegion border = sampleRegionBounds(regionIndex);
            for (int pixelX = border.minX(); pixelX < border.maxX(); pixelX++) {
                for (int pixelZ = border.minZ(); pixelZ < border.maxZ(); pixelZ++) {
                    int cellX = neighborMinX + pixelX - minX + 1;
                    int cellZ = neighborMinZ + pixelZ - minZ + 1;
                    if (isCellValid(cellX, cellZ)) {
                        neighbor.setCell(pixelX + 1, pixelZ + 1,
                                height(cellX, cellZ), shadingHeight(cellX, cellZ),
                                terrainColor(cellX, cellZ), waterTint(cellX, cellZ), hasVisibleLeaves(cellX, cellZ));
                    } else {
                        neighbor.clearCell(pixelX + 1, pixelZ + 1);
                    }
                }
            }
            neighbor.regionSampledAtGameTimes[regionIndex] = gameTime;
            neighbor.regionRetryAfterGameTimes[regionIndex] = Long.MIN_VALUE;
            neighbor.dirtyRegions.set(regionIndex);
        }

        @SuppressWarnings("deprecation")
        private void sampleCell(ClientLevel level,
                                LevelChunk chunk,
                                int cellX,
                                int cellZ,
                                int minBuildHeight,
                                BlockPos.MutableBlockPos surfacePos) {
            int sampleX = minX + cellX - 1;
            int sampleZ = minZ + cellZ - 1;

            int worldSurfaceHeight = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, sampleX, sampleZ) + 1;
            if (worldSurfaceHeight <= minBuildHeight) {
                clearCell(cellX, cellZ);
                return;
            }

            surfacePos.set(sampleX, worldSurfaceHeight - 1, sampleZ);
            BlockState surfaceState = chunk.getBlockState(surfacePos);
            boolean waterColumn = isWater(surfaceState);
            MapColor mapColor = surfaceState.getMapColor(level, surfacePos);
            boolean skippedVegetation = false;
            boolean hasGroundCover = false;
            while (!waterColumn && surfacePos.getY() > minBuildHeight) {
                boolean vegetation = isDecorativeVegetation(surfaceState);
                if (mapColor != MapColor.NONE && !vegetation) {
                    break;
                }
                skippedVegetation |= vegetation;
                hasGroundCover |= vegetation && mapColor == MapColor.PLANT && surfaceState.canBeReplaced();
                surfacePos.move(0, -1, 0);
                surfaceState = chunk.getBlockState(surfacePos);
                mapColor = surfaceState.getMapColor(level, surfacePos);
                waterColumn = isWater(surfaceState);
            }

            int surfaceHeight = surfacePos.getY() + 1;
            int terrainHeight = surfaceHeight;
            if (!waterColumn) {
                int noLeavesHeight = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sampleX, sampleZ) + 1;
                if (skippedVegetation) {
                    noLeavesHeight = Math.min(noLeavesHeight, surfaceHeight);
                }
                terrainHeight = dryTerrainHeight(
                        noLeavesHeight,
                        terrainHeight,
                        minBuildHeight);
            }
            int baseColor = mapColor == MapColor.NONE ? FALLBACK_COLOR : mapColor.col;
            boolean leaves = isLeaves(surfaceState);
            if (leaves) {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft == null) {
                    baseColor = 0xff000000 | unblendedBiomeColor(level, surfacePos, BiomeColors.FOLIAGE_COLOR_RESOLVER);
                } else {
                    LeafAppearance appearance = leafAppearances.computeIfAbsent(surfaceState,
                            state -> leafAppearance(minecraft, state));
                    var tintSource = appearance.tintIndex() < 0 ? null
                            : minecraft.getBlockColors().getTintSource(surfaceState, appearance.tintIndex());
                    int tint = tintSource == null ? -1 : tintSource.colorInWorld(surfaceState, level, surfacePos);
                    baseColor = tint == -1 ? appearance.color() : multiplyTint(appearance.color(), tint);
                }
                baseColor = shadeColor(baseColor, LEAF_COLOR_BRIGHTNESS);
            } else {
                baseColor = biomeTintedColor(level, surfacePos, mapColor, baseColor);
            }
            if (hasGroundCover && mapColor == MapColor.GRASS) {
                int foliageColor = biomeTintedColor(level, surfacePos, MapColor.PLANT, MapColor.PLANT.col);
                baseColor = blendOpaque(baseColor, foliageColor, GROUND_COVER_BLEND);
            }

            // Keep the visible surface color, but measure relief beneath trees and tall plants.
            if (!waterColumn && (terrainHeight != surfaceHeight || isTopographyVegetation(surfaceState))) {
                while (terrainHeight > minBuildHeight) {
                    surfacePos.setY(terrainHeight - 1);
                    BlockState candidate = chunk.getBlockState(surfacePos);
                    if (Heightmap.Types.MOTION_BLOCKING_NO_LEAVES.isOpaque().test(candidate)
                            && !isTopographyVegetation(candidate)) {
                        break;
                    }
                    terrainHeight--;
                }
            }

            int terrainColor = baseColor;
            int waterTint = NO_WATER_TINT;
            if (waterColumn) {
                BlockPos waterPos = new BlockPos(sampleX, surfaceHeight - 1, sampleZ);
                waterTint = unblendedBiomeColor(level, waterPos, BiomeColors.WATER_COLOR_RESOLVER);
            }
            if (waterColumn) {
                int y = surfaceHeight - 2;
                BlockState groundState = null;
                while (y >= minBuildHeight && groundState == null) {
                    int sectionMinY = SectionPos.sectionToBlockCoord(SectionPos.blockToSectionCoord(y));
                    int sectionIndex = chunk.getSectionIndex(y);
                    if (sectionIndex < 0
                            || sectionIndex >= chunk.getSectionsCount()
                            || !chunk.getSection(sectionIndex).maybeHas(BlueprintTerrainRenderer::blocksMotion)) {
                        y = sectionMinY - 1;
                        continue;
                    }

                    int scanMinY = Math.max(minBuildHeight, sectionMinY);
                    while (y >= scanMinY) {
                        surfacePos.set(sampleX, y, sampleZ);
                        BlockState candidate = chunk.getBlockState(surfacePos);
                        if (blocksMotion(candidate)) {
                            groundState = candidate;
                            break;
                        }
                        y--;
                    }
                }

                if (groundState != null) {
                    MapColor groundMapColor = groundState.getMapColor(level, surfacePos);
                    while (groundMapColor == MapColor.NONE && surfacePos.getY() > minBuildHeight) {
                        surfacePos.move(0, -1, 0);
                        groundState = chunk.getBlockState(surfacePos);
                        groundMapColor = groundState.getMapColor(level, surfacePos);
                    }
                    if (groundMapColor != MapColor.NONE) {
                        terrainColor = biomeTintedColor(level, surfacePos, groundMapColor, groundMapColor.col);
                        terrainHeight = surfacePos.getY() + 1;
                    } else {
                        terrainColor = FALLBACK_COLOR;
                    }
                }
            }

            // Canopy and trunk relief affects surface lighting; ground height still owns contours.
            int shadingHeight = !waterColumn && (leaves || isNaturalTrunk(surfaceState)) ? surfaceHeight : terrainHeight;
            setCell(cellX, cellZ, terrainHeight, shadingHeight, terrainColor, waterTint, leaves && !waterColumn);
        }

        private static int biomeTintedColor(ClientLevel level, BlockPos pos, MapColor mapColor, int baseColor) {
            if (mapColor == MapColor.GRASS) {
                return multiplyTint(baseColor,
                        unblendedBiomeColor(level, pos, BiomeColors.GRASS_COLOR_RESOLVER));
            }
            if (mapColor == MapColor.PLANT) {
                return multiplyTint(baseColor,
                        unblendedBiomeColor(level, pos, BiomeColors.FOLIAGE_COLOR_RESOLVER));
            }
            return 0xff000000 | (baseColor & 0x00ffffff);
        }

        private static int unblendedBiomeColor(ClientLevel level, BlockPos pos, ColorResolver resolver) {
            return resolver.getColor(level.getBiome(pos).value(), pos.getX(), pos.getZ());
        }
    }

    private static boolean blocksMotion(BlockState state) {
        return state.getBlock() != Blocks.COBWEB
                && state.getBlock() != Blocks.BAMBOO_SAPLING
                && state.isSolid();
    }
}
