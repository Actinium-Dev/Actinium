package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;
import java.util.ServiceLoader;

/** Connects the main mod to the optional debugger add-on. */
public final class DebugEntrypoint {
    private static volatile boolean debuggerCorePluginLoaded;
    private static DebugExtension loadedExtension;

    private DebugEntrypoint() {}

    public static boolean isAvailable() { return debuggerCorePluginLoaded; }

    public static void markCorePluginLoaded() { debuggerCorePluginLoaded = true; }

    public static void initializeEarly() {}

    public static List<String> mixinConfigs() { return List.of(); }

    public static void initialize() { if (isAvailable()) extension().initialize(); }

    public static void registerStartupActions() { if (isAvailable()) extension().registerStartupActions(); }

    public static void registerKeyBindings() { if (isAvailable()) extension().registerKeyBindings(); }

    public static void addPages(List<OptionPage> pages) { if (isAvailable()) extension().addPages(pages); }

    public static void endFrame(boolean successful) { if (isAvailable()) extension().endFrame(successful); }

    public static void beginFrame() { if (isAvailable()) extension().beginFrame(); }

    public static void shutdown() { if (isAvailable()) extension().shutdown(); }

    private static synchronized DebugExtension extension() {
        if (loadedExtension == null) loadedExtension = loadExtension();
        return loadedExtension;
    }

    private static DebugExtension loadExtension() {
        var providers = ServiceLoader.load(DebugExtension.class, DebugExtension.class.getClassLoader()).iterator();
        if (!providers.hasNext()) {
            throw new IllegalStateException("Actinium debugger is loaded without a DebugExtension provider");
        }
        DebugExtension provider = providers.next();
        if (providers.hasNext()) {
            throw new IllegalStateException("Multiple Actinium DebugExtension providers are loaded");
        }
        return provider;
    }

}
