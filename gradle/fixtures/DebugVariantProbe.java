import com.dhj.actinium.debug.DebugEntrypoint;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarFile;

/** Exercises artifact selection and inactive startup through the packaged public API. */
public final class DebugVariantProbe {
    public static void main(String[] arguments) throws Exception {
        boolean debug = Boolean.parseBoolean(arguments[0]);
        if (DebugEntrypoint.isAvailable() != debug) throw new AssertionError("Wrong variant entry");
        DebugEntrypoint.initializeEarly();
        if (DebugCapabilities.isAvailable() != debug) throw new AssertionError("Wrong capability");
        if (DebugEntrypoint.mixinConfigs().isEmpty() == debug) throw new AssertionError("Wrong Mixin registration");
        SodiumGameOptions.DebugSettings settings = new SodiumGameOptions.DebugSettings();
        if (settings.enableCrashRecording() || settings.enableActiniumGlDebug()
            || settings.enableTextureUnitDebug() || settings.enablePortalRenderDebug() || settings.enableProductionDiagnostics()
            || settings.enableActiniumPerfDebug() || settings.enableActiniumGpuPerfDebug()) {
            throw new AssertionError("New settings started diagnostics");
        }
        settings.enableCrashRecording = true;
        settings.enableActiniumGlDebug = true;
        settings.enableActiniumPerfDebug = true;
        settings.enableActiniumGpuPerfDebug = true;
        settings.enableTextureUnitDebug = true;
        settings.enablePortalRenderDebug = true;
        settings.enableProductionDiagnostics = true;
        if (settings.enableCrashRecording() != debug || settings.enableActiniumGlDebug() != debug
            || settings.enableActiniumPerfDebug() != debug || settings.enableActiniumGpuPerfDebug() != debug
            || settings.enableTextureUnitDebug() != debug || settings.enablePortalRenderDebug() != debug
            || settings.enableProductionDiagnostics() != debug) {
            throw new AssertionError("Saved selections bypassed artifact capability");
        }
        settings.enableActiniumGlDebug = false;
        if (settings.enableTextureUnitDebug() || settings.enablePortalRenderDebug()) {
            throw new AssertionError("Detailed GL events bypassed the GL diagnostic selection");
        }
        if (GlFlightRecording.isEnabled() || GLSMDebug.isEnabled()) {
            throw new AssertionError("Capability initialization started recording");
        }
        if (Files.exists(Path.of("diagnostics"))) throw new AssertionError("Inactive startup created recording files");
        if (!debug) verifyNormalReferences(arguments[1], arguments[2]);
        System.out.println("Variant probe passed: debug=" + debug);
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
