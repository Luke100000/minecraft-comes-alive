package net.conczin.mca.item;

import net.conczin.mca.registry.DataComponentsMCA;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.StringSplitter;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class VillagerTrackerTooltipTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void keepsRoundedDistanceInTheSameDimension() throws Exception {
        var line = locationLine(Level.OVERWORLD);
        assertEquals("item.mca.villager_tracker.distance", line.getKey());
        assertEquals(10, line.getArgs()[0]);
    }

    @Test
    void usesDimensionInsteadOfDistanceForAnotherWorld() throws Exception {
        var line = locationLine(Level.NETHER);
        assertEquals("item.mca.villager_tracker.other_dimension", line.getKey(),
                "coordinates from different dimensions must not be presented as a distance");
        assertEquals("minecraft:the_nether", line.getArgs()[0]);
    }

    // Exercise appendHoverText itself, but do not boot a window or load graphical resources.
    private static TranslatableContents locationLine(ResourceKey<Level> targetDimension) throws Exception {
        Field uf = Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        var unsafe = (Unsafe) uf.get(null);
        Minecraft client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        LocalPlayer local = (LocalPlayer) unsafe.allocateInstance(LocalPlayer.class);
        ClientLevel world = (ClientLevel) unsafe.allocateInstance(ClientLevel.class);
        field(Level.class, "dimension").set(world, Level.OVERWORLD);
        field(Entity.class, "level").set(local, world);
        field(Entity.class, "position").set(local, Vec3.atCenterOf(BlockPos.ZERO));
        client.player = local;
        field(Minecraft.class, "font").set(client, new Font(null) {
            @Override
            public StringSplitter getSplitter() {
                return new StringSplitter((character, style) -> 1.0F);
            }
        });
        ItemStack stack = new ItemStack(Holder.direct(Items.COMPASS));
        stack.set(DataComponentsMCA.TRACKER_NAME, "Resident");
        stack.set(DataComponentsMCA.TRACKER_POS, GlobalPos.of(targetDimension, new BlockPos(12, 0, 0)));
        var tracker = (VillagerTrackerItem) unsafe.allocateInstance(VillagerTrackerItem.class);
        field(Item.class, "descriptionId").set(tracker, "item.mca.villager_tracker");
        Field instance = field(Minecraft.class, "instance");
        Object previous = instance.get(null);
        try {
            instance.set(null, client);
            var lines = new ArrayList<Component>();
            tracker.appendHoverText(stack, Item.TooltipContext.EMPTY, TooltipDisplay.DEFAULT, lines::add, TooltipFlag.NORMAL);
            return assertInstanceOf(TranslatableContents.class, lines.get(1).getContents());
        } finally {
            instance.set(null, previous);
        }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
