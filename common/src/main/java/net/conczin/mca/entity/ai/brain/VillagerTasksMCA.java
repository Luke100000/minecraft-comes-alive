package net.conczin.mca.entity.ai.brain;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.mojang.datafixers.util.Pair;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.EquipmentSet;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.ActivitiesMCA;
import net.conczin.mca.entity.ai.BedPoiCompatibility;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.Mourning;
import net.conczin.mca.entity.ai.RangedWeaponHelper;
import net.conczin.mca.entity.ai.SchedulesMCA;
import net.conczin.mca.entity.ai.SensorsMCA;
import net.conczin.mca.entity.ai.brain.sensor.GuardEnemiesSensor;
import net.conczin.mca.entity.ai.brain.tasks.*;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.FishingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.HarvestingTask;
import net.conczin.mca.entity.ai.brain.tasks.chore.HuntingTask;
import net.conczin.mca.entity.ai.navigation.BedApproachTarget;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.server.world.data.VillageManager;
import net.conczin.mca.server.world.data.villageComponents.VillageGuardsManager;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.*;
import net.minecraft.world.entity.ai.behavior.declarative.BehaviorBuilder;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.sensing.Sensor;
import net.minecraft.world.entity.ai.sensing.SensorType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.Optional;

public class VillagerTasksMCA {
    public static final int WANTED_ITEM_RANGE = 4;
    private static final float GRIEVING_WALK_SPEED = 0.5F;
    private static final int GRIEVING_PATH_TIMEOUT = 1200;

    public static final ImmutableList<MemoryModuleType<?>> MEMORY_TYPES = ImmutableList.of(
            MemoryModuleType.HOME,
            MemoryModuleType.JOB_SITE,
            MemoryModuleType.POTENTIAL_JOB_SITE,
            MemoryModuleType.MEETING_POINT,
            MemoryModuleType.NEAREST_LIVING_ENTITIES,
            MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
            MemoryModuleType.VISIBLE_VILLAGER_BABIES,
            MemoryModuleType.NEAREST_PLAYERS,
            MemoryModuleType.NEAREST_VISIBLE_PLAYER,
            MemoryModuleType.NEAREST_VISIBLE_ATTACKABLE_PLAYER,
            MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM,
            MemoryModuleType.ITEM_PICKUP_COOLDOWN_TICKS,
            MemoryModuleType.WALK_TARGET,
            MemoryModuleType.LOOK_TARGET,
            MemoryModuleType.INTERACTION_TARGET,
            MemoryModuleType.BREED_TARGET,
            MemoryModuleType.PATH,
            MemoryModuleType.DOORS_TO_CLOSE,
            MemoryModuleTypeMCA.FOLDED_TRAPDOORS,
            MemoryModuleType.NEAREST_BED,
            MemoryModuleType.HURT_BY,
            MemoryModuleType.HURT_BY_ENTITY,
            MemoryModuleType.NEAREST_HOSTILE,
            MemoryModuleType.SECONDARY_JOB_SITE,
            MemoryModuleType.HIDING_PLACE,
            MemoryModuleType.HEARD_BELL_TIME,
            MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE,
            MemoryModuleType.LAST_SLEPT,
            MemoryModuleType.LAST_WOKEN,
            MemoryModuleType.LAST_WORKED_AT_POI,
            MemoryModuleType.GOLEM_DETECTED_RECENTLY,
            MemoryModuleType.ATTACK_TARGET,
            MemoryModuleType.ATTACK_COOLING_DOWN,
            MemoryModuleTypeMCA.PLAYER_FOLLOWING,
            MemoryModuleTypeMCA.STAYING,
            MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY,
            MemoryModuleTypeMCA.NEAREST_IGNITED_CREEPER,
            MemoryModuleTypeMCA.WEARS_ARMOR,
            MemoryModuleTypeMCA.SMALL_BOUNTY,
            MemoryModuleTypeMCA.HIT_BY_PLAYER,
            MemoryModuleTypeMCA.MOURNING_SITE,
            MemoryModuleTypeMCA.MOURNING_POSITION,
            MemoryModuleTypeMCA.MOURNING_AMBIENT,
            MemoryModuleTypeMCA.LAST_AMBIENT_MOURNING,
            MemoryModuleTypeMCA.MOURNING_RETRY_AT,
            MemoryModuleTypeMCA.MOURNING_PREVIOUS_MAIN_HAND,
            MemoryModuleTypeMCA.MOURNING_FLOWER,
            MemoryModuleTypeMCA.FORCED_HOME,
            MemoryModuleTypeMCA.RANGED_COMBAT_STATE,
            MemoryModuleTypeMCA.UNREACHABLE_COMBAT_TARGETS,
            MemoryModuleTypeMCA.CANT_REACH_WALK_TARGET,
            MemoryModuleTypeMCA.SHELTER_BED
    );

    public static final ImmutableList<SensorType<? extends Sensor<? super Villager>>> SENSOR_TYPES = ImmutableList.of(
            SensorsMCA.GUARD_ENEMIES,
            SensorType.NEAREST_PLAYERS,
            SensorsMCA.SLEEP_AWARE_ITEMS,
            SensorsMCA.SLEEP_AWARE_BED,
            SensorType.HURT_BY,
            SensorsMCA.CONFIGURED_HOSTILES,
            SensorsMCA.SLEEP_AWARE_SECONDARY_POIS,
            SensorsMCA.SLEEP_AWARE_GOLEM,
            SensorsMCA.VILLAGER_BABIES,
            SensorsMCA.EXPLODING_CREEPER
    );

    @SuppressWarnings("deprecation")
    public static Brain.Provider<VillagerEntityMCA> createProfile() {
        return Brain.provider(MEMORY_TYPES, SENSOR_TYPES, body -> java.util.List.of());
    }

    /** Only the default activity packages include item pursuit and bed play. */
    public static boolean usesDefaultActivities(VillagerEntityMCA villager) {
        return AgeState.byCurrentAge(villager.getAge()) != AgeState.BABY
                && villager.requiresHome()
                && !villager.getBrain().hasMemoryValue(MemoryModuleTypeMCA.STAYING)
                && !villager.getBrain().hasMemoryValue(MemoryModuleTypeMCA.PLAYER_FOLLOWING);
    }

    public static Brain<VillagerEntityMCA> initializeTasks(VillagerEntityMCA villager, Brain<VillagerEntityMCA> brain) {
        VillagerProfession profession = villager.getVillagerData().profession().value();
        AgeState age = villager.getAgeState();

        boolean noDefault = false;

        if (brain.getMemoryInternal(MemoryModuleTypeMCA.STAYING).isPresent()) {
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getStayingPackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getImportantCorePackage(0.5f), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getSelfDefencePackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PANIC, VillagerTasksMCA.getPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            noDefault = true;
        } else if (brain.getMemoryInternal(MemoryModuleTypeMCA.PLAYER_FOLLOWING).isPresent()) {
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getFollowingPackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getImportantCorePackage(0.5f), ImmutableSet.of(), ImmutableSet.of());
            if (villager.isGuard()) {
                brain.addActivity(Activity.CORE, VillagerTasksMCA.getGuardCorePackage(villager), ImmutableSet.of(), ImmutableSet.of());
                brain.addActivity(Activity.PANIC, VillagerTasksMCA.getGuardPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            } else {
                brain.addActivity(Activity.CORE, VillagerTasksMCA.getSelfDefencePackage(), ImmutableSet.of(), ImmutableSet.of());
                brain.addActivity(Activity.PANIC, VillagerTasksMCA.getPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            }
            noDefault = true;
        } else if (profession == ProfessionsMCA.MERCENARY) {
            brain.setSchedule(SchedulesMCA.GUESTS);
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getImportantCorePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.IDLE, VillagerTasksMCA.getMercenaryPackage(0.5f), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getGuardCorePackage(villager), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PANIC, VillagerTasksMCA.getPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.REST, VillagerTasksMCA.getRestPackage(0.5F),
                    ImmutableSet.of(Pair.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT)),
                    ImmutableSet.of(MemoryModuleTypeMCA.SHELTER_BED));
            brain.addActivity(ActivitiesMCA.CHORE, VillagerTasksMCA.getChorePackage(), ImmutableSet.of(), ImmutableSet.of());
            noDefault = true;
        } else if (!villager.requiresHome()) {
            boolean innGuest = villager.isInnGuest();
            // Without a WORK package the vanilla brain falls back to IDLE during working hours.
            brain.setSchedule(innGuest ? SchedulesMCA.DEFAULT : SchedulesMCA.GUESTS);
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getImportantCorePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            if (innGuest) {
                brain.addActivity(Activity.CORE, ImmutableList.of(Pair.of(10, findMeetingPoint())), ImmutableSet.of(), ImmutableSet.of());
                addMeetingActivity(brain);
                brain.addActivity(Activity.IDLE, getAdventurerPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            } else {
                brain.addActivity(Activity.IDLE, getWandererPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            }
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getSelfDefencePackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PANIC, VillagerTasksMCA.getPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.REST, VillagerTasksMCA.getRestPackage(0.5F),
                    ImmutableSet.of(Pair.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT)), ImmutableSet.of(MemoryModuleTypeMCA.SHELTER_BED));
            noDefault = true;
        } else if (age == AgeState.BABY) {
            brain.setSchedule(EnvironmentAttributes.BABY_VILLAGER_ACTIVITY);
            // Babies do not play, work, or claim homes, but still need basic survival movement.
            brain.addActivity(Activity.CORE, ImmutableList.of(
                    Pair.of(0, new Swim<>(0.8F)),
                    Pair.of(1, new WanderOrTeleportToTargetTask())), ImmutableSet.of(), ImmutableSet.of());
            brain.setCoreActivities(ImmutableSet.of(Activity.CORE));
            brain.setDefaultActivity(Activity.IDLE);
            brain.setActiveActivityIfPossible(Activity.IDLE);
            return brain;
        } else if (age != AgeState.ADULT) {
            brain.setSchedule(EnvironmentAttributes.BABY_VILLAGER_ACTIVITY);
            brain.addActivity(Activity.PLAY, VillagerTasksMCA.getPlayPackage(1.0F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getSelfDefencePackage(), ImmutableSet.of(), ImmutableSet.of());
        } else if (villager.isGuard()) {
            brain.setSchedule(SchedulesMCA.getTypeSchedule(villager, SchedulesMCA.GUARD, SchedulesMCA.GUARD_NIGHT));
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getGuardCorePackage(villager), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.WORK, VillagerTasksMCA.getGuardWorkPackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PANIC, VillagerTasksMCA.getGuardPanicPackage(0.5f), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.RAID, VillagerTasksMCA.getGuardWorkPackage(), ImmutableSet.of(), ImmutableSet.of());
        } else {
            brain.setSchedule(SchedulesMCA.getTypeSchedule(villager));
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getWorkingCorePackage(profession, 0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(
                    Activity.WORK,
                    VillagerTasksMCA.getWorkPackage(profession, 0.5F),
                    ImmutableSet.of(Pair.of(MemoryModuleType.JOB_SITE, MemoryStatus.VALUE_PRESENT)),
                    ImmutableSet.of()
            );
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getSelfDefencePackage(), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.RAID, VillagerTasksMCA.getRaidPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
        }

        brain.addActivity(ActivitiesMCA.GRIEVE, VillagerTasksMCA.getGrievingPackage(), ImmutableSet.of(), ImmutableSet.of());

        if (!noDefault) {
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getImportantCorePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.CORE, VillagerTasksMCA.getCorePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            addMeetingActivity(brain);
            brain.addActivity(Activity.REST, VillagerTasksMCA.getRestPackage(0.5F),
                    ImmutableSet.of(Pair.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT)),
                    ImmutableSet.of(MemoryModuleTypeMCA.SHELTER_BED));
            brain.addActivity(Activity.IDLE, VillagerTasksMCA.getIdlePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PANIC, VillagerTasksMCA.getPanicPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.PRE_RAID, VillagerTasksMCA.getPreRaidPackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(Activity.HIDE, VillagerTasksMCA.getHidePackage(0.5F), ImmutableSet.of(), ImmutableSet.of());
            brain.addActivity(ActivitiesMCA.CHORE, VillagerTasksMCA.getChorePackage(), ImmutableSet.of(), ImmutableSet.of());
        }

        brain.setCoreActivities(ImmutableSet.of(Activity.CORE));
        brain.setDefaultActivity(Activity.IDLE);
        brain.setActiveActivityIfPossible(Activity.IDLE);
        brain.updateActivityFromSchedule(villager.level().environmentAttributes(), villager.level().getGameTime(), villager.position());

        return brain;
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getStayingPackage() {
        return ImmutableList.of(
                Pair.of(0, new StayTask()),
                getFullLookBehavior()
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getFollowingPackage() {
        return ImmutableList.of(
                Pair.of(0, new FollowTask()),
                getMinimalLookBehavior()
        );
    }

    @SuppressWarnings("unchecked")
    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getImportantCorePackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, EraseMemoryIf.<VillagerEntityMCA>create(v -> !v.getBrain().isActive(Activity.REST)
                        || v.getBrain().hasMemoryValue(MemoryModuleType.HOME),
                        MemoryModuleTypeMCA.SHELTER_BED)),
                Pair.of(0, new Swim<>(0.8F)),
                Pair.of(0, new SmarterOpenDoorsTask()),
                Pair.of(0, new LookAtTargetSink(45, 90)),
                Pair.of(0, WakeUp.create()),
                Pair.of(0, new DeliverMessageTask()),
                Pair.of(1, new WanderOrTeleportToTargetTask()),
                Pair.of(3, new InteractTask(speedModifier)),
                Pair.of(10, new ExtendedFindPointOfInterestTask(registryEntry -> registryEntry.is(PoiTypes.HOME), MemoryModuleType.HOME, false, Optional.of((byte) 14),
                        villager -> villager.getResidency().onHomeClaimed(),
                        (entity, pos) -> entity.getResidency().canClaimNewHome(VillageManager.get((ServerLevel) entity.level()), pos)))
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getCorePackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, new GreetPlayerTask()),
                Pair.of(0, ReactToBell.create()),
                Pair.of(0, SetRaidStatus.create()),
                Pair.of(5, GoToWantedItem.create(speedModifier, false, WANTED_ITEM_RANGE)),
                Pair.of(10, findMeetingPoint())
        );
    }

    private static ExtendedFindPointOfInterestTask findMeetingPoint() {
        return new ExtendedFindPointOfInterestTask(poi -> poi.is(PoiTypes.MEETING), MemoryModuleType.MEETING_POINT,
                true, Optional.of((byte) 14), villager -> {
            if (!villager.requiresHome()) return;
            villager.getBrain().getMemory(MemoryModuleType.MEETING_POINT)
                    .filter(p -> p.dimension() == villager.level().dimension()).ifPresent(p -> {
                        VillageManager.get((ServerLevel) villager.level()).reportBuildingImmediately(p.pos());
                        villager.getResidency().reconcileVillageMembership();
                    });
        });
    }

    private static void addMeetingActivity(Brain<VillagerEntityMCA> brain) {
        brain.addActivity(Activity.MEET, getMeetPackage(0.5F),
                ImmutableSet.of(Pair.of(MemoryModuleType.MEETING_POINT, MemoryStatus.VALUE_PRESENT)), ImmutableSet.of());
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getWorkingCorePackage(VillagerProfession profession, float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, ValidateNearbyPoi.create(profession.heldJobSite(), MemoryModuleType.JOB_SITE)),
                Pair.of(0, ValidateNearbyPoi.create(profession.acquirableJobSite(), MemoryModuleType.POTENTIAL_JOB_SITE)),
                Pair.of(2, PoiCompetitorScan.create()),
                Pair.of(3, new LookAndFollowTradingPlayerSink(speedModifier)),
                Pair.of(6, LazyFindPointOfInterestTask.create(profession.acquirableJobSite(), MemoryModuleType.JOB_SITE, MemoryModuleType.POTENTIAL_JOB_SITE, true, Optional.empty())),
                Pair.of(7, new ScheduledGoToPotentialJobSiteTask(speedModifier)),
                Pair.of(8, YieldJobSite.create(speedModifier)),
                Pair.of(10, AssignProfessionFromJobSite.create()),
                Pair.of(10, LoseUnimportantJobTask.create())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getSelfDefencePackage() {
        return ImmutableList.of(
                Pair.of(0, new VillagerPanicTrigger()),
                Pair.of(1, new EquipmentTask(VillagerTasksMCA::isInDanger, v -> EquipmentSet.NAKED)),
                Pair.of(2, new ExtendedMeleeAttackTask(15, 2.5F, MemoryModuleType.NEAREST_HOSTILE))
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getGuardCorePackage(VillagerEntityMCA villager) {
        return ImmutableList.of(
                Pair.of(0, new ConditionalTask<>(
                        new VillagerPanicTrigger() {
                            @Override
                            protected boolean canStillUse(ServerLevel world, Villager guard, long time) {
                                // REST may reclaim activity after this trigger starts. Stop and
                                // rearm it so the next injury-memory tick can enter PANIC again.
                                return super.canStillUse(world, guard, time)
                                        && guard.getBrain().isActive(Activity.PANIC);
                            }
                        },
                        // The vanilla trigger changes activity only in start().
                        // Wait for danger memory so it cannot start inert and remain running.
                        guard -> guardTooHurt(guard)
                                && (VillagerPanicTrigger.isHurt(guard)
                                || VillagerPanicTrigger.hasHostile(guard))
                )),
                Pair.of(0,
                        new SayTask("villager.retreat", 100, e -> VillagerTasksMCA.guardTooHurt(e) && e.getVillagerBrain().isPanicking())
                ),
                Pair.of(0,
                        new SayTask("villager.attack", 160, e -> getPreferredTarget(e).isPresent())
                ),
                // REST can stay active after target selection. Get up before self-defence
                // or equipment runs, using the same off-duty rules as StartAttacking.
                Pair.of(0, BehaviorBuilder.<VillagerEntityMCA>create(context -> context.point((world, guard, time) -> {
                    if (!guard.isSleeping()) return false;
                    if (!guard.getBrain().isActive(Activity.PANIC) && getPreferredTarget(guard).isEmpty()) return false;
                    guard.stopSleeping();
                    return true;
                }))),
                // self-defence while fleeing
                Pair.of(0, new ConditionalTask<>(
                        new ExtendedMeleeAttackTask(15, 2.5F, MemoryModuleType.NEAREST_HOSTILE),
                        VillagerTasksMCA::guardTooHurt
                )),
                Pair.of(1, new EquipmentTask(VillagerTasksMCA::isOnDuty, v -> v.getResidency().getHomeVillage()
                        .map(village -> village.getVillageGuardsManager().getGuardEquipment(v.getProfession(), v.getDominantHand()))
                        .orElseGet(() -> v.getProfession() == ProfessionsMCA.ARCHER
                                ? VillageGuardsManager.getEquipmentFor(v.getDominantHand(), EquipmentSet.ARCHER_0, EquipmentSet.ARCHER_0_LEFT)
                                : VillageGuardsManager.getEquipmentFor(v.getDominantHand(), EquipmentSet.GUARD_0, EquipmentSet.GUARD_0_LEFT)))),
                Pair.of(2, StartAttacking.create((level, body) -> true, (level, body) -> VillagerTasksMCA.getPreferredTarget(body))),
                Pair.of(3, StopAttackingIfTargetInvalid.create(
                        (level, livingEntity) -> !VillagerTasksMCA.isPreferredTarget(villager, livingEntity),
                        VillagerTasksMCA::onGuardTargetErased,
                        false
                )),
                Pair.of(4, new ArcherMovementTask<>(RangedWeaponHelper.GUARD_ATTACK_RANGE)),
                Pair.of(5, new BowTask<>(20, RangedWeaponHelper.GUARD_ATTACK_RANGE)),
                Pair.of(7, new ConditionalTask<>(
                        SetWalkTargetFromAttackTargetIfTargetOutOfReach.create(0.75F),
                        (VillagerEntityMCA v) -> !VillagerTasksMCA.isHoldingRangedWeapon(v)
                )),
                Pair.of(8, new ConditionalTask<>(
                        new ExtendedMeleeAttackTask(20, 2.0F),
                        (VillagerEntityMCA v) -> !VillagerTasksMCA.isHoldingRangedWeapon(v)
                )),
                Pair.of(9, new ExtendedCrossbowAttackTask<VillagerEntityMCA, VillagerEntityMCA>())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getGuardWorkPackage() {
        return ImmutableList.of(
                Pair.of(10, new PatrolVillageTask(4, 0.4f)),
                Pair.of(10, new ConditionalTask<>(
                        new VillagerStrollTask(RandomStroll.stroll(0.4f)),
                        VillagerTasksMCA::shouldUseHomelessGuardStroll
                )),
                Pair.of(99, UpdateActivityFromSchedule.create())
        );
    }

    private static boolean shouldUseHomelessGuardStroll(VillagerEntityMCA villager) {
        return villager.getResidency().getHomeVillage().isEmpty()
               && villager.getBrain().getMemoryInternal(MemoryModuleType.ATTACK_TARGET).isEmpty()
               && villager.getBrain().getMemoryInternal(MemoryModuleType.INTERACTION_TARGET).isEmpty();
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getGuardPanicPackage(float speedModifier) {
        float f = speedModifier * 1.5F;
        return ImmutableList.of(
                Pair.of(0, new ConditionalTask<>(
                        UpdateActivityFromSchedule.create(),
                        villager -> !guardTooHurt(villager)
                )),
                Pair.of(1, new ConditionalTask<>(
                        VillagerCalmDown.create(),
                        VillagerTasksMCA::shouldCalmDown
                )),
                Pair.of(2, SetWalkTargetAwayFrom.entity(MemoryModuleType.NEAREST_HOSTILE, f, 6, false)),
                Pair.of(2, SetWalkTargetAwayFrom.entity(MemoryModuleType.HURT_BY_ENTITY, f, 6, false)),
                Pair.of(3, VillageBoundRandomStroll.create(f, 2, 2)),
                // Fall back to omni-directional safe-ground escape when the narrow village-biased stroll cannot clear a local hazard.
                Pair.of(4, RandomStroll.stroll(f, 6, 4)),
                getMinimalLookBehavior()
        );
    }

    private static boolean guardTooHurt(VillagerEntityMCA villager) {
        return villager.getHealth() < villager.getMaxHealth() * 0.25;
    }

    private static boolean shouldCalmDown(VillagerEntityMCA villager) {
        return !villager.isGuard() || !guardTooHurt(villager) || !hasActiveRangedPressure(villager);
    }

    private static boolean hasActiveRangedPressure(VillagerEntityMCA villager) {
        // HurtBySensor remembers an actual attacker beyond LivingEntity's 100-tick
        // hurt reference. Current targeting, range and LOS bound that memory's
        // relevance; low health or an old injury alone cannot prolong panic.
        LivingEntity attacker = villager.getBrain().getMemoryInternal(MemoryModuleType.HURT_BY_ENTITY)
                .orElseGet(villager::getLastHurtByMob);
        return attacker instanceof RangedAttackMob && attacker instanceof Mob mob
                && mob.getTarget() == villager
                && RangedWeaponHelper.isValidAttackTarget(villager, attacker)
                && !attacker.isRemoved()
                && villager.distanceToSqr(attacker) <= 256.0D
                && villager.getSensing().hasLineOfSight(attacker);
    }

    private static Optional<LivingEntity> getPreferredTarget(VillagerEntityMCA villager) {
        return getPreferredTarget(villager, villager.getLastHurtByMob());
    }

    private static Optional<LivingEntity> getPreferredTarget(VillagerEntityMCA villager, LivingEntity selfAttacker) {
        if (guardTooHurt(villager)) {
            return Optional.empty();
        } else {
            if (villager.getProfession() == ProfessionsMCA.ARCHER && RangedWeaponHelper.isHoldingSupportedWeapon(villager)) {
                Optional<LivingEntity> immediate = ArcherMovementTask.findImmediateArcherAttacker(villager)
                        .filter(attacker -> shouldRespondToGuardEnemy(villager, attacker));
                if (immediate.isPresent()) {
                    return immediate;
                }
            }
            Optional<LivingEntity> current = villager.getBrain().getMemoryInternal(MemoryModuleType.ATTACK_TARGET);
            Optional<LivingEntity> primary = villager.getBrain().getMemoryInternal(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY);
            if (current.isPresent() && shouldKeepAttackTarget(villager, current.get())) {
                if (selfAttacker != null && selfAttacker != current.get()
                        && shouldRespondToGuardEnemy(villager, selfAttacker)
                        && !canEngageTarget(villager, current.get())
                        && canEngageTarget(villager, selfAttacker)) {
                    return Optional.of(selfAttacker);
                }
                double rangeSquared = RangedWeaponHelper.getAttackRangeSquared(villager,
                        RangedWeaponHelper.GUARD_ATTACK_RANGE * RangedWeaponHelper.GUARD_ATTACK_RANGE);
                if (villager.getProfession() == ProfessionsMCA.ARCHER
                        && RangedWeaponHelper.isFlyingTargetAboveRange(villager, current.get(), rangeSquared)
                        && primary.isPresent() && primary.get() != current.get()
                        && shouldRespondToGuardEnemy(villager, primary.get())
                        && villager.distanceToSqr(primary.get()) <= rangeSquared
                        && villager.getSensing().hasLineOfSight(primary.get())
                        && RangedWeaponHelper.canShootFrom(villager, villager.position(), primary.get())) {
                    return primary;
                }
                return current;
            }

            if (primary.isPresent() && shouldRespondToGuardEnemy(villager, primary.get())) {
                return primary;
            } else {
                return Optional.empty();
            }
        }
    }

    private static boolean canEngageTarget(VillagerEntityMCA guard, LivingEntity target) {
        if (!guard.getSensing().hasLineOfSight(target)) {
            return false;
        }
        if (!RangedWeaponHelper.isHoldingSupportedWeapon(guard)) {
            return guard.isWithinMeleeAttackRange(target);
        }
        double rangeSquared = RangedWeaponHelper.getAttackRangeSquared(guard,
                RangedWeaponHelper.GUARD_ATTACK_RANGE * RangedWeaponHelper.GUARD_ATTACK_RANGE);
        return guard.distanceToSqr(target) <= rangeSquared
                && RangedWeaponHelper.canShootFrom(guard, guard.position(), target);
    }

    public static void respondToGuardAlarm(VillagerEntityMCA guard, LivingEntity victim, LivingEntity attacker) {
        LivingEntity current = guard.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
        LivingEntity selected = attacker;
        if (current != null) {
            // Damage notification precedes LivingEntity.hurt recording its attacker.
            // Use the actual victim here; Brain then uses vanilla's hurt reference.
            selected = getPreferredTarget(guard, guard == victim ? attacker : guard.getLastHurtByMob())
                    .orElse(attacker);
        }
        if (selected != current) {
            guard.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, selected);
        }
    }

    private static boolean shouldKeepAttackTarget(VillagerEntityMCA villager, LivingEntity target) {
        return target.isAlive()
               && !target.isRemoved()
               && target.level() == villager.level()
               && villager.canAttack(target)
               && !UnreachableCombatTargets.contains(villager, target)
               // Finish an already-started nearby fight after the shift ends,
               // but do not let a long-range pursuit prevent scheduled sleep.
               && (getActivity(villager) != Activity.REST
                   || target.distanceToSqr(villager) < 24.0D * 24.0D
                   || shouldDefendDuringRest(villager, target));
    }

    private static boolean shouldRespondToGuardEnemy(VillagerEntityMCA villager, LivingEntity target) {
        return shouldKeepAttackTarget(villager, target)
               && GuardEnemiesSensor.isGuardEnemy(target, villager)
               && shouldRespondToAttackTarget(villager, target);
    }

    private static boolean shouldRespondToAttackTarget(VillagerEntityMCA villager, LivingEntity target) {
        return getActivity(villager) != Activity.REST || shouldDefendDuringRest(villager, target);
    }

    private static boolean shouldDefendDuringRest(VillagerEntityMCA villager, LivingEntity target) {
        return isFollowingPlayer(villager)
               || target.distanceTo(villager) < 8.0
               // A village guard must not go off duty while a nearby monster
               // is actively attacking one of its neighbours during REST.
               || (target.distanceToSqr(villager) < 16.0 * 16.0
                   && target instanceof Mob mob && mob.getTarget() instanceof Villager)
               // Homeless guards away from a village still defend themselves at range.
               // Once a bed is claimed, a distant enemy must not prevent scheduled REST.
               || (villager.getBrain().getMemoryInternal(MemoryModuleType.HOME).isEmpty()
                   && villager.getResidency().getHomeVillage()
                           .filter(village -> village.isWithinBorder(villager)).isEmpty());
    }

    private static boolean isFollowingPlayer(VillagerEntityMCA villager) {
        return villager.getBrain().getMemoryInternal(MemoryModuleTypeMCA.PLAYER_FOLLOWING).isPresent();
    }

    private static void onGuardTargetErased(ServerLevel level, VillagerEntityMCA villager, LivingEntity target) {
        if (target instanceof Player && !target.isAlive()) {
            villager.pardonPlayers(Integer.MAX_VALUE);
        }
    }
    private static boolean isPreferredTarget(VillagerEntityMCA villager, LivingEntity entity) {
        Optional<? extends LivingEntity> target = getPreferredTarget(villager);
        return target.filter(livingEntity -> livingEntity == entity).isPresent();
    }

    public static boolean isOnDuty(VillagerEntityMCA villager) {
        return isFollowingPlayer(villager)
               || villager.getBrain().getMemoryInternal(MemoryModuleType.ATTACK_TARGET).isPresent()
               || getActivity(villager) == Activity.WORK
               || getPreferredTarget(villager).isPresent()
               || villager.isGuard() && guardTooHurt(villager) && hasActiveRangedPressure(villager);
    }

    private static boolean isHoldingRangedWeapon(VillagerEntityMCA villager) {
        return RangedWeaponHelper.isHoldingSupportedWeapon(villager);
    }

    public static boolean isInDanger(VillagerEntityMCA villager) {
        return villager.getVillagerBrain().isPanicking()
               || villager.getBrain().getMemoryInternal(MemoryModuleType.ATTACK_TARGET).isPresent();
    }

    private static Activity getActivity(VillagerEntityMCA villager) {
        var schedule = villager.getBrain().schedule;
        return schedule == null ? Activity.IDLE
                : villager.level().environmentAttributes().getValue(schedule, villager.position());
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getGrievingPackage() {
        return ImmutableList.of(
                Pair.of(0, new EnterGraveyardTask()),
                Pair.of(1, new MournAtGraveTask()),
                Pair.of(2, ExtendedWalkTowardsTask.createWithoutPoiRelease(
                        MemoryModuleTypeMCA.MOURNING_POSITION,
                        GRIEVING_WALK_SPEED,
                        0,
                        GRIEVING_PATH_TIMEOUT,
                        villager -> true,
                        Mourning::unreachable
                ))
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getWorkPackage(VillagerProfession profession, float speedModifier) {
        ImmutableList.Builder<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> tasks = ImmutableList.builder();
        for (Pair<Integer, ? extends BehaviorControl<? super Villager>> task : VillagerGoalPackages.getWorkPackage(
                BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(profession), speedModifier)) {
            tasks.add(Pair.of(task.getFirst(), task.getSecond()));
        }
        return tasks.build();
    }

    private static BehaviorControl<VillagerEntityMCA> updateScheduleOutsidePanic() {
        return BehaviorBuilder.create(context -> context.point((level, villager, time) -> {
            // A cached task list can run the previous activity's schedule update after PANIC starts.
            var brain = villager.getBrain();
            if (brain.isActive(Activity.PANIC)) return false;
            brain.updateActivityFromSchedule(level.environmentAttributes(), level.getGameTime(), villager.position());
            return true;
        }));
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getPlayPackage(float speedModifier) {
        return ImmutableList.of(
                getFullLookBehavior(),
                Pair.of(5, PlayTagWithOtherKids.create()),
                Pair.of(5, new RunOne<>(
                        ImmutableMap.of(MemoryModuleType.VISIBLE_VILLAGER_BABIES, MemoryStatus.VALUE_ABSENT),
                        ImmutableList.of(
                                Pair.of(InteractWith.of(EntityTypes.VILLAGER, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 2),
                                Pair.of(InteractWith.of(EntityTypes.CAT, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 1),
                                Pair.of(new VillagerStrollTask(VillageBoundRandomStroll.create(speedModifier)), 1),
                                Pair.of(SetWalkTargetFromLookTarget.create(speedModifier, 2), 1),
                                Pair.of(new JumpOnBed(speedModifier), 2),
                                Pair.of(new DoNothing(20, 40), 2)
                        ))),
                Pair.of(99, updateScheduleOutsidePanic())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getRestPackage(float speed) {
        return ImmutableList.of(
                Pair.of(1, BehaviorBuilder.<VillagerEntityMCA>create(context -> context.point((world, villager, time) -> {
                    var home = villager.getBrain().getMemory(MemoryModuleType.HOME).orElse(null);
                    if (home == null || !isForcedHomeOccupiedByOtherSleeper(world, villager, home)) return false;
                    ExtendedWalkTowardsTask.clearOwnedWalkTarget(villager, MemoryModuleType.HOME);
                    return true;
                }))),
                // try to reach the bed, and if not a set home, forget if out of range
                Pair.of(2, new ConditionalTask<>(ExtendedWalkTowardsTask.createWithFinalTarget(MemoryModuleType.HOME, speed, 1, 1200, (v) -> {
                    boolean forced = v.getBrain().hasMemoryValue(MemoryModuleTypeMCA.FORCED_HOME);
                    if (forced) {
                        v.sendChatToAllAround("villager.cant_find_bed");
                    }
                    return !forced;
                }, v -> {
                    v.getResidency().reconcileVillageMembership();
                }, (world, villager, home) -> villager.isSleeping()
                        ? Optional.empty()
                        : BedApproachTarget.create(world, home.pos())),
                        v -> !InteractTask.shouldRun(v)
                                && (!(v.level() instanceof ServerLevel world)
                                || v.getBrain().getMemory(MemoryModuleType.HOME)
                                .map(home -> home.dimension() == world.dimension()
                                            && !isForcedHomeOccupiedByOtherSleeper(world, v, home))
                                .orElse(true)))),
                //verify the bed, occupancies state and similar
                Pair.of(3, new ConditionalTask<>(ValidateNearbyPoi.create(
                        registryEntry -> registryEntry.is(PoiTypes.HOME), MemoryModuleType.HOME),
                        v -> !v.getBrain().hasMemoryValue(MemoryModuleTypeMCA.FORCED_HOME)
                                && v.level() instanceof ServerLevel world
                                && v.getBrain().getMemory(MemoryModuleType.HOME)
                                .filter(home -> home.dimension() == world.dimension()
                                        && home.pos().closerToCenterThan(v.position(), 16.0)
                                        && WorldUtils.getLoadedBlockState(world, home.pos()) != null)
                                .isPresent())),
                Pair.of(3, new SleepInBed() {
                    @Override
                    protected boolean checkExtraStartConditions(ServerLevel world, LivingEntity villager) {
                        if (villager.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) return false;
                        GlobalPos home = villager.getBrain().getMemory(MemoryModuleType.HOME).orElse(null);
                        if (home == null || home.dimension() != world.dimension()) return false;
                        // All six BedApproachTarget columns are within two horizontal steps of
                        // either bed half. A 3D radius would reject the spot behind the foot.
                        var bed = home.pos();
                        int steps = Math.abs(bed.getX() - villager.getBlockX()) + Math.abs(bed.getZ() - villager.getBlockZ());
                        return steps <= 2 && WorldUtils.getLoadedBlockState(world, bed) != null
                                && super.checkExtraStartConditions(world, villager);
                    }

                    @Override
                    protected boolean canStillUse(ServerLevel world, LivingEntity villager, long time) {
                        return villager.isSleeping() && super.canStillUse(world, villager, time);
                    }
                }),
                // An already-active REST activity may linger for a tick after an
                // archer acquires ATTACK_TARGET. Do not let its random stroll or
                // village-seeking behavior fight the combat movement controller.
                // A live player interaction owns movement while the villager faces the player.
                Pair.of(5, new ConditionalTask<>(new RunOne<>(ImmutableMap.of(
                        MemoryModuleType.HOME, MemoryStatus.VALUE_ABSENT,
                        MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT
                ), ImmutableList.of(
                        Pair.of(new SeekIndoorShelterTask(speed), 1),
                        Pair.of(LocalInsideBrownianWalk.create(speed), 4),
                        Pair.of(GoToClosestVillage.create(speed, 4), 2),
                        // Outside a village these waypoints form a home-seeking journey. Do not insert a
                        // 1-2 second idle between legs; keep normal homeless idling once the villager arrives.
                        Pair.of(new ConditionalTask<>(new DoNothing(20, 40),
                                v -> v.level() instanceof ServerLevel level && level.isVillage(v.blockPosition())), 2))),
                        v -> !InteractTask.shouldRun(v))),
                Pair.of(99, updateScheduleOutsidePanic()));
    }

    private static boolean isForcedHomeOccupiedByOtherSleeper(ServerLevel world, VillagerEntityMCA villager, GlobalPos home) {
        if (!villager.getBrain().hasMemoryValue(MemoryModuleTypeMCA.FORCED_HOME)
                || home.dimension() != world.dimension()) {
            return false;
        }

        BlockState state = WorldUtils.getLoadedBlockState(world, home.pos());
        return state != null && BedPoiCompatibility.isHomePoiState(state)
                && state.getValue(BedBlock.OCCUPIED)
                && !world.getEntitiesOfClass(LivingEntity.class, new AABB(home.pos()),
                sleeper -> sleeper != villager
                        && sleeper.isSleeping()
                        && sleeper.getSleepingPos().filter(home.pos()::equals).isPresent()).isEmpty();
    }

    private static BehaviorControl<? super VillagerEntityMCA> lookAtNearbyPlayer() {
        int range = 4;
        var look = SetLookAndInteract.create(EntityTypes.PLAYER, range);
        if (!(look instanceof OneShot<LivingEntity> shot)) return look;
        return new ConditionalSingleTickTask<VillagerEntityMCA>(shot,
                villager -> GuardEnemiesSensor.hasPlayerInRange(villager, range));
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getMeetPackage(float speedModifier) {
        var socializingTasks = ImmutableList.<Pair<? extends BehaviorControl<? super VillagerEntityMCA>, Integer>>builder()
                .add(Pair.of(new VillagerStrollTask(StrollAroundPoi.create(MemoryModuleType.MEETING_POINT, 0.4F, 40)), 2))
                .add(Pair.of(SocializeAtBell.create(), 2));

        if (MCA.platformHelper.isModLoaded("immersive_melodies")) {
            socializingTasks.add(Pair.of(new PlayImmersiveMelodyTask(), 1));
        }

        return ImmutableList.of(
                Pair.of(2, new RunOne<>(socializingTasks.build())),
                // Vanilla's trade-display task unconditionally clears MAINHAND
                // when it stops, including while guard CORE is actively using
                // that hand for a bow. Guards retain their combat equipment.
                Pair.of(10, new ConditionalTask<>(new ShowTradesToPlayer(400, 1600),
                        (VillagerEntityMCA v) -> !v.isGuard())),
                Pair.of(10, lookAtNearbyPlayer()),
                Pair.of(2, SetWalkTargetFromBlockMemory.create(MemoryModuleType.MEETING_POINT, speedModifier, 6, 100, 200)),
                Pair.of(3, new GiveGiftToHero(100)),
                Pair.of(3, ValidateNearbyPoi.create(registryEntry -> registryEntry.is(PoiTypes.MEETING), MemoryModuleType.MEETING_POINT)),
                Pair.of(3, new GateBehavior<>(
                        ImmutableMap.of(),
                        ImmutableSet.of(MemoryModuleType.INTERACTION_TARGET),
                        GateBehavior.OrderPolicy.ORDERED,
                        GateBehavior.RunningPolicy.RUN_ONE,
                        ImmutableList.of(Pair.of(new TradeWithVillager(), 1)) // GOSSIP TASK
                )),
                getFullLookBehavior(),
                Pair.of(99, updateScheduleOutsidePanic())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getIdlePackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(1, new EnterFavoredBuildingTask(0.5f)),
                Pair.of(2, new RunOne<>(
                        ImmutableMap.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT),
                        ImmutableList.of(
                                Pair.of(InteractWith.of(EntitiesMCA.FEMALE_VILLAGER, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 2),
                                Pair.of(InteractWith.of(EntitiesMCA.MALE_VILLAGER, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 2),
                                Pair.of(InteractWith.of(EntityTypes.CAT, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 1),
                                Pair.of(new VillagerStrollTask(VillageBoundRandomStroll.create(speedModifier)), 1),
                                Pair.of(SetWalkTargetFromLookTarget.create(speedModifier, 2), 1),
                                Pair.of(new JumpOnBed(speedModifier), 1),
                                Pair.of(new DoNothing(30, 60), 1)
                        )
                )),
                Pair.of(3, new GiveGiftToHero(100)),
                Pair.of(3, lookAtNearbyPlayer()),
                Pair.of(3, new ConditionalTask<>(new ShowTradesToPlayer(400, 1600),
                        (VillagerEntityMCA v) -> !v.isGuard())),
                Pair.of(3, new GrieveTask()),
                Pair.of(3, new GateBehavior<>(ImmutableMap.of(),
                        ImmutableSet.of(MemoryModuleType.INTERACTION_TARGET),
                        GateBehavior.OrderPolicy.ORDERED,
                        GateBehavior.RunningPolicy.RUN_ONE,
                        ImmutableList.of(
                                Pair.of(new TradeWithVillager(), 1))
                )),
                getFullLookBehavior(),
                Pair.of(99, updateScheduleOutsidePanic())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getPanicPackage(float speedModifier) {
        float f = speedModifier * 1.5F;
        return ImmutableList.of(
                // Adult guards also receive this generic package. Both registrations
                // must respect the same danger gate; Brain.addActivity accumulates them.
                Pair.of(0, new ConditionalTask<>(
                        VillagerCalmDown.create(),
                        VillagerTasksMCA::shouldCalmDown
                )),
                Pair.of(1, SetWalkTargetAwayFrom.entity(MemoryModuleType.NEAREST_HOSTILE, f, 6, false)),
                Pair.of(1, SetWalkTargetAwayFrom.entity(MemoryModuleType.HURT_BY_ENTITY, f, 6, false)),
                Pair.of(3, VillageBoundRandomStroll.create(f, 2, 2)),
                // Fall back to omni-directional safe-ground escape when the narrow village-biased stroll cannot clear a local hazard.
                Pair.of(4, RandomStroll.stroll(f, 6, 4)),
                getMinimalLookBehavior()
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getPreRaidPackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, RingBell.create()),
                Pair.of(0, new RunOne<>(ImmutableList.of(
                        Pair.of(SetWalkTargetFromBlockMemory.create(MemoryModuleType.MEETING_POINT, speedModifier * 1.5F, 2, 150, 200), 6),
                        Pair.of(VillageBoundRandomStroll.create(speedModifier * 1.5F), 2))
                )),
                getMinimalLookBehavior(),
                Pair.of(99, ResetRaidStatus.create())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getRaidPackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, new RunOne<>(ImmutableList.of(
                        Pair.of(MoveToSkySeeingSpot.create(speedModifier), 5),
                        Pair.of(VillageBoundRandomStroll.create(speedModifier * 1.1F), 2)
                ))),
                Pair.of(0, new CelebrateVillagersSurvivedRaid(600, 600)),
                Pair.of(2, LocateHidingPlace.create(24, speedModifier * 1.4F, 1)),
                getMinimalLookBehavior(),
                Pair.of(99, ResetRaidStatus.create())
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getHidePackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(0, SetHiddenState.create(15, 3)),
                Pair.of(1, LocateHidingPlace.create(32, speedModifier * 1.25F, 2)),
                getMinimalLookBehavior()
        );
    }

    public static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getChorePackage() {
        return ImmutableList.of(
                Pair.of(5, new ChoppingTask()),
                Pair.of(5, new FishingTask()),
                Pair.of(5, new HarvestingTask()),
                Pair.of(5, new HuntingTask())
        );
    }

    private static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getAdventurerPackage(float speedModifier) {
        var daytime = new RunOne<VillagerEntityMCA>(
                ImmutableMap.of(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_ABSENT),
                ImmutableList.of(
                        Pair.of(InteractWith.of(EntitiesMCA.FEMALE_VILLAGER, 8, v -> true, v -> !v.isSleeping(),
                                MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 1),
                        Pair.of(InteractWith.of(EntitiesMCA.MALE_VILLAGER, 8, v -> true, v -> !v.isSleeping(),
                                MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 1),
                        Pair.of(InteractWith.of(EntityTypes.CAT, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2), 1),
                        Pair.of(new VillagerStrollTask(VillageBoundRandomStroll.create(speedModifier)), 3),
                        Pair.of(new EnterBuildingTask("inn", speedModifier), 2),
                        Pair.of(SetWalkTargetFromLookTarget.create(speedModifier, 2), 1),
                        Pair.of(new DoNothing(30, 60), 2)));
        var evening = new RunOne<VillagerEntityMCA>(ImmutableList.of(
                Pair.of(new EnterBuildingTask("inn", speedModifier), 1),
                Pair.of(new DoNothing(30, 60), 1)));
        return ImmutableList.of(
                // A villager may fall asleep after a social approach has already started.
                Pair.of(0, EraseMemoryIf.<VillagerEntityMCA>create(v -> tracksSleeper(
                        v.getBrain().getMemory(MemoryModuleType.LOOK_TARGET).orElse(null)), MemoryModuleType.LOOK_TARGET)),
                Pair.of(0, EraseMemoryIf.<VillagerEntityMCA>create(v -> tracksSleeper(
                        v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow().getTarget()), MemoryModuleType.WALK_TARGET)),
                Pair.of(5, new ConditionalTask<>(daytime, v -> !isInnEvening(v))),
                Pair.of(5, new ConditionalTask<>(evening, VillagerTasksMCA::isInnEvening)),
                Pair.of(99, updateScheduleOutsidePanic())
        );
    }

    private static boolean isInnEvening(VillagerEntityMCA guest) {
        long time = guest.level().getOverworldClockTime() % 24000L;
        return time >= SchedulesMCA.EVENING && time < SchedulesMCA.BEDTIME;
    }

    private static boolean tracksSleeper(PositionTracker position) {
        return position instanceof EntityTracker tracker
                && tracker.getEntity() instanceof LivingEntity target && target.isSleeping();
    }

    private static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getWandererPackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(5, InteractWith.of(EntitiesMCA.FEMALE_VILLAGER, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2)),
                Pair.of(5, InteractWith.of(EntitiesMCA.MALE_VILLAGER, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2)),
                Pair.of(5, InteractWith.of(EntityTypes.CAT, 8, MemoryModuleType.INTERACTION_TARGET, speedModifier, 2)),
                Pair.of(5, new VillagerStrollTask(VillageBoundRandomStroll.create(speedModifier))),
                Pair.of(5, SetWalkTargetFromLookTarget.create(speedModifier, 2)),
                Pair.of(5, new EnterBuildingTask("inn", 0.5f))
        );
    }

    private static ImmutableList<Pair<Integer, ? extends BehaviorControl<? super VillagerEntityMCA>>> getMercenaryPackage(float speedModifier) {
        return ImmutableList.of(
                Pair.of(5, new VillagerStrollTask(VillageBoundRandomStroll.create(speedModifier))),
                Pair.of(5, SetWalkTargetFromLookTarget.create(speedModifier, 2)),
                Pair.of(99, updateScheduleOutsidePanic())
        );
    }

    // Reference: VillagerTaskListProvider#createFreeFollowTask
    private static Pair<Integer, BehaviorControl<LivingEntity>> getFullLookBehavior() {
        return Pair.of(5, new RunOne<>(ImmutableList.of(
                Pair.of(SetEntityLookTarget.create(EntityTypes.CAT, 8.0F), 8),
                Pair.of(SetEntityLookTarget.create(EntityTypes.VILLAGER, 8.0F), 2),
                Pair.of(SetEntityLookTarget.create(EntityTypes.PLAYER, 8.0F), 2),
                Pair.of(SetEntityLookTarget.create(MobCategory.CREATURE, 8.0F), 1),
                Pair.of(SetEntityLookTarget.create(MobCategory.WATER_CREATURE, 8.0F), 1),
                Pair.of(SetEntityLookTarget.create(MobCategory.WATER_AMBIENT, 8.0F), 1),
                Pair.of(SetEntityLookTarget.create(MobCategory.MONSTER, 8.0F), 1),
                Pair.of(new DoNothing(30, 60), 2)))
        );
    }

    // Reference: VillagerTaskListProvider#createBusyFollowTask
    private static Pair<Integer, BehaviorControl<LivingEntity>> getMinimalLookBehavior() {
        return Pair.of(5, new RunOne<>(ImmutableList.of(
                Pair.of(SetEntityLookTarget.create(EntityTypes.VILLAGER, 8.0F), 2),
                Pair.of(SetEntityLookTarget.create(EntityTypes.PLAYER, 8.0F), 2),
                Pair.of(new DoNothing(30, 60), 8)))
        );
    }
}
