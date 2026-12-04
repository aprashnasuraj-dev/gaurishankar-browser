package org.yaml.snakeyaml;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.yaml.snakeyaml.constructor.BaseConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Android-safe adapter for the small classic SnakeYAML API surface referenced by GeckoView.
 * It delegates parsing to SnakeYAML Engine 2.3 and maps only bounded top-level fields onto
 * GeckoView's DebugConfig object. No platform introspection or arbitrary type construction is used.
 */
public final class Yaml {
    private static final int MAX_ALIASES = 20;
    private static final int MAX_TOP_LEVEL_ENTRIES = 256;

    private final BaseConstructor constructor;

    public Yaml(final BaseConstructor constructor) {
        if (constructor == null) throw new IllegalArgumentException("constructor == null");
        this.constructor = constructor;
    }

    public void addTypeDescription(final TypeDescription description) {
        // GeckoView supplies property hints. Mapping is intentionally field-name bounded below.
    }

    public Object load(final InputStream input) {
        if (input == null) throw new YAMLException("input == null");
        try {
            final LoadSettings settings = LoadSettings.builder()
                    .setLabel("geckoview-debug-config")
                    .setAllowDuplicateKeys(false)
                    .setAllowRecursiveKeys(false)
                    .setMaxAliasesForCollections(MAX_ALIASES)
                    .build();
            final Object parsed = new Load(settings).loadFromInputStream(input);
            return materializeRoot(parsed);
        } catch (final YAMLException error) {
            throw error;
        } catch (final RuntimeException error) {
            throw new YAMLException(error.getMessage(), error);
        } catch (final ReflectiveOperationException error) {
            throw new YAMLException("Unable to materialize Gecko debug configuration", error);
        }
    }

    private Object materializeRoot(final Object parsed) throws ReflectiveOperationException {
        final Class<?> rootType = constructor.getRootType();
        if (rootType == null) return parsed;

        final Constructor<?> rootConstructor = rootType.getDeclaredConstructor();
        rootConstructor.setAccessible(true);
        final Object target = rootConstructor.newInstance();
        if (!(parsed instanceof Map<?, ?>)) return target;

        int count = 0;
        for (final Map.Entry<?, ?> entry : ((Map<?, ?>) parsed).entrySet()) {
            if (++count > MAX_TOP_LEVEL_ENTRIES) break;
            final String name = String.valueOf(entry.getKey());
            if (!("prefs".equals(name) || "env".equals(name) || "args".equals(name))) continue;
            final Field field = findField(rootType, name);
            if (field == null) continue;
            field.setAccessible(true);
            field.set(target, sanitizeValue(name, entry.getValue()));
        }
        return target;
    }

    private static Field findField(final Class<?> type, final String name) {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                return cursor.getDeclaredField(name);
            } catch (final NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static Object sanitizeValue(final String field, final Object value) {
        if ("args".equals(field)) {
            final List<String> output = new ArrayList<>();
            if (value instanceof Iterable<?>) {
                for (final Object item : (Iterable<?>) value) {
                    if (output.size() >= MAX_TOP_LEVEL_ENTRIES) break;
                    output.add(String.valueOf(item));
                }
            }
            return output;
        }

        final Map<String, Object> output = new LinkedHashMap<>();
        if (value instanceof Map<?, ?>) {
            for (final Map.Entry<?, ?> item : ((Map<?, ?>) value).entrySet()) {
                if (output.size() >= MAX_TOP_LEVEL_ENTRIES) break;
                final String key = String.valueOf(item.getKey());
                final Object raw = item.getValue();
                output.put(key, "env".equals(field) ? String.valueOf(raw) : raw);
            }
        }
        return output;
    }
}
