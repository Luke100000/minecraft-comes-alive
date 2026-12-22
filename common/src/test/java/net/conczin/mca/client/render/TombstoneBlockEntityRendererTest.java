package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TombstoneBlockEntityRendererTest {
    @ParameterizedTest
    @CsvSource({"15,false,true", "16,false,false", "30,false,false", "30,true,true"})
    void distantTextKeepsItsForegroundAndOutlinesWhenScoping(int distance, boolean scoping, boolean outlined) {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var line = FormattedCharSequence.forward("In memory", Style.EMPTY);
        var content = new FlowingText(List.of(new FlowingText.Line(line, 1, 2)), 10, 1);
        var font = new Font(id -> null, false) {
            int plain;
            int borders;

            @Override
            public int drawInBatch(FormattedCharSequence text, float x, float y, int color, boolean shadow,
                                   Matrix4f pose, MultiBufferSource buffers, DisplayMode mode, int background, int light) {
                assertSame(line, text);
                assertEquals(DisplayMode.POLYGON_OFFSET, mode);
                assertEquals(0xFFFFFFFF, color);
                assertFalse(shadow);
                assertEquals(42, light);
                plain++;
                return 0;
            }

            @Override
            public void drawInBatch8xOutline(FormattedCharSequence text, float x, float y, int color,
                                             int outline, Matrix4f pose, MultiBufferSource buffers, int light) {
                assertSame(line, text);
                borders++;
            }
        };
        TombstoneBlockEntityRenderer.drawText(font, content, new PoseStack(), null, 42, distance * distance, scoping);
        assertEquals(outlined ? 1 : 0, font.borders);
        assertEquals(outlined ? 0 : 1, font.plain);
    }
}
