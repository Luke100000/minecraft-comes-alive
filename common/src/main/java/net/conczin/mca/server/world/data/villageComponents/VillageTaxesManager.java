package net.conczin.mca.server.world.data.villageComponents;

import net.conczin.mca.Config;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;

public class VillageTaxesManager {
    private static final int MAX_STORAGE_SIZE = 1024;

    private static final int MAX_AWARDS_PER_TICK = 128;
    private double pendingCredit;
    private final Village village;
    private record TaxOption(Item item, float price) {}

    public double pendingCredit() { return pendingCredit; }

    public void restoreCredit(double value) {
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("Invalid stored tax credit");
        pendingCredit = value;
    }

    public void absorbCredit(VillageTaxesManager other) {
        pendingCredit = Math.min(Double.MAX_VALUE, pendingCredit + other.pendingCredit);
        other.pendingCredit = 0;
    }


    public VillageTaxesManager(Village village) {
        this.village = village;
    }

    public void taxes(ServerLevel world) {
        double taxes = Config.SERVER.taxesFactor.get().floatValue() * village.getPopulation() * village.getTaxes() + world.random.nextDouble();
        int moodImpact = 0;

        //response
        Component msg;
        float r = village.getTaxes() + (world.random.nextFloat() - 0.5f) * world.random.nextFloat();
        if (village.getTaxes() == 0.0f) {
            msg = Component.translatable("gui.village.taxes.no", village.getName()).withStyle(ChatFormatting.GREEN);
            moodImpact = 5;
            taxes = 0.0;
        } else if (r < 0.1) {
            msg = Component.translatable("gui.village.taxes.more", village.getName()).withStyle(ChatFormatting.GREEN);
            taxes += village.getPopulation() * 0.25;
        } else if (r < 0.3) {
            msg = Component.translatable("gui.village.taxes.happy", village.getName()).withStyle(ChatFormatting.DARK_GREEN);
            moodImpact = 5;
        } else if (r < 0.7) {
            msg = Component.translatable("gui.village.taxes", village.getName());
        } else if (r < 0.8) {
            msg = Component.translatable("gui.village.taxes.sad", village.getName()).withStyle(ChatFormatting.GOLD);
            moodImpact = -5;
        } else if (r < 0.9) {
            msg = Component.translatable("gui.village.taxes.angry", village.getName()).withStyle(ChatFormatting.RED);
            moodImpact = -10;
        } else {
            msg = Component.translatable("gui.village.taxes.riot", village.getName()).withStyle(ChatFormatting.DARK_RED);
            taxes = 0;
        }

        //send all player with rank merchant a notification
        world.players().stream()
                .filter(v -> Tasks.getRank(village, v).isAtLeast(Rank.MERCHANT))
                .forEach(player -> player.displayClientMessage(msg, true));

        //upgrades
        if (village.hasBuilding("library")) {
            taxes *= 1.5;
        }

        pendingCredit = Math.min(Double.MAX_VALUE, pendingCredit + Math.max(0, taxes));
        collectPending(world);
        if (moodImpact != 0) {
            village.pushMood(moodImpact);
        }

        deliverTaxes(world);
    }

    /** Convert a bounded slice; routinely priced villages finish in the first tick. */
    public void collectPending(ServerLevel world) {
        if (!(pendingCredit > 0)) return;
        var choices = new ArrayList<TaxOption>();
        var partial = new HashMap<Item, ArrayDeque<ItemStack>>();
        for (var entry : Config.SERVER.taxesMap().entrySet()) {
            float cost = entry.getValue();
            var id = ResourceLocation.tryParse(entry.getKey());
            if (id == null || !Float.isFinite(cost) || cost <= 0) continue;
            BuiltInRegistries.ITEM.getOptional(id).filter(item -> item != Items.AIR)
                    .ifPresent(item -> {
                        choices.add(new TaxOption(item, cost));
                        partial.computeIfAbsent(item, ignored -> new ArrayDeque<>());
                    });
        }
        for (var stack : village.storageBuffer) {
            var slots = partial.get(stack.getItem());
            if (slots != null && stack.getCount() < stack.getMaxStackSize()
                    && ItemStack.isSameItemSameComponents(stack, stack.getItem().getDefaultInstance())) slots.add(stack);
        }
        var affordable = new ArrayList<TaxOption>();
        for (int draws = 0; draws < MAX_AWARDS_PER_TICK && pendingCredit > 0; draws++) {
            affordable.clear();
            for (var choice : choices) {
                if ((village.storageBuffer.size() < MAX_STORAGE_SIZE || !partial.get(choice.item()).isEmpty())
                        && pendingCredit - choice.price() < pendingCredit
                        && choice.price() * world.random.nextFloat() < pendingCredit) affordable.add(choice);
            }
            if (affordable.isEmpty()) {
                // Same terminal behavior as a completed collection: no candidate fits the remaining budget/storage.
                pendingCredit = 0;
                break;
            }
            var choice = affordable.get(world.random.nextInt(affordable.size()));
            var partialStacks = partial.get(choice.item());
            var stack = partialStacks.peek();
            if (stack == null) {
                stack = new ItemStack(choice.item());
                village.storageBuffer.add(stack);
                if (stack.getMaxStackSize() > 1) partialStacks.add(stack);
            } else {
                stack.grow(1);
                if (stack.getCount() >= stack.getMaxStackSize()) partialStacks.remove();
            }
            pendingCredit = Math.max(0, pendingCredit - choice.price());
        }
        village.markDirty();
    }

    public void deliverTaxes(ServerLevel world) {
        if (village.hasStoredResource() && WorldUtils.isChunkLoaded(world, village.getCenter())) {
            village.getBuildingsOfType("storage").forEach(building -> village.getEffectiveBlocks(building).values().stream()
                    .flatMap(Collection::stream)
                    .forEach(p -> {
                        if (village.hasStoredResource() && WorldUtils.isChunkLoaded(world, p)) {
                            tryToPutIntoInventory(world, p);
                        }
                    }));
        }
    }

    private void tryToPutIntoInventory(ServerLevel world, BlockPos p) {
        BlockState state = world.getBlockState(p);
        if (state.hasBlockEntity()) {
            BlockEntity blockEntity = world.getBlockEntity(p);
            if (blockEntity instanceof Container inventory) {
                Block block = state.getBlock();
                if (inventory instanceof ChestBlockEntity && block instanceof ChestBlock chest) {
                    inventory = ChestBlock.getContainer(chest, state, world, p, true);
                    if (inventory != null) {
                        putIntoInventory(inventory);
                    }
                }
            }
        }
    }

    private void putIntoInventory(Container inventory) {
        boolean changed = false;
        for (int slot = 0; slot < inventory.getContainerSize() && village.hasStoredResource(); slot++) {
            while (village.hasStoredResource()) {
                ItemStack tax = village.storageBuffer.getFirst();
                ItemStack existing = inventory.getItem(slot);
                if (!inventory.canPlaceItem(slot, tax)
                        || !existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, tax)) break;
                int before = existing.getCount();
                int offered = Math.min(tax.getCount(), inventory.getMaxStackSize(tax) - before);
                if (offered <= 0) break;
                inventory.setItem(slot, tax.copyWithCount(before + offered));
                ItemStack inserted = inventory.getItem(slot);
                if (!ItemStack.isSameItemSameComponents(inserted, tax)) break;
                int moved = Math.min(offered, inserted.getCount() - before);
                if (moved <= 0) break;
                changed = true;
                tax.shrink(moved);
                if (tax.isEmpty()) village.storageBuffer.removeFirst();
                else break;
            }
        }
        if (changed) {
            inventory.setChanged();
            village.markDirty();
        }
    }
}
