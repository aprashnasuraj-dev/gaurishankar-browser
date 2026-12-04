package org.yaml.snakeyaml.constructor;

import org.yaml.snakeyaml.LoaderOptions;

/** GeckoView-compatible constructor descriptor with no platform introspection. */
public final class Constructor extends BaseConstructor {
    public Constructor(final Class<?> rootType, final LoaderOptions options) {
        super(rootType);
        if (rootType == null) throw new IllegalArgumentException("rootType == null");
        if (options == null) throw new IllegalArgumentException("options == null");
    }
}
