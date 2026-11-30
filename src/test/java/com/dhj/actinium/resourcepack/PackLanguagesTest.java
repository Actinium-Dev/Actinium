package com.dhj.actinium.resourcepack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.resources.FolderResourcePack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PackLanguagesTest {
    @TempDir Path directory;

    @Test
    void mergesEnglishAndRussianForEachPackInPriorityOrder() throws IOException {
        var lower = pack("lower", "shared=Lower\nfallback=English\n", "shared=Нижний\nheading=Настройки\n");
        var higher = pack("higher", "shared=Higher\nheading=Settings\n", "heading=Параметры\n");
        var translations = new HashMap<>(Map.of("shared", "Vanilla", " vanilla", "untouched"));
        PackLanguages.load(List.of(lower, higher), List.of("en_us", "ru_ru"), translations);
        assertEquals(Map.of("shared", "Higher", "fallback", "English", "heading", "Параметры", " vanilla", "untouched"), translations);

        translations.clear();
        PackLanguages.load(List.of(lower), List.of("en_us"), translations);
        assertEquals(Map.of("shared", "Lower", "fallback", "English"), translations);
    }

    @Test
    void preservesLiteralValuesAndNormalizesNumericFormats() throws IOException {
        var pack = pack("format", "#ignored=value\ninvalid\nformat=%2$04d=%1$.2f\nempty=\n", "");
        var translations = new HashMap<String, String>();
        PackLanguages.load(List.of(pack), List.of("en_us", "fr_fr"), translations);
        assertEquals(Map.of("format", "%2$s=%1$s", "empty", ""), translations);
    }

    private FolderResourcePack pack(String name, String english, String russian) throws IOException {
        Path root = directory.resolve(name);
        Path languages = Files.createDirectories(root.resolve("assets/minecraft/optifine/lang"));
        Files.writeString(languages.resolve("en_us.lang"), english);
        Files.writeString(languages.resolve("ru_ru.lang"), russian);
        return new FolderResourcePack(root.toFile());
    }
}
