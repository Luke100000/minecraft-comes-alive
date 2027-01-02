package net.conczin.mca.client.gui;

import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.VillagerEditorSyncRequest;
import net.conczin.mca.util.compat.ButtonWidget;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.UUID;

public class LimitedVillagerEditorScreen extends VillagerEditorScreen {
    public LimitedVillagerEditorScreen(UUID villagerUUID, UUID playerUUID) {
        super(villagerUUID, playerUUID);
    }

    @Override
    protected boolean shouldShowPageSelection() {
        return false;
    }

    @Override
    protected boolean shouldUsePlayerModel() {
        return getSelectedPlayerModel() != VillagerLike.PlayerModel.VILLAGER;
    }

    @Override
    protected boolean shouldPrintPlayerHint() {
        return false;
    }

    @Override
    protected void setPage(String page) {
        this.page = page;
        clearWidgets();

        if (page.equals("general")) {
            int y = height / 2 - 40;

            //name
            drawName(width / 2, y);
            y += 24;

            //which model to use
            if (villagerUUID.equals(playerUUID)) {
                addModelSelectionWidgets(width / 2, y);
                y += 24;
            }
            addSlimToggle(width / 2, y);
            doneWidget = addRenderableWidget(new ButtonWidget(width / 2 - DATA_WIDTH + 20, height / 2 + 98,
                    DATA_WIDTH - 40, 20, Component.translatable("gui.done"), button -> {
                CompoundTag patch = createNamePatch();
                if (!patch.isEmpty()) {
                    Network.sendToServer(new VillagerEditorSyncRequest("sync", villagerUUID, patch));
                }
                onClose();
            }));
            doneWidget.active = !MCA.isBlankString(getName().getString());
        }
    }

    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        int y = height / 2 + 44;
        List<Component> wrap = FlowingText.wrap(Component.translatable("gui.villager_editor.customization_hint"), DATA_WIDTH);
        for (Component text : wrap) {
            context.drawCenteredString(font, text, width / 2 + DATA_WIDTH / 2, y, 0xFFFFFFFF);
            y += 10;
        }
    }
}
