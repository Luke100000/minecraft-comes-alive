package net.conczin.mca.entity.ai.brain.tasks;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.registry.ProfessionsMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.EntityHitResult;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class ArcherArrowFriendlyFireGameTests {
    private ArcherArrowFriendlyFireGameTests() {
    }

    @GameTest(batch = "mca_archer_arrow_damage_cooldown", templateNamespace = "minecraft", template = "bastion/hoglin_stable/air_base", timeoutTicks = 80)
    public static void archerArrowDamagesTargetDuringHurtCooldown(GameTestHelper helper) {
        VillagerEntityMCA archer = spawnVillager(helper, helper.absolutePos(new BlockPos(2, 2, 4)), true);
        VillagerEntityMCA ordinary = spawnVillager(helper, helper.absolutePos(new BlockPos(4, 2, 4)), false);
        Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (target == null) throw new IllegalStateException("failed to create zombie target");
        target.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(8, 2, 4))));
        target.setNoAi(true);
        target.setNoGravity(true);
        helper.getLevel().addFreshEntity(target);

        try {
            float initialHealth = target.getHealth();
            new ImpactArrow(ordinary).hit(target);
            float damagedHealth = target.getHealth();
            helper.assertTrue(damagedHealth < initialHealth, "first ordinary arrow did not damage the target");

            new ImpactArrow(ordinary).hit(target);
            helper.assertTrue(target.getHealth() == damagedHealth,
                    "ordinary arrow incorrectly bypassed the native hurt cooldown");

            new ImpactArrow(archer).hit(target);
            helper.assertTrue(target.getHealth() < damagedHealth,
                    "MCA archer arrow was rejected during the hurt cooldown");
            helper.succeed();
        } finally {
            archer.discard();
            ordinary.discard();
            target.discard();
        }
    }

    private static final class ImpactArrow extends Arrow {
        ImpactArrow(LivingEntity owner) {
            super(owner.level(), owner, Items.ARROW.getDefaultInstance(), Items.BOW.getDefaultInstance());
            setBaseDamage(2.0D);
            setDeltaMovement(new Vec3(1.0D, 0.0D, 0.0D));
        }

        void hit(LivingEntity target) {
            // Exercise the real arrow hit pipeline at a controlled, same-tick impact boundary.
            try {
                onHitEntity(new EntityHitResult(target));
            } finally {
                discard();
            }
        }
    }

    @GameTest(batch = "mca_archer_arrow_friendly_fire", templateNamespace = "minecraft", template = "bastion/hoglin_stable/air_base", timeoutTicks = 80)
    public static void arrowPassesThroughVillagerAndHitsHostile(GameTestHelper helper) {
        clearArrowLane(helper);

        BlockPos archerPos = helper.absolutePos(new BlockPos(2, 2, 4));
        BlockPos villagerPos = helper.absolutePos(new BlockPos(5, 2, 4));
        BlockPos targetPos = helper.absolutePos(new BlockPos(8, 2, 4));

        VillagerEntityMCA archer = spawnVillager(helper, archerPos, true);
        VillagerEntityMCA bystander = spawnVillager(helper, villagerPos, false);
        Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (target == null) {
            throw new IllegalStateException("failed to create zombie target");
        }
        target.snapTo(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 0.5D);
        target.setNoAi(true);
        target.setNoGravity(true);
        helper.getLevel().addFreshEntity(target);

        float bystanderHealth = bystander.getHealth();
        float targetHealth = target.getHealth();

        ItemStack bow = Items.BOW.getDefaultInstance();
        archer.setItemSlot(EquipmentSlot.MAINHAND, bow);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(archer, Items.ARROW.getDefaultInstance(), 1.0F, bow);
        arrow.setNoGravity(true);
        arrow.setPos(archer.getX(), bystander.getY() + bystander.getBbHeight() * 0.5D, archer.getZ());
        arrow.shoot(1.0D, 0.0D, 0.0D, 1.5F, 0.0F);
        helper.getLevel().addFreshEntity(arrow);

        helper.runAfterDelay(20, () -> {
            helper.assertTrue(bystander.getHealth() == bystanderHealth,
                    "archer arrow damaged the villager in front of its target");
            helper.assertTrue(target.getHealth() < targetHealth,
                    "archer arrow did not continue through the villager to hit the hostile target");
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_archer_arrow_golem_friendly_fire", templateNamespace = "minecraft", template = "bastion/hoglin_stable/air_base", timeoutTicks = 80)
    public static void arrowPassesThroughIronGolemAndHitsHostile(GameTestHelper helper) {
        clearArrowLane(helper);

        BlockPos archerPos = helper.absolutePos(new BlockPos(2, 2, 4));
        BlockPos golemPos = helper.absolutePos(new BlockPos(5, 2, 4));
        BlockPos targetPos = helper.absolutePos(new BlockPos(8, 2, 4));

        VillagerEntityMCA archer = spawnVillager(helper, archerPos, true);
        IronGolem golem = EntityTypes.IRON_GOLEM.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (golem == null) {
            throw new IllegalStateException("failed to create iron golem bystander");
        }
        golem.snapTo(golemPos.getX() + 0.5D, golemPos.getY(), golemPos.getZ() + 0.5D);
        golem.setNoAi(true);
        golem.setNoGravity(true);
        helper.getLevel().addFreshEntity(golem);

        Zombie target = EntityTypes.ZOMBIE.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (target == null) {
            throw new IllegalStateException("failed to create zombie target");
        }
        target.snapTo(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 0.5D);
        target.setNoAi(true);
        target.setNoGravity(true);
        helper.getLevel().addFreshEntity(target);

        float golemHealth = golem.getHealth();
        float targetHealth = target.getHealth();

        ItemStack bow = Items.BOW.getDefaultInstance();
        archer.setItemSlot(EquipmentSlot.MAINHAND, bow);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(archer, Items.ARROW.getDefaultInstance(), 1.0F, bow);
        arrow.setNoGravity(true);
        arrow.setPos(archer.getX(), golem.getY() + golem.getBbHeight() * 0.5D, archer.getZ());
        arrow.shoot(1.0D, 0.0D, 0.0D, 1.5F, 0.0F);
        helper.getLevel().addFreshEntity(arrow);

        helper.runAfterDelay(20, () -> {
            helper.assertTrue(golem.getHealth() == golemHealth,
                    "archer arrow damaged the iron golem in front of its target");
            helper.assertTrue(target.getHealth() < targetHealth,
                    "archer arrow did not continue through the iron golem to hit the hostile target");
            helper.succeed();
        });
    }

    private static void clearArrowLane(GameTestHelper helper) {
        for (int x = 1; x <= 9; x++) {
            for (int y = 2; y <= 3; y++) {
                for (int z = 3; z <= 5; z++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
    }

    private static VillagerEntityMCA spawnVillager(GameTestHelper helper, BlockPos pos, boolean archer) {
        helper.getLevel().getChunk(pos);
        var builder = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(pos));
        if (archer) {
            builder.withProfession(ProfessionsMCA.ARCHER);
        }
        VillagerEntityMCA villager = builder.spawn(EntitySpawnReason.STRUCTURE);
        villager.setNoAi(true);
        villager.setNoGravity(true);
        return villager;
    }
}
