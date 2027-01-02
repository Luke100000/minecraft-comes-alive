package net.conczin.mca.gametest;

import net.conczin.mca.MCA;
import net.conczin.mca.block.TombstoneBlockGameTests;
import net.conczin.mca.item.ScytheEnchantmentGameTests;
import net.conczin.mca.item.MatchmakersRingGameTests;
import net.conczin.mca.entity.VillagerBedAlignmentGameTests;
import net.conczin.mca.entity.VillagerCarryPositionGameTests;
import net.conczin.mca.entity.VillageDefenseGameTests;
import net.conczin.mca.entity.VillagerChildSuffocationGameTests;
import net.conczin.mca.entity.VillagerNbtSummonAppearanceGameTests;
import net.conczin.mca.entity.VillagerInitializationGameTests;
import net.conczin.mca.entity.VillagerVoicePitchGameTests;
import net.conczin.mca.entity.VillagerEquipmentOwnershipGameTests;
import net.conczin.mca.entity.ai.ProcreationInventoryGameTests;
import net.conczin.mca.entity.ai.BedOccupancyLifecycleGameTests;
import net.conczin.mca.entity.ai.BedPoiCompatibilityGameTests;
import net.conczin.mca.entity.ai.ResidencyGoHomeGameTests;
import net.conczin.mca.entity.ai.EyeGeneticsGameTests;
import net.conczin.mca.entity.ai.ResidencySetHomeGameTests;
import net.conczin.mca.entity.ai.brain.ForcedHomeOccupiedBedGameTests;
import net.conczin.mca.entity.ai.brain.sensor.GuardEnemiesSensorGameTests;
import net.conczin.mca.entity.ai.brain.sensor.CreeperSafetyGameTests;
import net.conczin.mca.entity.ai.brain.sensor.SleepingVillagerSensorGameTests;
import net.conczin.mca.entity.ai.brain.sensor.VillagerMCABabiesSensorGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherArrowFriendlyFireGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherBowTrajectoryGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherTerrainCombatGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherCombatStabilityGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherLiveRegressionGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherRetreatSafetyGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherCombatMovementGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherCombatPolicyGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ArcherSpiderCombatGameTests;
import net.conczin.mca.entity.ai.brain.tasks.DoorInteractionGameTests;
import net.conczin.mca.entity.ai.brain.tasks.EnterBuildingGameTests;
import net.conczin.mca.entity.ai.brain.tasks.EnterBuildingRetryGameTests;
import net.conczin.mca.entity.ai.brain.tasks.GuardEquipmentGameTests;
import net.conczin.mca.entity.ai.brain.tasks.HomelessShelterGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ShelterLookupGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ShelterDistributionGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedFindPointOfInterestTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedWalkTowardsTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.FollowTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.ValidateNearbyPoiGameTests;
import net.conczin.mca.entity.ai.brain.tasks.WanderOrTeleportToTargetTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.AbstractChoreTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoppingTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoreCombatHandoffGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChoreReviewRegressionGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.ChorePathfindingGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.FishingTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.FishingSiteGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.HarvestingTaskGameTests;
import net.conczin.mca.entity.ai.brain.tasks.chore.HuntingTaskGameTests;
import net.conczin.mca.entity.ai.navigation.AutonomousPathfindingGameTests;
import net.conczin.mca.entity.ai.navigation.CaveVineNavigationGameTests;
import net.conczin.mca.entity.ai.navigation.CampfireNavigationGameTests;
import net.conczin.mca.entity.ai.navigation.HollowBlockNavigationGameTests;
import net.conczin.mca.entity.ai.navigation.FenceGateInteractionGameTests;
import net.conczin.mca.entity.ai.navigation.HomeArrivalGameTests;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigationGameTests;
import net.conczin.mca.entity.ai.navigation.MCAWalkNodeEvaluatorLookupGameTests;
import net.conczin.mca.entity.ai.navigation.McaSparkFullBrainProfileGameTests;
import net.conczin.mca.entity.ai.navigation.McaSparkPathProfileGameTests;
import net.conczin.mca.entity.ai.navigation.NavigationRecoveryGameTests;
import net.conczin.mca.entity.ai.navigation.NavigationOutcomeGameTests;
import net.conczin.mca.entity.ai.navigation.NavigationPhysicalSafetyGameTests;
import net.conczin.mca.entity.ai.navigation.PathRetryLifecycleGameTests;
import net.conczin.mca.entity.ai.navigation.StairWallPathfindingGameTests;
import net.conczin.mca.entity.ai.navigation.StairDoorNavigationGameTests;
import net.conczin.mca.entity.ai.navigation.StairSteppingGameTests;
import net.conczin.mca.entity.ai.navigation.PathUpdateGameTests;
import net.conczin.mca.network.BabyNamingValidationGameTests;
import net.conczin.mca.network.DialogueAnswerGameTests;
import net.conczin.mca.server.command.ChatAICommandGameTests;
import net.conczin.mca.network.EditorAuthorizationGameTests;
import net.conczin.mca.network.VillagerTrackerGameTests;
import net.conczin.mca.network.WhistleAuthorizationGameTests;
import net.conczin.mca.server.DestinyLocationResolverGameTests;
import net.conczin.mca.server.PlayerMarriageGameTests;
import net.conczin.mca.server.VillagerLifecycleMaintenanceGameTests;
import net.conczin.mca.server.command.AdminCooldownGameTests;
import net.conczin.mca.server.world.data.ConversionOwnershipGameTests;
import net.conczin.mca.server.world.data.InnGuestLifecycleGameTests;
import net.conczin.mca.server.world.data.VillageEconomyGameTests;
import net.conczin.mca.server.world.data.CopiedOpenHouseGameTests;
import net.conczin.mca.server.world.data.FloorScannerGameTests;
import net.conczin.mca.server.world.data.FloorBatchRefreshGameTests;
import net.conczin.mca.server.world.data.IndoorRoomCacheGameTests;
import net.conczin.mca.server.world.data.MourningFailureGameTests;
import net.conczin.mca.server.world.data.PlayerSaveDataDimensionGameTests;
import net.conczin.mca.server.world.data.PlayerSaveDataSafetyGameTests;
import net.conczin.mca.server.world.data.SavedDataDiskRecoveryGameTests;
import net.conczin.mca.server.world.data.ReportedFloorInteractionGameTests;
import net.conczin.mca.server.world.data.ReportedStairHouseGameTests;
import net.conczin.mca.server.world.data.TaigaFloorPerformanceGameTests;
import net.conczin.mca.server.world.data.VillageMarriageGameTests;
import net.conczin.mca.server.world.data.VillageMourningGameTests;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GlobalTestReporter;
import net.minecraft.gametest.framework.JUnitLikeTestReporter;
import net.minecraft.gametest.framework.LogTestReporter;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.gametest.GameTestHooks;

import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Central GameTest registration with optional strict class and method selectors for development runs. */
@EventBusSubscriber(modid = MCA.MOD_ID)
public final class McaGameTestsRegistration {
    private static final String SELECTOR_PROPERTY = "mca.gametest.select";

    private static final List<Class<?>> GAME_TEST_CLASSES = List.of(
            TombstoneBlockGameTests.class,
            EyeGeneticsGameTests.class,
            ScytheEnchantmentGameTests.class,
            MatchmakersRingGameTests.class,
            VillagerBedAlignmentGameTests.class,
            VillagerCarryPositionGameTests.class,
            VillageDefenseGameTests.class,
            VillagerChildSuffocationGameTests.class,
            VillagerNbtSummonAppearanceGameTests.class,
            VillagerInitializationGameTests.class,
            VillagerVoicePitchGameTests.class,
            VillagerEquipmentOwnershipGameTests.class,
            ProcreationInventoryGameTests.class,
            BedOccupancyLifecycleGameTests.class,
            BedPoiCompatibilityGameTests.class,
            ResidencyGoHomeGameTests.class,
            ResidencySetHomeGameTests.class,
            ForcedHomeOccupiedBedGameTests.class,
            GuardEnemiesSensorGameTests.class,
            CreeperSafetyGameTests.class,
            SleepingVillagerSensorGameTests.class,
            VillagerMCABabiesSensorGameTests.class,
            ArcherArrowFriendlyFireGameTests.class,
            ArcherBowTrajectoryGameTests.class,
            ArcherTerrainCombatGameTests.class,
            ArcherCombatStabilityGameTests.class,
            ArcherLiveRegressionGameTests.class,
            ArcherRetreatSafetyGameTests.class,
            ArcherCombatMovementGameTests.class,
            ArcherCombatPolicyGameTests.class,
            ArcherSpiderCombatGameTests.class,
            DoorInteractionGameTests.class,
            EnterBuildingGameTests.class,
            EnterBuildingRetryGameTests.class,
            GuardEquipmentGameTests.class,
            HomelessShelterGameTests.class,
            ShelterLookupGameTests.class,
            ShelterDistributionGameTests.class,
            ExtendedFindPointOfInterestTaskGameTests.class,
            ExtendedWalkTowardsTaskGameTests.class,
            FollowTaskGameTests.class,
            ValidateNearbyPoiGameTests.class,
            WanderOrTeleportToTargetTaskGameTests.class,
            AbstractChoreTaskGameTests.class,
            ChoppingTaskGameTests.class,
            ChoreCombatHandoffGameTests.class,
            ChoreReviewRegressionGameTests.class,
            ChorePathfindingGameTests.class,
            FishingTaskGameTests.class,
            FishingSiteGameTests.class,
            HarvestingTaskGameTests.class,
            HuntingTaskGameTests.class,
            AutonomousPathfindingGameTests.class,
            CaveVineNavigationGameTests.class,
            CampfireNavigationGameTests.class,
            HollowBlockNavigationGameTests.class,
            FenceGateInteractionGameTests.class,
            HomeArrivalGameTests.class,
            MCAGroundPathNavigationGameTests.class,
            PathUpdateGameTests.class,
            MCAWalkNodeEvaluatorLookupGameTests.class,
            NavigationRecoveryGameTests.class,
            NavigationOutcomeGameTests.class,
            NavigationPhysicalSafetyGameTests.class,
            PathRetryLifecycleGameTests.class,
            StairWallPathfindingGameTests.class,
            StairDoorNavigationGameTests.class,
            StairSteppingGameTests.class,
            BabyNamingValidationGameTests.class,
            DialogueAnswerGameTests.class,
            ChatAICommandGameTests.class,
            EditorAuthorizationGameTests.class,
            VillagerTrackerGameTests.class,
            WhistleAuthorizationGameTests.class,
            DestinyLocationResolverGameTests.class,
            PlayerMarriageGameTests.class,
            VillagerLifecycleMaintenanceGameTests.class,
            AdminCooldownGameTests.class,
            ConversionOwnershipGameTests.class,
            VillageEconomyGameTests.class,
            CopiedOpenHouseGameTests.class,
            FloorScannerGameTests.class,
            FloorBatchRefreshGameTests.class,
            IndoorRoomCacheGameTests.class,
            ReportedFloorInteractionGameTests.class,
            ReportedStairHouseGameTests.class,
            TaigaFloorPerformanceGameTests.class,
            VillageMarriageGameTests.class,
            VillageMourningGameTests.class,
            MourningFailureGameTests.class,
            PlayerSaveDataDimensionGameTests.class,
            PlayerSaveDataSafetyGameTests.class,
            SavedDataDiskRecoveryGameTests.class
    );

    // Profiles require Spark. The full-day inn investigation needs its own world clock and spawn config.
    private static final List<Class<?>> EXPLICIT_TESTS = List.of(
            InnGuestLifecycleGameTests.class,
            McaSparkFullBrainProfileGameTests.class,
            McaSparkPathProfileGameTests.class
    );

    private McaGameTestsRegistration() {
    }

    @SubscribeEvent
    public static void registerTests(RegisterGameTestsEvent event) {
        if (!Boolean.getBoolean("mca.gametest.enabled")) {
            return;
        }

        Map<String, Method> tests = new TreeMap<>();
        String selector = System.getProperty(SELECTOR_PROPERTY);
        if (selector == null) {
            GAME_TEST_CLASSES.forEach(type -> addClass(tests, type));
        } else {
            for (String entry : selector.split(",", -1)) {
                Selection selection = parseSelection(entry);
                Class<?> type = findClass(selection.className());
                if (selection.methodName() == null) {
                    addClass(tests, type);
                } else {
                    addTest(tests, findGameTestMethod(type, selection.methodName()));
                }
            }
        }

        if (tests.isEmpty()) {
            throw new IllegalStateException("No eligible MCA GameTests");
        }
        // Keep the manifest and registration inputs identical, including overlapping selectors.
        // NeoForge owns the final batch order and deduplicates the hooks in its method set.
        if (Boolean.getBoolean("neoforge.gameTestServer")) {
            configureReport(tests.keySet());
        }
        Map<Class<?>, Set<String>> batches = new LinkedHashMap<>();
        for (Method method : tests.values()) {
            batches.computeIfAbsent(method.getDeclaringClass(), ignored -> new HashSet<>())
                    .add(method.getAnnotation(GameTest.class).batch());
            event.register(method);
        }
        batches.forEach((type, selected) -> registerBatchHooks(event, type, selected));
        MCA.LOGGER.info("[MCA GameTest] selected {} tests: {}", tests.size(), selector == null ? "full suite" : selector);
    }

    private static void addClass(Map<String, Method> tests, Class<?> type) {
        boolean found = false;
        for (Method method : type.getDeclaredMethods()) {
            if (method.isAnnotationPresent(GameTest.class)) {
                addTest(tests, method);
                found = true;
            }
        }
        if (!found) {
            throw new IllegalArgumentException("No GameTests in " + type.getName());
        }
    }

    private static void addTest(Map<String, Method> tests, Method method) {
        // Match patched 1.21.1 GameTestRegistry.turnMethodIntoTestFunction, not the structure name.
        String prefix = GameTestHooks.prefixGameTestTemplate(method)
                ? method.getDeclaringClass().getSimpleName().toLowerCase() + "." : "";
        String id = prefix + method.getName().toLowerCase();
        Method previous = tests.putIfAbsent(id, method);
        if (previous != null && !previous.equals(method)) {
            throw new IllegalArgumentException("Duplicate GameTest ID " + id + ": " + previous + " and " + method);
        }
    }

    private static void configureReport(Iterable<String> expectedIds) {
        Path report = Path.of("gametest-results.xml");
        try {
            Files.deleteIfExists(report);
            Files.write(Path.of("gametest-expected.txt"), expectedIds);
            LogTestReporter logReporter = new LogTestReporter();
            GlobalTestReporter.replaceWith(new JUnitLikeTestReporter(report.toFile()) {
                @Override
                public void onTestFailed(GameTestInfo info) {
                    logReporter.onTestFailed(info);
                    super.onTestFailed(info);
                }
            });
        } catch (IOException | ParserConfigurationException e) {
            throw new IllegalStateException("Could not initialize MCA GameTest report", e);
        }
    }

    private static Selection parseSelection(String selector) {
        String value = selector.trim();
        int separator = value.indexOf('#');
        if (separator < 0) {
            if (value.isEmpty()) {
                throw invalidSelector(selector);
            }
            return new Selection(value, null);
        }
        if (separator == 0 || separator == value.length() - 1 || separator != value.lastIndexOf('#')) {
            throw invalidSelector(selector);
        }
        return new Selection(value.substring(0, separator), value.substring(separator + 1));
    }

    private static Class<?> findClass(String requestedName) {
        // The optional fixture and its mod are only on the classpath for this selector.
        for (String optional : List.of("net.conczin.mca.entity.ai.navigation.SableNavigationGameTests",
                "net.conczin.mca.entity.ai.EarthPlatformGameTests")) {
            String simpleName = optional.substring(optional.lastIndexOf('.') + 1);
            if (!requestedName.equalsIgnoreCase(simpleName) && !requestedName.equalsIgnoreCase(optional)) continue;
            try {
                return Class.forName(optional);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Run with -PmcaGameTest=" + simpleName, e);
            }
        }
        Class<?> selected = null;
        for (Class<?> testClass : java.util.stream.Stream.concat(GAME_TEST_CLASSES.stream(), EXPLICIT_TESTS.stream()).toList()) {
            boolean matches = testClass.getSimpleName().equalsIgnoreCase(requestedName)
                    || testClass.getName().equalsIgnoreCase(requestedName);
            if (!matches) {
                continue;
            }
            if (selected != null) {
                throw new IllegalArgumentException("Ambiguous MCA GameTest class '" + requestedName + "'");
            }
            selected = testClass;
        }
        if (selected == null) {
            throw new IllegalArgumentException("Unknown MCA GameTest class '" + requestedName + "'");
        }
        return selected;
    }

    private static Method findGameTestMethod(Class<?> testClass, String requestedName) {
        Method selected = null;
        for (Method method : testClass.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(GameTest.class) || !method.getName().equalsIgnoreCase(requestedName)) {
                continue;
            }
            if (selected != null) {
                throw new IllegalArgumentException(
                        "Ambiguous MCA GameTest method '" + requestedName + "' in " + testClass.getSimpleName()
                );
            }
            selected = method;
        }
        if (selected == null) {
            throw new IllegalArgumentException(
                    "Unknown MCA GameTest method '" + requestedName + "' in " + testClass.getSimpleName()
            );
        }
        return selected;
    }

    private static void registerBatchHooks(RegisterGameTestsEvent event, Class<?> testClass, Set<String> selected) {
        for (Method method : testClass.getDeclaredMethods()) {
            BeforeBatch beforeBatch = method.getAnnotation(BeforeBatch.class);
            if (beforeBatch != null && selected.contains(beforeBatch.batch())) {
                event.register(method);
            }
            AfterBatch afterBatch = method.getAnnotation(AfterBatch.class);
            if (afterBatch != null && selected.contains(afterBatch.batch())) {
                event.register(method);
            }
        }
    }

    private static IllegalArgumentException invalidSelector(String selector) {
        return new IllegalArgumentException(
                "Invalid mcaGameTest selector '" + selector + "'; expected ClassName or ClassName#methodName"
        );
    }

    private record Selection(String className, String methodName) {
    }
}
