package net.conczin.mca.server.world.data;

import com.google.gson.JsonObject;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.resources.data.BuildingType;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class VillageFloorSystemTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void registerRoomRejectsEmptyExactFloorOwnership() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10, floor(0, 64));
        Building main = room(100, 10, 0, true);
        setRoomCells(main, Set.of(new BlockPos(0, 64, 0)));
        village.registerStructure(structure, main);
        Building empty = room(101, 10, 0, true);

        assertThrows(IllegalArgumentException.class, () -> village.registerRoom(empty));
        assertFalse(village.getBuildings().containsKey(101));
    }

    @Test
    void emptyFunctionalRoomDoesNotSynthesizeRectangularOwnership() {
        Building room = new Building(new BlockPos(1, 64, 1));
        room.setGeometry(new BlockPos(0, 64, 0), new BlockPos(2, 67, 2), Set.of());

        assertFalse(room.containsPos(new BlockPos(1, 64, 1)));
        assertFalse(room.containsFloorColumn(1, 1));
        assertEquals(0L, room.getFloorFootprintArea());
    }

    @Test
    void registerStructureRejectsInvalidRoomReferenceWithoutMutation() {
        Village village = new Village(1, null);
        Structure existing = structure(10, 10, floor(0, 64));
        Building existingMain = room(100, 10, 0, true);
        setRoomCells(existingMain, Set.of(new BlockPos(0, 64, 0)));
        village.registerStructure(existing, existingMain);

        Structure invalidStructure = structure(20, 20, floor(0, 72));
        Building invalidRoom = room(200, 999, 0, true);
        setRoomCells(invalidRoom, Set.of(new BlockPos(0, 72, 0)));

        assertThrows(IllegalArgumentException.class,
                () -> village.registerStructure(invalidStructure, invalidRoom));
        assertEquals(Set.of(10), village.getStructures().keySet());
        assertEquals(Set.of(100), village.getBuildings().keySet());
        assertTrue(village.getLogicalBuilding(20).isEmpty());
    }

    @Test
    void registerStructureRejectsConflictingStructureIdWithoutMutation() {
        Village village = new Village(1, null);
        Structure existing = structure(10, 10, floor(0, 64));
        Building existingMain = room(100, 10, 0, true);
        setRoomCells(existingMain, Set.of(new BlockPos(0, 64, 0)));
        village.registerStructure(existing, existingMain);

        Structure conflicting = structure(10, 20, floor(0, 72));
        Building candidateMain = room(200, 10, 0, true);
        setRoomCells(candidateMain, Set.of(new BlockPos(0, 72, 0)));

        assertThrows(IllegalArgumentException.class,
                () -> village.registerStructure(conflicting, candidateMain));
        assertEquals(existing, village.getStructure(10).orElseThrow());
        assertFalse(village.getBuildings().containsKey(200));
        assertTrue(village.getLogicalBuilding(20).isEmpty());
    }

    @Test
    void loadingAndOrdinaryEditsPreserveSavedFloorLabels() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 77,
                TestStructureFloors.create(0, 64, 68, 4, region(64)),
                TestStructureFloors.create(1, 72, 76, 4, region(72)),
                TestStructureFloors.create(2, 80, 84, 7, region(80)));
        registerStructure(village, structure, room(100, 10, 0, true));

        Village loaded = new Village(village.save(), null);
        assertEquals(List.of(4, 4, 7), loaded.getStructure(10).orElseThrow().getFloors().stream()
                .map(StructureFloor::floorNumber).toList());
        loaded.setBuildingInheritanceEnabled(loaded.getBuilding(100).orElseThrow(), false);
        loaded.refreshLogicalBuildings();
        assertEquals(List.of(4, 4, 7), loaded.getStructure(10).orElseThrow().getFloors().stream()
                .map(StructureFloor::floorNumber).toList());
    }

    @Test
    void unnumberedSavedFloorsAreNotReclassifiedOnLoad() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 77, floor(0, 64), floor(1, 72));
        registerStructure(village, structure, room(100, 10, 0, true));
        Village loaded = new Village(village.save(), null);
        assertEquals(0, loaded.getStructure(10).orElseThrow().getFloor(0).orElseThrow().floorNumber());
        assertEquals(0, loaded.getStructure(10).orElseThrow().getFloor(1).orElseThrow().floorNumber());
    }

    @Test
    void floorNumbersAreRelativeToExplicitGroundFloor() {
        Village village = new Village(1, null);
        Structure low = structure(10, 77, floor(0, 40).withFloorNumber(-1), floor(1, 44));
        Structure high = structure(11, 77, floor(0, 48).withFloorNumber(1));
        registerStructure(village, low, room(100, 10, 1, true));
        registerStructure(village, high, room(101, 11, 0, true));

        village.refreshLogicalBuildings();

        assertEquals(-1, low.getFloor(0).orElseThrow().floorNumber());
        assertEquals(0, low.getFloor(1).orElseThrow().floorNumber());
        assertEquals(1, high.getFloor(0).orElseThrow().floorNumber());
    }

    @Test
    void rawRegistrationAndInsertionPreviewDoNotRenumberExistingFloors() {
        Village village = new Village(1, null);
        Structure original = structure(10, 77,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 72, 76, 1, region(72)));
        registerStructure(village, original, room(100, 10, 0, true));
        village.refreshLogicalBuildings();

        Structure inserted = structure(20, 77,
                TestStructureFloors.create(0, 68, 72, 1, region(68)));
        registerStructure(village, inserted, room(101, 20, 0, true));
        village.refreshLogicalBuildings();

        assertEquals(0, original.getFloor(0).orElseThrow().floorNumber());
        assertEquals(1, inserted.getFloor(0).orElseThrow().floorNumber());
        assertEquals(1, original.getFloor(1).orElseThrow().floorNumber());
        var preview = RoomWorkflow.prospectiveFloorNumber(List.of(original.getFloor(0).orElseThrow(),
                original.getFloor(1).orElseThrow()), original.getFloor(0).orElseThrow(),
                inserted.getFloor(0).orElseThrow());
        assertEquals(Building.validationResult.SUCCESS, preview.result());
        assertEquals(Map.of(1, 2), preview.shiftedNumbers());
        assertEquals(1, original.getFloor(1).orElseThrow().floorNumber());
    }

    @Test
    void explicitInsertionShiftsOnlyItsBuildingAndKeepsSharedStoreysTogether() {
        for (int direction : new int[]{1, -1}) {
            Village village = new Village(1, null);
            registerInsertionFloors(village, direction);
            var originals = village.getStructures().values().stream().map(Structure::copy).toList();
            VillageManager manager = new VillageManager(null);

            assertEquals(Building.validationResult.SUCCESS,
                    manager.commitRoomAddition(pendingInsertion(village, direction), null));

            assertEquals(0, village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().floorNumber());
            assertEquals(direction, village.getStructure(10).orElseThrow().getFloor(1).orElseThrow().floorNumber());
            for (int id : new int[]{20, 21}) {
                assertEquals(2 * direction,
                        village.getStructure(id).orElseThrow().getFloor(0).orElseThrow().floorNumber());
            }
            assertEquals(3 * direction,
                    village.getStructure(30).orElseThrow().getFloor(0).orElseThrow().floorNumber());
            assertEquals(direction,
                    village.getStructure(40).orElseThrow().getFloor(0).orElseThrow().floorNumber());
            for (Structure original : originals) {
                StructureFloor current = village.getStructure(original.getId()).orElseThrow().getFloor(0).orElseThrow();
                assertEquals(original.getFloor(0).orElseThrow().anchorY(), current.anchorY());
                assertTrue(original.getFloor(0).orElseThrow().geometry().sameExactGeometry(current.geometry()));
            }
            Village reloaded = new Village(village.save(), null);
            Building reloadedRoom120 = reloaded.getBuilding(120).orElseThrow();
            assertEquals(10, reloadedRoom120.getStructureId());
            assertEquals(2 * direction,
                    reloaded.getStructure(10).orElseThrow().getFloor(reloadedRoom120.getFloorId()).orElseThrow().floorNumber());
            assertEquals(100, reloaded.getLogicalBuilding(10).orElseThrow().mainRoomId());
        }
    }

    @Test
    void staleInsertionLabelIsRejectedWithoutChangingRegisteredState() {
        Village village = new Village(1, null);
        registerInsertionFloors(village, 1);
        RoomWorkflow.Addition captured = pendingInsertion(village, 1);
        for (int id : new int[]{20, 21, 30}) {
            Structure member = village.getStructure(id).orElseThrow();
            member.setFloorNumber(0, member.getFloor(0).orElseThrow().floorNumber() + 1);
        }
        registerStructure(village, structure(50, 10, floor(0, 67).withFloorNumber(1)), room(150, 50, 0, true));
        CompoundTag before = village.save();

        assertEquals(Building.validationResult.TARGET_CHANGED,
                new VillageManager(null).commitRoomAddition(captured, null));
        assertEquals(before, village.save());
    }

    @Test
    void failedInsertionRollsBackShiftedLabelsAndCanBeRetried() {
        ThrowOnceMarkDirtyVillage village = new ThrowOnceMarkDirtyVillage();
        registerInsertionFloors(village, 1);
        RoomWorkflow.Addition addition = pendingInsertion(village, 1);
        VillageManager manager = new VillageManager(null);
        CompoundTag before = village.save();
        village.failNextMarkDirty();

        assertThrows(IllegalStateException.class, () -> manager.commitRoomAddition(addition, null));
        assertEquals(before, village.save());
        assertEquals(Building.validationResult.SUCCESS, manager.commitRoomAddition(addition, null));
        assertEquals(2, village.getStructure(20).orElseThrow().getFloor(0).orElseThrow().floorNumber());
    }

    @Test
    void savedFloorNumbersRemainRelativeToExplicitGroundAfterSaveLoad() {
        Village village = new Village(1, null);
        Structure low = structure(10, 77, floor(0, 40).withFloorNumber(-1), floor(1, 44));
        Structure high = structure(11, 77, floor(0, 48).withFloorNumber(1));
        registerStructure(village, low, room(100, 10, 1, true));
        registerStructure(village, high, room(101, 11, 0, true));
        village.refreshLogicalBuildings();

        Village reloaded = new Village(village.save(), null);

        Structure consolidated = reloaded.getStructure(10).orElseThrow();
        assertEquals(-1, consolidated.getFloor(0).orElseThrow().floorNumber());
        assertEquals(0, consolidated.getFloor(1).orElseThrow().floorNumber());
        Building upperRoom = reloaded.getBuilding(101).orElseThrow();
        assertEquals(10, upperRoom.getStructureId());
        assertEquals(1, consolidated.getFloor(upperRoom.getFloorId()).orElseThrow().floorNumber());
    }

    @Test
    void explicitRemovalRejectsCurrentMainRoom() {
        Village village = populatedVillage();

        assertFalse(village.removeRoom(1));

        assertTrue(village.getBuildings().containsKey(1));
        assertEquals(1, village.getLogicalBuilding(10).orElseThrow().mainRoomId());
    }

    @Test
    void explicitRoomRemovalReturnsFalseForUnknownRoom() {
        Village village = populatedVillage();

        assertFalse(village.removeRoom(999));
        assertEquals(3, village.getBuildings().size());
    }

    @Test
    void explicitExternalRemovalDoesNotTouchFunctionalRooms() {
        Village village = populatedVillage();
        ExternalBuilding external = new ExternalBuilding(new BlockPos(20, 64, 20));
        external.setId(50);
        external.setType("town_center");
        village.registerExternalBuilding(external);

        assertTrue(village.removeExternalBuilding(50));

        assertTrue(village.getBuilding(50).isEmpty());
        assertTrue(village.getBuilding(1).isPresent());
        assertTrue(village.getBuilding(2).isPresent());
        assertFalse(village.removeExternalBuilding(50));
    }

    @Test
    void inheritanceTogglePreservesRoomContributionPreferences() {
        Village village = populatedVillage();
        Building main = village.getBuildings().get(1);

        assertTrue(village.setBuildingInheritanceEnabled(main, false));
        assertFalse(village.isBuildingInheritanceEnabled(main));
        assertTrue(village.getBuildings().get(2).contributesToMain());
        assertFalse(village.getBuildings().get(3).contributesToMain());

        assertTrue(village.setBuildingInheritanceEnabled(main, true));
        assertTrue(village.isBuildingInheritanceEnabled(main));
        assertTrue(village.getBuildings().get(2).contributesToMain());
        assertFalse(village.getBuildings().get(3).contributesToMain());
    }

    @Test
    void disablingSharingWithOneEligibleTypeAutoResolvesWithoutPolymorph() {
        Map<String, BuildingType> previous = installSingleWorkshopType();
        try {
            Village village = populatedVillage();
            Building room = village.getBuildings().get(2);
            room.addBlock(Blocks.CRAFTING_TABLE, BlockPos.ZERO);

            List<String> matchingTypes = village.getMatchingRoomTypes(room).stream()
                    .map(BuildingType::name)
                    .toList();

            assertEquals(List.of("workshop"), matchingTypes);
            assertFalse(RoomTypeResolver.requiresTypeChoice(matchingTypes));
            assertEquals(Building.validationResult.SUCCESS,
                    village.updateRoomInheritance(room, false, null).result());
            assertFalse(room.contributesToMain());
            assertEquals("workshop", room.getType());
            assertFalse(room.isTypeForced());
        } finally {
            BuildingTypes.getInstance().setBuildingTypes(previous);
        }
    }

    @Test
    void invalidPolymorphChoiceDoesNotDisableRoomSharing() {
        Map<String, BuildingType> previous = installSingleWorkshopType();
        try {
            Village village = populatedVillage();
            Building room = village.getBuildings().get(2);
            room.addBlock(Blocks.CRAFTING_TABLE, BlockPos.ZERO);
            String typeBefore = room.getType();
            boolean forcedBefore = room.isTypeForced();

            assertEquals(Building.validationResult.INVALID_TYPE,
                    village.updateRoomInheritance(room, false, "not_eligible").result());
            assertTrue(room.contributesToMain());
            assertEquals(typeBefore, room.getType());
            assertEquals(forcedBefore, room.isTypeForced());
        } finally {
            BuildingTypes.getInstance().setBuildingTypes(previous);
        }
    }

    @Test
    void ambiguousInheritancePolymorphAppliesSharingAndSelectedTypeAtomically() {
        Map<String, BuildingType> previous = installAmbiguousWorkshopTypes();
        try {
            Village village = populatedVillage();
            Building room = village.getBuildings().get(2);
            room.addBlock(Blocks.CRAFTING_TABLE, BlockPos.ZERO);
            List<String> matchingTypes = village.getMatchingRoomTypes(room).stream()
                    .map(BuildingType::name)
                    .toList();

            assertTrue(RoomTypeResolver.requiresTypeChoice(matchingTypes));
            assertEquals(Building.validationResult.INVALID_TYPE,
                    village.updateRoomInheritance(room, false, null).result());
            assertEquals(Building.validationResult.SUCCESS,
                    village.updateRoomInheritance(room, false, "workshop").result());
            assertFalse(room.contributesToMain());
            assertEquals("workshop", room.getType());
            assertTrue(room.isTypeForced());
        } finally {
            BuildingTypes.getInstance().setBuildingTypes(previous);
        }
    }

    @Test
    void changingMainRoomDoesNotRewriteRoomPreferences() {
        Village village = populatedVillage();

        assertTrue(village.setMainRoom(village.getBuildings().get(2)));

        assertEquals(2, village.getLogicalBuilding(10).orElseThrow().mainRoomId());
        assertTrue(village.getBuildings().get(1).contributesToMain());
        assertTrue(village.getBuildings().get(2).contributesToMain());
        assertFalse(village.getBuildings().get(3).contributesToMain());
    }

    @Test
    void failedMetadataPublicationRestoresAggregateStateAfterDerivedStateFailure() {
        ThrowOnceCalculateVillage village = new ThrowOnceCalculateVillage();
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)));
        Building main = room(1, 10, 0, true);
        Building side = room(2, 10, 0, true);
        registerStructure(village, structure, main);
        registerRoom(village, side);
        village.refreshLogicalBuildings();

        village.failNextCalculate();

        assertThrows(IllegalStateException.class,
                () -> village.setRoomContributesToMain(side, false));
        assertTrue(village.getBuilding(2).orElseThrow().contributesToMain());
    }

    @Test
    void failedMetadataDirtyMarkDoesNotMutateBuildingState() {
        ThrowOnceMarkDirtyVillage village = new ThrowOnceMarkDirtyVillage();
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)));
        Building main = room(1, 10, 0, true);
        Building side = room(2, 10, 0, true);
        registerStructure(village, structure, main);
        registerRoom(village, side);
        village.refreshLogicalBuildings();

        village.failNextMarkDirty();
        assertThrows(IllegalStateException.class, () -> village.setBuildingInheritanceEnabled(main, false));
        assertTrue(village.isBuildingInheritanceEnabled(village.getBuilding(1).orElseThrow()));

        village.failNextMarkDirty();
        assertThrows(IllegalStateException.class, () -> village.setRoomContributesToMain(side, false));
        assertTrue(village.getBuilding(2).orElseThrow().contributesToMain());

        String typeBefore = side.getType();
        boolean forcedBefore = side.isTypeForced();
        village.failNextMarkDirty();
        assertThrows(IllegalStateException.class, () -> village.setRoomType(side, "workshop", true));
        Building restored = village.getBuilding(2).orElseThrow();
        assertEquals(typeBefore, restored.getType());
        assertEquals(forcedBefore, restored.isTypeForced());
    }

    @Test
    void changingMainRoomAlsoMakesItsFloorTheGroundFloor() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, -1, region(64)),
                TestStructureFloors.create(1, 72, 76, 0, region(72)),
                TestStructureFloors.create(2, 80, 84, 1, region(80)));
        Building originalMain = room(100, 10, 1, true);
        Building upperRoom = room(101, 10, 2, true);
        registerStructure(village, structure, originalMain);
        registerRoom(village, upperRoom);
        village.refreshLogicalBuildings();

        assertTrue(village.setMainRoom(upperRoom));

        LogicalBuilding logical = village.getLogicalBuilding(10).orElseThrow();
        assertEquals(101, logical.mainRoomId());
        assertEquals(-2, structure.getFloor(0).orElseThrow().floorNumber());
        assertEquals(-1, structure.getFloor(1).orElseThrow().floorNumber());
        assertEquals(0, structure.getFloor(2).orElseThrow().floorNumber());
    }

    @Test
    void failedMainRoomPublicationRestoresMainRoomAndFloorNumbers() {
        ThrowOnceMarkDirtyVillage village = new ThrowOnceMarkDirtyVillage();
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 68, 72, 1, region(68)));
        Building main = room(100, 10, 0, true);
        Building upper = room(101, 10, 1, true);
        registerStructure(village, structure, main);
        registerRoom(village, upper);
        village.refreshLogicalBuildings();

        village.failNextMarkDirty();

        assertThrows(IllegalStateException.class, () -> village.setMainRoom(upper));
        assertEquals(100, village.getLogicalBuilding(10).orElseThrow().mainRoomId());
        assertEquals(0, village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().floorNumber());
        assertEquals(1, village.getStructure(10).orElseThrow().getFloor(1).orElseThrow().floorNumber());
    }

    @Test
    void logicalBuildingPersistsMainRoomAsTheOnlyGroundFloorAnchor() {
        Village village = populatedVillage();

        CompoundTag saved = village.save();
        CompoundTag logical = saved.getList("logicalBuildings").orElseThrow().getCompound(0).orElseThrow();

        assertTrue(logical.contains("mainRoomId"));
        assertFalse(logical.contains("groundStructureId"));
        assertFalse(logical.contains("groundFloorId"));
    }

    @Test
    void missingStructureDoesNotPretendToBeItsOwnLogicalBuilding() {
        Village village = populatedVillage();

        assertEquals(-1, village.getLogicalBuildingId(999));
    }

    @Test
    void logicalBuildingWithoutRoomsIsDeletedWithItsPersistedStructures() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)));
        Building main = room(100, 10, 0, true);
        registerStructure(village, structure, main);

        village.removeRooms(List.of(main.getId()));
        village.refreshLogicalBuildings();

        assertTrue(village.getLogicalBuilding(10).isEmpty());
        assertTrue(village.getStructure(10).isEmpty());
    }

    @Test
    void floorAttachmentAcceptsExplicitVerticalConnectionBeyondFallbackGap() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64), List.of(
                new FloorConnector.Marker(new BlockPos(0, 64, 0), FloorConnector.Type.LADDER)));
        Structure structure = structure(10, 10, existingFloor);
        registerStructure(village, structure, room(100, 10, 0, true));

        StructureFloor connectedHighFloor = TestStructureFloors.create(1, 76, 80, 0, region(76), List.of(
                new FloorConnector.Marker(new BlockPos(0, 76, 0), FloorConnector.Type.LADDER)));
        StructureConnector.VerticalConnection connection = new StructureConnector.VerticalConnection(
                structure, existingFloor);

        assertEquals(10, village.selectAttachmentTarget(connectedHighFloor, List.of(connection))
                .orElseThrow().buildingId());
    }

    @Test
    void externalBasementCanAttachByOverlappingFootprintWithoutConnectorEvidence() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        registerStructure(village, structure(10, 10, existingFloor), room(100, 10, 0, true));

        StructureFloor externalBasement = TestStructureFloors.create(1, 60, 64, 0, region(60));

        assertEquals(10, village.selectAttachmentTarget(externalBasement, List.of())
                .orElseThrow().buildingId());
    }

    @Test
    void floorAttachmentRejectsSeparatedOverlappingFootprintWithoutConnectorEvidence() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        registerStructure(village, structure(10, 10, existingFloor), room(100, 10, 0, true));

        StructureFloor separatedBasement = TestStructureFloors.create(1, 59, 63, 0, region(59));

        assertTrue(village.selectAttachmentTarget(separatedBasement, List.of()).isEmpty());
    }

    @Test
    void floorAttachmentRejectsDirectFootprintTouchWithoutConnectorEvidence() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        registerStructure(village, structure(10, 10, existingFloor), room(100, 10, 0, true));

        StructureFloor touchingBasement = TestStructureFloors.create(1, 60, 64, 0, region(60, 2, 0));

        assertTrue(village.selectAttachmentTarget(touchingBasement, List.of()).isEmpty());
    }

    @Test
    void floorAttachmentRejectsDetachedNearbyFloorWithoutConnectorEvidence() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        registerStructure(village, structure(10, 10, existingFloor), room(100, 10, 0, true));

        StructureFloor detachedBasement = TestStructureFloors.create(1, 60, 64, 0, region(60, 3, 0));

        assertTrue(village.selectAttachmentTarget(detachedBasement, List.of()).isEmpty());
    }

    @Test
    void floorAttachmentRejectsPhysicalContactBeyondLegacyVerticalGap() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        registerStructure(village, structure(10, 10, existingFloor), room(100, 10, 0, true));

        StructureFloor deepBasement = TestStructureFloors.create(1, 55, 59, 0, region(55));

        assertTrue(village.selectAttachmentTarget(deepBasement, List.of()).isEmpty());
    }

    @Test
    void floorAttachmentRejectsAmbiguousPhysicalContactAcrossBuildings() {
        Village village = new Village(1, null);
        StructureFloor leftFloor = TestStructureFloors.create(0, 64, 68, 0, region(64, 0, 0));
        StructureFloor rightFloor = TestStructureFloors.create(0, 64, 68, 0, region(64, 4, 0));
        registerStructure(village, structure(10, 10, leftFloor), room(100, 10, 0, true));
        registerStructure(village, structure(20, 20, rightFloor), room(200, 20, 0, true));

        StructureFloor basement = TestStructureFloors.create(1, 60, 64, 0, region(60, 2, 0));

        assertTrue(village.selectAttachmentTarget(basement, List.of()).isEmpty());
    }

    @Test
    void explicitConnectorEvidenceWinsOverPhysicalContactFallback() {
        Village village = new Village(1, null);
        StructureFloor touchingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64, 0, 0));
        StructureFloor connectedFloor = TestStructureFloors.create(0, 64, 68, 0, region(64, 10, 0));
        Structure touchingStructure = structure(10, 10, touchingFloor);
        Structure connectedStructure = structure(20, 20, connectedFloor);
        registerStructure(village, touchingStructure, room(100, 10, 0, true));
        registerStructure(village, connectedStructure, room(200, 20, 0, true));

        StructureFloor basement = TestStructureFloors.create(1, 60, 64, 0, region(60, 2, 0));
        StructureConnector.VerticalConnection connection = new StructureConnector.VerticalConnection(
                connectedStructure, connectedFloor);

        assertEquals(20, village.selectAttachmentTarget(basement, List.of(connection))
                .orElseThrow().buildingId());
    }

    @Test
    void provenBuildingAttachmentAllowsDistinctBandOverlapWithinSameLogicalBuilding() {
        Village village = new Village(1, null);
        StructureFloor mainFloor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        StructureFloor upperFloor = TestStructureFloors.create(0, 68, 72, 1, region(68));
        Structure mainStructure = structure(10, 10, mainFloor);
        Structure upperStructure = structure(11, 10, upperFloor);
        registerStructure(village, mainStructure, room(100, 10, 0, true));
        registerStructure(village, upperStructure, room(101, 11, 0, false));

        StructureFloor basementTransition = TestStructureFloors.create(1, 62, 70, -1, region(62));
        StructureConnector.VerticalConnection connection = new StructureConnector.VerticalConnection(
                mainStructure, mainFloor);

        assertEquals(10, village.selectAttachmentTarget(basementTransition, List.of(connection))
                .orElseThrow().buildingId());
    }

    @Test
    void liveContactCannotExcuseOverlapWhenExplicitConnectionTargetsAnotherBuilding() {
        Village village = new Village(1, null);
        StructureFloor staleLower = TestStructureFloors.create(0, 64, 76, 0, region(64));
        StructureFloor connectedFloor = TestStructureFloors.create(0, 60, 64, 0, region(60, 20, 0));
        Structure touching = structure(10, 10, staleLower);
        Structure connected = structure(20, 20, connectedFloor);
        registerStructure(village, touching, room(100, 10, 0, true));
        registerStructure(village, connected, room(200, 20, 0, true));
        StructureFloor upper = TestStructureFloors.create(0, 70, 74, 1, region(70));
        var contact = new StructureConnector.VerticalConnection(touching, staleLower);
        var explicit = new StructureConnector.VerticalConnection(connected, connectedFloor);

        assertEquals(10, village.selectAttachmentTarget(upper, List.of(), Set.of(contact))
                .orElseThrow().buildingId(), "captured contact should prove the otherwise stale lower shell");
        assertTrue(village.selectAttachmentTarget(upper, List.of(explicit), Set.of(contact)).isEmpty(),
                "live contact was promoted to an explicit connection and relaxed overlapping-owner rejection");
    }

    @Test
    void floorAttachmentRejectsAnOverlappingCopyOfTheRegisteredFloor() {
        Village village = new Village(1, null);
        StructureFloor existingFloor = TestStructureFloors.create(0, 64, 68, 0, region(64), List.of(
                new FloorConnector.Marker(new BlockPos(0, 64, 0), FloorConnector.Type.LADDER)));
        Structure structure = structure(10, 10, existingFloor);
        registerStructure(village, structure, room(100, 10, 0, true));

        StructureFloor rescannedSameFloor = TestStructureFloors.create(1, 64, 68, 0, region(64), List.of(
                new FloorConnector.Marker(new BlockPos(0, 64, 0), FloorConnector.Type.LADDER)));

        StructureConnector.VerticalConnection falseConnection = new StructureConnector.VerticalConnection(
                structure, existingFloor);

        assertTrue(village.selectAttachmentTarget(rescannedSameFloor, List.of(falseConnection)).isEmpty(),
                "a rescan of an existing floor cannot become Add Floor 0 just because it sees the same ladder");
    }

    @Test
    void floorAttachmentAcceptsDistinctBandWhenLegacyCeilingOverlaps() {
        Village village = new Village(1, null);
        StructureFloor staleLower = TestStructureFloors.create(0, 88, 93, 0, region(88), List.of(
                new FloorConnector.Marker(new BlockPos(0, 88, 0), FloorConnector.Type.LADDER)));
        Structure structure = structure(10, 10, staleLower);
        registerStructure(village, structure, room(100, 10, 0, true));

        StructureFloor upper = TestStructureFloors.create(1, 91, 94, 0, region(91), List.of(
                new FloorConnector.Marker(new BlockPos(0, 91, 0), FloorConnector.Type.LADDER)));
        StructureConnector.VerticalConnection connection = new StructureConnector.VerticalConnection(
                structure, staleLower);

        assertEquals(10, village.selectAttachmentTarget(upper, List.of(connection))
                .orElseThrow().buildingId());
    }

    @Test
    void persistedStairTransitionCanProveFloorAttachment() {
        Village village = new Village(1, null);
        StructureFloor lower = TestStructureFloors.create(0, 88, 91, 0, region(88));
        registerStructure(village, structure(10, 10, lower), room(100, 10, 0, true));

        StructureFloor upper = TestStructureFloors.create(1, 92, 95, 0, region(92));

        assertEquals(10, village.selectAttachmentTarget(
                        upper, StructureScanner.attachmentConnections(village.getStructures().values(),
                                List.of(), List.of(new BlockPos(0, 90, 0))), Set.of())
                .orElseThrow().buildingId());
    }

    @Test
    void logicalRefreshDoesNotRewritePhysicalCeilingsAcrossSeparateStructures() {
        Village village = new Village(1, null);
        Structure lower = structure(10, 10,
                TestStructureFloors.create(0, 88, 93, 0, region(88)));
        Structure upper = structure(11, 10,
                TestStructureFloors.create(0, 91, 94, 1, region(91)));
        registerStructure(village, lower, room(100, 10, 0, true));
        registerStructure(village, upper, room(101, 11, 0, true));

        village.refreshLogicalBuildings();

        StructureFloor refreshedLower = lower.getFloor(0).orElseThrow();
        StructureFloor refreshedUpper = upper.getFloor(0).orElseThrow();
        assertEquals(93, lower.semanticCeilingY(refreshedLower));
        assertEquals(94, upper.semanticCeilingY(refreshedUpper));
        assertEquals(0, refreshedLower.floorNumber());
        assertEquals(1, refreshedUpper.floorNumber());
    }

    @Test
    void duplicateCheckUsesExactFloorCellsInsteadOfLegacyCeilingVolume() {
        Village village = new Village(1, null);
        Structure staleLower = structure(10, 10,
                TestStructureFloors.create(0, 88, 93, 0, region(88)));
        registerStructure(village, staleLower, room(100, 10, 0, true));

        Structure upper = structure(-1, 10,
                TestStructureFloors.create(0, 91, 94, 0, region(91)));
        Structure exactDuplicate = structure(-1, 10,
                TestStructureFloors.create(0, 88, 94, 0, region(88)));

        assertFalse(village.hasRegisteredFloorOverlap(upper));
        assertTrue(village.hasRegisteredFloorOverlap(exactDuplicate));
    }

    @Test
    void duplicateCheckRequiresPhysicalVerticalOverlapInsideSemanticBand() {
        Village village = new Village(1, null);
        Structure lower = structure(10, 10,
                TestStructureFloors.create(0, 88, 90, 0, region(88)));
        registerStructure(village, lower, room(100, 10, 0, true));

        Structure touchingAbove = structure(-1, 20,
                TestStructureFloors.create(0, 90, 92, 0, region(90)));

        assertFalse(village.hasRegisteredFloorOverlap(touchingAbove));
    }

    @Test
    void duplicateCheckAllowsSharedTransitionCellAcrossFloorsOfSameLogicalBuilding() {
        Village village = new Village(1, null);
        BlockPos sharedTransition = new BlockPos(2, 67, 0);
        FloorGeometry lowerGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(new BlockPos(0, 64, 0), 68),
                new FloorGeometry.Cell(new BlockPos(1, 64, 0), 68),
                new FloorGeometry.Cell(new BlockPos(0, 64, 1), 68),
                new FloorGeometry.Cell(new BlockPos(1, 64, 1), 68),
                new FloorGeometry.Cell(sharedTransition, 72)), Map.of());
        FloorGeometry upperGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(new BlockPos(0, 69, 0), 73),
                new FloorGeometry.Cell(new BlockPos(1, 69, 0), 73),
                new FloorGeometry.Cell(new BlockPos(0, 69, 1), 73),
                new FloorGeometry.Cell(new BlockPos(1, 69, 1), 73),
                new FloorGeometry.Cell(sharedTransition, 72)), Map.of());
        registerStructure(village, structure(10, 10,
                new StructureFloor(0, 0, lowerGeometry)), room(100, 10, 0, true));

        Structure attachedUpper = structure(-1, 10,
                new StructureFloor(0, 1, upperGeometry));
        Structure unrelatedUpper = structure(-1, 20,
                new StructureFloor(0, 1, upperGeometry));

        assertFalse(village.hasRegisteredFloorOverlap(attachedUpper));
        assertTrue(village.hasRegisteredFloorOverlap(unrelatedUpper));
    }

    @Test
    void floorAttachmentRejectsExistingGroundFloorEvenWhenBasementWouldAcceptIt() {
        Village village = new Village(1, null);
        StructureFloor groundFloor = TestStructureFloors.create(0, 64, 68, 0, region(64), List.of(
                new FloorConnector.Marker(new BlockPos(0, 64, 0), FloorConnector.Type.LADDER)));
        StructureFloor basementFloor = TestStructureFloors.create(0, 60, 64, -1, region(60), List.of(
                new FloorConnector.Marker(new BlockPos(0, 60, 0), FloorConnector.Type.LADDER)));
        registerStructure(village, structure(10, 10, groundFloor), room(100, 10, 0, true));
        registerStructure(village, structure(11, 10, basementFloor), room(101, 11, 0, true));
        village.refreshLogicalBuildings();

        StructureFloor rescannedGroundFloor = TestStructureFloors.create(1, 64, 68, 0, region(64), List.of(
                new FloorConnector.Marker(new BlockPos(0, 64, 0), FloorConnector.Type.LADDER)));

        StructureConnector.VerticalConnection falseConnection = new StructureConnector.VerticalConnection(
                village.getStructure(11).orElseThrow(), basementFloor);

        assertTrue(village.selectAttachmentTarget(rescannedGroundFloor, List.of(falseConnection)).isEmpty(),
                "an already registered ground floor cannot reattach through its basement as Add Floor 0");
    }

    @Test
    void interactionRoomLookupFallsBackToPhysicalRoomGeometryWithoutRecursing() {
        Village village = new Village(1, null);
        TestFloorFootprint legacyRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(10, 64, 10)));
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, legacyRegion));
        Building room = room(100, 10, 0, true);
        room.setGeometry(new BlockPos(10, 64, 10), new BlockPos(10, 67, 10), legacyRegion.cells());
        registerStructure(village, structure, room);

        assertEquals(room, village.findInteractionRoomAt(new BlockPos(10, 64, 10)).orElseThrow());
    }

    @Test
    void physicalRoomLookupDoesNotUseInteractionSupportBand() {
        Village village = new Village(1, null);
        StructureFloor floor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        Structure structure = structure(10, 10, floor);
        Building room = room(100, 10, 0, true);
        room.setGeometry(new BlockPos(0, 64, 0), new BlockPos(1, 67, 1), region(64).cells());
        registerStructure(village, structure, room);

        BlockPos supportBlock = new BlockPos(0, 63, 0);
        assertTrue(village.findPhysicalRoomAt(supportBlock).isEmpty());
        assertEquals(room, village.findInteractionRoomAt(supportBlock).orElseThrow());
    }

    @Test
    void functionalRoomContainmentOwnsOnlyExactFloorCells() {
        Building room = new Building(new BlockPos(0, 64, 0));
        Set<BlockPos> cells = Set.of(
                new BlockPos(0, 64, 0),
                new BlockPos(1, 64, 0),
                new BlockPos(0, 64, 1));
        room.setGeometry(new BlockPos(0, 64, 0), new BlockPos(1, 67, 1), cells);

        assertTrue(room.containsPos(new BlockPos(0, 64, 0)));
        assertFalse(room.containsPos(new BlockPos(0, 66, 0)),
                "Room membership must not extrude an owned Floor cell vertically");
        assertFalse(room.containsPos(new BlockPos(1, 64, 1)),
                "a hole inside the derived bounds became Room membership");
        assertFalse(room.containsPos(new BlockPos(0, 63, 0)));
        assertFalse(room.containsPos(new BlockPos(0, 68, 0)));
    }

    @Test
    void physicalRoomLookupUsesFloorCellVerticalInterval() {
        Village village = new Village(1, null);
        StructureFloor floor = TestStructureFloors.create(0, 64, 68, 0, region(64));
        Structure structure = structure(10, 10, floor);
        Building room = room(100, 10, 0, true);
        room.setGeometry(new BlockPos(0, 64, 0), new BlockPos(1, 67, 1), region(64).cells());
        registerStructure(village, structure, room);

        assertEquals(room, village.findPhysicalRoomAt(new BlockPos(0, 66, 0)).orElseThrow());
    }

    @Test
    void invalidMainRoomRepairsToLowestSurvivingRoomId() {
        Village village = populatedVillage();
        village.getLogicalBuilding(10).orElseThrow().setMainRoomId(99);

        village.refreshLogicalBuildings();

        assertEquals(1, village.getLogicalBuilding(10).orElseThrow().mainRoomId());
    }

    @Test
    void roomContributionMutationRequiresRegisteredRoom() {
        Village village = populatedVillage();

        assertTrue(village.setRoomContributesToMain(village.getBuildings().get(3), true));
        assertTrue(village.getBuildings().get(3).contributesToMain());
        assertFalse(village.setRoomContributesToMain(room(99, 10, 0, false), true));
    }

    @Test
    void replacingOneFloorGeometryPreservesStoreyIdentityAndNeighborNumbers() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 77,
                TestStructureFloors.create(3, 64, 70, -1, region(64)),
                TestStructureFloors.create(7, 74, 80, 0, region(74)),
                TestStructureFloors.create(9, 84, 90, 1, region(84)));
        registerStructure(village, structure, room(100, 10, 7, true));

        assertTrue(structure.replaceFloorGeometry(7,
                TestStructureFloors.create(0, 75, 82, region(75)).geometry()));

        assertEquals(-1, structure.getFloor(3).orElseThrow().floorNumber());
        assertEquals(0, structure.getFloor(7).orElseThrow().floorNumber());
        assertEquals(1, structure.getFloor(9).orElseThrow().floorNumber());
        assertEquals(74, structure.getFloor(7).orElseThrow().anchorY());
    }

    @Test
    void onlyOutermostEmptyUpperAndBasementFloorsAreRemovable() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10,
                TestStructureFloors.create(1, 64, 68, -2, region(64)),
                TestStructureFloors.create(2, 68, 72, -1, region(68)),
                TestStructureFloors.create(3, 72, 76, 0, region(72)),
                TestStructureFloors.create(4, 76, 80, 1, region(76)),
                TestStructureFloors.create(5, 80, 84, 2, region(80)));
        Building main = room(100, 10, 3, true);
        registerStructure(village, structure, main);
        village.refreshLogicalBuildings();

        assertTrue(village.canRemoveFloor(10, -2));
        assertFalse(village.canRemoveFloor(10, -1));
        assertFalse(village.canRemoveFloor(10, 0));
        assertFalse(village.canRemoveFloor(10, 1));
        assertTrue(village.canRemoveFloor(10, 2));

        assertTrue(village.removeFloor(10, 2));
        assertTrue(structure.getFloor(5).isEmpty());
        assertTrue(village.canRemoveFloor(10, 1));

        assertTrue(village.removeFloor(10, -2));
        assertTrue(structure.getFloor(1).isEmpty());
        assertTrue(village.canRemoveFloor(10, -1));
        assertEquals(main, village.getBuilding(100).orElseThrow());
        assertEquals(0, structure.getFloor(3).orElseThrow().floorNumber());
        assertRegisteredRoomOwnership(village);
    }

    @Test
    void removingFloorRemovesEveryStructureSliceInTheLogicalFloor() {
        Village village = new Village(1, null);
        Structure first = structure(10, 10,
                TestStructureFloors.create(0, 60, 64, -1, region(60)),
                TestStructureFloors.create(1, 64, 68, 0, region(64)));
        Structure second = structure(11, 10,
                TestStructureFloors.create(0, 60, 64, -1, region(60)),
                TestStructureFloors.create(1, 64, 68, 0, region(64)));
        registerStructure(village, first, room(100, 10, 1, true));
        registerStructure(village, second, room(101, 11, 1, true));
        village.refreshLogicalBuildings();

        assertTrue(village.canRemoveFloor(10, -1));
        assertTrue(village.removeFloor(10, -1));

        assertTrue(first.getFloor(0).isEmpty());
        assertTrue(second.getFloor(0).isEmpty());
        assertTrue(first.getFloor(1).isPresent());
        assertTrue(second.getFloor(1).isPresent());
        assertRegisteredRoomOwnership(village);
    }

    @Test
    void removingSelectedOrdinalOnlyAffectsPlayersLogicalBuilding() {
        Village village = new Village(1, null);
        Structure first = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 72, 76, 1, region(72)));
        Structure second = structure(20, 20,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 72, 76, 1, region(72)));
        registerStructure(village, first, room(100, 10, 0, true));
        registerStructure(village, second, room(200, 20, 0, true));
        village.refreshLogicalBuildings();

        assertTrue(village.removeFloor(10, 1));

        assertTrue(first.getFloor(1).isEmpty());
        assertTrue(second.getFloor(1).isPresent());
        assertRegisteredRoomOwnership(village);
    }

    @Test
    void removingLastRoomFromTerminalFloorKeepsFloorAvailableForExplicitRemoval() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 72, 76, 1, region(72)));
        Building main = room(100, 10, 0, true);
        Building upperRoom = room(101, 10, 1, true);
        registerStructure(village, structure, main);
        registerRoom(village, upperRoom);
        village.refreshLogicalBuildings();

        assertTrue(village.removeRoom(101));

        assertTrue(village.getBuilding(101).isEmpty());
        assertTrue(structure.getFloor(1).isPresent());
        assertTrue(village.canRemoveFloor(10, 1));
        assertTrue(structure.getFloor(0).isPresent());
        assertEquals(main, village.getBuilding(100).orElseThrow());
        assertRegisteredRoomOwnership(village);
    }

    @Test
    void removingLastRoomFromMiddleFloorKeepsTheFloor() {
        Village village = new Village(1, null);
        Structure structure = structure(10, 10,
                TestStructureFloors.create(0, 64, 68, 0, region(64)),
                TestStructureFloors.create(1, 72, 76, 1, region(72)),
                TestStructureFloors.create(2, 80, 84, 2, region(80)));
        Building main = room(100, 10, 0, true);
        Building middleRoom = room(101, 10, 1, true);
        registerStructure(village, structure, main);
        registerRoom(village, middleRoom);
        village.refreshLogicalBuildings();

        assertTrue(village.removeRoom(101));

        assertTrue(village.getBuilding(101).isEmpty());
        assertTrue(structure.getFloor(1).isPresent());
        assertTrue(structure.getFloor(2).isPresent());
        assertEquals(main, village.getBuilding(100).orElseThrow());
        assertRegisteredRoomOwnership(village);
    }

    @Test
    void fullMaintenanceTargetsUniquePhysicalFloorsInStableOrder() {
        assertEquals(Map.of(), VillageManager.fullScanFloorIds(null));
        assertEquals(Map.of(), VillageManager.fullScanFloorIds(new Village(1, null)));
        List<Map.Entry<Integer, List<Integer>>> expected = List.of(
                Map.entry(10, List.of(2, 7)), Map.entry(20, List.of(2)));
        for (boolean reverse : List.of(false, true)) {
            Village village = new Village(1, null);
            Structure first = structure(10, 10, floor(7, 64).withFloorNumber(3), floor(2, 72).withFloorNumber(3),
                    floor(9, 80).withFloorNumber(3));
            Structure second = structure(20, 20, floor(2, 64).withFloorNumber(3));
            if (reverse) {
                registerStructure(village, second, room(200, 20, 2, true));
                registerStructure(village, first, room(101, 10, 7, true));
                registerRoom(village, room(100, 10, 2, true));
            } else {
                registerStructure(village, first, room(100, 10, 2, true));
                registerRoom(village, room(101, 10, 7, true));
                registerStructure(village, second, room(200, 20, 2, true));
            }
            registerRoom(village, room(102, 10, 2, true));
            assertEquals(expected, List.copyOf(VillageManager.fullScanFloorIds(village).entrySet()));
        }
    }

    @Test
    void expandedStructureAndNewRoomCommitAgainstOneRefreshedFloorGeometry() {
        Village village = new Village(1, null);
        TestFloorFootprint oldRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)));
        StructureFloor oldFloor = TestStructureFloors.create(0, 64, 68, 0, oldRegion);
        Structure current = structure(10, 10, oldFloor);
        Building main = room(100, 10, 0, true);
        main.setGeometry(new BlockPos(0, 64, 0), new BlockPos(1, 67, 0), oldRegion.cells());
        registerStructure(village, current, main);

        TestFloorFootprint freshRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(0, 64, 0), new BlockPos(1, 64, 0),
                new BlockPos(2, 64, 0), new BlockPos(3, 64, 0)));
        Structure refreshed = current.copy();
        assertTrue(refreshed.replaceFloorGeometry(0,
                TestStructureFloors.create(0, 64, 68, 0, freshRegion).geometry()));

        Building added = room(101, 10, 0, true);
        TestFloorFootprint addedRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(2, 64, 0), new BlockPos(3, 64, 0)));
        added.setGeometry(new BlockPos(2, 64, 0), new BlockPos(3, 67, 0), addedRegion.cells());

        assertTrue(village.replaceStructureAndRegisterRoom(refreshed, added));
        assertEquals(4, village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().area());
        assertEquals(added, village.getBuilding(101).orElseThrow());
        assertTrue(village.getStructure(10).orElseThrow().containsPos(new BlockPos(3, 64, 0)));
    }

    @Test
    void failedPostPublicationStepRestoresPreviousAggregateState() {
        ThrowOnceCalculateVillage village = new ThrowOnceCalculateVillage();
        TestFloorFootprint oldRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)));
        Structure current = structure(10, 10, TestStructureFloors.create(0, 64, 68, 0, oldRegion));
        Building main = room(100, 10, 0, true);
        main.setGeometry(new BlockPos(0, 64, 0), new BlockPos(1, 67, 0), oldRegion.cells());
        registerStructure(village, current, main);

        TestFloorFootprint freshRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(0, 64, 0), new BlockPos(1, 64, 0),
                new BlockPos(2, 64, 0), new BlockPos(3, 64, 0)));
        Structure refreshed = current.copy();
        assertTrue(refreshed.replaceFloorGeometry(0,
                TestStructureFloors.create(0, 64, 68, 0, freshRegion).geometry()));
        Building added = room(101, 10, 0, true);
        TestFloorFootprint addedRegion = TestFloorFootprint.fromFootprint(64, Set.of(
                new BlockPos(2, 64, 0), new BlockPos(3, 64, 0)));
        added.setGeometry(new BlockPos(2, 64, 0), new BlockPos(3, 67, 0), addedRegion.cells());

        village.failNextCalculate();

        assertThrows(IllegalStateException.class,
                () -> village.replaceStructureAndRegisterRoom(refreshed, added));
        assertEquals(2, village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().area());
        assertTrue(village.getBuilding(101).isEmpty());
        assertEquals(Set.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)),
                village.getBuilding(100).orElseThrow().getFloorCells());
    }

    private static Village populatedVillage() {
        Village village = new Village(1, null);
        registerStructure(village, structure(10, 10), room(1, 10, 0, true));
        registerRoom(village, room(2, 10, 0, true));
        registerRoom(village, room(3, 10, 0, false));
        village.refreshLogicalBuildings();
        return village;
    }

    private static final class ThrowOnceCalculateVillage extends Village {
        private boolean failNextCalculate;

        private ThrowOnceCalculateVillage() {
            super(1, null);
        }

        private void failNextCalculate() {
            failNextCalculate = true;
        }

        @Override
        public void calculateDimensions() {
            if (failNextCalculate) {
                failNextCalculate = false;
                throw new IllegalStateException("forced post-publication failure");
            }
            super.calculateDimensions();
        }
    }

    private static final class ThrowOnceMarkDirtyVillage extends Village {
        private boolean failNextMarkDirty;

        private ThrowOnceMarkDirtyVillage() {
            super(1, null);
        }

        private void failNextMarkDirty() {
            failNextMarkDirty = true;
        }

        @Override
        public void markDirty() {
            if (failNextMarkDirty) {
                failNextMarkDirty = false;
                throw new IllegalStateException("forced dirty failure");
            }
            super.markDirty();
        }
    }

    private static Map<String, BuildingType> installSingleWorkshopType() {
        BuildingTypes types = BuildingTypes.getInstance();
        Map<String, BuildingType> previous = types.getBuildingTypes();
        types.setBuildingTypes(Map.of("workshop", craftingTableType("workshop")));
        return previous;
    }

    private static Map<String, BuildingType> installAmbiguousWorkshopTypes() {
        BuildingTypes types = BuildingTypes.getInstance();
        Map<String, BuildingType> previous = types.getBuildingTypes();
        types.setBuildingTypes(Map.of(
                "music_store", craftingTableType("music_store"),
                "workshop", craftingTableType("workshop")));
        return previous;
    }

    private static BuildingType craftingTableType(String name) {
        JsonObject blocks = new JsonObject();
        blocks.addProperty("minecraft:crafting_table", 1);
        JsonObject type = new JsonObject();
        type.add("blocks", blocks);
        return new BuildingType(name, type);
    }

    private static void registerInsertionFloors(Village village, int direction) {
        registerStructure(village, structure(10, 10, floor(0, 64)), room(100, 10, 0, true));
        registerStructure(village, structure(20, 10, floor(0, 64 + 12 * direction).withFloorNumber(direction)),
                room(120, 20, 0, true));
        registerStructure(village, structure(21, 10, floor(0, 64 + 13 * direction).withFloorNumber(direction)),
                room(121, 21, 0, true));
        registerStructure(village, structure(30, 10, floor(0, 64 + 20 * direction).withFloorNumber(2 * direction)),
                room(130, 30, 0, true));
        registerStructure(village, structure(40, 40, TestStructureFloors.create(0, 76, 80, direction,
                region(76, 20, 0))), room(140, 40, 0, true));
    }

    private static RoomWorkflow.Addition pendingInsertion(Village village, int direction) {
        Structure pending = structure(-1, 10, floor(0, 64 + 6 * direction).withFloorNumber(direction));
        Building room = room(-1, -1, 0, true);
        ensureRoomOwnership(pending, room);
        return new RoomWorkflow.Addition(Building.validationResult.SUCCESS, room.getSourceBlock(), room,
                List.of(), village, pending, RoomWorkflow.Plan.attachment(10, direction, room.getSourceBlock(), room.getSourceBlock()));
    }

    private static Structure structure(int id, int logicalId, StructureFloor... floors) {
        List<StructureFloor> structureFloors = floors.length == 0
                ? List.of(floor(0, 64))
                : List.of(floors);
        Structure structure = new Structure(id, BlockPos.ZERO, structureFloors);
        structure.setLogicalBuildingId(logicalId);
        return structure;
    }

    private static StructureFloor floor(int id, int y) {
        return TestStructureFloors.create(id, y, y + 4, region(y));
    }

    private static TestFloorFootprint region(int y) {
        return region(y, 0, 0);
    }

    private static TestFloorFootprint region(int y, int x, int z) {
        return TestFloorFootprint.fromFootprint(y, Set.of(
                new BlockPos(x, y, z), new BlockPos(x + 1, y, z),
                new BlockPos(x, y, z + 1), new BlockPos(x + 1, y, z + 1)));
    }

    private static FloorGeometry scannedFloor(TestFloorFootprint region) {
        Set<FloorGeometry.Cell> cells = region.cells().stream()
                .map(pos -> new FloorGeometry.Cell(pos, pos.getY() + 4))
                .collect(java.util.stream.Collectors.toSet());
        return new FloorGeometry(cells, Map.of());
    }

    private static Building room(int id, int structureId, int floorId, boolean contributes) {
        Building room = new Building(BlockPos.ZERO);
        room.setId(id);
        room.setStructureId(structureId);
        room.setFloorId(floorId);
        room.setContributesToMain(contributes);
        return room;
    }

    private static void registerStructure(Village village, Structure structure, Building room) {
        ensureRoomOwnership(structure, room);
        village.registerStructure(structure, room);
    }

    private static void registerRoom(Village village, Building room) {
        Structure structure = village.getStructure(room.getStructureId()).orElseThrow();
        ensureRoomOwnership(structure, room);
        village.registerRoom(room);
    }

    private static void ensureRoomOwnership(Structure structure, Building room) {
        if (!room.getFloorCells().isEmpty()) return;
        StructureFloor floor = structure.getFloor(room.getFloorId()).orElseThrow();
        BlockPos cell = floor.geometry().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .sorted(java.util.Comparator.comparingInt((BlockPos pos) -> pos.getX())
                        .thenComparingInt(BlockPos::getZ)
                        .thenComparingInt(BlockPos::getY))
                .findFirst()
                .orElseThrow();
        room.setGeometry(cell, cell, Set.of(cell));
    }

    private static void setRoomCells(Building room, Set<BlockPos> cells) {
        BlockPos min = cells.stream().reduce((a, b) -> new BlockPos(
                Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ())))
                .orElse(BlockPos.ZERO);
        BlockPos max = cells.stream().reduce((a, b) -> new BlockPos(
                Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())))
                .orElse(BlockPos.ZERO);
        room.setGeometry(min, max, cells);
    }

    private static void assertRegisteredRoomOwnership(Village village) {
        village.getRooms().forEach(room -> {
            Structure owner = village.getStructure(room.getStructureId()).orElseThrow();
            assertTrue(owner.getFloor(room.getFloorId()).isPresent());
        });
    }
}
