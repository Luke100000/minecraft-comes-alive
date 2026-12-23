package net.conczin.mca.client.render;

import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.mojang.blaze3d.vertex.PoseStack;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TombstoneBlockEntityRendererTest {
    @ParameterizedTest
    @CsvSource({"15,false,true", "16,false,false", "30,false,false", "30,true,true"})
    void distantTextKeepsItsForegroundAndOutlinesWhenScoping(int distance, boolean scoping, boolean outlined) {
        var line = FormattedCharSequence.forward("In memory", Style.EMPTY);
        var state = new TombstoneBlockEntityRenderState();
        state.text = new FlowingText(List.of(new FlowingText.Line(line, 1, 2)), 10, 1);
        state.outline = TombstoneBlockEntityRenderer.shouldOutline(distance * distance, scoping);
        state.lightCoords = 42;
        int[] lines = {0};
        var collector = (SubmitNodeCollector) Proxy.newProxyInstance(SubmitNodeCollector.class.getClassLoader(),
                new Class<?>[] {SubmitNodeCollector.class}, (proxy, method, args) -> {
                    assertEquals("submitText", method.getName());
                    assertSame(line, args[3]);
                    assertEquals(false, args[4]);
                    assertEquals(Font.DisplayMode.POLYGON_OFFSET, args[5]);
                    assertEquals(42, args[6]);
                    assertEquals(0xFFFFFFFF, args[7]);
                    assertEquals(outlined ? 0xFF000000 : 0, args[9]);
                    lines[0]++;
                    return null;
                });
        TombstoneBlockEntityRenderer.submitText(state, new PoseStack(), collector);
        assertEquals(1, lines[0]);
    }
}