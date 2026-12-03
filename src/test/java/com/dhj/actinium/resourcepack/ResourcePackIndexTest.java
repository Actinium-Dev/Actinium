package com.dhj.actinium.resourcepack;

import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ResourcePackIndexTest {
    @TempDir Path directory;

    @Test
    void opensTheWinningPackAndRescansAfterRemoval() throws Exception {
        Path directoryPack = directory.resolve("local");
        var local = directoryPack.resolve("assets/minecraft/optifine/ctm");
        Files.createDirectories(local);
        Files.writeString(local.resolve("shared.properties"), "method=horizontal\n");
        Files.writeString(local.resolve("only_local.properties"), "method=repeat\n");

        Path serverPack = directory.resolve("server-pack-cache-file");
        try (var zip = new ZipOutputStream(Files.newOutputStream(serverPack))) {
            entry(zip, "assets/minecraft/optifine/ctm/shared.properties", "method=random\n");
            entry(zip, "assets/minecraft/optifine/ctm/only_server.properties", "method=overlay\n");
        }

        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var folder = new FolderResourcePack(directoryPack.toFile());
        var shared = new ResourceLocation("optifine/ctm/shared.properties");
        var onlyServer = new ResourceLocation("optifine/ctm/only_server.properties");
        var onlyLocal = new ResourceLocation("optifine/ctm/only_local.properties");
        try (var server = new FileResourcePack(serverPack.toFile())) {
            var packs = List.of(folder, server);
            packs.forEach(manager::reloadResourcePack);
            var combined = new ResourcePackIndex(manager, List.copyOf(packs), List.of());
            assertEquals(List.of(onlyServer, shared, onlyLocal), combined.find(id -> id.getPath().endsWith(".properties")));
            assertEquals(server.getPackName(), combined.packName(shared));
            assertEquals("random", combined.readProperties(shared).getProperty("method"));
        }

        var nextManager = new SimpleReloadableResourceManager(new MetadataSerializer());
        nextManager.reloadResourcePack(folder);
        var afterRemoval = new ResourcePackIndex(nextManager, List.of(folder), List.of());
        assertFalse(afterRemoval.exists(onlyServer));
        assertEquals("horizontal", afterRemoval.readProperties(shared).getProperty("method"));
    }

    @Test
    void resolvesEachIndexedPriorityOncePerReload() throws Exception {
        Path models = Files.createDirectories(directory.resolve("base/assets/minecraft/models"));
        for (int i = 0; i < 32; i++) {
            Files.createFile(models.resolve(i + ".json"));
        }
        Path overrideRoot = directory.resolve("overrides");
        Files.createDirectories(overrideRoot.resolve("assets/minecraft"));
        var probes = new AtomicInteger();
        var overrides = new FolderResourcePack(overrideRoot.toFile()) {
            @Override
            public boolean resourceExists(ResourceLocation id) {
                probes.incrementAndGet();
                return super.resourceExists(id);
            }
        };
        var base = new FolderResourcePack(directory.resolve("base").toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var index = new ResourcePackIndex(manager, List.of(base, overrides), List.of());
        var firstModel = new ResourceLocation("models/0.json");
        assertEquals(List.of(firstModel), index.find(firstModel::equals));
        assertEquals(1, probes.get());
        assertEquals(0, index.priority(firstModel));
        assertEquals(1, probes.get());
        var ids = index.find(id -> true);
        assertEquals(32, ids.size());
        assertEquals(ids.size(), probes.get());
        for (var id : ids) {
            assertEquals(0, index.priority(id));
            assertEquals(base.getPackName(), index.packName(id));
        }
        assertEquals(ids.size(), probes.get());
        Path updated = Files.createDirectories(overrideRoot.resolve("assets/minecraft/models"));
        Files.createFile(updated.resolve("0.json"));
        var reloaded = new ResourcePackIndex(manager, List.of(base, overrides), List.of());
        assertEquals(new ResourceLocation("models/0.json"), reloaded.find(id -> true).getFirst());
        assertEquals(1, reloaded.priority(new ResourceLocation("models/0.json")));
    }

    @Test
    void cachesMissingPathsAndSkipsOtherDomains() {
        var pack = new GeneratedPack("assets/minecraft/optifine/dynamic_lights.properties");
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());
        var missing = new ResourceLocation("optifine/missing.properties");
        assertFalse(index.exists(missing));
        assertEquals(-1, index.priority(missing));
        var other = new ResourceLocation("quark_custom", missing.getPath());
        assertFalse(index.exists(other));
        assertEquals(List.of(), index.copies(other));
        assertEquals(1, pack.probes);
    }

    @Test
    void discoversGeneratedLightRulesAndCachesTheirPriority() {
        var rule = new ResourceLocation("optifine/dynamic_lights.properties");
        var pack = new GeneratedPack("assets/minecraft/" + rule.getPath());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(pack);
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());
        assertEquals(Set.of(rule), index.findPackFiles(rule.getPath()));
        assertEquals(0, index.priority(rule));
        assertEquals(1, pack.probes);
    }

    @Test
    void filelessPackCanOverrideAnIndexedRule() throws Exception {
        var rule = new ResourceLocation("optifine/ctm/shared.properties");
        var target = directory.resolve("assets/minecraft").resolve(rule.getPath());
        Files.createDirectories(target.getParent());
        Files.writeString(target, "method=horizontal\n");

        var folder = new FolderResourcePack(directory.toFile());
        var generated = new GeneratedPack("assets/minecraft/" + rule.getPath());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(folder);
        manager.reloadResourcePack(generated);
        var index = new ResourcePackIndex(manager, List.of(folder, generated), List.of());

        assertEquals(List.of(rule), index.find(id -> id.getPath().endsWith(".properties")));
        assertEquals(generated.getPackName(), index.packName(rule));
        assertEquals("random", index.readProperties(rule).getProperty("method"));
    }

    @Test
    void discoversFontPropertiesBesideTheVanillaTexturePath() throws Exception {
        var font = new ResourceLocation("textures/font/ascii.properties");
        var target = directory.resolve("assets/minecraft").resolve(font.getPath());
        Files.createDirectories(target.getParent());
        Files.writeString(target, "width.65=5.5\n");

        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(pack);
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());

        assertEquals(List.of(font), index.find(id -> id.getPath().startsWith("textures/font/")));
        assertEquals("5.5", index.readProperties(font).getProperty("width.65"));
    }

    private static void entry(ZipOutputStream zip, String path, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(content.getBytes(StandardCharsets.US_ASCII));
        zip.closeEntry();
    }

    private static final class GeneratedPack extends AbstractResourcePack {
        private final String resource;
        private int probes;

        private GeneratedPack(String resource) {
            super(null);
            this.resource = resource;
        }

        @Override
        public Set<String> getResourceDomains() {
            return Set.of("minecraft");
        }

        @Override
        public String getPackName() {
            return "generated";
        }

        @Override
        protected boolean hasResourceName(String name) {
            probes++;
            return resource.equals(name);
        }

        @Override
        protected InputStream getInputStreamByName(String name) throws FileNotFoundException {
            if (!hasResourceName(name)) {
                throw new FileNotFoundException(name);
            }
            return new ByteArrayInputStream("method=random\n".getBytes(StandardCharsets.US_ASCII));
        }
    }
}
