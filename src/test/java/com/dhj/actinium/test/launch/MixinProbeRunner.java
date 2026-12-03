package com.dhj.actinium.test.launch;

import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.service.clean.ICleanMixinService;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class MixinProbeRunner {
    private MixinProbeRunner() {}

    public static void run(Path directory, Class<?> tweaker, String marker, String... configs) throws Exception {
        Path cleanMix = Path.of(ICleanMixinService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path host = Path.of(RenderGlobal.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String dependencies = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().normalize().toString()).collect(Collectors.joining(File.pathSeparator));
        String classpath = cleanMix + File.pathSeparator + host + File.pathSeparator + dependencies;
        Path arguments = directory.resolve("java.args");
        var options = new ArrayList<>(List.of("-Dfoundation.loadsall=true", "-Doutlands.install=false", "-Djava.awt.headless=true",
                "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-cp", "\"" + classpath.replace('\\', '/') + "\"", "top.outlands.foundation.boot.Foundation",
                "--tweakClass", tweaker.getName(), "--gameDir", "."));
        for (String config : configs) options.addAll(List.of("--mixin", config));
        Files.write(arguments, options);
        Path output = directory.resolve("output.log");
        Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "@" + arguments)
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            boolean finished = process.waitFor(90, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            String diagnostics = Files.readString(output);
            assertTrue(finished, () -> "Mixin probe timed out:\n" + diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
            assertEquals("passed", Files.readString(directory.resolve(marker)), diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
