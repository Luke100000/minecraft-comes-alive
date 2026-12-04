package net.conczin.mca.client.gui;

import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.EditTombstoneMessage;
import net.conczin.mca.util.compat.ButtonWidget;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringUtil;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Edits the text on a tombstone.
 */
public class TombstoneEditScreen extends Screen {
    // The text is drawn in units of 1/96 of a block, so a texel of a 1/16 block texture is 6 units.
    private static final int TEXT_UNITS_PER_TEXEL = 6;
    private static final float MAX_AREA_WIDTH = 150;

    private final BlockPos pos;
    private final int lineWidth;
    private final int maxHeight;
    private final String original;
    private final TombstoneBlock.Front front;

    private TextField field;
    private float fieldScale = 1;
    private String lastValid;

    public TombstoneEditScreen(BlockPos pos, TombstoneBlock block, TombstoneBlock.Data data) {
        super(Component.translatable("gui.tombstone.title"));
        this.pos = pos;
        this.lineWidth = block.getLineWidth();
        this.maxHeight = block.getMaxTextHeight();
        this.original = data.getDisplayText(I18n::get);
        this.front = block.getFront();
        this.lastValid = original;
    }

    @Override
    protected void init() {
        addRenderableWidget(new ButtonWidget(width / 2 - 40, (int) (height / 2 + frontHeight() / 2) + 4, 80, 20,
                Component.translatable("gui.button.done"), b -> onClose()));
        rebuildField(lastValid, lastValid.length());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        String text = field.value().strip();
        if (!text.equals(original.strip())) {
            Network.sendToServer(new EditTombstoneMessage(pos, text));
        }
        super.onClose();
    }

    private FlowingText layout(String text) {
        return FlowingText.Factory.wrapParagraphs(font, text, lineWidth, maxHeight);
    }

    private void rebuildField(String text, int cursor) {
        fieldScale = layout(text).scale();
        field = new TextField(font, (int) Math.ceil(lineWidth / fieldScale));
        field.setCharacterLimit(EditTombstoneMessage.MAX_TEXT_LENGTH);
        field.setValue(text);
        field.seekCursor(Whence.ABSOLUTE, cursor);
    }

    private void validate() {
        String text = field.value();
        FlowingText layout = layout(text);
        if (!layout.fits(maxHeight)) {
            rebuildField(lastValid, lastValid.length());
            return;
        }
        lastValid = text;
        if (layout.scale() != fieldScale) {
            rebuildField(text, field.cursor());
        }
    }

    private float zoom() {
        return MAX_AREA_WIDTH / lineWidth;
    }

    private float textScale() {
        return zoom() * fieldScale;
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (StringUtil.isAllowedChatCharacter(c)) {
            field.insertText(Character.toString(c));
            validate();
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        field.setSelecting(hasShiftDown());
        if (field.keyPressed(keyCode)) {
            validate();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        moveCursorTo(mouseX, mouseY, hasShiftDown());
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        moveCursorTo(mouseX, mouseY, true);
        return true;
    }

    private void moveCursorTo(double mouseX, double mouseY, boolean selecting) {
        float scale = textScale();
        double x = (mouseX - width / 2.0) / scale + lineWidth / fieldScale / 2.0;
        double y = (mouseY - (height / 2.0 - areaHeight() / 2.0)) / scale - topShift(offsets());
        // The field counts its own lines, ours may have gaps in between.
        List<Float> offsets = offsets();
        int line = 0;
        while (line + 1 < offsets.size() && y >= offsets.get(line + 1) - FlowingText.PARAGRAPH_GAP / 2.0) {
            line++;
        }
        field.setSelecting(selecting);
        field.seekCursorToPoint(x, line * font.lineHeight);
    }

    private float frontHeight() {
        return front.height() * zoom() * TEXT_UNITS_PER_TEXEL;
    }

    private float areaHeight() {
        return maxHeight * zoom();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        // Draws the background (and its blur) first, everything else has to go on top of it.
        super.render(graphics, mouseX, mouseY, delta);

        int centerX = width / 2;
        int centerY = height / 2;
        // The front of the actual tombstone, at the same scale as its text.
        float texel = zoom() * TEXT_UNITS_PER_TEXEL;
        graphics.pose().pushPose();
        graphics.pose().translate(centerX - front.width() * texel / 2, centerY - frontHeight() / 2, 0);
        graphics.pose().scale(texel, texel, 1);
        graphics.blit(front.texture(), 0, 0, front.width(), front.height(), front.u(), front.v(), front.width(), front.height(), front.textureSize(), front.textureSize());
        graphics.pose().popPose();
        graphics.drawCenteredString(font, title, centerX, (int) (centerY - frontHeight() / 2) - 14, 0xFFFFFF);

        // The writable area, as large as it is on the block.
        float areaWidth = lineWidth * zoom();
        float areaHeight = areaHeight();
        graphics.renderOutline((int) (centerX - areaWidth / 2) - 2, (int) (centerY - areaHeight / 2) - 2,
                (int) areaWidth + 4, (int) areaHeight + 4, 0x66FFFFFF);

        graphics.pose().pushPose();
        graphics.pose().translate(centerX, centerY - areaHeight / 2, 0);
        graphics.pose().scale(textScale(), textScale(), 1);
        renderText(graphics);
        graphics.pose().popPose();
    }

    private List<Float> offsets() {
        String text = field.value();
        List<Float> offsets = new ArrayList<>();
        float y = 0;
        for (int[] view : field.lineRanges()) {
            offsets.add(y);
            y += FlowingText.LINE_HEIGHT;
            if (view[1] < text.length() && text.charAt(view[1]) == '\n') {
                y += FlowingText.PARAGRAPH_GAP;
            }
        }
        return offsets;
    }

    private float topShift(List<Float> offsets) {
        float used = offsets.isEmpty() ? FlowingText.LINE_HEIGHT : offsets.getLast() + FlowingText.LINE_HEIGHT;
        return Math.max(0, (maxHeight / fieldScale - used) / 2);
    }

    private void renderText(GuiGraphics graphics) {
        String text = field.value();
        int[] selected = field.selection();
        int cursor = field.cursor();
        List<Float> offsets = offsets();
        int shift = (int) topShift(offsets);
        int lines = 0;
        for (int[] view : field.lineRanges()) {
            int begin = view[0];
            int end = view[1];
            String line = text.substring(begin, end);
            float x = -font.width(line) / 2F;
            int y = shift + offsets.get(lines++).intValue();

            int from = Math.max(begin, selected[0]);
            int to = Math.min(end, selected[1]);
            if (from < to) {
                int left = (int) x + font.width(text.substring(begin, from));
                int right = (int) x + font.width(text.substring(begin, to));
                graphics.fill(left, y - 1, right, y + FlowingText.LINE_HEIGHT - 1, 0x990000FF);
            }

            graphics.drawString(font, line, (int) x, y, 0xFFFFFFFF, true);

            if (cursor >= begin && cursor <= end && Util.getMillis() / 500 % 2 == 0) {
                int cursorX = (int) x + font.width(text.substring(begin, cursor));
                graphics.fill(cursorX, y - 1, cursorX + 1, y + FlowingText.LINE_HEIGHT - 1, 0xFFFFFFFF);
            }
        }

        if (text.isEmpty() && Util.getMillis() / 500 % 2 == 0) {
            int y = shift;
            graphics.fill(0, y - 1, 1, y + FlowingText.LINE_HEIGHT - 1, 0xFFFFFFFF);
        }
    }

    private static class TextField extends MultilineTextField {
        TextField(Font font, int width) {
            super(font, width);
        }

        List<int[]> lineRanges() {
            List<int[]> ranges = new ArrayList<>();
            for (StringView view : iterateLines()) {
                ranges.add(new int[]{view.beginIndex(), view.endIndex()});
            }
            return ranges;
        }

        int[] selection() {
            if (!hasSelection()) {
                return new int[]{0, 0};
            }
            StringView selected = getSelected();
            return new int[]{selected.beginIndex(), selected.endIndex()};
        }
    }
}
