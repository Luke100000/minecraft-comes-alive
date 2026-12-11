package net.conczin.mca.config;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** A loader-neutral setting handle. Native config storage is bound by the active loader. */
public final class ConfigValue<T> {
    public interface Access<T> {
        T get();
        default T getSaved() { return get(); }
        void set(T value);
        default void invalidateCache() {}
    }

    private final ConfigSchema schema;
    private final List<String> path;
    private final String name;
    private final T defaultValue;
    private final Predicate<Object> validator;
    private volatile T local;
    private volatile Access<T> access;

    ConfigValue(ConfigSchema schema, List<String> path, T defaultValue, Predicate<Object> validator) {
        this.schema = schema;
        this.path = List.copyOf(path);
        this.name = String.join(".", path);
        this.defaultValue = defensive(defaultValue);
        this.validator = validator;
        local = this.defaultValue;
    }

    public T get() {
        Object effective = schema.effectiveValue(name);
        if (effective != ConfigSchema.NO_EFFECTIVE_VALUE) {
            @SuppressWarnings("unchecked") T value = (T) effective;
            return defensive(value);
        }
        return getBackendValue();
    }

    /** An explicit programmatic override. Persisted edits use {@link #setSaved}. */
    public void set(T value) {
        setSaved(value);
        schema.overrideActiveValue(name, defensive(value));
    }

    public T getSaved() {
        Access<T> bound = access;
        return defensive(bound == null ? local : bound.getSaved());
    }

    T getBackendValue() {
        Access<T> bound = access;
        return defensive(bound == null ? local : bound.get());
    }

    public void setSaved(T value) {
        if (!validator.test(value)) throw new IllegalArgumentException("Invalid MCA setting: " + name);
        T copy = defensive(value);
        Access<T> bound = access;
        if (bound != null) bound.set(copy);
        else local = copy;
    }

    public void invalidateBackendCache() {
        Access<T> bound = access;
        if (bound != null) bound.invalidateCache();
    }

    public T getDefault() { return defensive(defaultValue); }
    public List<String> getPath() { return path; }
    public boolean accepts(Object candidate) { return validator.test(candidate); }

    public void bind(Access<T> backend) {
        this.access = Objects.requireNonNull(backend);
    }

    @SuppressWarnings("unchecked")
    private static <T> T defensive(T value) {
        // List.copyOf reuses JDK immutable lists, while copying mutable native config lists.
        return value instanceof List<?> list ? (T) List.copyOf(list) : value;
    }

}
