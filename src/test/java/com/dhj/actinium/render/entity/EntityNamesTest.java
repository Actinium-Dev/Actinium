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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityNamesTest {
    @Test
    void rotationComparisonMatchesVanillaForEveryFormattingCodeCharacter() {
        for (int code = Character.MIN_VALUE; code <= Character.MAX_VALUE; code++) {
            assertRotationMatchesVanilla("\u00a7" + (char) code + "Dinnerbone");
            assertRotationMatchesVanilla("Gr\u00a7" + (char) code + "umm");
        }
    }

    @Test
    void rotationComparisonPreservesIncompleteInvalidAndRepeatedFormatting() {
        for (String name : List.of("", "Dinnerbone", "Grumm", "dinnerbone", "GRUMM", "Dinnerbone ",
            "\u00a7a\u00a7lDinnerbone\u00a7r", "G\u00a7Rr\u00a7Uumm", "\u00a7\u00a7aDinnerbone", "Dinnerbone\u00a7",
            "\u00a7aGr\u00a7bumm\u00a7r", "\u00a7xDinnerbone", "Dinner\u00a7xbone", "Grumm\u00a7r\u00a7")) {
            assertRotationMatchesVanilla(name);
        }
        assertNull(EntityNames.rotationName(null));
    }

    private static void assertRotationMatchesVanilla(String name) {
        final String stripped = TextFormatting.getTextWithoutFormattingCodes(name);
        final String expected = "Dinnerbone".equals(stripped) ? "Dinnerbone" : "Grumm".equals(stripped) ? "Grumm" : null;
        assertEquals(expected, EntityNames.rotationName(name), () -> "name=" + name);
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
