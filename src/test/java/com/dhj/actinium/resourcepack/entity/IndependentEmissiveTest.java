package com.dhj.actinium.resourcepack.entity;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class IndependentEmissiveTest {
    @Test
    void resolvesBoundTexturesAcrossPacksAndRefreshesCompanionsOnReload(@TempDir Path root) throws Exception {
        Path base = root.resolve("base"), overlay = root.resolve("overlay");
        Path config = Files.createDirectories(base.resolve("assets/minecraft/optifine"));
        Files.writeString(config.resolve("emissive.properties"), "suffix.emissive=_glow");
        Files.createFile(Files.createDirectories(base.resolve("assets/example/textures/entity")).resolve("coat.png"));
        Path images = Files.createDirectories(overlay.resolve("assets/example/textures/entity"));
        Files.createFile(images.resolve("coat_glow.png"));
        Files.createFile(images.resolve("coat_glow_glow.png"));

        var folder = new FolderResourcePack(base.toFile());
        var top = new FolderResourcePack(overlay.toFile());
        var coat = new ResourceLocation("example:textures/entity/coat.png");
        var glow = new ResourceLocation("example:textures/entity/coat_glow.png");
        assertNull(load(List.of(folder)).companion(coat));
        var loaded = load(List.of(folder, top));
        var resolved = loaded.companion(coat);
        assertEquals(glow, resolved);
        assertSame(resolved, loaded.companion(new ResourceLocation(coat.toString())));
        assertNull(loaded.companion(new ResourceLocation("other:textures/entity/coat.png")));
        assertNull(loaded.companion(glow));
        assertNull(load(List.of(folder)).companion(coat));
    }

    private static IndependentEmissive load(List<IResourcePack> packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return IndependentEmissive.load(ResourcePackTestSupport.index(manager, packs));
    }
}
