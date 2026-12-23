package net.conczin.mca.server.world.data.villageComponents;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class VillageTaxesManager {
    private static final int MAX_STORAGE_SIZE = 1024;
    private static final int MAX_DAILY_DRAWS = 4096;

    private final Village village;

    public VillageTaxesManager(Village village) {
        this.village = village;
    }

    public void taxes(ServerLevel world) {
        double taxes = Config.getInstance().taxesFactor * village.getPopulation() * village.getTaxes() + world.getRandom().nextDouble();
        int moodImpact = 0;

        //response
        Component msg;
        float r = village.getTaxes() + (world.getRandom().nextFloat() - 0.5f) * world.getRandom().nextFloat();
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
                .forEach(player -> player.sendSystemMessage(msg));

        //upgrades
        if (village.hasBuilding("library")) {
            taxes *= 1.5;
        }

        boolean accrued = false;
        if (Double.isFinite(taxes) && taxes > 0.0) {
            List<TaxItem> items = validTaxItems(Config.getInstance().taxesMap);
            List<TaxItem> candidates = new ArrayList<>(items.size());
            // Bound one village's work even with tiny positive prices or a huge budget.
            for (int draws = 0; draws < MAX_DAILY_DRAWS && taxes > 0.0; draws++) {
                candidates.clear();
                for (TaxItem entry : items) {
                    if (taxes - entry.price() < taxes && entry.price() * world.getRandom().nextFloat() < taxes) {
                        candidates.add(entry);
                    }
                }
                if (candidates.isEmpty()) break;

                TaxItem choice = candidates.get(world.getRandom().nextInt(candidates.size()));
                taxes -= choice.price();
                Item item = choice.item();
                Optional<ItemStack> stack = village.storageBuffer.stream()
                        .filter(i -> i.is(item) && i.getCount() < i.getMaxStackSize()).findAny();
                if (stack.isPresent()) {
                    stack.get().grow(1);
                    accrued = true;
                } else if (village.storageBuffer.size() < MAX_STORAGE_SIZE) {
                    village.storageBuffer.add(new ItemStack(item, 1));
                    accrued = true;
                } else {
                    // Capacity cannot reopen until delivery; don't keep drawing an item we can't store.
                    items.removeIf(entry -> entry.item() == item);
                }
            }
        }

        if (accrued) village.markDirty();
        if (moodImpact != 0) {
            village.pushMood(moodImpact);
        }

        deliverTaxes(world);
    }

    private static List<TaxItem> validTaxItems(Map<String, Float> prices) {
        if (prices == null) return List.of();

        List<TaxItem> items = new ArrayList<>();
        prices.forEach((name, price) -> {
            Identifier id = name == null ? null : Identifier.tryParse(name);
            Item item = id == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(id);
            if (item != Items.AIR && price != null && Float.isFinite(price) && price > 0.0F) {
                items.add(new TaxItem(item, price));
            } else {
                MCA.LOGGER.warn("Ignoring invalid village tax entry '{}'. Use a registered item and a positive, finite price.", name);
            }
        });
        return items;
    }

    private record TaxItem(Item item, float price) {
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
            ItemStack existing = inventory.getItem(slot);
            if (!existing.isEmpty() && existing.getCount() >= inventory.getMaxStackSize(existing)) continue;

            for (Iterator<ItemStack> pending = village.storageBuffer.iterator(); pending.hasNext();) {
                ItemStack tax = pending.next();
                if (!inventory.canPlaceItem(slot, tax)
                        || !existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, tax)) continue;
                int before = existing.getCount();
                int offered = Math.min(tax.getCount(), inventory.getMaxStackSize(tax) - before);
                if (offered <= 0) continue;
                inventory.setItem(slot, tax.copyWithCount(before + offered));
                ItemStack inserted = inventory.getItem(slot);
                if (!ItemStack.isSameItemSameComponents(inserted, tax)) break;
                int moved = Math.min(offered, inserted.getCount() - before);
                if (moved <= 0) break;
                changed = true;
                tax.shrink(moved);
                if (tax.isEmpty()) pending.remove();
                else break;

                existing = inserted;
                if (existing.getCount() >= inventory.getMaxStackSize(existing)) break;
            }
        }
        if (changed) {
            inventory.setChanged();
            village.markDirty();
        }
    }
}
