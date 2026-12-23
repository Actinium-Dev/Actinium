package com.dhj.actinium.resourcepack.ctm;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.LegacyV2Adapter;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.client.model.ModelLoaderRegistry;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

public final class ResourceReloadProbe {
    static GameConfiguration configuration(File folder) {
        return new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("Test", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0));
    }

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        var folder = Path.of(".").toAbsolutePath().toFile();
        new Minecraft(configuration(folder)) {
            @Override public IResourceManager getResourceManager() { return resources; }
        };
        Path models = Files.createDirectories(Path.of("assets/test/models/block"));
        Files.writeString(models.resolve("plain.json"), "{\"parent\":\"block/cube_all\"}");
        Files.writeString(models.resolve("ctm.json"), """
                {"parent":"block/cube_all","ctm_version":1,"ctm_overrides":{"3":"test:blocks/lamp"}}
                """);
        Path cit = Files.createDirectories(Path.of("assets/test/optifine/cit"));
        Files.copy(models.resolve("plain.json"), cit.resolve("redirected.json"));
        Path separate = Files.createDirectories(Path.of("assets/test/models/actinium_cit/optifine/cit"));
        Files.copy(models.resolve("ctm.json"), separate.resolve("redirected.json"));
        var pack = new FolderResourcePack(folder) {
            int domains;
            int reads;
            @Override public Set<String> getResourceDomains() {
                domains++;
                return super.getResourceDomains();
            }
            @Override public InputStream getInputStream(ResourceLocation id) throws IOException {
                if (id.getPath().endsWith(".json") && id.getNamespace().equals("test")) reads++;
                return super.getInputStream(id);
            }
        };
        ActiniumRuntime.options().resourcePacks.extendedTextures = true;
        ResourcePackReload.register(new ResourcePackReload.Module<CtmModels, CtmModels>() {
            public String option() { return "extendedTextures"; }
            public CtmModels prepare(ResourcePackIndex index) { return new CtmModels(index, Map.of(), false); }
            public IModel modelLoad(CtmModels models, ResourceLocation id, IModel model) { return models.wrap(id, model); }
            public CtmModels finish(CtmModels models, ResourcePackIndex index, TextureMap atlas) { return models; }
        });
        var legacyPack = new LegacyV2Adapter(pack);
        resources.reloadResources(List.of(legacyPack));
        var indexedModel = new ResourceLocation("test:models/block/ctm.json");
        var index = ResourcePackReload.indexFor(resources);
        assertEquals(List.of(indexedModel), index.find(indexedModel::equals));
        assertSame(pack, index.supplyingPack(indexedModel).orElseThrow());
        assertEquals(1, pack.domains);
        new ModelLoader(resources, new TextureMap("textures"), null);
        ResourcePackReload.bakeModels(resources, () -> {
            try {
                assertFalse(ModelLoaderRegistry.getModel(new ResourceLocation("test:block/plain")) instanceof CtmModel);
                assertInstanceOf(CtmModel.class, ModelLoaderRegistry.getModel(new ResourceLocation("test:block/ctm")));
                assertEquals(2, pack.reads);
                assertInstanceOf(CtmModel.class, ModelLoaderRegistry.getModel(
                        new ResourceLocation("test:actinium_cit/optifine/cit/redirected")));
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        assertEquals(4, pack.reads);
        assertEquals(1, pack.domains);
        Path added = Files.createDirectories(Path.of("assets/added/models"));
        Files.writeString(added.resolve("new.json"), "{}");
        resources.reloadResources(List.of(legacyPack));
        assertEquals(2, pack.domains);
        assertEquals(0, ResourcePackReload.indexFor(resources).priority(new ResourceLocation("added:models/new.json")));
        Files.writeString(Path.of("resources.ok"), "passed");
    }
}
