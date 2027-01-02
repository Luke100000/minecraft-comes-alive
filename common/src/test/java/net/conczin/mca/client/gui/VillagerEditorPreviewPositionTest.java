package net.conczin.mca.client.gui;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike.PlayerModel;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VillagerEditorPreviewPositionTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void switchingModelAndCharacterHeightKeepsTheSameFeetBaseline() throws Exception {
        TestScreen screen = allocate(TestScreen.class);
        TestVillager villager = allocate(TestVillager.class);
        fixtureEntity(villager, 1.4F);

        // The Player and Vanilla choices share the actual cached account preview.
        Class<?> previewClass = Class.forName(VillagerEditorScreen.class.getName() + "$PlayerPreview");
        LivingEntity playerPreview = (LivingEntity) allocate(previewClass);
        fixtureEntity(playerPreview, 1.8F);
        SynchedEntityData.Builder data = new SynchedEntityData.Builder(playerPreview);
        // Entity's constructor normally defines these base values before dispatching to Player.
        defineEntityData(data, "DATA_SHARED_FLAGS_ID", (byte) 0);
        defineEntityData(data, "DATA_AIR_SUPPLY_ID", 300);
        defineEntityData(data, "DATA_CUSTOM_NAME_VISIBLE", false);
        defineEntityData(data, "DATA_CUSTOM_NAME", Optional.empty());
        defineEntityData(data, "DATA_SILENT", false);
        defineEntityData(data, "DATA_NO_GRAVITY", false);
        defineEntityData(data, "DATA_POSE", Pose.STANDING);
        defineEntityData(data, "DATA_TICKS_FROZEN", 0);
        Method define = Player.class.getDeclaredMethod("defineSynchedData", SynchedEntityData.Builder.class);
        define.setAccessible(true);
        define.invoke(playerPreview, data);
        setField(Entity.class, playerPreview, "entityData", data.build());

        screen.page = "general";
        screen.width = 427;
        screen.height = 240;
        screen.villagerData = new CompoundTag();
        UUID self = UUID.randomUUID();
        setField(Screen.class, screen, "renderables", List.of());
        setField(VillagerEditorScreen.class, screen, "villagerUUID", self);
        setField(VillagerEditorScreen.class, screen, "playerUUID", self);
        setField(VillagerEditorScreen.class, screen, "villager", villager);
        setField(VillagerEditorScreen.class, screen, "playerPreview", playerPreview);

        Minecraft client = allocate(Minecraft.class);
        client.player = allocate(LocalPlayer.class);
        setField(previewClass, playerPreview, "source", client.player);
        Field clientInstance = Minecraft.class.getDeclaredField("instance");
        clientInstance.setAccessible(true);
        Object previous = clientInstance.get(null);
        Config config = Config.getInstance();
        boolean playerRendering = config.enableVillagerPlayerModel;
        Map<String, String> blacklist = config.playerRendererBlacklist;
        try {
            clientInstance.set(null, client);
            config.enableVillagerPlayerModel = true;
            config.playerRendererBlacklist = Map.of();
            // Default standing account preview's projected feet are at y=180.5 for this window.
            for (float zoom : new float[]{1.0F, 1.25F}) {
                setField(VillagerEditorScreen.class, screen, "previewZoom", zoom);
                setField(VillagerEditorScreen.class, screen, "previewFollowsMouse", true);
                setField(VillagerEditorScreen.class, screen, "previewRotation", 35.0F);
                float expectedFeetY = zoom == 1.0F ? 180.5F : 193.1F;
                Matrix4f vanilla = render(screen, PlayerModel.VANILLA);
                Matrix4f layer = render(screen, PlayerModel.PLAYER);
                setField(Entity.class, playerPreview, "dimensions", EntityDimensions.scalable(0.6F, 1.5F));
                Matrix4f scaledLayer = render(screen, PlayerModel.PLAYER);
                fixtureEntity(villager, 1.4F);
                Matrix4f smallVillager = render(screen, PlayerModel.VILLAGER);
                fixtureEntity(villager, 1.998F);
                Matrix4f tallVillager = render(screen, PlayerModel.VILLAGER);
                setField(Entity.class, playerPreview, "dimensions", EntityDimensions.scalable(0.6F, 1.8F));
                assertAll("preview zoom " + zoom,
                        () -> assertEquals(expectedFeetY, feetY(vanilla), 0.001F, "Vanilla origin"),
                        () -> assertEquals(expectedFeetY, feetY(layer), 0.001F, "Player layer origin"),
                        () -> assertEquals(expectedFeetY, feetY(scaledLayer), 0.001F, "Player with scaled hitbox"),
                        () -> assertEquals(expectedFeetY, feetY(smallVillager), 0.001F, "Short villager origin"),
                        () -> assertEquals(expectedFeetY, feetY(tallVillager), 0.001F, "Tall villager origin"),
                        () -> assertEquals((float) Math.round(55.0F * zoom), tallVillager.transformDirection(new Vector3f(0, 1, 0)).length(), 0.001F,
                                "Preview zoom must still scale the model"),
                        () -> assertNotEquals(0.0F, tallVillager.transformDirection(new Vector3f(0, 1, 0)).z,
                                "Mouse-follow pitch must still tilt the model"));
            }
        } finally {
            clientInstance.set(null, previous);
            config.enableVillagerPlayerModel = playerRendering;
            config.playerRendererBlacklist = blacklist;
        }
    }

    @Test
    void legacyHairGalleryKeepsItsOwnHeightRelativePosition() throws Exception {
        TestScreen screen = allocate(TestScreen.class);
        TestVillager villager = allocate(TestVillager.class);
        fixtureEntity(villager, 1.4F);
        screen.page = "hair_front";
        setField(VillagerEditorScreen.class, screen, "previewZoom", 1.0F);
        RecordingGraphics graphics = allocate(RecordingGraphics.class);
        assertThrowsExactly(StopBeforeDraw.class,
                () -> screen.extractEntityPreview(graphics, 0, 0, 80, 120, 40, 0.0F, 40.0F, 60.0F, 0.0F, villager));
        assertEquals(88.0F, feetY(graphics.projected), 0.001F, "A legacy gallery card should retain its old centering");
    }
    private static Matrix4f render(TestScreen screen, PlayerModel mode) throws Exception {
        screen.villagerData.putInt("PlayerModel", mode.ordinal());
        RecordingGraphics graphics = allocate(RecordingGraphics.class);
        assertThrowsExactly(StopBeforeDraw.class, () -> screen.extractRenderState(graphics, 96, 95, 0));
        return graphics.projected;
    }

    private static float feetY(Matrix4f projection) {
        return projection.transformPosition(new Vector3f()).y;
    }

    private static void fixtureEntity(LivingEntity entity, float height) throws Exception {
        setField(Entity.class, entity, "position", Vec3.ZERO);
        setField(Entity.class, entity, "dimensions", EntityDimensions.scalable(0.6F, height));
    }

    @SuppressWarnings("unchecked")
    private static <T> void defineEntityData(SynchedEntityData.Builder data, String name, T value) throws Exception {
        Field field = Entity.class.getDeclaredField(name);
        field.setAccessible(true);
        data.define((EntityDataAccessor<T>) field.get(null), value);
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static final class TestScreen extends VillagerEditorScreen {
        private TestScreen() { super(null, null, false, false); }
        @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}
        @Override EntityRenderState createInventoryRenderState(LivingEntity entity, float partialTick) {
            LivingEntityRenderState state = new LivingEntityRenderState();
            state.boundingBoxHeight = entity.getBbHeight();
            state.boundingBoxWidth = entity.getBbWidth();
            state.scale = entity.getScale();
            state.pose = entity.getPose();
            return state;
        }
    }

    private static final class TestVillager extends VillagerEntityMCA {
        private TestVillager() { super(null, null, Gender.MALE); }
        @Override public Pose getPose() { return Pose.STANDING; }
        @Override public boolean isSleeping() { return false; }
    }

    private static final class RecordingGraphics extends GuiGraphicsExtractor {
        private Matrix4f projected;
        private RecordingGraphics() { super(null, null, 0, 0); }
        @Override public void entity(EntityRenderState state, float scale, Vector3fc translation,
                                     Quaternionfc rotation, Quaternionfc camera, int x0, int y0, int x1, int y1) {
            // Mirror the native deferred picture-in-picture renderer's projection.
            projected = new Matrix4f().translation((x0 + x1) / 2.0F, (y0 + y1) / 2.0F, 0)
                    .scale(scale, scale, -scale).translate(translation).rotate(rotation);
            throw new StopBeforeDraw();
        }
        @Override public void enableScissor(int left, int top, int right, int bottom) {}
        @Override public void disableScissor() {}
    }

    private static final class StopBeforeDraw extends RuntimeException {}
}
