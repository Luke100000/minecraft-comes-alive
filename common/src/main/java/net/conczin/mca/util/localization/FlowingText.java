package net.conczin.mca.util.localization;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public record FlowingText(List<Line> lines, float height, float scale) {
    public static final int LINE_HEIGHT = 10;
    public static final int PARAGRAPH_GAP = 5;

    public record Line(FormattedCharSequence text, float x, float y) {
    }

    public boolean fits(float maxHeight) {
        return height * scale <= maxHeight;
    }

    public static List<Component> wrap(Component text, int maxWidth) {
        if (!RenderSystem.isOnRenderThread()) {
            return List.of(text);
        }

        return Minecraft.getInstance().font.getSplitter().splitLines(text, maxWidth, Style.EMPTY).stream().map(line -> {
            MutableComponent compiled = Component.literal("");
            line.visit((s, t) -> {
                compiled.append(Component.literal(t).setStyle(s));
                return Optional.empty();
            }, text.getStyle());
            return compiled;
        }).collect(Collectors.toList());
    }

    public interface Factory {
        /**
         * Wraps the text to a desired width and shrinks it until it fits the desired height.
         * Every line break in the text starts a new paragraph.
         */
        static FlowingText wrapParagraphs(Font renderer, String text, int maxBlockWidth, int maxBlockHeight) {
            float scale = 1;
            FlowingText layout = layout(renderer, text, maxBlockWidth, scale);
            while (!layout.fits(maxBlockHeight) && scale > 0.08F) {
                scale -= 0.01F;
                layout = layout(renderer, text, maxBlockWidth, scale);
            }
            return layout;
        }

        private static FlowingText layout(Font renderer, String text, int maxBlockWidth, float scale) {
            List<Line> lines = new ArrayList<>();
            float y = 0;
            for (String paragraph : text.split("\n", -1)) {
                List<FormattedCharSequence> wrapped = renderer.split(Component.literal(paragraph), (int) Math.ceil(maxBlockWidth / scale));
                for (int i = 0; i < Math.max(1, wrapped.size()); i++) {
                    FormattedCharSequence line = wrapped.isEmpty() ? FormattedCharSequence.EMPTY : wrapped.get(i);
                    lines.add(new Line(line, -renderer.width(line) / 2F, y));
                    y += LINE_HEIGHT;
                }
                y += PARAGRAPH_GAP;
            }
            return new FlowingText(List.copyOf(lines), y - PARAGRAPH_GAP, scale);
        }
    }
}
