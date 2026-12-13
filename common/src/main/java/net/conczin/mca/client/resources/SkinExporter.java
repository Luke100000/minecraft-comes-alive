package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.EyeDefinition;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Map;

public class SkinExporter {
    public static boolean export(VillagerEntityMCA villager) {
        return export(villager, null);
    }

    public static boolean export(VillagerEntityMCA villager, String customName) {
        try {
            try (NativeImage base = createSkin(villager, "normal")) {
                File exportDir = new File(Minecraft.getInstance().gameDirectory, "mca/exported_skins");
                if (!exportDir.exists()) {
                    exportDir.mkdirs();
                }
                
                File destFile = getAvailableExportFile(exportDir, customName);
                base.writeToFile(destFile.toPath());
                
                // 6. Notify player with chat message
                var player = Minecraft.getInstance().player;
                if (player != null) {
                    var message = Component.translatable("chat.mca.skin_export_success", "mca/exported_skins/" + destFile.getName())
                            .withStyle(style -> style.withColor(ChatFormatting.GREEN))
                            .append(Component.literal(" "))
                            .append(Component.translatable("chat.mca.open_image")
                                    .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                                            .withUnderlined(true)
                                            .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, destFile.getAbsolutePath()))))
                            .append(Component.literal(" "))
                            .append(Component.translatable("chat.mca.open_folder")
                                    .withStyle(style -> style.withColor(ChatFormatting.GOLD)
                                            .withUnderlined(true)
                                            .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, exportDir.getAbsolutePath()))));
                    
                    player.sendSystemMessage(message);
                    
                    // Close the MCA editor screen
                    Minecraft.getInstance().setScreen(null);
                }
                return true;
            }
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to export villager skin", e);
            var player = Minecraft.getInstance().player;
            if (player != null) {
                player.sendSystemMessage(Component.translatable("chat.mca.skin_export_failure", e.getMessage()).withStyle(ChatFormatting.RED));
            }
            return false;
        }
    }

    public static NativeImage createSkin(VillagerLike<?> villager, String clothesVariant) {
        return createSkin(villager, clothesVariant, VillagerAppearance.skinTexture(villager),
                VillagerAppearance.skinColor(villager), VillagerAppearance.hairColor(villager, villager.asEntity(), 0.0F), false);
    }

    /** Cached portraits use the stable tints from the key, independent of the current animation frame. */
    public static NativeImage createCachedSkin(VillagerLike<?> villager, String clothesVariant, ResourceLocation skin,
                                               int skinColor, int hairColor) {
        return createSkin(villager, clothesVariant, skin, skinColor, hairColor, true);
    }

    private static NativeImage createSkin(VillagerLike<?> villager, String clothesVariant, ResourceLocation skin,
                                          int skinColor, int hairColor, boolean staticColors) {
        NativeImage base = new NativeImage(64, 64, true);
        boolean completed = false;
        try {
            composite(base, skin, skinColor);
            compositeFace(base, EyeTextureLayers.resolveTexture(villager), villager, staticColors);
            composite(base, VillagerAppearance.clothingTexture(villager.getClothes(), clothesVariant), 0xFFFFFFFF);
            compositeHair(base, villager, hairColor);
            completed = true;
            return base;
        } finally {
            if (!completed) {
                base.close();
            }
        }
    }

    private static void compositeHair(NativeImage base, VillagerLike<?> villager, int hairColor) {
        VillagerAppearance.forEachHairLayer(villager, identifier -> {
            ResourceLocation texture = SkinCache.resolveTextureIdentifier(identifier);
            if (SkinCache.isLibraryIdentifier(identifier)) {
                if (texture != null) {
                    try (NativeImage hair = loadTexture(texture)) {
                        if (hair != null) compositeLibraryHair(base, hair, hairColor);
                    }
                }
                return;
            }
            composite(base, texture, hairColor);
            String overlay = VillagerAppearance.hairOverlayIdentifier(identifier);
            if (overlay != null) {
                composite(base, ResourceLocation.tryParse(overlay), 0xFFFFFFFF);
            }
        });
    }

    static void compositeLibraryHair(NativeImage base, NativeImage hair, int color) {
        HairTextureLayers layers = HairTextureLayers.split(hair);
        if (layers.tinted() == hair || layers.fixed() == hair) {
            composite(base, hair, layers.tinted() == hair ? color : 0xFFFFFFFF);
        } else {
            try (NativeImage tinted = layers.tinted(); NativeImage fixed = layers.fixed()) {
                composite(base, tinted, color);
                composite(base, fixed, 0xFFFFFFFF);
            }
        }
    }

    public static NativeImage loadTexture(ResourceLocation id) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return null;
        if (id.getNamespace().equals("immersive_library")) {
            if (client.isSameThread()) {
                NativeImage registered = SkinCache.copyRegisteredImage(client, id);
                if (registered != null) return registered;
            }
            Integer content = SkinCache.getContentId(id.toString());
            if (content == null) return null;
            File file = new File("immersive_library", content + ".png");
            if (!file.isFile()) return null;
            try (InputStream stream = Files.newInputStream(file.toPath())) {
                return NativeImage.read(stream);
            } catch (IOException | RuntimeException e) {
                MCA.LOGGER.debug("Unable to read library texture {}", id, e);
                return null;
            }
        }
        try {
            var resource = client.getResourceManager().getResource(id);
            if (resource.isEmpty()) return null;
            try (InputStream stream = resource.get().open()) {
                return NativeImage.read(stream);
            }
        } catch (IOException | RuntimeException e) {
            MCA.LOGGER.debug("Unable to read texture {}", id, e);
            return null;
        }
    }

    public static void composite(NativeImage base, ResourceLocation layerId, int tintColor) {
        if (layerId == null) return;
        try (NativeImage overlay = loadTexture(layerId)) {
            if (overlay != null) {
                composite(base, overlay, tintColor);
            }
        }
    }

    private static void composite(NativeImage base, NativeImage overlay, int tintColor) {
        int sourceScale = EyeTextureLayers.skinScale(overlay);
        int targetScale = EyeTextureLayers.skinScale(base);
        boolean scaled = sourceScale > 0 && targetScale > 0 && sourceScale != targetScale;
        int width = scaled ? base.getWidth() : Math.min(base.getWidth(), overlay.getWidth());
        int height = scaled ? base.getHeight() : Math.min(base.getHeight(), overlay.getHeight());
        for (int x = 0; x < width; x++) {
            int sourceX = scaled ? x * sourceScale / targetScale : x;
            for (int y = 0; y < height; y++) {
                int sourceY = scaled ? y * sourceScale / targetScale : y;
                compositePixel(base, x, y, overlay.getPixelRGBA(sourceX, sourceY), tintColor);
            }
        }
    }

    public static @Nullable BakedPlayerImage createBakedPlayerSkin(ResourceLocation skinId, @Nullable ResourceLocation clothesId,
                                                                    int skinColor, boolean slim, @Nullable FacePaint facePaint) {
        try (NativeImage skin = loadBakeTexture(skinId);
             NativeImage clothes = clothesId == null ? null : loadBakeTexture(clothesId);
             NativeImage face = facePaint == null ? null : loadTexture(facePaint.texture())) {
            return clothesId != null && clothes == null ? null : bakePlayerSkin(skin, clothes, skinColor, slim, face, facePaint);
        }
    }

    static @Nullable BakedPlayerImage bakePlayerSkin(@Nullable NativeImage skin, @Nullable NativeImage clothes,
                                                      int skinColor, boolean slim, @Nullable NativeImage face,
                                                      @Nullable FacePaint facePaint) {
        if (skin == null || EyeTextureLayers.skinScale(skin) == 0
                || (clothes != null && EyeTextureLayers.skinScale(clothes) == 0)) {
            return null;
        }
        boolean hasFace = facePaint != null && face != null && EyeTextureLayers.skinScale(face) > 0;
        int size = skin.getWidth();
        if (clothes != null) {
            size = Math.max(size, clothes.getWidth());
        }
        if (hasFace) {
            size = Math.max(size, face.getWidth());
        }
        NativeImage result = new NativeImage(size, size, true);
        boolean complete = false;
        try {
            composite(result, skin, skinColor);
            if (hasFace) {
                paintFace(result, face, facePaint);
            }
            if (clothes != null) {
                composite(result, clothes, 0xFFFFFFFF);
            }
            if (slim) {
                SkinPorter.convertDefaultToSlim(result);
            }
            complete = true;
            return new BakedPlayerImage(result, hasFace);
        } finally {
            if (!complete) {
                result.close();
            }
        }
    }

    public record BakedPlayerImage(NativeImage pixels, boolean hasFace) {
    }

    private static @Nullable NativeImage loadBakeTexture(ResourceLocation id) {
        return SkinCache.isLibraryIdentifier(id.toString())
                ? SkinCache.copyRegisteredImage(Minecraft.getInstance(), id) : loadTexture(id);
    }

    private static void compositeFace(NativeImage base, ResourceLocation faceId, VillagerLike<?> villager, boolean staticColors) {
        if (faceId == null) {
            return;
        }
        FacePaint paint = getFacePaint(faceId, villager, staticColors);
        try (NativeImage face = loadTexture(paint.texture())) {
            if (face != null) {
                paintFace(base, face, paint);
            }
        }
    }

    public static FacePaint getStaticFacePaint(VillagerLike<?> villager) {
        return getStaticFacePaint(EyeTextureLayers.resolveTexture(villager), villager);
    }

    static FacePaint getStaticFacePaint(ResourceLocation texture, VillagerLike<?> villager) {
        return getFacePaint(texture, villager, true);
    }

    private static FacePaint getFacePaint(ResourceLocation style, VillagerLike<?> villager, boolean staticColors) {
        EyeDefinition definition = ClientAppearanceCatalog.eyeDefinition(style);
        ResourceLocation texture = EyeTextureLayers.openEyeImage(style, villager);
        int height = EyeTextureLayers.effectiveHeight(texture, definition, villager);
        return getFacePaint(texture, definition, villager, height, staticColors);
    }

    private static FacePaint getFacePaint(ResourceLocation texture, @Nullable EyeDefinition definition,
                                         VillagerLike<?> villager, int height, boolean staticColors) {
        if (definition == null) {
            return new FacePaint(texture, height, null, null);
        }
        EyeDefinition.Tones right = resolveFaceTones(definition, villager, false, staticColors);
        EyeDefinition.Tones left = villager.getTraits().hasTrait(Traits.HETEROCHROMIA)
                ? resolveFaceTones(definition, villager, true, staticColors) : right;
        return new FacePaint(texture, height, right, left);
    }

    private static EyeDefinition.Tones resolveFaceTones(EyeDefinition definition, VillagerLike<?> villager,
                                                         boolean left, boolean staticColors) {
        int color = staticColors ? EyeTextureLayers.getStaticEyeColor(villager, left)
                : EyeTextureLayers.getBaseEyeColor(villager, left, 0.0F);
        return EyeTextureLayers.resolveTones(definition, color, villager.getGenetics().getGene(Genetics.EYE_BRIGHTNESS));
    }

    public record FacePaint(ResourceLocation texture, int height, @Nullable EyeDefinition.Tones right,
                            @Nullable EyeDefinition.Tones left) {
    }

    static void compositeFace(NativeImage base, NativeImage face, EyeDefinition definition, VillagerLike<?> villager, int height) {
        paintFace(base, face, getFacePaint(definition.id(), definition, villager, height, false));
    }

    private static void paintFace(NativeImage base, NativeImage face, FacePaint paint) {
        if (paint.right() == null) {
            composite(base, face, 0xFFFFFFFF);
        } else if (paint.height() == 0) {
            compositeFacePixels(base, face, paint.right(), paint.left());
        } else {
            try (NativeImage shifted = EyeTextureLayers.translate(face, paint.height())) {
                compositeFacePixels(base, shifted, paint.right(), paint.left());
            }
        }
    }

    private static void compositeFacePixels(NativeImage base, NativeImage face, EyeDefinition.Tones rightTones, EyeDefinition.Tones leftTones) {
        EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(face);
        int splitX = bounds.minX() + bounds.width() / 2;
        int faceScale = EyeTextureLayers.skinScale(face);
        int baseScale = EyeTextureLayers.skinScale(base);
        boolean scaled = faceScale > 0 && baseScale > 0 && faceScale != baseScale;
        int width = scaled ? base.getWidth() : Math.min(base.getWidth(), face.getWidth());
        int height = scaled ? base.getHeight() : Math.min(base.getHeight(), face.getHeight());

        for (int x = 0; x < width; x++) {
            int sourceX = scaled ? x * faceScale / baseScale : x;
            EyeDefinition.Tones tones = sourceX >= splitX ? leftTones : rightTones;
            for (int y = 0; y < height; y++) {
                int sourceY = scaled ? y * faceScale / baseScale : y;
                EyeTextureLayers.DecodedPixel decoded = EyeTextureLayers.decodePixel(face.getPixelRGBA(sourceX, sourceY));
                if (decoded == null) {
                    continue;
                }
                int tint = decoded.kind() == EyeTextureLayers.PixelKind.FIXED
                        ? 0xFFFFFFFF
                        : toneColor(tones, decoded.tone());
                compositePixel(base, x, y, decoded.pixel(), tint);
            }
        }
    }

    private static int toneColor(EyeDefinition.Tones tones, EyeTextureLayers.Tone tone) {
        return switch (tone) {
            case SHADOW -> tones.shadow();
            case PRIMARY -> tones.primary();
            case HIGHLIGHT -> tones.highlight();
        };
    }

    /** Combine the front of the head and hat, then enlarge each pixel for the map icon. */
    public static NativeImage createFaceIcon(NativeImage skin) {
        try (NativeImage face = new NativeImage(8, 8, true)) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    face.setPixelRGBA(x, y, skin.getPixelRGBA(8 + x, 8 + y));
                    compositePixel(face, x, y, skin.getPixelRGBA(40 + x, 8 + y), 0xFFFFFFFF);
                }
            }

            NativeImage icon = new NativeImage(24, 24, true);
            for (int y = 0; y < 24; y++) {
                for (int x = 0; x < 24; x++) {
                    icon.setPixelRGBA(x, y, face.getPixelRGBA(x / 3, y / 3));
                }
            }
            return icon;
        }
    }

    public static void compositePixel(NativeImage base, int x, int y, int overPixel, int tintColor) {
        int tintedPixel = EyeTextureLayers.multiplyPixel(overPixel, tintColor);
        int overAlpha = (tintedPixel >> 24) & 0xFF;
        if (overAlpha == 0) return;
        int overR = tintedPixel & 0xFF;
        int overG = (tintedPixel >> 8) & 0xFF;
        int overB = (tintedPixel >> 16) & 0xFF;

        if (overAlpha == 255) {
            base.setPixelRGBA(x, y, 0xFF000000 | (overB << 16) | (overG << 8) | overR);
        } else {
            int basePixel = base.getPixelRGBA(x, y);
            int baseAlpha = (basePixel >> 24) & 0xFF;
            int baseR = basePixel & 0xFF;
            int baseG = (basePixel >> 8) & 0xFF;
            int baseB = (basePixel >> 16) & 0xFF;
            
            int outAlpha = overAlpha + (baseAlpha * (255 - overAlpha)) / 255;
            if (outAlpha > 0) {
                int outR = (overR * overAlpha + baseR * baseAlpha * (255 - overAlpha) / 255) / outAlpha;
                int outG = (overG * overAlpha + baseG * baseAlpha * (255 - overAlpha) / 255) / outAlpha;
                int outB = (overB * overAlpha + baseB * baseAlpha * (255 - overAlpha) / 255) / outAlpha;
                base.setPixelRGBA(x, y, (outAlpha << 24) | (outB << 16) | (outG << 8) | outR);
            }
        }
    }

    private static File getAvailableExportFile(File exportDir, String customName) {
        String fileName;
        if (MCA.isBlankString(customName)) {
            fileName = "Exported_Skin";
        } else {
            fileName = customName.replaceAll("[^a-zA-Z0-9_\\-]", "_") + "_skin";
        }

        File candidateFile = new File(exportDir, fileName + ".png");
        for (int suffix = 2; candidateFile.exists(); suffix++) {
            candidateFile = new File(exportDir, fileName + "_" + suffix + ".png");
        }
        return candidateFile;
    }
}
