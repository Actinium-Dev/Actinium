package com.dhj.actinium.render.entity;

import net.minecraft.util.text.TextFormatting;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityNamesTest {
    @Test
    void rotationNamesPreserveFormattingSemanticsAndUnformattedIdentity() {
        for (String name : new String[] {null, "", "Dinnerbone", "Grumm", "北极熊", "\u00a7dGrumm",
            "Di\u00a7Knn\u00a7rerbone", "Gr\u00a7xumm", "\u00a7\u00a7cGrumm", "末尾\u00a7"}) {
            assertEquals(TextFormatting.getTextWithoutFormattingCodes(name), EntityNames.rotationName(name));
            if (name != null && name.indexOf('\u00a7') < 0) assertSame(name, EntityNames.rotationName(name));
        }
    }

    @Test
    void reusesEquivalentNamesAndKeepsDistinctRegistrationNamesSeparate() {
        final String first = EntityNames.translationKey("actinium:reused");
        assertSame(first, EntityNames.translationKey(new String("actinium:reused")));
        assertNotEquals(first, EntityNames.translationKey("othermod:reused"));
        assertSame(EntityNames.translationKey("generic"), EntityNames.translationKey(null));
    }

    @Test
    void concurrentFirstLookupsPublishOneSharedKey() throws Exception {
        final String name = "actinium:concurrent_names";
        final CountDownLatch ready = new CountDownLatch(8);
        final CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(8)) {
            final List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("lookup start timed out");
                    return EntityNames.translationKey(new String(name));
                }));
            }
            try {
                assertTrue(ready.await(10, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }
            final String expected = results.get(0).get(10, TimeUnit.SECONDS);
            for (Future<String> result : results) assertSame(expected, result.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void preservesVanillaNamesVirtualGettersRegistrationAndLanguageChanges(@TempDir Path directory) throws Exception {
        final String classpath = System.getProperty("java.class.path");
        final Path arguments = directory.resolve("java.args");
        Files.write(arguments, List.of("--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "-Djava.awt.headless=true",
            "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp",
            "\"" + classpath.replace(File.separatorChar, '/') + "\"", EntityNamesProbe.class.getName()), StandardCharsets.UTF_8);
        final Path output = directory.resolve("output.log");
        final Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "@" + arguments)
            .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            final boolean finished = process.waitFor(45, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            final String diagnostics = Files.readString(output, StandardCharsets.UTF_8);
            assertTrue(finished, diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
