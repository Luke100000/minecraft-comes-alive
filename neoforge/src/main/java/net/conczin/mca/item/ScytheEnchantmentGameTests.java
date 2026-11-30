package net.conczin.mca.item;

import net.conczin.mca.registry.ItemsMCA;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class ScytheEnchantmentGameTests {
    private ScytheEnchantmentGameTests() {
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void survivalAnvilAppliesMendingToScythe(GameTestHelper helper) {
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.giveExperienceLevels(30);
        helper.assertFalse(player.getAbilities().instabuild, "test must use survival enchantment rules");
        var mending = helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.MENDING);
        var anvil = new AnvilMenu(0, player.getInventory());
        ItemStack scythe = new ItemStack(ItemsMCA.SCYTHE);
        anvil.getSlot(AnvilMenu.INPUT_SLOT).set(scythe);
        anvil.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(EnchantedBookItem.createForEnchantment(new EnchantmentInstance(mending, 1)));

        ItemStack result = anvil.getSlot(AnvilMenu.RESULT_SLOT).getItem();
        helper.assertTrue(result.is(ItemsMCA.SCYTHE) && EnchantmentHelper.getItemEnchantmentLevel(mending, result) == 1,
                "survival anvil must produce a scythe with Mending I");
        helper.succeed();
    }
}
