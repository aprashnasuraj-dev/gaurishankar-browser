package org.yaml.snakeyaml.error;

/** Compatibility exception type referenced by GeckoView. */
public class YAMLException extends RuntimeException {
    public YAMLException(final String message) { super(message); }
    public YAMLException(final String message, final Throwable cause) { super(message, cause); }
    public YAMLException(final Throwable cause) { super(cause); }
}
