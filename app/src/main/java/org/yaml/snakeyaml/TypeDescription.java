package org.yaml.snakeyaml;

/**
 * Type metadata compatibility object. GeckoView declares three known properties;
 * the adapter performs bounded map/list coercion by field name, so these calls are no-ops.
 */
public final class TypeDescription {
    private final Class<?> type;

    public TypeDescription(final Class<?> type) {
        if (type == null) throw new IllegalArgumentException("type == null");
        this.type = type;
    }

    public Class<?> getType() { return type; }

    public void putMapPropertyType(final String property, final Class<?> key, final Class<?> value) {}
    public void putListPropertyType(final String property, final Class<?> element) {}
}
