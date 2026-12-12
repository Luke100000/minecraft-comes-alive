package net.conczin.mca.resources;

import com.google.gson.JsonParser;
import net.conczin.mca.client.resources.ClientAppearanceCatalog;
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
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.server.packs.resources.SimpleReloadInstance;
import net.minecraft.util.Unit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class EyeCatalogValidationTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void bundledClosedEyesAreSelectableAndValidButNeverRandom(@TempDir Path root) throws Exception {
        String path = "data/mca/skins/eyes/normal.json";
        var info = new PackLocationInfo("bundled-eyes", Component.literal("Bundled eyes"),
                PackSource.DEFAULT, Optional.empty());
        var worldEyes = new EyeCatalog();
        try (var in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "Bundled eyes catalog is missing");
            var copy = root.resolve(path);
            Files.createDirectories(copy.getParent());
            Files.copy(in, copy);
        }
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(new PathPackResources(info, root)))) {
            reload(manager, List.of(worldEyes)).join();
        }

        var closed = ResourceLocation.parse("mca:skins/face/normal/blink.png");
        assertTrue(worldEyes.contains(closed), "Closed Eyes must be valid server-side");
        assertEquals(closed, worldEyes.resolve(closed, Gender.MALE));
        try {
            ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), worldEyes.effectiveDefinitions());
            assertTrue(ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED).contains(closed));
            assertTrue(ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.MALE, true).contains(closed));
            assertTrue(ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.FEMALE, true).contains(closed));
            assertEquals(closed, ClientAppearanceCatalog.resolveEye(closed, Gender.FEMALE));
        } finally {
            ClientAppearanceCatalog.clear();
        }

        // Prove the manual option is excluded even when it is the only eye provided.
        var onlyClosed = new EyeCatalog();
        try (var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(
                pack(root.resolve("closed-only"), "[\"" + closed + "\"]")))) {
            reload(manager, List.of(onlyClosed)).join();
        }
        assertTrue(onlyClosed.contains(closed));
        assertEquals(EyeStyles.DEFAULT, onlyClosed.pick(Gender.MALE));
        assertEquals(EyeStyles.DEFAULT, onlyClosed.pick(Gender.FEMALE));
        assertEquals(EyeStyles.DEFAULT, onlyClosed.resolve(ResourceLocation.parse("missing:style"), Gender.FEMALE));
    }

    @Test
    void failedCandidateReloadKeepsTheAcceptedCatalogs(@TempDir Path packs) throws Exception {
        var running = new ServerAppearanceCatalog();
        var candidate = new ServerAppearanceCatalog();
        var failure = new IllegalStateException("Reject candidate after all appearance listeners applied");
        try (var acceptedResources = appearancePack(packs.resolve("accepted"), "accepted");
             var rejectedResources = appearancePack(packs.resolve("rejected"), "rejected")) {
            reload(acceptedResources, running.listeners()).join();
            var candidateListeners = new ArrayList<>(candidate.listeners());
            candidateListeners.add((ResourceManagerReloadListener) manager -> {
                assertAppearance(candidate, "rejected");
                throw failure;
            });

            assertSame(failure, assertThrows(CompletionException.class,
                    () -> reload(rejectedResources, candidateListeners).join()).getCause());
            assertAppearance(running, "accepted");
        }
    }

    private static CompletableFuture<?> reload(MultiPackResourceManager resources, List<PreparableReloadListener> listeners) {
        return SimpleReloadInstance.create(resources, listeners, Runnable::run, Runnable::run,
                CompletableFuture.completedFuture(Unit.INSTANCE), false).done();
    }

    private static MultiPackResourceManager appearancePack(Path root, String suffix) throws Exception {
        var eye = "pack:skins/face/" + suffix + ".png";
        var resources = pack(root, "[\"" + eye + "\"]");
        var data = root.resolve("data/pack");
        write(data.resolve("skins/body/female.json"), "[\"pack:skins/body/" + suffix + ".png\"]");
        write(data.resolve("skins/clothing/female.json"), "[\"pack:skins/clothing/" + suffix + ".png\"]");
        write(data.resolve("hair_layers/base/styles.json"), "[\"pack:skins/layered_hair/" + suffix + ".png\"]");
        write(data.resolve("skins/hair_styles/female.json"), "{\"pack:" + suffix + "\":{}}");
        return new MultiPackResourceManager(PackType.SERVER_DATA, List.of(resources));
    }

    private static void assertAppearance(ServerAppearanceCatalog catalog, String suffix) {
        assertEquals(List.of("pack:skins/body/" + suffix + ".png"), List.copyOf(catalog.bodySkins().skins.keySet()));
        assertEquals(List.of("pack:skins/clothing/" + suffix + ".png"), List.copyOf(catalog.clothing().clothing.keySet()));
        assertEquals(List.of("pack:" + suffix), List.copyOf(catalog.hairStyles().styles.keySet()));
        assertEquals(List.of("pack:skins/layered_hair/" + suffix + ".png"),
                catalog.layeredHair().hair.values().stream().map(SkinListEntry::getIdentifier).toList());
        assertEquals(List.of(ResourceLocation.parse("pack:skins/face/" + suffix + ".png")),
                List.copyOf(catalog.eyes().effectiveDefinitions().keySet()));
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
            var catalog = new EyeCatalog();
            SimpleReloadInstance.create(manager, List.of(catalog), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();
            assertEquals(List.of(ResourceLocation.parse("pack:skins/face/base.png")),
                    List.copyOf(catalog.effectiveDefinitions().keySet()));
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
            var catalog = new EyeCatalog();
            SimpleReloadInstance.create(manager, List.of(catalog), Runnable::run, Runnable::run,
                    CompletableFuture.completedFuture(Unit.INSTANCE), false).done().join();
            assertEquals(List.of(ResourceLocation.parse(expected)),
                    List.copyOf(catalog.effectiveDefinitions().keySet()));
        }
    }

    private static PathPackResources pack(Path root, String json) throws Exception {
        Path collection = root.resolve("data/pack/skins/eyes/neutral.json");
        write(collection, json);
        var info = new PackLocationInfo(root.getFileName().toString(), Component.literal("Eye pack"),
                PackSource.DEFAULT, Optional.empty());
        return new PathPackResources(info, root);
    }

    private static void write(Path path, String content) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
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
