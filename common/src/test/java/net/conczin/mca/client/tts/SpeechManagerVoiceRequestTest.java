package net.conczin.mca.client.tts;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.level.entity.Visibility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpeechManagerVoiceRequestTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void speakerLookupResolvesOnlyMatchingVillagersWithoutEnumeratingLoadedEntities() throws Exception {
        SpeechManager manager = new SpeechManager();
        Minecraft client = allocate(Minecraft.class);
        IndexedClientLevel level = indexedLevel();
        client.level = level;
        for (int id = 1; id <= 32; id++) {
            level.lookup.add(entity(VillagerEntityMCA.class, id));
        }
        VillagerEntityMCA speaker = entity(VillagerEntityMCA.class, 33);
        ArmorStand other = entity(ArmorStand.class, 34);
        level.lookup.add(speaker);
        level.lookup.add(other);

        assertSame(speaker, speaker(manager, client, speaker.getUUID()));
        assertNull(speaker(manager, client, UUID.randomUUID()));
        assertNull(speaker(manager, client, other.getUUID()));
        assertEquals(0, level.renderingTraversals, "Speech must use the current level's UUID index without scanning loaded entities");
    }

    @Test
    void speakerLookupObservesRemovalWorldReplacementAndDisconnect() throws Exception {
        SpeechManager manager = new SpeechManager();
        Minecraft client = allocate(Minecraft.class);
        IndexedClientLevel first = indexedLevel();
        client.level = first;
        VillagerEntityMCA original = entity(VillagerEntityMCA.class, 1);
        first.lookup.add(original);
        UUID uuid = original.getUUID();

        assertSame(original, speaker(manager, client, uuid));
        first.lookup.remove(original);
        assertNull(speaker(manager, client, uuid));

        IndexedClientLevel second = indexedLevel();
        VillagerEntityMCA replacement = entity(VillagerEntityMCA.class, 2);
        replacement.setUUID(uuid);
        second.lookup.add(replacement);
        client.level = second;
        assertSame(replacement, speaker(manager, client, uuid));

        client.level = null;
        assertNull(speaker(manager, client, uuid));
    }

    @Test
    void completingManyDifferentSpeakersReleasesOutstandingRequestTokens() throws Exception {
        SpeechManager manager = new SpeechManager();
        for (int i = 0; i < 300; i++) {
            UUID speaker = UUID.randomUUID();
            long request = manager.beginVoiceRequest(speaker);
            finish(manager, speaker, request);
        }

        assertTrue(tokens(manager).isEmpty(), "Completed voice requests must not accumulate by speaker");
    }

    @Test
    void completingObsoleteRequestCannotRetireNewerRequest() throws Exception {
        SpeechManager manager = new SpeechManager();
        UUID speaker = UUID.randomUUID();
        long old = manager.beginVoiceRequest(speaker);
        long newer = manager.beginVoiceRequest(speaker);

        finish(manager, speaker, old);
        assertEquals(newer, tokens(manager).get(speaker));

        finish(manager, speaker, newer);
        assertFalse(tokens(manager).containsKey(speaker));
    }

    @Test
    void disconnectInvalidatesOutstandingRequestsBeforeLateCompletion() throws Exception {
        SpeechManager manager = new SpeechManager();
        UUID speaker = UUID.randomUUID();
        long request = manager.beginVoiceRequest(speaker);

        Minecraft disconnected = allocate(Minecraft.class);
        manager.tick(disconnected);

        assertTrue(tokens(manager).isEmpty(), "No voice request from a previous session may survive disconnect");
        finish(manager, speaker, request);
        assertTrue(tokens(manager).isEmpty());
    }

    private static void finish(SpeechManager manager, UUID speaker, long request) throws Exception {
        Method finish = SpeechManager.class.getDeclaredMethod("finishVoiceRequest", UUID.class, long.class);
        finish.setAccessible(true);
        finish.invoke(manager, speaker, request);
    }

    private static VillagerEntityMCA speaker(SpeechManager manager, Minecraft client, UUID uuid) throws Exception {
        Method getSpeaker = SpeechManager.class.getDeclaredMethod("getSpeaker", Minecraft.class, UUID.class);
        getSpeaker.setAccessible(true);
        return (VillagerEntityMCA) getSpeaker.invoke(manager, client, uuid);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return type.cast(((Unsafe) unsafeField.get(null)).allocateInstance(type));
    }

    private static <T extends Entity> T entity(Class<T> type, int id) throws Exception {
        T entity = allocate(type);
        entity.setId(id);
        entity.setUUID(UUID.randomUUID());
        return entity;
    }

    private static IndexedClientLevel indexedLevel() throws Exception {
        IndexedClientLevel level = allocate(IndexedClientLevel.class);
        level.lookup = new EntityLookup<>();
        level.getter = new LevelEntityGetterAdapter<>(level.lookup,
                new EntitySectionStorage<>(Entity.class, section -> Visibility.TICKING));
        return level;
    }

    private static final class IndexedClientLevel extends ClientLevel {
        private EntityLookup<Entity> lookup;
        private LevelEntityGetter<Entity> getter;
        private int renderingTraversals;

        private IndexedClientLevel() {
            super(null, null, null, null, 0, 0, null, null, false, 0L);
        }

        @Override
        public LevelEntityGetter<Entity> getEntities() {
            return getter;
        }

        @Override
        public Iterable<Entity> entitiesForRendering() {
            renderingTraversals++;
            return super.entitiesForRendering();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, Long> tokens(SpeechManager manager) throws Exception {
        Field field = SpeechManager.class.getDeclaredField("latestVoiceRequest");
        field.setAccessible(true);
        return (Map<UUID, Long>) field.get(manager);
    }
}
