package net.conczin.mca.resources;

import com.google.gson.JsonParser;
import net.conczin.mca.Config;
import net.conczin.mca.NativeConfigDefaultsExtension;
import net.conczin.mca.config.ConfigScope;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.SimpleReloadInstance;
import net.minecraft.util.Unit;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class EyeCatalogValidationTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void newlyOpenedWorldCanUseEyesWithAReplacementResourceManager(@TempDir Path packs) throws Exception {
        var eye = ResourceLocation.parse("pack:skins/face/custom.png");
        var root = packs.resolve("eyes");
        try (var creation = eyePack(root, eye);
             var running = eyePack(root, eye)) {
            SimpleReloadInstance.create(creation, List.of(EyeCatalog.reloadListener()), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();

            assertEquals(List.of(eye), EyeSelection.idsForEditor(
                    EyeCatalog.forResources(running).effectiveDefinitions(), Gender.UNASSIGNED));
        }
    }

    @Test
    void worldServerEyePolicyIsReadAfterResourceReload(@TempDir Path packs) throws Exception {
        var disabled = ResourceLocation.parse("pack:skins/face/disabled.png");
        var enabled = ResourceLocation.parse("pack:skins/face/enabled.png");
        var previous = Config.SERVER.disabledEyeTextures.get();
        ModConfigSpec.ConfigValue<?> nativeValue = NativeConfigDefaultsExtension.spec(ConfigScope.SERVER)
                .getValues().get(Config.SERVER.disabledEyeTextures.getPath());
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(
                pack(packs, "[\"" + disabled + "\",\"" + enabled + "\"]")))) {
            Config.SERVER.disabledEyeTextures.set(List.of());
            nativeValue.clearCache();
            SimpleReloadInstance.create(manager, List.of(EyeCatalog.reloadListener()), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();

            Config.SERVER.disabledEyeTextures.set(List.of(disabled.toString()));
            nativeValue.clearCache();
            assertFalse(EyeCatalog.forResources(manager).contains(disabled));
            assertTrue(EyeCatalog.forResources(manager).contains(enabled));
        } finally {
            Config.SERVER.disabledEyeTextures.set(previous);
            nativeValue.clearCache();
        }
    }

    @Test
    void anUnacceptedReloadDoesNotReplaceTheRunningManagersEyes(@TempDir Path packs) throws Exception {
        var original = ResourceLocation.parse("pack:skins/face/original.png");
        var replacement = ResourceLocation.parse("pack:skins/face/replacement.png");
        try (var running = eyePack(packs.resolve("running"), original);
             var candidate = eyePack(packs.resolve("candidate"), replacement)) {
            var listener = EyeCatalog.reloadListener();
            SimpleReloadInstance.create(running, List.of(listener), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();
            SimpleReloadInstance.create(candidate, List.of(listener), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();

            assertEquals(List.of(original), List.copyOf(EyeCatalog.forResources(running).effectiveDefinitions().keySet()));
            assertEquals(List.of(replacement), List.copyOf(EyeCatalog.forResources(candidate).effectiveDefinitions().keySet()));
        }
    }

    private static MultiPackResourceManager eyePack(Path root, ResourceLocation eye) throws Exception {
        return new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack(root, "[\"" + eye + "\"]")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"replace\":true}",
            "{\"replace\":true,\"textures\":{}}",
            "{\"replace\":true,\"textures\":[{\"id\":\"pack:skins/face/custom.png\",\"chance\":{}}]}",
            "{\"replace\":true,\"textures\":[\"pack:wrong/path.png\"]}",
            "{\"replace\":true,\"textures\":[{\"id\":null}]}"
    })
    void malformedReplacementKeepsLowerPriorityEyes(String replacement, @TempDir Path packs) throws Exception {
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(
                pack(packs.resolve("base"), "[\"pack:skins/face/base.png\"]"),
                pack(packs.resolve("override"), replacement)))) {
            SimpleReloadInstance.create(manager, List.of(EyeCatalog.reloadListener()), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();
            assertEquals(List.of(ResourceLocation.parse("pack:skins/face/base.png")),
                    List.copyOf(EyeCatalog.forResources(manager).effectiveDefinitions().keySet()));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', textBlock = """
            ["pack:skins/face/new.png"]; pack:skins/face/new.png
            ["pack:wrong/path.png","pack:skins/face/new.png"]; pack:skins/face/new.png
            []; mca:skins/face/normal/0.png
            """)
    void aValidReplacementStillReplacesTheLowerPriorityCollection(String textures, String expected, @TempDir Path packs) throws Exception {
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(
                pack(packs.resolve("base"), "[\"pack:skins/face/base.png\"]"),
                pack(packs.resolve("override"), "{\"replace\":true,\"textures\":" + textures + "}")))) {
            SimpleReloadInstance.create(manager, List.of(EyeCatalog.reloadListener()), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();
            assertEquals(List.of(ResourceLocation.parse(expected)),
                    List.copyOf(EyeCatalog.forResources(manager).effectiveDefinitions().keySet()));
        }
    }

    private static PathPackResources pack(Path root, String json) throws Exception {
        Path collection = root.resolve("data/pack/skins/eyes/neutral.json");
        Files.createDirectories(collection.getParent());
        Files.writeString(collection, json);
        var info = new PackLocationInfo(root.getFileName().toString(), Component.literal("Eye pack"),
                PackSource.DEFAULT, Optional.empty());
        return new PathPackResources(info, root);
    }

    @Test
    void malformedWeightsDoNotHideValidEyes() {
        var eyes = AppearanceCatalogLoader.parseEyes(ResourceLocation.parse("mca:skins/eyes/normal"), JsonParser.parseString("""
                [{"id":"mca:skins/face/normal/1.png","chance":{}},
                 {"id":"mca:skins/face/normal/2.png","chance":1e100},
                 {"id":"mca:skins/face/normal/3.png","chance":2}]
                """));
        var valid = ResourceLocation.parse("mca:skins/face/normal/3.png");
        assertEquals(List.of(valid), eyes.stream().map(EyeDefinition::id).toList());
        assertEquals(2.0F, eyes.getFirst().chance());
    }

    @Test
    void malformedIdentifierMetadataDoesNotDiscardTheWholeList() {
        var entries = SkinListJson.entries(ResourceLocation.parse("mca:skins/eyes/normal"), JsonParser.parseString("""
                [{"id":{}}, {"id":null}, {"id":"mca:skins/face/normal/3.png"}]
                """));
        assertEquals(List.of("mca:skins/face/normal/3.png"),
                entries.stream().map(SkinListJson.Entry::identifier).toList());
    }

    @Test
    void nonFiniteWeightsAreRejectedAtConstruction() {
        var id = ResourceLocation.parse("mca:skins/face/normal/0.png");
        assertThrows(IllegalArgumentException.class, () -> new EyeDefinition(id, Gender.NEUTRAL, Float.NaN, java.util.Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new EyeDefinition(id, Gender.NEUTRAL, Float.POSITIVE_INFINITY, java.util.Map.of()));
    }

    @Test
    void numericAndNamedIdentifiersHaveTransitiveOrder() {
        String two = "mca:skins/face/b/2.png";
        String ten = "mca:skins/face/a/10.png";
        String named = "mca:skins/face/aa/custom.png";
        assertTrue(SkinListEntry.compareIdentifiers(two, ten) < 0);
        assertEquals(Integer.signum(SkinListEntry.compareIdentifiers(two, named)),
                Integer.signum(SkinListEntry.compareIdentifiers(ten, named)));
        assertTrue(SkinListEntry.compareIdentifiers(ten, "mca:skins/face/a/100000000000000000000.png") < 0);
    }

    @Test
    void editorOffersEyesRegardlessOfTargetGender() {
        var neutral = ResourceLocation.parse("mca:skins/face/normal/0.png");
        var male = ResourceLocation.parse("mca:skins/face/normal/male/1.png");
        var female = ResourceLocation.parse("mca:skins/face/normal/female/2.png");
        var eyes = Map.of(neutral, new EyeDefinition(neutral, Gender.NEUTRAL, 1, Map.of()),
                male, new EyeDefinition(male, Gender.MALE, 1, Map.of()),
                female, new EyeDefinition(female, Gender.FEMALE, 1, Map.of()));
        assertEquals(List.of(neutral, male, female), EyeSelection.idsForEditor(eyes, Gender.UNASSIGNED));
        assertEquals(List.of(female), EyeSelection.idsForEditor(eyes, Gender.FEMALE));
        assertEquals(List.of(male), EyeSelection.idsForEditor(eyes, Gender.MALE));
        assertEquals(List.of(neutral), EyeSelection.idsForEditor(eyes, Gender.NEUTRAL));
        assertEquals(List.of(neutral, male), EyeSelection.idsForGender(eyes, Gender.MALE));
        assertEquals(List.of(neutral, female), EyeSelection.idsForGender(eyes, Gender.FEMALE));
        assertEquals(female, EyeSelection.resolveManual(eyes, female, Gender.MALE));
        assertEquals(male, EyeSelection.resolveManual(eyes, male, Gender.FEMALE));
        assertTrue(List.of(neutral, male).contains(EyeSelection.resolve(eyes, female, Gender.MALE)));
        var missing = ResourceLocation.parse("mca:skins/face/missing.png");
        assertEquals(EyeSelection.resolve(eyes, missing, Gender.MALE), EyeSelection.resolveManual(eyes, missing, Gender.MALE));
    }
}
