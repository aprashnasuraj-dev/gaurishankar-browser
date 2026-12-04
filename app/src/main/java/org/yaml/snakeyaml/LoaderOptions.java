package org.yaml.snakeyaml;

/**
 * Android-safe compatibility surface required by the bundled GeckoView DebugConfig.
 * Parsing is delegated to SnakeYAML Engine 2.3; this class intentionally contains no
 * JavaBeans introspection and no mutable parser state.
 */
public final class LoaderOptions {
    public LoaderOptions() {}
}
