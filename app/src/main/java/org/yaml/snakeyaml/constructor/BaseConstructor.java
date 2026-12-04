package org.yaml.snakeyaml.constructor;

/** Minimal compatibility base used only by GeckoView's optional debug config loader. */
public class BaseConstructor {
    private final Class<?> rootType;

    protected BaseConstructor(final Class<?> rootType) {
        this.rootType = rootType;
    }

    public final Class<?> getRootType() {
        return rootType;
    }
}
