package net.conczin.mca.server.world.data;

import io.netty.buffer.ByteBuf;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.util.NbtHelper;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import org.jetbrains.annotations.Nullable;

import java.text.Normalizer;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class FamilyTreeNode {
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}");
    public static final StreamCodec<ByteBuf, FamilyTreeNode> STREAM_CODEC = StreamCodec.of(
            (out, value) -> {
                ByteBufCodecs.COMPOUND_TAG.encode(out, value.save());
            },
            (in) -> {
                return new FamilyTreeNode(null, ByteBufCodecs.COMPOUND_TAG.decode(in));
            }
    );
    private final boolean isPlayer;
    private final UUID id;
    private final Set<UUID> children = new HashSet<>();
    // Other parents carrying a child conceived with this villager, even after remarriage.
    private Set<UUID> pendingBirths = Collections.emptySet();
    private transient final FamilyTree rootNode;
    private Gender gender;
    private String name;
    private String profession = VillagerProfession.NONE.identifier().toString();
    private UUID father;
    private UUID mother;
    private UUID partner = Util.NIL_UUID;
    private RelationshipState relationshipState = RelationshipState.SINGLE;
    private boolean deceased;
    @Nullable
    private transient String normalizedSearchName;

    public FamilyTreeNode(FamilyTree rootNode, UUID id, String name, boolean isPlayer, Gender gender, UUID father, UUID mother) {
        this.rootNode = rootNode;
        this.id = id;
        this.name = name;
        this.isPlayer = isPlayer;
        this.gender = gender;
        this.father = father;
        this.mother = mother;
    }

    public FamilyTreeNode(FamilyTree rootNode, CompoundTag nbt) {
        this(
                rootNode,
                requireFamilyUuid(nbt.get("id")),
                nbt.getString("name").orElse(""),
                nbt.getBoolean("isPlayer").orElse(false),
                Gender.byId(nbt.getInt("gender").orElse(0)),
                readFamilyUuid(nbt, "father"),
                readFamilyUuid(nbt, "mother")
        );
        if (nbt.contains("children")) {
            children.addAll(NbtHelper.toList(nbt.getList("children")
                    .orElseThrow(() -> new IllegalArgumentException("Invalid family children list")),
                    child -> requireFamilyUuid(((CompoundTag) child).get("uuid"))));
        }
        if (rootNode != null && nbt.contains("pendingBirths")) {
            pendingBirths = new HashSet<>(NbtHelper.toList(nbt.getList("pendingBirths")
                    .orElseThrow(() -> new IllegalArgumentException("Invalid family pending births")),
                    FamilyTreeNode::requireFamilyUuid));
        }
        profession = nbt.getString("profession").orElse(profession);
        deceased = nbt.getBoolean("isDeceased").orElse(false);
        partner = readFamilyUuid(nbt, "spouse");
        relationshipState = RelationshipState.byId(nbt.getInt("marriageState").orElse(0));
    }

    private static UUID readFamilyUuid(CompoundTag nbt, String key) {
        return nbt.contains(key) ? requireFamilyUuid(nbt.get(key)) : Util.NIL_UUID;
    }

    // CompoundTag.read accepts partial codec results. A partial UUID or birth list must quarantine the save.
    private static UUID requireFamilyUuid(@Nullable Tag tag) {
        if (!(tag instanceof IntArrayTag array) || array.size() != 4) {
            throw new IllegalArgumentException("Expected a family UUID with exactly four integers");
        }
        return UUIDUtil.uuidFromIntArray(array.getAsIntArray());
    }

    static FamilyTreeNode detachedCopy(FamilyTreeNode source, Set<UUID> children) {
        FamilyTreeNode copy = new FamilyTreeNode(
                null,
                source.id,
                source.name,
                source.isPlayer,
                source.gender,
                source.father,
                source.mother
        );
        copy.profession = source.profession;
        copy.partner = source.partner;
        copy.relationshipState = source.relationshipState;
        copy.deceased = source.deceased;
        copy.normalizedSearchName = source.normalizedSearchName;
        copy.children.addAll(children);
        return copy;
    }

    /** A standalone snapshot that does not share mutable family relationships with its source. */
    public FamilyTreeNode detachedCopy() {
        return detachedCopy(this, children);
    }

    public static boolean isValid(@Nullable UUID uuid) {
        return uuid != null && !Util.NIL_UUID.equals(uuid);
    }

    enum LineageDirection {
        ANCESTORS(FamilyTreeNode::streamParents),
        DESCENDANTS(FamilyTreeNode::streamChildren);

        private final Function<FamilyTreeNode, Stream<UUID>> references;

        LineageDirection(Function<FamilyTreeNode, Stream<UUID>> references) {
            this.references = references;
        }

        Stream<UUID> references(FamilyTreeNode node) {
            return references.apply(node);
        }
    }

    enum TraversalDecision {
        CONTINUE,
        DESCEND,
        STOP
    }

    @FunctionalInterface
    interface LineageVisitor {
        TraversalDecision visit(
                FamilyTreeNode source,
                UUID relativeId,
                @Nullable FamilyTreeNode relative,
                int remainingDepth
        );
    }

    static final class LineageTraversal {
        private final LineageDirection direction;
        private final Map<UUID, Integer> visitedRemaining = new HashMap<>();

        LineageTraversal(LineageDirection direction) {
            this.direction = direction;
        }

        Integer remainingDepth(UUID id) {
            return visitedRemaining.get(id);
        }

        LineageDirection direction() {
            return direction;
        }

        void walk(FamilyTreeNode start, int remainingDepth, LineageVisitor visitor) {
            Integer previousRemaining = visitedRemaining.get(start.id());
            if (previousRemaining != null && previousRemaining >= remainingDepth) {
                return;
            }
            visitedRemaining.put(start.id(), remainingDepth);

            FamilyTree tree = start.getRoot();
            Iterator<UUID> relatives = direction.references(start).iterator();
            while (relatives.hasNext()) {
                UUID relativeId = relatives.next();
                FamilyTreeNode relative = tree.getOrEmpty(relativeId).orElse(null);
                TraversalDecision decision = visitor.visit(start, relativeId, relative, remainingDepth);
                if (decision == TraversalDecision.STOP) {
                    return;
                }
                if (decision == TraversalDecision.DESCEND && relative != null && remainingDepth > 0) {
                    walk(relative, remainingDepth - 1, visitor);
                }
            }
        }
    }

    public UUID id() {
        return id;
    }

    private void markDirty() {
        if (rootNode != null) {
            rootNode.setDirty();
        }
    }

    public boolean isDeceased() {
        return deceased;
    }

    public void setDeceased(boolean deceased) {
        this.deceased = deceased;
        markDirty();
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
        this.normalizedSearchName = null;
        markDirty();
    }

    public String normalizedSearchName() {
        String cached = normalizedSearchName;
        if (cached == null) {
            cached = normalizeSearchName(name);
            normalizedSearchName = cached;
        }
        return cached;
    }

    static String normalizeSearchName(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(normalized).replaceAll("")
                .toLowerCase(Locale.ROOT);
    }

    public VillagerProfession getProfession() {
        return BuiltInRegistries.VILLAGER_PROFESSION.getValue(getProfessionId());
    }

    public void setProfession(VillagerProfession profession) {
        this.profession = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).toString();
        markDirty();
    }

    public Identifier getProfessionId() {
        Identifier id = Identifier.tryParse(profession);
        return id != null ? id : VillagerProfession.NONE.identifier();
    }

    public String getProfessionName() {
        Identifier id = getProfessionId();
        String professionName = (
                id.getNamespace().equalsIgnoreCase("minecraft") ?
                        (id.getPath().equals("none") ? "mca.none" : id.getPath()) :
                        id.toString()
        ).replace(":", ".");

        return MCA.isBlankString(professionName) ? "mca.none" : professionName;
    }

    public MutableComponent getProfessionText() {
        return Component.translatable("entity.minecraft.villager." + getProfessionName());
    }

    public boolean isPlayer() {
        return isPlayer;
    }

    public Gender gender() {
        return gender;
    }

    public UUID father() {
        return father;
    }

    public UUID mother() {
        return mother;
    }

    /**
     * Id of the last this entity's most recent partner.
     */
    public UUID partner() {
        return partner;
    }

    /**
     * Returns the current relationship partner, excluding historical widow data.
     */
    public Optional<UUID> activePartner() {
        if (!isValid(partner)
                || relationshipState == RelationshipState.SINGLE
                || relationshipState == RelationshipState.WIDOW) {
            return Optional.empty();
        }
        return Optional.of(partner);
    }

    public RelationshipState getRelationshipState() {
        return relationshipState;
    }

    //debug usage only
    public void setRelationshipState(RelationshipState relationshipState) {
        this.relationshipState = relationshipState;
    }

    public void updatePartner(@Nullable Entity newPartner, @Nullable RelationshipState state) {
        if (newPartner == null && state == RelationshipState.WIDOW && !partner.equals(Util.NIL_UUID)) {
            relationshipState = RelationshipState.WIDOW;
            markDirty();
            return;
        }

        if (newPartner != null) {
            rootNode.getOrCreate(newPartner);
        }
        replacePartner(newPartner == null ? Util.NIL_UUID : newPartner.getUUID(),
                newPartner == null && state == null ? RelationshipState.SINGLE : state);
    }

    /** Update the stored pair without depending on either entity being loaded. */
    public void endRelationshipOnDeath() {
        if (activePartner().isEmpty()) {
            return;
        }
        getRoot().getOrEmpty(partner)
                .filter(other -> id.equals(other.partner) && other.relationshipState.base() == relationshipState.base())
                .ifPresent(FamilyTreeNode::endOwnRelationshipOnDeath);
        endOwnRelationshipOnDeath();
        markDirty();
    }

    private void endOwnRelationshipOnDeath() {
        if (relationshipState.isMarried()) {
            relationshipState = RelationshipState.WIDOW;
        } else {
            partner = Util.NIL_UUID;
            relationshipState = RelationshipState.SINGLE;
        }
    }

    public void marry(FamilyTreeNode spouse) {
        updatePartner(spouse);
        spouse.updatePartner(this);
    }

    public void updatePartner(FamilyTreeNode spouse) {
        replacePartner(spouse.id, spouse.isPlayer ? RelationshipState.MARRIED_TO_PLAYER : RelationshipState.MARRIED_TO_VILLAGER);
    }

    private void replacePartner(UUID next, RelationshipState state) {
        if (rootNode != null && !partner.equals(next)) {
            // A historical or one-sided link does not own the other person's current marriage.
            activePartner().flatMap(rootNode::getOrEmpty)
                    .filter(previous -> previous.activePartner().filter(id::equals).isPresent())
                    .ifPresent(previous -> {
                        previous.partner = Util.NIL_UUID;
                        previous.relationshipState = RelationshipState.SINGLE;
                    });
        }
        partner = next;
        relationshipState = state;
        markDirty();
    }

    public Set<UUID> children() {
        return children;
    }

    public Stream<UUID> streamChildren() {
        return children.stream().filter(FamilyTreeNode::isValid);
    }

    public Stream<UUID> streamParents() {
        return Stream.of(father(), mother()).filter(FamilyTreeNode::isValid);
    }

    /**
     * All persons who share at least one common parent
     */
    public Set<UUID> siblings() {
        Set<UUID> siblings = new HashSet<>();
        streamParents()
                .map(getRoot()::getOrEmpty)
                .flatMap(Optional::stream)
                .flatMap(FamilyTreeNode::streamChildren)
                .forEach(siblings::add);

        return siblings;
    }

    public Stream<UUID> getChildren() {
        return getRelatives(0, 1);
    }

    // returns indirect relatives like siblings and their respective family
    // potential slow for large families, getRelatives() is preferred if indirect family members are not relevant
    public Stream<UUID> getAllRelatives(int depth) {
        Set<UUID> family = new HashSet<>();

        //recursive family fetching
        Set<UUID> todo = new HashSet<>();
        todo.add(id);
        for (int d = 0; d < depth; d++) {
            Set<UUID> nextTodo = new HashSet<>();
            for (UUID uuid : todo) {
                if (!family.contains(uuid)) {
                    rootNode.getOrEmpty(uuid).ifPresent(node -> {
                        family.add(uuid);

                        //add parents and children
                        node.streamParents().forEach(nextTodo::add);
                        node.streamChildren().forEach(nextTodo::add);
                    });
                }
            }
            todo = nextTodo;
        }

        //the caller is not meant
        family.remove(id);

        return family.stream();
    }

    // returns all direct relatives (parents, grandparents, children, grandchildren)
    public Stream<UUID> getRelatives(int parentDepth, int childrenDepth) {
        Set<UUID> family = new HashSet<>();

        collectRelatives(LineageDirection.ANCESTORS, parentDepth, family);
        collectRelatives(LineageDirection.DESCENDANTS, childrenDepth, family);

        //and the caller is not meant either
        family.remove(id);

        return family.stream();
    }

    private void collectRelatives(LineageDirection direction, int depth, Set<UUID> family) {
        if (depth <= 0) {
            return;
        }

        new LineageTraversal(direction).walk(this, depth, (source, relativeId, relative, remainingDepth) -> {
            if (remainingDepth <= 0) {
                return TraversalDecision.CONTINUE;
            }
            family.add(relativeId);
            return relative != null && remainingDepth > 1
                    ? TraversalDecision.DESCEND
                    : TraversalDecision.CONTINUE;
        });
    }

    public boolean isRelative(UUID with) {
        if (with == null) {
            return false;
        }
        return isBloodRelative(with);
    }

    public boolean isBloodRelative(UUID otherId) {
        if (otherId == null) {
            return false;
        }
        Set<UUID> myAncestors = new HashSet<>();
        gatherAncestors(this.id, myAncestors);

        Set<UUID> otherAncestors = new HashSet<>();
        gatherAncestors(otherId, otherAncestors);

        for (UUID ancestor : myAncestors) {
            if (otherAncestors.contains(ancestor)) {
                return true;
            }
        }
        return false;
    }

    private void gatherAncestors(UUID startId, Set<UUID> ancestors) {
        if (startId == null || ancestors.contains(startId)) {
            return;
        }
        ancestors.add(startId);
        getRoot().getOrEmpty(startId).ifPresent(node -> {
            node.streamParents().forEach(parentId -> gatherAncestors(parentId, ancestors));
        });
    }

    public Stream<FamilyTreeNode> getParents() {
        return lookup(streamParents());
    }

    /**
     * All persons who share at least one common parent
     */
    public Stream<FamilyTreeNode> getSiblings() {
        return lookup(siblings().stream());
    }

    public Stream<FamilyTreeNode> lookup(Stream<UUID> uuids) {
        return uuids.map(getRoot()::getOrEmpty).filter(Optional::isPresent).map(Optional::get);
    }

    public boolean isParent(UUID id) {
        return streamParents().anyMatch(parent -> parent.equals(id));
    }

    public boolean isGrandParent(UUID id) {
        return getParents().anyMatch(parent -> parent.isParent(id));
    }

    public boolean isUncle(UUID id) {
        return getParents().flatMap(parent -> parent.siblings().stream()).distinct().anyMatch(id::equals);
    }

    public void addChild(UUID child) {
        children.add(child);
    }

    public FamilyTree getRoot() {
        return rootNode;
    }

    public boolean replaceParents(EntityRelationship one, EntityRelationship two) {
        return replaceParents(Stream.of(one.getFamilyEntry(), two.getFamilyEntry()));
    }

    public boolean replaceParents(FamilyTreeNode one, Optional<FamilyTreeNode> two) {
        return replaceParents(Stream.concat(Stream.of(one), two.stream()));
    }

    public boolean replaceParents(Stream<FamilyTreeNode> parents) {
        boolean result = clearParents();
        return parents.map(this::assignParent).reduce(result, (changed, parentChanged) -> changed | parentChanged);
    }

    public boolean assignParent(FamilyTreeNode parent) {
        int parents = (isValid(father) ? 1 : 0) + (isValid(mother) ? 1 : 0);

        if (parents == 1) {
            //fill up last slot, independent on gender
            if (!isValid(father)) {
                return setFather(parent);
            } else if (!isValid(mother)) {
                return setMother(parent);
            }
        } else {
            //fill up gender respective slot
            if (parent.gender() == Gender.MALE) {
                return setFather(parent);
            } else {
                return setMother(parent);
            }
        }
        return true;
    }

    public boolean clearParents() {
        return removeFather() | removeMother();
    }

    public void clearParentsAndDiscardPlaceholders() {
        getParents()
                .filter(parent -> parent.isUnpairedGeneratedParentOf(id))
                .forEach(parent -> rootNode.remove(parent.id()));
        clearParents();
    }

    /** The co-parent can die and be pruned while the expecting parent is in a grave. */
    public void restoreMissingParent(UUID parent) {
        if (!isValid(father) && isValid(mother)) father = parent;
        else if (!isValid(mother) && isValid(father)) mother = parent;
        else return;
        markDirty();
    }

    public boolean setFather(FamilyTreeNode parent) {
        father = parent.id();
        parent.children().add(id);
        markDirty();
        return true;
    }

    public boolean setMother(FamilyTreeNode parent) {
        mother = parent.id();
        parent.children().add(id);
        markDirty();
        return true;
    }

    public boolean removeFather() {
        if (isValid(father)) {
            rootNode.getOrEmpty(father).ifPresent(e -> e.children.remove(this.id));
            father = Util.NIL_UUID;
            markDirty();
            return true;
        } else {
            return false;
        }
    }

    public boolean removeMother() {
        if (isValid(mother)) {
            rootNode.getOrEmpty(mother).ifPresent(e -> e.children.remove(this.id));
            mother = Util.NIL_UUID;
            markDirty();
            return true;
        } else {
            return false;
        }
    }

    public void setGender(Gender gender) {
        this.gender = gender;
        markDirty();
    }

    // entries with these conditions are usually generated
    public boolean probablyGenerated() {
        return mother.equals(Util.NIL_UUID) && father.equals(Util.NIL_UUID) && children.size() == 1 && deceased && !isPlayer();
    }

    public boolean isUnpairedGeneratedParentOf(UUID childId) {
        return probablyGenerated()
                && children.contains(childId)
                && !isValid(partner)
                && relationshipState == RelationshipState.SINGLE;
    }

    // true if there is at least one non-generated relative
    public boolean willBeRemembered() {
        if (!children.isEmpty()) {
            return true;
        }
        if (!partner.equals(Util.NIL_UUID)) {
            return true;
        }
        return !getParents().allMatch(FamilyTreeNode::probablyGenerated);
    }

    public boolean hasPendingBirths() {
        return !pendingBirths.isEmpty();
    }

    public void setPendingBirth(UUID expectingParent, boolean pending) {
        if (pending && pendingBirths.isEmpty()) pendingBirths = new HashSet<>();
        if (pending ? pendingBirths.add(expectingParent) : pendingBirths.remove(expectingParent)) markDirty();
    }

    // Pending births prevent pruning but are neither children nor client-visible relationships.
    CompoundTag saveForStorage() {
        CompoundTag nbt = save();
        if (hasPendingBirths()) nbt.store("pendingBirths", UUIDUtil.CODEC_SET, pendingBirths);
        return nbt;
    }

    public CompoundTag save() {
        CompoundTag nbt = new CompoundTag();
        nbt.putString("name", name);
        nbt.store("id", UUIDUtil.CODEC, id);
        nbt.putBoolean("isPlayer", isPlayer);
        nbt.putBoolean("isDeceased", deceased);
        nbt.putInt("gender", gender.getId());
        nbt.store("father", UUIDUtil.CODEC, father);
        nbt.store("mother", UUIDUtil.CODEC, mother);
        nbt.store("spouse", UUIDUtil.CODEC, partner);
        nbt.putInt("marriageState", relationshipState.ordinal());
        nbt.putString("profession", profession);
        nbt.put("children", NbtHelper.fromList(children, child -> {
            CompoundTag n = new CompoundTag();
            n.store("uuid", UUIDUtil.CODEC, child);
            return n;
        }));
        return nbt;
    }
}
