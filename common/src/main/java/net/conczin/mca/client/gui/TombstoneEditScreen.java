package net.conczin.mca.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.EditTombstoneMessage;
import net.conczin.mca.util.compat.ButtonWidget;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Edits the text on a tombstone.
 */
public class TombstoneEditScreen extends Screen {
    // The text is drawn in units of 1/96 of a block, so a texel of a 1/16 block texture is 6 units.
    private static final int TEXT_UNITS_PER_TEXEL = 6;
    private static final float MAX_AREA_WIDTH = 150;

    private final BlockPos pos;
    private final TombstoneBlock.Data tombstone;
    private final int lineWidth;
    private final int maxHeight;
    private final String original;
    private final TombstoneBlock.Front front;

    private TextField field;
    private float fieldScale;
    private float zoom;
    private List<Line> lines;
    private boolean selectingText;
    private String initialValue = "";

    public TombstoneEditScreen(BlockPos pos, TombstoneBlock block, TombstoneBlock.Data data) {
        super(Component.translatable("gui.tombstone.title"));
        this.pos = pos;
        this.tombstone = data;
        this.lineWidth = block.getLineWidth();
        this.maxHeight = block.getMaxTextHeight();
        this.original = data.getDisplayText(I18n::get);
        this.front = block.getFront();
    }

    @Override
    protected void init() {
        minecraft.textInputManager().startTextInput(this);
        float frameWidth = Math.max(lineWidth, front.width() * TEXT_UNITS_PER_TEXEL);
        float frameHeight = Math.max(maxHeight, front.height() * TEXT_UNITS_PER_TEXEL);
        zoom = Math.min(MAX_AREA_WIDTH / lineWidth,
                Math.min(Math.max(1, width - 8) / frameWidth, Math.max(1, height - 56) / frameHeight));
        addRenderableWidget(new ButtonWidget(width / 2 - 40, (int) (height / 2 + frameHeight * zoom / 2) + 4, 80, 20,
                Component.translatable("gui.button.done"), b -> onClose()));
        selectingText = false;
        if (field == null) {
            rebuildField(original, original.length(), original.length(), layout(original).scale());
            lines = field.lines(font);
            initialValue = field.value().strip();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        if (minecraft != null && (minecraft.player == null
                || tombstone.isRemoved()
                || minecraft.level != tombstone.getLevel()
                || !minecraft.player.isWithinBlockInteractionRange(pos, 4.0))) {
            onClose();
        }
    }

    @Override
    public void removed() {
        if (minecraft != null) {
            minecraft.textInputManager().stopTextInput(this);
        }
        if (minecraft != null && minecraft.getConnection() != null
                && minecraft.level == tombstone.getLevel() && !tombstone.isRemoved()) {
            String text = field == null ? initialValue : field.value().strip();
            Optional<String> replacement = text.equals(initialValue) ? Optional.empty() : Optional.of(text);
            Network.sendToServer(new EditTombstoneMessage(pos, replacement));
        }
        super.removed();
    }

    private FlowingText layout(String text) {
        return FlowingText.Factory.wrapParagraphs(font, text, lineWidth, maxHeight);
    }

    private void rebuildField(String text, int cursor, int anchor, float scale) {
        fieldScale = scale;
        field = new TextField(font, (int) Math.ceil(lineWidth / fieldScale));
        field.setCharacterLimit(EditTombstoneMessage.MAX_TEXT_LENGTH);
        field.setValue(text);
        field.restoreSelection(cursor, anchor);
    }

    private boolean edit(BooleanSupplier action) {
        String previous = field.value();
        int cursor = field.cursor();
        int anchor = field.selectionAnchor();
        if (!action.getAsBoolean()) return false;

        String text = field.value();
        if (text.equals(previous)) return true;
        FlowingText layout = layout(text);
        if (!layout.fits(maxHeight)) {
            field.setValue(previous);
            field.restoreSelection(cursor, anchor);
        } else {
            if (layout.scale() != fieldScale) {
                rebuildField(text, field.cursor(), field.selectionAnchor(), layout.scale());
            }
            lines = field.lines(font);
        }
        return true;
    }

    private float textScale() {
        return zoom * fieldScale;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (getFocused() == null && event.isAllowedChatCharacter()) {
            return edit(() -> {
                field.insertText(event.codepointAsString());
                return true;
            });
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape() || (getFocused() != null && event.isConfirmation())) {
            return super.keyPressed(event);
        }
        return edit(() -> field.keyPressed(event)) || super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || Math.abs(event.x() - width / 2) > lineWidth * zoom / 2
                || Math.abs(event.y() - height / 2) > areaHeight() / 2) {
            return false;
        }
        setFocused(null);
        selectingText = true;
        moveCursorTo(event.x(), event.y(), event.hasShiftDown());
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && selectingText) {
            moveCursorTo(event.x(), event.y(), true);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && selectingText) {
            moveCursorTo(event.x(), event.y(), true);
            selectingText = false;
            field.setSelecting(event.hasShiftDown());
            return true;
        }
        return super.mouseReleased(event);
    }

    private void moveCursorTo(double mouseX, double mouseY, boolean selecting) {
        float scale = textScale();
        double x = (mouseX - width / 2) / scale;
        double y = (mouseY - textOriginY()) / scale;
        int line = 0;
        while (line + 1 < lines.size()
                && y >= (lines.get(line).y() + FlowingText.LINE_HEIGHT + lines.get(line + 1).y()) / 2.0) {
            line++;
        }
        field.setSelecting(selecting);
        // Vanilla's field uses a left-aligned, nine-pixel line grid.
        field.seekCursorToPoint(Math.max(0, x - lines.get(line).x()), line * font.lineHeight);
    }

    private float frontHeight() {
        return front.height() * zoom * TEXT_UNITS_PER_TEXEL;
    }

    private float areaHeight() {
        return maxHeight * zoom;
    }

    private float textOriginY() {
        float textHeight = (lines.getLast().y() + FlowingText.LINE_HEIGHT) * textScale();
        return height / 2 - areaHeight() / 2 + Math.max(0, (areaHeight() - textHeight) / 2);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);

        int centerX = width / 2;
        int centerY = height / 2;
        // The front of the actual tombstone, at the same scale as its text.
        float texel = zoom * TEXT_UNITS_PER_TEXEL;
        graphics.pose().pushMatrix();
        graphics.pose().translate(centerX - front.width() * texel / 2, centerY - frontHeight() / 2);
        graphics.pose().scale(texel, texel);
        graphics.blit(RenderPipelines.GUI_TEXTURED, front.texture(), 0, 0, front.u(), front.v(),
                front.width(), front.height(), front.width(), front.height(), front.textureSize(), front.textureSize());
        graphics.pose().popMatrix();
        graphics.centeredText(font, title, centerX, (int) (centerY - Math.max(frontHeight(), areaHeight()) / 2) - 14, 0xFFFFFFFF);

        // The writable area, as large as it is on the block.
        float areaWidth = lineWidth * zoom;
        float areaHeight = areaHeight();
        graphics.outline((int) (centerX - areaWidth / 2) - 2, (int) (centerY - areaHeight / 2) - 2,
                (int) areaWidth + 4, (int) areaHeight + 4, 0x66FFFFFF);

        float originY = textOriginY();
        float scale = textScale();
        graphics.pose().pushMatrix();
        graphics.pose().translate(centerX, originY);
        graphics.pose().scale(scale, scale);
        renderText(graphics, centerX, originY, scale);
        graphics.pose().popMatrix();
    }

    private void renderText(GuiGraphicsExtractor graphics, int originX, float originY, float scale) {
        String text = field.value();
        int cursor = field.cursor();
        int anchor = field.selectionAnchor();
        int cursorLine = field.getLineAtCursor();
        boolean showCursor = Util.getMillis() / 500 % 2 == 0;
        for (int index = 0; index < lines.size(); index++) {
            Line line = lines.get(index);
            int x = line.x();
            int y = line.y();
            int from = Math.max(line.begin(), Math.min(cursor, anchor));
            int to = Math.min(line.end(), Math.max(cursor, anchor));
            if (from < to) {
                int left = x + font.width(text.substring(line.begin(), from));
                int right = x + font.width(text.substring(line.begin(), to));
                graphics.fill(left, y - 1, right, y + FlowingText.LINE_HEIGHT - 1, 0x990000FF);
            }

            graphics.text(font, text.substring(line.begin(), line.end()), x, y, 0xFFFFFFFF, true);

            if (index == cursorLine) {
                int cursorX = x + font.width(text.substring(line.begin(), cursor));
                if (showCursor) {
                    graphics.fill(cursorX, y - 1, cursorX + 1, y + FlowingText.LINE_HEIGHT - 1, 0xFFFFFFFF);
                }
                int inputX = (int) (originX + cursorX * scale);
                int inputY = (int) (originY + y * scale);
                int inputHeight = Math.max(1, (int) Math.ceil(FlowingText.LINE_HEIGHT * scale));
                minecraft.textInputManager().setTextInputArea(inputX, inputY, inputX + 1, inputY + inputHeight);
            }
        }
    }

    private record Line(int begin, int end, int x, int y) {}

    private static class TextField extends MultilineTextField {
        TextField(Font font, int width) {
            super(font, width);
        }

        List<Line> lines(Font font) {
            List<Line> lines = new ArrayList<>();
            String text = value();
            int y = 0;
            for (StringView view : iterateLines()) {
                int begin = view.beginIndex();
                int end = view.endIndex();
                lines.add(new Line(begin, end, -font.width(text.substring(begin, end)) / 2, y));
                y += FlowingText.LINE_HEIGHT;
                if (end < text.length() && text.charAt(end) == '\n') {
                    y += FlowingText.PARAGRAPH_GAP;
                }
            }
            return lines;
        }

        int selectionAnchor() {
            StringView selected = getSelected();
            return selected.beginIndex() == cursor() ? selected.endIndex() : selected.beginIndex();
        }

        void restoreSelection(int cursor, int anchor) {
            setSelecting(false);
            seekCursor(Whence.ABSOLUTE, anchor);
            setSelecting(true);
            seekCursor(Whence.ABSOLUTE, cursor);
            setSelecting(false);
        }
    }
}
