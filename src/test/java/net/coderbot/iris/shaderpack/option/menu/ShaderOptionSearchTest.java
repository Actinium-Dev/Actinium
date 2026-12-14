package net.coderbot.iris.shaderpack.option.menu;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ProfileSet;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShaderOptionSearchTest {
    @TempDir
    Path root;

    @Test
    void prioritizesNamesOverIdsAndCommentsAcrossLanguages() throws IOException {
        OptionMenuContainer menu = menu("screen=FOG SHADOW_SIZE SOFT LIGHT");
        var localized = Map.of(
            "option.FOG.comment", "调整光§b影效果",
            "option.SOFT", "柔和阴§a影",
            "option.LIGHT", "阴影");
        var english = Map.of(
            "option.FOG.comment", "Adjusts shadow contrast",
            "option.SOFT", "Soft Shadows",
            "option.LIGHT", "Sha§6dow§r");
        var search = new ShaderOptionSearch(menu, localized::getOrDefault, english);

        assertEquals(List.of("LIGHT", "SOFT", "SHADOW_SIZE", "FOG"), ids(search, "  sHaDoW  "));
        assertEquals(List.of("SHADOW_SIZE", "SOFT", "LIGHT"), ids(search, "s"));
        assertEquals(List.of("SOFT", "LIGHT", "FOG"), ids(search, "影"));
        assertEquals(List.of("FOG"), ids(search, "光影"));
        assertEquals(List.of("SHADOW_SIZE"), ids(search, "w_si"));
    }

    @Test
    void preservesMenuElementsAndUsesShortestPathsThroughCycles() throws IOException {
        OptionMenuContainer menu = menu("""
            screen=[sky] LIGHT [detail]
            screen.sky=[clouds] LIGHT
            screen.clouds=[sky] FOG SHADOW_SIZE
            screen.detail=SHADOW_SIZE
            screen.orphan=HIDDEN
            """);
        var main = List.copyOf(menu.mainScreen.elements);
        var clouds = List.copyOf(menu.subScreens.get("clouds").elements);
        var localized = Map.of("screen.sky", "§a天空 >§r", "screen.clouds", "云层");
        var search = new ShaderOptionSearch(menu, localized::getOrDefault, Map.of());

        assertEquals(List.of(main.get(1)), search.find("light"));
        assertEquals(List.of(clouds.get(1)), search.find("mist"));
        assertEquals(List.of("SHADOW_SIZE"), ids(search, "shadow"));
        assertEquals(List.of(), search.find("soft"));
        assertEquals(List.of(), search.find("hidden"));
        assertEquals("", search.path("LIGHT"));
        assertEquals("天空 > 云层", search.path("FOG"));
        assertEquals("detail", search.path("SHADOW_SIZE"));
        assertEquals(main, menu.mainScreen.elements);
        assertEquals(clouds, menu.subScreens.get("clouds").elements);
    }

    private static List<String> ids(ShaderOptionSearch search, String query) {
        return search.find(query).stream().map(element -> element.optionId).toList();
    }

    private OptionMenuContainer menu(String layout) throws IOException {
        Files.writeString(root.resolve("entry.glsl"), """
            #define FOG // Mist density
            #ifdef FOG
            #endif
            #define SHADOW_SIZE 1 // [0 1]
            #define SOFT 1 // [0 1]
            #define LIGHT 1 // [0 1]
            #define HIDDEN 1 // Hidden menu option
            """);
        var previous = Launch.blackboard;
        try {
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
            var graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/entry.glsl")));
            var options = new ShaderPackOptions(graph, Map.of());
            var properties = new ShaderProperties(layout, options, List.of(), () -> true);
            return new OptionMenuContainer(properties, options,
                ProfileSet.fromTree(properties.getProfiles(), options.getOptionSet()));
        } finally {
            Launch.blackboard = previous;
        }
    }
}
