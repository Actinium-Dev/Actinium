package com.dhj.actinium.resourcepack;

import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.LegacyV2Adapter;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.client.FMLFileResourcePack;
import net.minecraftforge.fml.common.DummyModContainer;
import net.minecraftforge.fml.common.ModMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void refreshesReplacedArchivesAndIgnoresInaccessibleMixedCaseEntries() throws Exception {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        Path archive = directory.resolve("models.zip");
        for (String name : List.of("one", "two")) {
            try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                entry(zip, "assets/test/models/" + name + ".json", "{}");
                entry(zip, "assets/test/models/Mixed.json", "{}");
                entry(zip, "assets/test/textures/" + name + "_glow.png", "texture");
            }
            try (var pack = new FileResourcePack(archive.toFile())) {
                var index = new ResourcePackIndex(manager, List.of(pack), List.of());
                assertEquals(List.of(new ResourceLocation("test:models/" + name + ".json")), index.find(id -> true));
                assertTrue(index.mayHavePng(new ResourceLocation("test:textures/" + name + "_glow.png")));
                assertFalse(index.mayHavePng(new ResourceLocation("test:textures/missing_glow.png")));
            }
        }
    }

    @Test
    void refreshesReopenedFmlArchivesWhenSizeAndTimestampAreUnchanged() throws Exception {
        Path archive = directory.resolve("mod.jar");
        writeArchive(archive, "one");
        long size = Files.size(archive);
        FileTime modified = Files.getLastModifiedTime(archive);
        var metadata = new ModMetadata();
        metadata.modId = "test";
        metadata.name = "test";
        metadata.version = "1";
        var container = new DummyModContainer(metadata) {
            @Override
            public File getResource() {
                return archive.toFile();
            }
        };
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        try (var pack = new FMLFileResourcePack(container)) {
            var legacy = new LegacyV2Adapter(pack);
            var first = new ResourcePackIndex(manager, List.of(legacy), List.of());
            assertEquals(List.of(new ResourceLocation("test:models/one.json")), first.find(id -> true));

            pack.close();
            writeArchive(archive, "two");
            Files.setLastModifiedTime(archive, modified);
            assertEquals(size, Files.size(archive));
            var updated = new ResourceLocation("test:models/two.json");
            assertTrue(pack.resourceExists(updated));
            var second = new ResourcePackIndex(manager, List.of(legacy), List.of());
            assertEquals(List.of(updated), second.find(id -> true));
        }
    }

    @Test
    void respectsCustomPackVisibilityOnEveryReload() throws Exception {
        Path models = Files.createDirectories(directory.resolve("assets/test/models"));
        Files.createFile(models.resolve("hidden.json"));
        var pack = new FolderResourcePack(directory.toFile()) {
            boolean visible;

            @Override
            public boolean resourceExists(ResourceLocation id) {
                return visible && super.resourceExists(id);
            }
        };
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        assertEquals(List.of(), new ResourcePackIndex(manager, List.of(pack), List.of()).find(id -> true));
        pack.visible = true;
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());
        assertEquals(List.of(new ResourceLocation("test:models/hidden.json")), index.find(id -> true));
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
    void findsGeneratedCompanionsAlongsideIndexedFiles() {
        var glow = new ResourceLocation("textures/blocks/lamp_e.png");
        var pack = new GeneratedPack("assets/minecraft/" + glow.getPath());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());
        assertTrue(index.mayHavePng(glow));
        assertFalse(index.mayHavePng(new ResourceLocation("textures/blocks/dirt_e.png")));
    }

    @Test
    void considersExternalPngFilesWhenThePackAlsoHasAssets() throws Exception {
        Files.createDirectories(directory.resolve("pack/assets/test"));
        var textures = Files.createDirectories(directory.resolve("resources/test/textures"));
        Files.createFile(textures.resolve("glow_e.png"));
        var pack = new FolderResourcePack(directory.resolve("pack").toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var index = new ResourcePackIndex(manager, List.of(pack), List.of(directory.resolve("resources")));
        assertTrue(index.mayHavePng(new ResourceLocation("test:textures/glow_e.png")));
        assertFalse(index.mayHavePng(new ResourceLocation("test:textures/missing_e.png")));
    }

    @Test
    void preservesCompanionsInExtraPacksRegisteredBeforeIndexing() {
        var base = new GeneratedPack("assets/minecraft/textures/blocks/dirt.png");
        var extra = new GeneratedPack("assets/minecraft/textures/blocks/dirt_e.png");
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(base);
        manager.reloadResourcePack(extra);
        var index = new ResourcePackIndex(manager, List.of(base), List.of(),
                Map.of(base, base.getResourceDomains(), extra, extra.getResourceDomains()));
        assertTrue(index.mayHavePng(new ResourceLocation("textures/blocks/dirt_e.png")));
    }

    @Test
    void disablesPngFilteringForLateRegisteredDomains() {
        var pack = new GeneratedPack("assets/minecraft/textures/blocks/lamp_e.png");
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var index = new ResourcePackIndex(manager, List.of(pack), List.of());
        var missing = new ResourceLocation("minecraft:textures/blocks/dirt_e.png");
        assertFalse(index.mayHavePng(missing));
        index.markDomainsIncomplete(Set.of("minecraft"));
        assertTrue(index.mayHavePng(missing));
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

    private static void writeArchive(Path archive, String name) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "assets/test/models/" + name + ".json", "{}");
        }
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
