package net.minecraft.util.text;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class DebugOptionTranslationTest {
    private static final String KEY = "sodium.options.actinium.low_frame_relative.name";

    @ParameterizedTest
    @CsvSource({
        "en_us, Relative threshold (%)",
        "zh_cn, 相对阈值（%）",
        "ru_ru, Относительный порог (%)"
    })
    void relativeThresholdRendersPercentInBothTranslationPaths(String language, String expected) throws IOException {
        Map<String, String> translations = new HashMap<>();
        String path = "assets/celeritas/lang/" + language + ".lang";
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                reader.lines().filter(line -> !line.startsWith("#")).forEach(line -> {
                    int separator = line.indexOf('=');
                    if (separator > 0) translations.put(line.substring(0, separator), line.substring(separator + 1));
                });
            }
        }
        String format = translations.get(KEY);
        assertNotNull(format);
        TextComponentTranslation component = new TextComponentTranslation(KEY);
        component.initializeFromFormat(format);
        StringBuilder rendered = new StringBuilder();
        component.children.forEach(child -> rendered.append(child.getUnformattedComponentText()));
        assertEquals(expected, rendered.toString());
        assertEquals(expected, String.format(format));
    }
}
