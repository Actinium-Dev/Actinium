import com.dhj.actinium.debug.DebugEntrypoint;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.redirect.RedirectorDebugOptions;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.StandardOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.jar.JarFile;

/** Exercises artifact selection and inactive startup through the packaged public API. */
public final class DebugVariantProbe {
    public static void main(String[] arguments) throws Exception {
        boolean debug = Boolean.parseBoolean(arguments[0]);
        Path startupConfig = Path.of("config", "actinium-options.toml");
        Files.createDirectories(startupConfig.getParent());
        Files.writeString(startupConfig, """
            [debug]
            enable_redirector_debug = true
            enable_redirector_log_spam = true
            enable_redirector_class_dump = true
            """);
        if (DebugEntrypoint.isAvailable() != debug) throw new AssertionError("Wrong variant entry");
        DebugEntrypoint.initializeEarly();
        Files.delete(startupConfig);
        if (RedirectorDebugOptions.enableDebug() != debug || RedirectorDebugOptions.enableLogSpam() != debug
            || RedirectorDebugOptions.enableClassDump() != debug) {
            throw new AssertionError("Startup redirector choices bypassed artifact selection");
        }
        if (DebugCapabilities.isAvailable() != debug) throw new AssertionError("Wrong capability");
        if (DebugEntrypoint.mixinConfigs().isEmpty() == debug) throw new AssertionError("Wrong Mixin registration");
        SodiumGameOptions.DebugSettings settings = new SodiumGameOptions.DebugSettings();
        if (settings.enableCrashRecording()
            || settings.collectCpuProfiles() || settings.collectGpuProfiles()) {
            throw new AssertionError("New settings started diagnostics");
        }
        settings.enableCrashRecording = true;
        settings.profilerTracy = true;
        settings.profilerTracyGpu = true;
        if (settings.enableCrashRecording() != debug
            || settings.collectCpuProfiles() != debug || settings.collectGpuProfiles() != debug) {
            throw new AssertionError("Saved selections bypassed artifact capability");
        }
        if (GlFlightRecording.isEnabled() || GLSMDebug.isEnabled()) {
            throw new AssertionError("Capability initialization started recording");
        }
        if (Files.exists(Path.of("diagnostics"))) throw new AssertionError("Inactive startup created recording files");
        verifyProfilerSelections(debug);
        if (Boolean.parseBoolean(arguments[3])) verifyDebugPages(debug);
        if (!debug) verifyNormalReferences(arguments[1], arguments[2]);
        System.out.println("Variant probe passed: debug=" + debug);
    }

    private static void verifyDebugPages(boolean debug) {
        List<OptionIdentifier<?>> previous = null;
        for (int opening = 0; opening < 2; opening++) {
            List<OptionPage> pages = new ArrayList<>();
            DebugEntrypoint.addPages(pages);
            var pageIds = pages.stream().map(OptionPage::getId).toList();
            if (!pageIds.equals(debug ? List.of(StandardOptions.Pages.DEBUG) : List.of())) {
                throw new AssertionError("Wrong diagnostic pages: " + pageIds);
            }
            List<OptionIdentifier<?>> identifiers = new ArrayList<>();
            for (var page : pages) {
                for (var group : page.getGroups()) {
                    identifiers.add(group.getId());
                    for (var option : group.getOptions()) {
                        identifiers.add(option.getId());
                    }
                }
            }
            Set<OptionIdentifier<?>> unique = new HashSet<>();
            for (var identifier : identifiers) {
                if (!unique.add(identifier)) {
                    throw new AssertionError("Duplicate diagnostic UI identifier: " + identifier);
                }
            }
            if (previous != null && !previous.equals(identifiers)) {
                throw new AssertionError("Reopening diagnostic pages changed identifiers");
            }
            previous = identifiers;
        }
    }

    private static void verifyProfilerSelections(boolean debug) throws Exception {
        var defaults = new SodiumGameOptions.DebugSettings();
        var gpuOnly = new SodiumGameOptions.DebugSettings();
        gpuOnly.profilerTracyGpu = true;
        if (gpuOnly.collectGpuProfiles()) throw new AssertionError("GPU profiling bypassed Tracy selection");
        gpuOnly.profilerTracy = true;
        if (gpuOnly.collectGpuProfiles() != debug) throw new AssertionError("GPU profiling bypassed artifact capability");
        if (defaults.collectCpuProfiles() || defaults.profilerTracy
            || defaults.profilerJvmMetrics || defaults.profilerTracyGpu || defaults.renderDoc
            || defaults.renderDocVulkanLayer || defaults.jfrRecording) {
            throw new AssertionError("New settings selected a diagnostic tool");
        }
        List<Consumer<SodiumGameOptions.DebugSettings>> selections = List.of(
            options -> options.profilerTracy = true,
            options -> options.jfrRecording = true);
        for (var selection : selections) {
            var options = new SodiumGameOptions.DebugSettings();
            selection.accept(options);
            if (options.collectCpuProfiles() != debug) {
                throw new AssertionError("Individual tool selection bypassed artifact capability");
            }
        }
        String name = "diagnostic-selection-probe.toml";
        Path file = Path.of("config", name);
        Files.deleteIfExists(file);
        try {
            var options = SodiumGameOptions.load(name);
            selections.forEach(selection -> selection.accept(options.debug));
            options.debug.profilerJvmMetrics = true;
            options.debug.profilerTracyGpu = true;
            options.debug.renderDoc = true;
            options.debug.renderDocVulkanLayer = true;
            String renderDocPath = "D:\\capture runtime\\renderdoc.dll";
            options.debug.renderDocPath = renderDocPath;
            options.save();
            if (!Files.isRegularFile(file)) throw new AssertionError("Missing saved configuration: " + file);
            var restored = SodiumGameOptions.load(name).debug;
            if (!restored.profilerTracy
                || !restored.jfrRecording || !restored.profilerJvmMetrics || !restored.profilerTracyGpu
                || !restored.renderDoc || !restored.renderDocVulkanLayer
                || !renderDocPath.equals(restored.renderDocPath)) {
                throw new AssertionError("Saved diagnostic choices were lost");
            }
            if (restored.collectCpuProfiles() != debug) {
                throw new AssertionError("Restored choices bypassed artifact capability");
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void verifyNormalReferences(String normalPath, String debugPath) throws Exception {
        try (JarFile normal = new JarFile(normalPath); JarFile debug = new JarFile(debugPath)) {
            Set<String> dedicated = new HashSet<>();
            debug.stream().filter(entry -> entry.getName().endsWith(".class"))
                .filter(entry -> normal.getJarEntry(entry.getName()) == null)
                .forEach(entry -> dedicated.add(entry.getName().substring(0, entry.getName().length() - 6)));
            var entries = normal.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) continue;
                try (var input = normal.getInputStream(entry)) {
                    new ClassReader(input).accept(new ClassRemapper(new ClassWriter(0), new Remapper() {
                        @Override
                        public String map(String type) {
                            if (dedicated.contains(type)) {
                                throw new AssertionError(entry.getName() + " references absent diagnostic type " + type);
                            }
                            return type;
                        }
                    }), 0);
                }
            }
        }
    }
}
