package com.dhj.actinium.test.shadow;

import com.dhj.actinium.test.launch.ShadowFastTesrTweaker;
import net.minecraft.client.renderer.BufferBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.asm.service.IClassMetadataProvider;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ShadowFastTesrIntegrationTest {
    @Test
    void runsTransformedDispatcherWithoutAClient(@TempDir Path directory) throws Exception {
        List<String> scenarios = List.of("dispatch-scope", "main-batch", "interrupted-main-batch", "ordinary-shadow", "already-building",
            "auxiliary-world-batch", "mixed-model", "empty-batch", "callback-failure", "upload-failure", "nested-fast", "nested-ordinary",
            "nested-callback-failure", "nested-upload-failure", "existing-batch", "nbt-ids", "provider",
            "buffer-reuse", "pending-id");
        Path mixin = Path.of(IClassMetadataProvider.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path host = Path.of(BufferBuilder.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String dependencies = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
            .map(entry -> Path.of(entry).toAbsolutePath().normalize().toString()).collect(Collectors.joining(File.pathSeparator));
        String classpath = host + File.pathSeparator + mixin + File.pathSeparator + dependencies;
        Path arguments = directory.resolve("java.args");
        Files.write(arguments, List.of("-Dfoundation.loadsall=true", "-Doutlands.install=false", "-Djava.awt.headless=true",
            "-Dactinium.shadowScenarios=" + String.join(",", scenarios),
            "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
            "-cp", "\"" + classpath.replace('\\', '/') + "\"", "top.outlands.foundation.boot.Foundation",
            "--tweakClass", ShadowFastTesrTweaker.class.getName(), "--gameDir", ".", "--mixin", "ShadowFastTesr.production.json",
            "--mixin", "ShadowFastTesr.fixture.json"));
        Path output = directory.resolve("output.log");
        Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "@" + arguments)
            .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            boolean finished = process.waitFor(90, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            String diagnostics = Files.readString(output);
            assertTrue(finished, () -> "Dispatcher probe timed out:\n" + diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
            assertEquals(scenarios, Files.readAllLines(directory.resolve("shadow-fast-tesr.ok")), diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
