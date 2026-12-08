package com.dhj.actinium.resourcepack.ctm;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.cem.CemDefinition;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ResourcePackGsonCompatibilityTest {
    @TempDir Path directory;

    @Test
    void loadsBundledAndPackDefinedCtmLogic() throws Exception {
        write("ctm.json", "{\"logics\":[\"custom\"]}");
        write("ctm_logic/custom.json", """
                {"positions":[],"submaps":{"tile":{"width":2,"height":1}},
                 "rules":[{"output":"tile0,0"}]}
                """);
        var logics = TerrainCtmModule.loadLogics(index());
        assertEquals(8f, logics.get("test:custom").getOutput(0).uvs().width);
        for (String name : List.of("ctm:ctm", "ctm:optifine_full", "ctm:optifine_full_3tile")) {
            assertNotNull(logics.get(name), name);
        }
    }

    @Test
    void inheritedCemArraysRemainIndependent() throws Exception {
        write("optifine/cem/test.jem", """
                {"models":[
                  {"id":"base","part":"head","model":"shared"},
                  {"baseId":"base","part":"body"}]}
                """);
        write("optifine/cem/shared.jpm", "{\"translate\":[1,2,3],\"submodel\":{\"id\":\"child\"}}");
        var definition = CemDefinition.load(index(), new ResourceLocation("test:optifine/cem/test.jem"));
        var base = definition.models().get(0);
        var inherited = definition.models().get(1);
        base.getAsJsonArray("translate").remove(0);
        base.getAsJsonObject("submodel").addProperty("id", "changed");
        assertEquals(3, inherited.getAsJsonArray("translate").size());
        assertEquals(1, inherited.getAsJsonArray("translate").get(0).getAsInt());
        assertEquals("child", inherited.getAsJsonObject("submodel").get("id").getAsString());
    }

    private ResourcePackIndex index() {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var packs = List.of(new FolderResourcePack(directory.toFile()));
        packs.forEach(manager::reloadResourcePack);
        return ResourcePackTestSupport.index(manager, List.copyOf(packs));
    }

    private void write(String resource, String content) throws Exception {
        Path file = directory.resolve("assets/test").resolve(resource);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
