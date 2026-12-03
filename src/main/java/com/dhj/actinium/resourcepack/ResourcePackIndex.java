package com.dhj.actinium.resourcepack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.LegacyV2Adapter;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.client.FMLFileResourcePack;
import net.minecraftforge.fml.client.FMLFolderResourcePack;
import net.minecraftforge.fml.common.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.FilterInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/** Enumerates resources without changing the resource manager's pack order or lookup policy. */
public final class ResourcePackIndex {
    private static final Logger LOGGER = LogManager.getLogger("Actinium Resource Packs");

    private final IResourceManager manager;
    private final List<IResourcePack> packs;
    private final Map<String, List<Integer>> packsByDomain = new HashMap<>();
    private final Set<String> probeDomains = new HashSet<>();
    private final Map<ResourceLocation, Path> external;
    private final Map<ResourceLocation, Integer> discovered;
    private final Map<ResourceLocation, Integer> priorities = new ConcurrentHashMap<>();

    static ResourcePackIndex load(IResourceManager manager, List<IResourcePack> packs, Map<IResourcePack, Set<String>> domains) {
        var external = new ArrayList<Path>(2);
        var client = Minecraft.getMinecraft();
        boolean resourceLoader = Loader.isModLoaded("resourceloader");
        if (resourceLoader || Loader.isModLoaded("base")) {
            external.add(client.gameDir.toPath().resolve("resources"));
        }
        if (resourceLoader) {
            external.add(client.gameDir.toPath().resolve("oresources"));
        }
        return new ResourcePackIndex(manager, packs, external, domains);
    }

    ResourcePackIndex(IResourceManager manager, List<IResourcePack> packs, List<Path> externalRoots) {
        this(manager, packs, externalRoots, Map.of());
    }

    ResourcePackIndex(IResourceManager manager, List<IResourcePack> packs, List<Path> externalRoots,
                      Map<IResourcePack, Set<String>> registeredDomains) {
        this.manager = manager;
        this.packs = List.copyOf(packs);
        var discovered = new HashMap<ResourceLocation, Integer>();
        var external = new HashMap<ResourceLocation, Path>();
        var paths = new HashSet<Path>();
        for (int i = 0; i < packs.size(); i++) {
            IResourcePack source = packs.get(i);
            Set<String> registered = registeredDomains.get(source);
            Set<String> domains = registered != null ? registered : source.getResourceDomains();
            for (String domain : domains) {
                packsByDomain.computeIfAbsent(domain, key -> new ArrayList<>()).add(i);
            }
            Class<?> type = source.getClass();
            if (type != FolderResourcePack.class && type != FileResourcePack.class
                    && type != FMLFolderResourcePack.class && type != FMLFileResourcePack.class) {
                probeDomains.addAll(domains);
            }
            IResourcePack unwrapped = source instanceof LegacyV2Adapter adapter ? adapter.getUnadaptedPack() : source;
            if (!(unwrapped instanceof AbstractResourcePack filePack)) {
                continue;
            }
            int priority = i;
            var file = filePack.getResourcePackFile();
            if (file == null) {
                continue;
            }
            Path path = file.toPath().toAbsolutePath().normalize();
            paths.add(path);
            scanPack(source, path).forEach(id -> {
                if (domains.contains(id.getNamespace()) && source.resourceExists(id)) {
                    discovered.put(id, priority);
                }
            });
        }
        for (Path externalRoot : externalRoots) {
            Path path = externalRoot.toAbsolutePath().normalize();
            if (Files.isDirectory(path) && !paths.contains(path)) {
                scanDirectory(path, (id, file) -> {
                    if (id.getPath().endsWith(".png.mcmeta") || id.getPath().startsWith("ctm_logic/")
                            || id.getPath().startsWith("models/") && id.getPath().endsWith(".json")
                            || id.getPath().equals("ctm.json") || id.getPath().equals("optifine/dynamic_lights.properties")
                            || id.getPath().startsWith("dynamiclights/item/") && id.getPath().endsWith(".json")) {
                        external.put(id, file);
                        discovered.putIfAbsent(id, -1);
                    }
                });
            }
        }
        this.discovered = discovered;
        this.external = Map.copyOf(external);
    }

    /** The active Forge resource manager, including metadata serializers and bundled assets. */
    public IResourceManager manager() {
        return manager;
    }

    /** Finds unique paths ordered by descending active pack priority and ascending resource name. */
    public List<ResourceLocation> find(Predicate<ResourceLocation> include) {
        return orderByPriority(discovered.keySet().stream().filter(include).toList(), Comparator.reverseOrder());
    }

    /** Finds an indexed path across namespaces, including packs that generate files on demand. */
    public Set<ResourceLocation> findPackFiles(String path) {
        var matches = new HashSet<ResourceLocation>();
        for (ResourceLocation id : external.keySet()) {
            if (id.getPath().equals(path)) matches.add(id);
        }
        for (String domain : packsByDomain.keySet()) {
            var id = new ResourceLocation(domain, path);
            if (discovered.containsKey(id)) matches.add(id);
        }
        for (String domain : manager.getResourceDomains()) {
            var id = new ResourceLocation(domain, path);
            if (!packsByDomain.containsKey(domain) || probeDomains.contains(domain) && exists(id)) {
                matches.add(id);
            }
        }
        return matches;
    }

    /** Resolves pack priorities before sorting, with resource names breaking ties. */
    public List<ResourceLocation> orderByPriority(Collection<ResourceLocation> files, Comparator<Integer> order) {
        return files.stream().map(id -> Map.entry(id, priority(id)))
                .sorted(Map.Entry.<ResourceLocation, Integer>comparingByValue(order)
                        .thenComparing(entry -> entry.getKey().toString()))
                .map(Map.Entry::getKey).toList();
    }

    /** Lists pack-local copies of a file from highest to lowest priority. */
    public List<PackResource> copies(ResourceLocation id) {
        var copies = new ArrayList<PackResource>();
        for (int priority : packsByDomain.getOrDefault(id.getNamespace(), List.of()).reversed()) {
            IResourcePack pack = packs.get(priority);
            if (pack.resourceExists(id)) copies.add(new PackResource(id, priority, pack));
        }
        return copies;
    }

    /** Identifies a specific copy when multiple packs can contribute rules at the same path. */
    public record PackResource(ResourceLocation id, int priority, IResourcePack pack) {
        /** Reads the rule from this pack even when a higher pack contains the same path. */
        public Properties readProperties() throws IOException {
            try (var input = pack.getInputStream(id)) {
                var properties = new Properties();
                properties.load(input);
                return properties;
            }
        }
    }

    /** Opens the highest-priority copy of a resource. The caller owns the returned stream. */
    public InputStream open(ResourceLocation id) throws IOException {
        try {
            var resource = manager.getResource(id);
            return new FilterInputStream(resource.getInputStream()) {
                @Override
                public void close() throws IOException {
                    resource.close();
                }
            };
        } catch (FileNotFoundException ex) {
            Path file = external.get(id);
            if (file == null) {
                throw ex;
            }
            return Files.newInputStream(file);
        }
    }

    /** Reads the Java properties format used by MCPatcher and OptiFine. */
    public Properties readProperties(ResourceLocation id) throws IOException {
        try (InputStream input = open(id)) {
            var properties = new Properties();
            properties.load(input);
            return properties;
        }
    }

    /** Reports whether the active resource stack provides the requested file. */
    public boolean exists(ResourceLocation id) {
        return priority(id) >= 0 || external.containsKey(id);
    }

    /** Identifies the pack that supplies this resource for diagnostics. */
    public String packName(ResourceLocation id) {
        int priority = priority(id);
        if (priority >= 0) {
            return packs.get(priority).getPackName();
        }
        return external.containsKey(id) ? external.get(id).toString() : "unknown pack";
    }

    /** Returns the highest-priority active pack supplying this file. */
    public Optional<IResourcePack> supplyingPack(ResourceLocation id) {
        int priority = priority(id);
        if (priority < 0) return Optional.empty();
        IResourcePack pack = packs.get(priority);
        return Optional.of(pack instanceof LegacyV2Adapter adapter ? adapter.getUnadaptedPack() : pack);
    }

    /** Returns the pack's Forge order, with the last loaded pack having the highest value. */
    public int priority(ResourceLocation id) {
        return priorities.computeIfAbsent(id, key -> resolveAbove(key, discovered.getOrDefault(key, -1)));
    }

    private int resolveAbove(ResourceLocation id, int minimum) {
        for (int priority : packsByDomain.getOrDefault(id.getNamespace(), List.of()).reversed()) {
            if (priority <= minimum) break;
            if (packs.get(priority).resourceExists(id)) {
                return priority;
            }
        }
        return minimum;
    }

    /** Reads optional format settings from the Actinium client configuration. */
    public boolean enabled(String option) {
        return ResourcePackOptions.enabled(option);
    }

    private static Set<ResourceLocation> scanPack(IResourcePack source, Path path) {
        var ids = new HashSet<ResourceLocation>();
        if (Files.isDirectory(path)) {
            scanDirectory(path.resolve("assets"), (id, file) -> ids.add(id));
        } else if (Files.isRegularFile(path)) {
            try (var zip = new ZipFile(path.toFile())) {
                zip.stream().filter(entry -> !entry.isDirectory()).forEach(entry -> {
                    String name = entry.getName();
                    if (name.startsWith("assets/")) {
                        var id = location(name.substring("assets/".length()));
                        if (id != null) {
                            ids.add(id);
                        }
                    }
                });
            } catch (IOException ex) {
                LOGGER.warn("Failed to enumerate resource pack {} ({})", source.getPackName(), path, ex);
            }
        }
        return ids;
    }

    private static void scanDirectory(Path root, IndexedFileConsumer consumer) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(Files::isRegularFile).forEach(file -> {
                var id = location(root.relativize(file).toString().replace('\\', '/'));
                if (id != null) {
                    consumer.accept(id, file);
                }
            });
        } catch (IOException | UncheckedIOException ex) {
            LOGGER.warn("Failed to enumerate resource directory {}", root, ex);
        }
    }

    private static ResourceLocation location(String path) {
        int separator = path.indexOf('/');
        if (separator <= 0 || separator == path.length() - 1) {
            return null;
        }
        String file = path.substring(separator + 1);
        if (file.startsWith("optifine/") || file.startsWith("mcpatcher/") || file.startsWith("ctm_logic/")
                || file.equals("ctm.json") || file.equals("color.properties") || file.endsWith(".png.mcmeta")
                || file.startsWith("models/") && file.endsWith(".json")
                || file.startsWith("dynamiclights/item/") && file.endsWith(".json")
                || file.startsWith("textures/font/") && (file.endsWith(".png") || file.endsWith(".properties"))) {
            return new ResourceLocation(path.substring(0, separator), file);
        }
        return null;
    }

    @FunctionalInterface
    private interface IndexedFileConsumer {
        void accept(ResourceLocation id, Path file);
    }
}
