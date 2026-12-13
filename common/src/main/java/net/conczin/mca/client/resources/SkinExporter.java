package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.render.RainbowColor;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class SkinExporter {
    public static final Identifier BLINK_FACE = MCA.locate("skins/face/normal/blink.png");

    public static boolean export(VillagerEntityMCA villager) {
        return export(villager, null);
    }

    public static boolean export(VillagerEntityMCA villager, String customName) {
        try {
            try (NativeImage base = createSkin(villager, "normal")) {
                Path exportDir = Minecraft.getInstance().gameDirectory.toPath().resolve("mca/exported_skins");
                Files.createDirectories(exportDir);
                
                Path destFile = getAvailableExportFile(exportDir, customName);
                base.writeToFile(destFile);
                
                var player = Minecraft.getInstance().player;
                if (player != null) {
                    var message = Component.translatable("chat.mca.skin_export_success", "mca/exported_skins/" + destFile.getFileName())
                            .withStyle(style -> style.withColor(ChatFormatting.GREEN))
                            .append(Component.literal(" "))
                            .append(Component.translatable("chat.mca.open_image")
                                    .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                                            .withUnderlined(true)
                                            .withClickEvent(new ClickEvent.OpenFile(destFile.toFile()))))
                            .append(Component.literal(" "))
                            .append(Component.translatable("chat.mca.open_folder")
                                    .withStyle(style -> style.withColor(ChatFormatting.GOLD)
                                            .withUnderlined(true)
                                            .withClickEvent(new ClickEvent.OpenFile(exportDir.toFile()))));
                    
                    player.sendSystemMessage(message);
                }
            }
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to export villager skin", e);
            var player = Minecraft.getInstance().player;
            if (player != null) {
                player.sendSystemMessage(Component.translatable("chat.mca.skin_export_failure", e.getMessage()).withStyle(ChatFormatting.RED));
            }
            return false;
        }
        return true;
    }

    public static NativeImage createSkin(VillagerLike<?> villager, String variant) {
        return createSkin(VillagerVisuals.capture(villager), variant);
    }

    public static NativeImage createSkin(VillagerVisuals visuals, String variant) {
        return createSkin(visuals, variant, visuals.eyes(), getHairColor(visuals));
    }

    /** Cached portraits must not freeze the rainbow colors of the frame that filled the cache. */
    public static NativeImage createCachedSkin(VillagerVisuals visuals, String variant) {
        return createSkin(visuals, variant, visuals.eyes().withStaticColors(), getStaticHairColor(visuals));
    }

    private static NativeImage createSkin(VillagerVisuals visuals, String variant,
                                          EyeTextureLayers.Appearance eyes, int hairColor) {
        List<SkinLayer> layers = new ArrayList<>();
        NativeImage base = null;
        boolean complete = false;
        try {
            addLayer(layers, getSkin(visuals), getSkinColor(visuals), LayerKind.NORMAL);
            addLayer(layers, eyes.texture(), 0xFFFFFFFF, LayerKind.FACE);
            addLayer(layers, getClothes(visuals, variant), 0xFFFFFFFF, LayerKind.NORMAL);
            VillagerAppearance.forEachHairLayer(visuals, identifier -> {
                Identifier texture = getLibraryOrResourceIdentifier(identifier);
                if (SkinCache.isLibraryIdentifier(identifier)) {
                    NativeImage hair = texture == null ? null : loadTexture(texture);
                    if (hair != null) layers.add(new SkinLayer(hair, hairColor, LayerKind.LIBRARY_HAIR));
                } else {
                    addLayer(layers, texture, hairColor, LayerKind.NORMAL);
                }
                String overlay = VillagerAppearance.hairOverlayIdentifier(identifier);
                if (overlay != null) {
                    addLayer(layers, Identifier.tryParse(overlay), 0xFFFFFFFF, LayerKind.NORMAL);
                }
            });

            int size = 64;
            for (SkinLayer layer : layers) {
                NativeImage image = layer.image();
                if (isSquareSkin(image)) {
                    size = Math.max(size, image.getWidth());
                }
            }
            base = new NativeImage(size, size, true);
            for (SkinLayer layer : layers) {
                switch (layer.kind()) {
                    case FACE -> compositeFace(base, layer.image(), eyes, visuals.tickCount());
                    case LIBRARY_HAIR -> compositeLibraryHair(base, layer.image(), layer.tint());
                    case NORMAL -> composite(base, layer.image(), layer.tint());
                }
            }
            complete = true;
            return base;
        } finally {
            for (SkinLayer layer : layers) {
                layer.image().close();
            }
            if (!complete && base != null) {
                base.close();
            }
        }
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

    private enum LayerKind { NORMAL, FACE, LIBRARY_HAIR }

    private record SkinLayer(NativeImage image, int tint, LayerKind kind) {}

    private static void addLayer(List<SkinLayer> layers, Identifier id, int tint, LayerKind kind) {
        if (id != null) {
            NativeImage image = loadTexture(id);
            if (image != null) {
                layers.add(new SkinLayer(image, tint, kind));
            }
        }
    }

    private static boolean isSquareSkin(NativeImage image) {
        return image.getWidth() == image.getHeight() && image.getWidth() % 64 == 0;
    }

    private static Path getAvailableExportFile(Path exportDir, String customName) throws IOException {
        String fileName;
        if (MCA.isBlankString(customName)) {
            fileName = "Exported_Skin";
        } else {
            fileName = customName.replaceAll("[^a-zA-Z0-9_\\-]", "_") + "_skin";
        }

        Set<String> existingFiles;
        try (Stream<Path> files = Files.list(exportDir)) {
            existingFiles = files
                    .map(path -> path.getFileName().toString())
                    .collect(Collectors.toSet());
        }

        String candidateName = fileName + ".png";
        for (int suffix = 2; existingFiles.contains(candidateName); suffix++) {
            candidateName = fileName + "_" + suffix + ".png";
        }
        return exportDir.resolve(candidateName);
    }

    public static Identifier getSkin(VillagerLike<?> villager) {
        Identifier customSkin = parseSkin(villager.getSkin());
        if (customSkin != null) {
            return customSkin;
        }
        Genetics genetics = villager.getGenetics();
        return geneticSkin(genetics.getGene(Genetics.SKIN), genetics.getGender().getDataName());
    }

    public static Identifier getSkin(VillagerVisuals visuals) {
        Identifier customSkin = parseSkin(visuals.skin());
        return customSkin != null ? customSkin : geneticSkin(visuals.skinGene(), visuals.genderDataName());
    }

    private static Identifier parseSkin(String storedSkin) {
        return MCA.isBlankString(storedSkin) ? null : Identifier.tryParse(storedSkin);
    }

    private static Identifier geneticSkin(float skinGene, String gender) {
        int skin = (int) Math.min(4, Math.max(0, skinGene * 5));
        return Identifier.fromNamespaceAndPath("mca", "skins/skin/" + gender + "/" + skin + ".png");
    }

    public static int getSkinColor(VillagerVisuals visuals) {
        int skinDye = visuals.skinDye();
        if (skinDye != 0xFF000000) {
            return skinDye;
        }
        float albinism = visuals.albinism() ? 0.1f : 1.0f;
        return ColorPalette.SKIN.getColor(
                visuals.melaninGene() * albinism,
                visuals.hemoglobinGene() * albinism,
                visuals.infectionProgress()
        );
    }

    public static Identifier getFace(VillagerVisuals visuals) {
        return visuals.eyes().texture();
    }

    public static Identifier getClothes(VillagerVisuals visuals) {
        return getClothes(visuals, "normal");
    }

    public static Identifier getClothes(VillagerVisuals visuals, String variant) {
        return resolveClothes(visuals.clothes(), visuals.burned() ? "burnt" : variant);
    }

    public static Identifier getClothes(VillagerLike<?> villager, String variant) {
        return resolveClothes(villager.getClothes(), variant);
    }

    private static Identifier resolveClothes(String identifier, String variant) {
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (SkinCache.isLibraryIdentifier(identifier)) {
            return SkinCache.resolveTextureIdentifier(identifier);
        }
        Identifier id = Identifier.tryParse(identifier);
        if (id == null) {
            return null;
        }
        Identifier variantId = Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath().replace("normal", variant));
        return Minecraft.getInstance().getResourceManager().getResource(variantId).isPresent() ? variantId : id;
    }

    public static int getHairColor(VillagerVisuals visuals) {
        if (visuals.rainbowHair()) {
            return RainbowColor.sheep(visuals.tickCount());
        }
        return getStaticHairColor(visuals);
    }

    private static int getStaticHairColor(VillagerVisuals visuals) {
        int hairDye = visuals.hairDye();
        if (hairDye != 0xFF000000) {
            return hairDye;
        }
        float albinism = visuals.albinism() ? 0.1f : 1.0f;
        return ColorPalette.HAIR.getColor(
                visuals.eumelaninGene() * albinism,
                visuals.pheomelaninGene() * albinism,
                0
        );
    }

    public static @Nullable BakedPlayerImage createBakedPlayerSkin(Identifier skinId, @Nullable Identifier clothesId,
                                                                    int skinColor, boolean slim, EyeTextureLayers.@Nullable Appearance facePaint) {
        try (NativeImage skin = loadBakeTexture(skinId);
             NativeImage clothes = clothesId == null ? null : loadBakeTexture(clothesId);
             NativeImage face = facePaint == null ? null : loadTexture(facePaint.texture())) {
            return clothesId != null && clothes == null ? null : bakePlayerSkin(skin, clothes, skinColor, slim, face, facePaint);
        }
    }

    static @Nullable BakedPlayerImage bakePlayerSkin(@Nullable NativeImage skin, @Nullable NativeImage clothes,
                                                      int skinColor, boolean slim, @Nullable NativeImage face,
                                                      EyeTextureLayers.@Nullable Appearance facePaint) {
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
                compositeFace(result, face, facePaint, 0.0F);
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

    private static @Nullable NativeImage loadBakeTexture(Identifier id) {
        return SkinCache.isLibraryIdentifier(id.toString())
                ? SkinCache.copyRegisteredImage(id) : loadTexture(id);
    }

    public static NativeImage loadTexture(Identifier id) {
        if (id.getNamespace().equals("immersive_library")) {
            Identifier registered = SkinCache.resolveTextureIdentifier(id.toString());
            return registered == null || !registered.getNamespace().equals("immersive_library")
                    ? null : SkinCache.copyRegisteredImage(registered);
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

    public static Identifier getLibraryOrResourceIdentifier(String identifier) {
        return SkinCache.resolveTextureIdentifier(identifier);
    }

    static void compositeFace(NativeImage base, NativeImage face, EyeTextureLayers.Appearance eyes, float time) {
        if (eyes.definition() == null || EyeTextureLayers.BLINK_TEXTURE.equals(eyes.style())) {
            composite(base, face, 0xFFFFFFFF);
            return;
        }
        if (eyes.height() == 0) {
            compositeFacePixels(base, face, eyes, time);
        } else {
            try (NativeImage shifted = EyeTextureLayers.translate(face, eyes.height())) {
                compositeFacePixels(base, shifted, eyes, time);
            }
        }
    }

    private static void compositeFacePixels(NativeImage base, NativeImage face, EyeTextureLayers.Appearance eyes, float time) {
        EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(face);
        int splitX = bounds.minX() + bounds.width() / 2;
        EyeDefinition.Tones right = eyes.tones(time, false);
        EyeDefinition.Tones left = eyes.heterochromia() ? eyes.tones(time, true) : right;
        boolean scaled = isSquareSkin(base) && isSquareSkin(face);
        int width = scaled ? base.getWidth() : Math.min(base.getWidth(), face.getWidth());
        int height = scaled ? base.getHeight() : Math.min(base.getHeight(), face.getHeight());
        for (int x = 0; x < width; x++) {
            int sourceX = scaled ? x * face.getWidth() / width : x;
            EyeDefinition.Tones tones = sourceX >= splitX ? left : right;
            for (int y = 0; y < height; y++) {
                int sourceY = scaled ? y * face.getHeight() / height : y;
                EyeTextureLayers.DecodedPixel decoded = EyeTextureLayers.decodePixel(face.getPixel(sourceX, sourceY));
                if (decoded == null) {
                    continue;
                }
                int tint = decoded.kind() == EyeTextureLayers.PixelKind.FIXED ? 0xFFFFFFFF : switch (decoded.tone()) {
                    case SHADOW -> tones.shadow();
                    case PRIMARY -> tones.primary();
                    case HIGHLIGHT -> tones.highlight();
                };
                compositePixel(base, x, y, decoded.pixel(), tint);
            }
        }
    }

    public static void composite(NativeImage base, Identifier layerId, int tintColor) {
        if (layerId == null) {
            return;
        }
        NativeImage overlay = loadTexture(layerId);
        if (overlay == null) {
            return;
        }
        
        try {
            composite(base, overlay, tintColor);
        } finally {
            overlay.close();
        }
    }

    static void composite(NativeImage base, NativeImage overlay, int tintColor) {
        boolean scaled = isSquareSkin(base) && isSquareSkin(overlay);
        int width = scaled ? base.getWidth() : Math.min(base.getWidth(), overlay.getWidth());
        int height = scaled ? base.getHeight() : Math.min(base.getHeight(), overlay.getHeight());
        for (int x = 0; x < width; x++) {
            int sourceX = scaled ? x * overlay.getWidth() / width : x;
            for (int y = 0; y < height; y++) {
                int sourceY = scaled ? y * overlay.getHeight() / height : y;
                compositePixel(base, x, y, overlay.getPixel(sourceX, sourceY), tintColor);
            }
        }
    }

    public static void compositePixel(NativeImage base, int x, int y, int overPixel, int tintColor) {
        int tr = ARGB.red(tintColor);
        int tg = ARGB.green(tintColor);
        int tb = ARGB.blue(tintColor);
        int ta = ARGB.alpha(tintColor);
        int overAlpha = ARGB.alpha(overPixel);
        if (overAlpha == 0) {
            return;
        }

        int overR = (ARGB.red(overPixel) * tr) / 255;
        int overG = (ARGB.green(overPixel) * tg) / 255;
        int overB = (ARGB.blue(overPixel) * tb) / 255;
        int overA = (overAlpha * ta) / 255;

        if (overA == 0) {
            return;
        } else if (overA == 255) {
            base.setPixel(x, y, ARGB.color(255, overR, overG, overB));
        } else {
            int basePixel = base.getPixel(x, y);
            int baseAlpha = ARGB.alpha(basePixel);
            int baseR = ARGB.red(basePixel);
            int baseG = ARGB.green(basePixel);
            int baseB = ARGB.blue(basePixel);

            int outAlpha = overA + (baseAlpha * (255 - overA)) / 255;
            if (outAlpha > 0) {
                int outR = (overR * overA + baseR * baseAlpha * (255 - overA) / 255) / outAlpha;
                int outG = (overG * overA + baseG * baseAlpha * (255 - overA) / 255) / outAlpha;
                int outB = (overB * overA + baseB * baseAlpha * (255 - overA) / 255) / outAlpha;
                base.setPixel(x, y, ARGB.color(outAlpha, outR, outG, outB));
            }
        }
    }
}
