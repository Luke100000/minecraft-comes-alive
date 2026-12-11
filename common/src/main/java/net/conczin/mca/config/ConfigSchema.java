package net.conczin.mca.config;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** One ordered source of definitions shared by Fabric and NeoForge. */
public final class ConfigSchema {
    static final Object NO_EFFECTIVE_VALUE = new Object();
    public enum Restart { NONE, WORLD, GAME }

    public record Entry<T>(ConfigValue<T> value, List<String> path, String comment, String translation,
                           Restart restart, T defaultValue, Predicate<Object> validator, boolean list,
                           Number minimum, Number maximum, Supplier<?> newListElement, Predicate<Object> listValidator) {
        public String name() { return String.join(".", path); }
    }

    public record Section(List<String> path, String comment, String translation) {}

    private final ConfigScope scope;
    private final LinkedHashMap<String, Entry<?>> definitions = new LinkedHashMap<>();
    private final LinkedHashMap<List<String>, Section> sections = new LinkedHashMap<>();
    private volatile RemotePolicy remote;
    private volatile boolean loaded;
    private volatile WorldPolicy world;
    public record Policy(long revision, Map<String, Object> values) {
        public Policy {
            values = Map.copyOf(values);
        }
    }
    private record WorldPolicy(Object owner, Policy policy) {}
    private record RemotePolicy(Object owner, Policy policy) {}

    private ConfigSchema(ConfigScope scope) { this.scope = scope; }

    public static Builder builder(ConfigScope scope) { return new Builder(new ConfigSchema(scope)); }
    public ConfigScope scope() { return scope; }
    public List<Entry<?>> entries() { return List.copyOf(definitions.values()); }
    public Set<String> paths() { return Collections.unmodifiableSet(definitions.keySet()); }
    public Entry<?> entry(String key) { return definitions.get(key); }
    public Section section(List<String> path) { return sections.get(path); }
    public List<Section> sections() { return List.copyOf(sections.values()); }

    public Map<String, Object> savedValues() {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Entry<?> entry : definitions.values()) values.put(entry.name(), entry.value().getSaved());
        return Map.copyOf(values);
    }

    public void restoreSavedValues(Map<String, Object> values) {
        for (Entry<?> entry : definitions.values()) restoreSavedValue(entry, values.get(entry.name()));
    }

    @SuppressWarnings("unchecked")
    private static <T> void restoreSavedValue(Entry<T> entry, Object previous) {
        if (!Objects.equals(previous, entry.value().getSaved())) entry.value().setSaved((T) previous);
    }

    Object effectiveValue(String name) {
        WorldPolicy active = world;
        if (active != null) return active.policy().values().get(name);
        RemotePolicy snapshot = remote;
        if (snapshot == null) return NO_EFFECTIVE_VALUE;
        if (snapshot.policy() == null)
            throw new IllegalStateException("MCA SERVER configuration not yet synchronized");
        return snapshot.policy().values().get(name);
    }

    public synchronized void openWorld(Object owner) {
        requireServerScope();
        Map<String, Object> values = new LinkedHashMap<>();
        for (Entry<?> entry : definitions.values()) {
            Object value = entry.restart() == Restart.GAME
                    ? entry.value().getBackendValue() : entry.value().getSaved();
            values.put(entry.name(), value);
        }
        world = new WorldPolicy(Objects.requireNonNull(owner), new Policy(0, validate(values)));
    }

    public synchronized boolean refreshWorld(Object owner) {
        WorldPolicy active = world;
        if (active == null || active.owner() != owner) return false;
        Map<String, Object> candidate = new LinkedHashMap<>(active.policy().values());
        for (Entry<?> entry : definitions.values()) {
            if (entry.restart() == Restart.NONE) candidate.put(entry.name(), entry.value().getSaved());
        }
        return replaceWorldValues(active, validate(candidate));
    }

    synchronized void overrideActiveValue(String name, Object value) {
        WorldPolicy active = world;
        if (active == null || Objects.equals(active.policy().values().get(name), value)) return;
        Map<String, Object> candidate = new LinkedHashMap<>(active.policy().values());
        candidate.put(name, value);
        replaceWorldValues(active, Map.copyOf(candidate));
    }

    private boolean replaceWorldValues(WorldPolicy previous, Map<String, Object> values) {
        if (previous.policy().values().equals(values)) return false;
        world = new WorldPolicy(previous.owner(), new Policy(previous.policy().revision() + 1, values));
        return true;
    }

    public synchronized void closeWorld(Object owner) {
        if (world != null && world.owner() == owner) world = null;
    }

    public Policy worldPolicy(Object owner) {
        WorldPolicy active = world;
        if (active == null || active.owner() != owner) throw new IllegalStateException("MCA world policy is unavailable");
        return active.policy();
    }

    private void requireServerScope() {
        if (scope != ConfigScope.SERVER) throw new IllegalStateException("Expected an MCA SERVER schema");
    }

    public synchronized void beginRemoteSync(Object connection) {
        requireServerScope();
        remote = new RemotePolicy(Objects.requireNonNull(connection), null);
    }

    public boolean isAwaitingRemote() {
        RemotePolicy state = remote;
        return state != null && state.policy() == null;
    }

    public synchronized boolean applyRemote(Object connection, long revision, Map<String, Object> values) {
        requireServerScope();
        RemotePolicy state = remote;
        if (state == null || state.owner() != connection) return false;
        if (revision < 0) throw new IllegalArgumentException("Invalid MCA SERVER policy revision");
        if (state.policy() != null && revision <= state.policy().revision()) return false;
        remote = new RemotePolicy(connection, new Policy(revision, validate(values)));
        return true;
    }

    private Map<String, Object> validate(Map<String, Object> values) {
        if (!values.keySet().equals(definitions.keySet())) throw new IllegalArgumentException("Incomplete SERVER snapshot");
        Map<String, Object> candidate = new LinkedHashMap<>();
        for (Entry<?> entry : definitions.values()) {
            Object value = values.get(entry.name());
            if (!entry.validator().test(value)) throw new IllegalArgumentException("Invalid SERVER value: " + entry.name());
            candidate.put(entry.name(), value instanceof List<?> list ? List.copyOf(list) : value);
        }
        return Map.copyOf(candidate);
    }

    public synchronized void clearRemote(Object connection) {
        if (remote != null && remote.owner() == connection) remote = null;
    }

    public Policy remotePolicy() {
        RemotePolicy state = remote;
        return state == null ? null : state.policy();
    }

    public boolean hasRemotePolicy(Object connection) {
        RemotePolicy state = remote;
        return state != null && state.owner() == connection && state.policy() != null;
    }
    public boolean isLoaded() { return loaded; }
    public void markLoaded() { loaded = true; }

    public static final class Builder {
        private final ConfigSchema schema;
        private final Deque<String> sections = new ArrayDeque<>();
        private String comment;
        private String translation;
        private Restart restart = Restart.NONE;
        private Number minimum;
        private Number maximum;
        private Supplier<?> newListElement;
        private Predicate<Object> listValidator;

        private Builder(ConfigSchema schema) { this.schema = schema; }
        public ConfigSchema build() { return schema; }
        public Builder push(String section) {
            sections.addLast(section);
            List<String> path = List.copyOf(sections);
            schema.sections.put(path, new Section(path, comment, translation));
            comment = null;
            translation = null;
            return this;
        }
        public Builder pop() { sections.removeLast(); return this; }
        public Builder comment(String text) { comment = text; return this; }
        public Builder translation(String key) { translation = key; return this; }
        public Builder gameRestart() { restart = Restart.GAME; return this; }
        public Builder worldRestart() { restart = Restart.WORLD; return this; }

        public <T> ConfigValue<T> define(String key, T defaultValue) {
            return defineValidated(key, defaultValue, value ->
                    value != null && defaultValue.getClass().isInstance(value), false);
        }

        public <T extends Number & Comparable<T>> ConfigValue<T> defineInRange(String key, T defaultValue,
                                                                                 T minimum, T maximum) {
            this.minimum = minimum;
            this.maximum = maximum;
            return defineValidated(key, defaultValue,
                    value -> value != null && defaultValue.getClass().isInstance(value)
                            && minimum.compareTo((T) value) <= 0
                            && maximum.compareTo((T) value) >= 0
                            && (!(value instanceof Double number) || Double.isFinite(number)), false);
        }

        /** A disabled timer is zero; enabled values must respect the minimum tick interval. */
        public ConfigValue<Integer> defineOptionalInterval(String key, int defaultValue, int minimum, int maximum) {
            return defineValidated(key, defaultValue, value -> value instanceof Integer ticks
                    && (ticks == 0 || (ticks >= minimum && ticks <= maximum)), false);
        }

        public ConfigValue<Integer> defineInRange(String key, int defaultValue, int minimum, int maximum) {
            this.minimum = minimum;
            this.maximum = maximum;
            return defineValidated(key, defaultValue,
                    value -> value instanceof Integer number && number >= minimum && number <= maximum, false);
        }

        public ConfigValue<Double> defineInRange(String key, double defaultValue, double minimum, double maximum) {
            this.minimum = minimum;
            this.maximum = maximum;
            return defineValidated(key, defaultValue,
                    value -> value instanceof Double number && Double.isFinite(number)
                            && number >= minimum && number <= maximum, false);
        }

        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                String key, List<? extends T> defaults, Supplier<T> newElement, Predicate<Object> elementValidator) {
            List<? extends T> copied = List.copyOf(defaults);
            this.newListElement = newElement;
            this.listValidator = elementValidator;
            return defineValidated(key, copied, candidate -> {
                if (!(candidate instanceof List<?> list)) return false;
                return list.stream().allMatch(elementValidator);
            }, true);
        }

        private <T> ConfigValue<T> defineValidated(String key, T defaults, Predicate<Object> validator, boolean list) {
            List<String> path = new ArrayList<>(sections);
            path.add(key);
            String joined = String.join(".", path);
            if (schema.definitions.containsKey(joined)) throw new IllegalArgumentException("Duplicate setting: " + joined);
            ConfigValue<T> value = new ConfigValue<>(schema, path, defaults, validator);
            schema.definitions.put(joined,
                    new Entry<>(value, List.copyOf(path), comment, translation, restart, value.getDefault(), validator,
                            list, minimum, maximum, newListElement, listValidator));
            comment = null; translation = null; restart = Restart.NONE;
            minimum = null; maximum = null; newListElement = null; listValidator = null;
            return value;
        }
    }
}
