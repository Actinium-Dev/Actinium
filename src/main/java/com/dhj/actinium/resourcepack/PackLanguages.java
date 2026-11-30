package com.dhj.actinium.resourcepack;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Adds OptiFine translations in pack order after vanilla has loaded the selected language. */
final class PackLanguages {
    private static final Logger LOGGER = LogManager.getLogger("Actinium Resource Packs");
    private static final Pattern NUMERIC_FORMAT = Pattern.compile("%(\\d+\\$)?[\\d.]*[df]");

    private PackLanguages() {}

    static void load(List<IResourcePack> packs, List<String> languages, Map<String, String> translations) {
        var files = languages.stream().map(language -> new ResourceLocation("minecraft", "optifine/lang/" + language + ".lang")).toList();
        for (var pack : packs) {
            for (var file : files) {
                if (!pack.resourceExists(file)) continue;
                try (var reader = new BufferedReader(new InputStreamReader(pack.getInputStream(file), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        int separator = line.indexOf('=');
                        if (separator < 0 || line.startsWith("#")) continue;
                        String value = NUMERIC_FORMAT.matcher(line.substring(separator + 1)).replaceAll("%$1s");
                        translations.put(line.substring(0, separator), value);
                    }
                } catch (IOException e) {
                    LOGGER.warn("Could not read {} from pack {}", file, pack.getPackName(), e);
                }
            }
        }
    }
}
