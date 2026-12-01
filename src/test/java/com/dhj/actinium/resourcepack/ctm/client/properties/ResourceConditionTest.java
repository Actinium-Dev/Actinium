package com.dhj.actinium.resourcepack.ctm.client.properties;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceConditionTest {
    @Test
    void usesTheWinningPackIdentityAndExactProgrammerArtName(@TempDir Path root) throws Exception {
        String texture = "textures/blocks/glass.png";
        var vanilla = pack(root.resolve("vanilla/Default"), texture);
        var impostor = pack(root.resolve("user/Default"), texture);
        var art = pack(root.resolve("programmer_art"), texture);
        var similar = pack(root.resolve("my_programmer_art_extra"), texture);
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var rule = new BaseCtmProperties(new Properties(), new ResourceLocation("optifine/ctm/glass.properties"),
                "test", 0, manager, "fixed");

        for (IResourcePack override : List.of(impostor, art, similar)) {
            List<IResourcePack> packs = List.of(vanilla, override);
            manager.reloadResources(packs);
            var index = ResourcePackTestSupport.index(manager, packs);
            assertFalse(rule.matchesResourceConditions(texture, index, vanilla));
            assertFalse(rule.matchesResourceConditions(texture + "@default", index, vanilla));
            String conditions = "missing.png@default|" + texture + "@programmer_art";
            if (override == art) assertTrue(rule.matchesResourceConditions(conditions, index, vanilla));
            else assertFalse(rule.matchesResourceConditions(conditions, index, vanilla));
        }
        manager.reloadResources(List.of(vanilla));
        var index = ResourcePackTestSupport.index(manager, List.of(vanilla));
        assertTrue(rule.matchesResourceConditions(texture + "@default|missing.png@programmer_art", index, vanilla));
    }

    private static FolderResourcePack pack(Path root, String texture) throws Exception {
        Path file = root.resolve("assets/minecraft").resolve(texture);
        Files.createDirectories(file.getParent());
        Files.createFile(file);
        return new FolderResourcePack(root.toFile());
    }
}
