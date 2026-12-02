package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SkinExporterTest {
    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void malformedStoredSkinFallsBackToGenetics() {
        assertEquals(Identifier.parse("mca:skins/skin/female/2.png"),
                SkinExporter.getSkin(villagerWithSkin("not a resource identifier")));
    }

    @Test
    void validCustomSkinIsPreserved() {
        assertEquals(Identifier.parse("example:skins/custom.png"),
                SkinExporter.getSkin(villagerWithSkin("example:skins/custom.png")));
    }

    @Test
    void compositionAlignsStandardAndHighResolutionUvCoordinates() {
        try (NativeImage canvas = new NativeImage(128, 128, true);
             NativeImage standard = new NativeImage(64, 64, true);
             NativeImage highResolution = new NativeImage(128, 128, true)) {
            standard.setPixel(40, 8, 0xFF123456);
            highResolution.setPixel(81, 17, 0xFFABCDEF);

            SkinExporter.composite(canvas, standard, 0xFFFFFFFF);
            SkinExporter.composite(canvas, highResolution, 0xFFFFFFFF);

            assertEquals(0xFF123456, canvas.getPixel(80, 16));
            assertEquals(0xFF123456, canvas.getPixel(81, 16));
            assertEquals(0xFF123456, canvas.getPixel(80, 17));
            assertEquals(0xFFABCDEF, canvas.getPixel(81, 17));
            assertEquals(0, canvas.getPixel(40, 8));
        }
    }

    private static VillagerLike<?> villagerWithSkin(String skin) {
        return (VillagerLike<?>) Proxy.newProxyInstance(VillagerLike.class.getClassLoader(),
                new Class<?>[]{VillagerLike.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSkin" -> skin;
                    case "getGenetics" -> new Genetics((VillagerLike<?>) proxy);
                    case "getTrackedValue" -> args[0] == Genetics.SKIN.getParam() ? 0.5f : Gender.FEMALE;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
