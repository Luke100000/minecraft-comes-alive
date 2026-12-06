package net.conczin.mca.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.network.s2c.AppearanceClothingUpdate;
import net.conczin.mca.network.s2c.AppearanceHairUpdate;
import net.conczin.mca.network.s2c.AppearanceCatalogSync;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.data.skin.BodySkin;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class AppearanceCatalogUpdateCodecTest {
    @Test
    void snapshotRejectsInvalidMapSizeBeforeDecodingEntries() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int count : new int[]{-1, 4097}) {
                buffer.clear();
                buffer.writeVarInt(count);
                assertThrows(DecoderException.class, () -> AppearanceCatalogSync.STREAM_CODEC.decode(buffer));
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void snapshotDecoderRejectsBodiesOverThePayloadBudget() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeZero(1_048_577);
            assertThrows(DecoderException.class, () -> AppearanceCatalogSync.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void snapshotCarriesEveryAppearanceCategory() {
        String id = "immersive_library:42";
        String body = "pack:skins/skin/0.png";
        String layer = "pack:skins/layered_hair/base/0.png";
        var eyeId = Identifier.parse("pack:skins/face/normal/0.png");
        var eye = new EyeDefinition(eyeId, Gender.FEMALE, .5f, Map.of());
        var snapshot = new AppearanceCatalogSync(
                new HashMap<>(Map.of(id, new Clothing(id, "minecraft:farmer", 1, true, Gender.NEUTRAL))),
                new HashMap<>(Map.of(body, new BodySkin(body, Gender.FEMALE, 1))),
                new HashMap<>(Map.of(layer, new LayeredHair(layer, Gender.NEUTRAL, LayeredHair.Category.BASE, 1))),
                new HashMap<>(Map.of(id, new HairStyle(id, Gender.FEMALE, 1, layer, "", "", "", ""))),
                new HashMap<>(Map.of(id, new Hair(id, Gender.MALE, .5f))),
                new HashMap<>(Map.of(eyeId, eye)));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            AppearanceCatalogSync.STREAM_CODEC.encode(buffer, snapshot);
            AppearanceCatalogSync decoded = AppearanceCatalogSync.STREAM_CODEC.decode(buffer);
            assertEquals("minecraft:farmer", decoded.clothing().get(id).profession);
            assertEquals(Gender.FEMALE, decoded.bodySkins().get(body).getGender());
            assertEquals(LayeredHair.Category.BASE, decoded.layeredHair().get(layer).getCategory());
            assertEquals(layer, decoded.hairStyles().get(id).base());
            assertEquals(Gender.MALE, decoded.hair().get(id).getGender());
            assertEquals(eye, decoded.eyes().get(eyeId));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void clothingDeltaRejectsMismatchedEntryIdentifier() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeUtf("immersive_library:42");
            buffer.writeBoolean(true);
            Clothing.STREAM_CODEC.encode(buffer, new Clothing("immersive_library:43", "minecraft:farmer", 1, true, Gender.NEUTRAL));
            assertThrows(DecoderException.class, () -> AppearanceClothingUpdate.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void hairDeltaRejectsMismatchedStyleIdentifier() {
        String id = "immersive_library:42";
        var hair = new Hair(id);
        var style = HairStyle.singleLayer("immersive_library:43", Gender.NEUTRAL, 1);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            AppearanceHairUpdate.STREAM_CODEC.encode(buffer, new AppearanceHairUpdate(id, Optional.of(hair), Optional.of(style)));
            assertThrows(DecoderException.class, () -> AppearanceHairUpdate.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void clothingPresentAndRemovalRoundTrip() {
        String id = "immersive_library:42";
        Clothing entry = new Clothing(id, "minecraft:farmer", 3, true, Gender.NEUTRAL);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            AppearanceClothingUpdate.STREAM_CODEC.encode(buffer, new AppearanceClothingUpdate(id, Optional.of(entry)));
            AppearanceClothingUpdate decoded = AppearanceClothingUpdate.STREAM_CODEC.decode(buffer);
            assertEquals(id, decoded.identifier());
            assertEquals(entry.toJson(), decoded.effectiveClothing().orElseThrow().toJson());
            buffer.clear();
            AppearanceClothingUpdate.STREAM_CODEC.encode(buffer, new AppearanceClothingUpdate(id, Optional.empty()));
            assertTrue(AppearanceClothingUpdate.STREAM_CODEC.decode(buffer).effectiveClothing().isEmpty());
        } finally {
            buffer.release();
        }
    }

    @Test
    void hairStyleAndRemovalRoundTrip() {
        String id = "immersive_library:17";
        Hair hair = new Hair(id, Gender.FEMALE, .75f);
        HairStyle explicit = new HairStyle(id, Gender.NEUTRAL, .25f, true, "mca:base", "", "", "", "");
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            AppearanceHairUpdate.STREAM_CODEC.encode(buffer, new AppearanceHairUpdate(id, Optional.of(hair), Optional.of(explicit)));
            AppearanceHairUpdate decoded = AppearanceHairUpdate.STREAM_CODEC.decode(buffer);
            assertEquals(id, decoded.identifier());
            assertEquals(Gender.FEMALE, decoded.customHair().orElseThrow().getGender());
            assertTrue(decoded.effectiveStyle().orElseThrow().exclude());
            assertEquals(Gender.NEUTRAL, decoded.effectiveStyle().orElseThrow().getGender());
            buffer.clear();
            AppearanceHairUpdate.STREAM_CODEC.encode(buffer, new AppearanceHairUpdate(id, Optional.empty(), Optional.empty()));
            AppearanceHairUpdate removed = AppearanceHairUpdate.STREAM_CODEC.decode(buffer);
            assertTrue(removed.customHair().isEmpty());
            assertTrue(removed.effectiveStyle().isEmpty());
        } finally {
            buffer.release();
        }
    }
}
