package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.DyeColor;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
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
        NativeImage base = new NativeImage(64, 64, true);
        boolean completed = false;
        try {
            composite(base, getSkin(villager), getSkinColor(villager));
            compositeFace(base, getFace(villager), villager);
            composite(base, getClothes(villager, clothesVariant), 0xFFFFFFFF);
            compositeHair(base, villager);
            completed = true;
            return base;
        } finally {
            if (!completed) {
                base.close();
            }
        }
    }

    public static ResourceLocation getSkin(VillagerLike<?> villager) {
        if (!MCA.isBlankString(villager.getSkin())) {
            ResourceLocation skin = ResourceLocation.tryParse(villager.getSkin());
            if (skin != null) {
                return skin;
            }
        }
        int skin = (int) Math.min(4, Math.max(0, villager.getGenetics().getGene(Genetics.SKIN) * 5));
        return ResourceLocation.fromNamespaceAndPath("mca", "skins/skin/" + villager.getGenetics().getGender().getDataName() + "/" + skin + ".png");
    }

    public static int getSkinColor(VillagerLike<?> villager) {
        int skinDye = villager.getSkinDye();
        if (skinDye != 0xFF000000) {
            return skinDye;
        }
        float albinism = villager.getTraits().hasTrait(Traits.ALBINISM) ? 0.1f : 1.0f;
        return ColorPalette.SKIN.getColor(
                villager.getGenetics().getGene(Genetics.MELANIN) * albinism,
                villager.getGenetics().getGene(Genetics.HEMOGLOBIN) * albinism,
                villager.getInfectionProgress()
        );
    }

    public static ResourceLocation getFace(VillagerLike<?> villager) {
        return ClientAppearanceCatalog.resolveEye(villager.getEyeTexture(), villager.getGenetics().getGender());
    }

    public static ResourceLocation getClothes(VillagerLike<?> villager) {
        return getClothes(villager, "normal");
    }

    public static ResourceLocation getClothes(VillagerLike<?> villager, String variant) {
        String identifier = villager.getClothes();
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (SkinCache.isLibraryIdentifier(identifier)) {
            return SkinCache.resolveTextureIdentifier(identifier);
        }
        ResourceLocation id = ResourceLocation.tryParse(identifier);
        if (id == null) {
            return null;
        }
        ResourceLocation variantId = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), id.getPath().replace("normal", variant));
        return Minecraft.getInstance().getResourceManager().getResource(variantId).isPresent() ? variantId : id;
    }

    public static int getHairColor(VillagerLike<?> villager) {
        if (villager.getTraits().hasTrait(Traits.RAINBOW)) {
            return getRainbow(villager, 0);
        }

        int hairDye = villager.getHairDye();
        if (hairDye != 0xFF000000) {
            return hairDye;
        }
        float albinism = villager.getTraits().hasTrait(Traits.ALBINISM) ? 0.1f : 1.0f;
        return ColorPalette.HAIR.getColor(
                villager.getGenetics().getGene(Genetics.EUMELANIN) * albinism,
                villager.getGenetics().getGene(Genetics.PHEOMELANIN) * albinism,
                0
        );
    }

    private static ResourceLocation getLibraryOrResourceIdentifier(String identifier) {
        return SkinCache.resolveTextureIdentifier(identifier);
    }

    private static ResourceLocation getOverlayIdentifier(String identifier) {
        if (SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(identifier);
        if (id == null) {
            return null;
        }
        ResourceLocation overlay = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), id.getPath().replace(".png", "_overlay.png"));
        return Minecraft.getInstance().getResourceManager().getResource(overlay).isPresent() ? overlay : null;
    }

    private static void compositeHair(NativeImage base, VillagerLike<?> villager) {
        int hairColor = getHairColor(villager);
        boolean renderedLayeredHair = false;
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            String identifier = villager.getLayeredHair(category);
            if (MCA.isBlankString(identifier)) {
                continue;
            }
            renderedLayeredHair = true;
            compositeHairLayer(base, identifier, hairColor);
        }

        if (!renderedLayeredHair && !MCA.isBlankString(villager.getHair())) {
            compositeHairLayer(base, villager.getHair(), hairColor);
        }
    }

    private static void compositeHairLayer(NativeImage base, String identifier, int hairColor) {
        composite(base, getLibraryOrResourceIdentifier(identifier), hairColor);
        composite(base, getOverlayIdentifier(identifier), 0xFFFFFFFF);
    }

    public static NativeImage loadTexture(ResourceLocation id) {
        if (id.getNamespace().equals("immersive_library")) {
            try {
                int contentId = Integer.parseInt(id.getPath());
                File file = new File("immersive_library/" + contentId + ".png");
                if (file.exists()) {
                    try (InputStream stream = new FileInputStream(file)) {
                        return NativeImage.read(stream);
                    }
                }
            } catch (Exception e) {
                // ignore
            }
        }
        try {
            var resource = Minecraft.getInstance().getResourceManager().getResource(id);
            if (resource.isPresent()) {
                try (InputStream stream = resource.get().open()) {
                    return NativeImage.read(stream);
                }
            }
        } catch (Exception e) {
            // ignore
        }
        return null;
    }

    public static void composite(NativeImage base, ResourceLocation layerId, int tintColor) {
        if (layerId == null) return;
        NativeImage overlay = loadTexture(layerId);
        if (overlay == null) return;
        
        try {
            int width = Math.min(base.getWidth(), overlay.getWidth());
            int height = Math.min(base.getHeight(), overlay.getHeight());

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int overPixel = overlay.getPixelRGBA(x, y);
                    compositePixel(base, x, y, overPixel, tintColor);
                }
            }
        } finally {
            overlay.close();
        }
    }

    public static void compositeFace(NativeImage base, ResourceLocation faceId, VillagerLike<?> villager) {
        EyeDefinition definition = ClientAppearanceCatalog.eyeDefinition(faceId);
        if (definition == null) {
            composite(base, faceId, 0xFFFFFFFF);
            return;
        }

        NativeImage face = loadTexture(faceId);
        if (face == null) {
            return;
        }

        try {
            int height = EyeTextureLayers.effectiveHeight(faceId, definition, villager);
            compositeFace(base, face, definition, villager, height);
        } finally {
            face.close();
        }
    }

    static void compositeFace(NativeImage base, NativeImage face, EyeDefinition definition, VillagerLike<?> villager, int height) {
        if (height == 0) {
            compositeFacePixels(base, face, definition, villager);
        } else {
            try (NativeImage shifted = EyeTextureLayers.translate(face, height)) {
                compositeFacePixels(base, shifted, definition, villager);
            }
        }
    }

    private static void compositeFacePixels(NativeImage base, NativeImage face, EyeDefinition definition, VillagerLike<?> villager) {
        EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(face);
        int splitX = bounds.minX() + bounds.width() / 2;
        boolean heterochromia = villager.getTraits().hasTrait(Traits.HETEROCHROMIA);
        EyeDefinition.Tones rightTones = EyeTextureLayers.resolveTones(definition, villager, false, 0.0F);
        EyeDefinition.Tones leftTones = heterochromia ? EyeTextureLayers.resolveTones(definition, villager, true, 0.0F) : rightTones;
        int faceScale = EyeTextureLayers.skinScale(face);
        int baseScale = EyeTextureLayers.skinScale(base);
        boolean scaled = faceScale > 0 && baseScale > 0 && faceScale != baseScale;
        int width = scaled ? base.getWidth() : Math.min(base.getWidth(), face.getWidth());
        int height = scaled ? base.getHeight() : Math.min(base.getHeight(), face.getHeight());

        for (int x = 0; x < width; x++) {
            int sourceX = scaled ? x * faceScale / baseScale : x;
            EyeDefinition.Tones tones = heterochromia && sourceX >= splitX ? leftTones : rightTones;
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

    private static int getRainbow(VillagerLike<?> villager, int offset) {
        int ticks = Math.abs(villager.asEntity().tickCount) + offset;
        int block = ticks / 25 + villager.asEntity().getId();
        int count = DyeColor.values().length;
        int first = block % count;
        int second = (block + 1) % count;
        float mix = (float) (ticks % 25) / 25.0F;
        return FastColor.ARGB32.lerp(mix, Sheep.getColor(DyeColor.byId(first)), Sheep.getColor(DyeColor.byId(second)));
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
