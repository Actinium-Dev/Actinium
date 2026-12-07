package com.dhj.actinium.debug.scene;

import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOutput;
import com.gtnewhorizons.angelica.debugger.scene.JsonLineCaptureOutputImpl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CaptureOutputTest {
    @TempDir Path directory;

    @Test void writesSeparateUtf8RecordsWithEscapedTextAndPrimitiveArrays() throws IOException {
        Path file;
        try (CaptureOutput output = JsonLineCaptureOutputImpl.factory(directory).open("test")) {
            file = output.path();
            output.append(Map.of("type", "state", "name", "纹理 Текстура\n\"quoted\"",
                "viewport", new int[] { 0, 0, 1920, 1080 }, "nested", List.of(Map.of("depth", new float[] { 0.5f }))));
            output.append(Map.of("type", "end"));
        }
        List<String> lines = Files.readAllLines(file);
        assertEquals(2, lines.size());
        var first = JsonParser.parseString(lines.getFirst()).getAsJsonObject();
        assertEquals("纹理 Текстура\n\"quoted\"", first.get("name").getAsString());
        assertEquals(1920, first.getAsJsonArray("viewport").get(2).getAsInt());
        assertEquals("end", JsonParser.parseString(lines.getLast()).getAsJsonObject().get("type").getAsString());
        assertNotEquals(0xEF, Files.readAllBytes(file)[0] & 0xFF);
    }

    @Test void invalidEvidenceLeavesPreviouslyWrittenLinesReadable() throws IOException {
        Path file;
        try (CaptureOutput output = JsonLineCaptureOutputImpl.factory(directory).open("invalid")) {
            file = output.path();
            output.append(Map.of("type", "valid"));
            assertThrows(IllegalArgumentException.class, () -> output.append(Map.of("unsupported", new Object())));
            assertThrows(IllegalArgumentException.class, () -> output.append(Map.of("infinite", Double.NaN)));
            output.append(Map.of("type", "still_valid"));
        }
        List<String> lines = Files.readAllLines(file);
        assertEquals(2, lines.size());
        for (String line : lines) assertDoesNotThrow(() -> JsonParser.parseString(line));
    }
}
