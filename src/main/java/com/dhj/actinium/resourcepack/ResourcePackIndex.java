package com.dhj.actinium.resourcepack;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.zip.ZipFile;

/** Enumerates resources without changing the resource manager's pack order or lookup policy. */
public final class ResourcePackIndex {
    private static final Logger LOGGER = LogManager.getLogger("Actinium Resource Packs");
    // A reopened pack owns a new ZIP directory even if the path, size and timestamp did not change.
    private static final Map<ZipFile, PackFiles> ARCHIVES = Collections.synchronizedMap(new WeakHashMap<>());

    private final IResourceManager manager;
    private final List<IResourcePack> packs;
    private final IntSet[] pngPaths;
    private final IntSet externalPngs;
    private final Map<String, List<Integer>> packsByDomain = new HashMap<>();
    private final Set<String> probeDomains = new HashSet<>();
    private final Set<String> incompleteDomains = ConcurrentHashMap.newKeySet();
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
        this.pngPaths = new IntSet[packs.size()];
        var discovered = new HashMap<ResourceLocation, Integer>();
        var external = new HashMap<ResourceLocation, Path>();
        var paths = new HashSet<Path>();
        var extraPacks = new IdentityHashMap<>(registeredDomains);
        for (int i = 0; i < packs.size(); i++) {
            IResourcePack source = packs.get(i);
            Set<String> registered = registeredDomains.get(source);
            Set<String> domains = registered != null ? registered : source.getResourceDomains();
            for (String domain : domains) {
                packsByDomain.computeIfAbsent(domain, key -> new ArrayList<>()).add(i);
            }
            extraPacks.remove(source);
            IResourcePack unwrapped = source instanceof LegacyV2Adapter adapter ? adapter.pack : source;
            // Vanilla's adapter rewrites language paths only. Subclasses can change any lookup.
            Class<?> type = source.getClass() == LegacyV2Adapter.class ? unwrapped.getClass() : source.getClass();
            boolean standard = type == FolderResourcePack.class || type == FileResourcePack.class
                    || type == FMLFolderResourcePack.class || type == FMLFileResourcePack.class;
            if (!standard) {
                probeDomains.addAll(domains);
            }
            if (!(unwrapped instanceof AbstractResourcePack filePack)) {
                continue;
            }
            var file = filePack.resourcePackFile;
            if (file == null) {
                continue;
            }
            Path path = file.toPath().toAbsolutePath().normalize();
            paths.add(path);
            var files = scanPack(filePack, path, standard);
            pngPaths[i] = files.pngPaths;
            for (var id : files.entries) {
                if (domains.contains(id.getNamespace()) && (standard || source.resourceExists(id))) {
                    discovered.put(id, i);
                }
            }
        }
        extraPacks.values().forEach(this::markDomainsIncomplete);
        var externalPngs = new IntOpenHashSet();
        boolean complete = true;
        for (Path externalRoot : externalRoots) {
            Path path = externalRoot.toAbsolutePath().normalize();
            if (Files.isDirectory(path) && !paths.contains(path)) {
                complete &= scanDirectory(path, null, externalPngs, (id, file) -> {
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
        this.externalPngs = complete ? externalPngs : null;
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
            if (!packsByDomain.containsKey(domain) || incompleteDomains.contains(domain)
                    || probeDomains.contains(domain) && exists(id)) {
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

    /** A hash match still needs a resource manager lookup to verify the full PNG path. */
    public boolean mayHavePng(ResourceLocation id) {
        if (id.getPath().contains("..") || incompleteDomains.contains(id.getNamespace())) return true;
        var sources = packsByDomain.get(id.getNamespace());
        if (sources == null) return true;
        int hash = pngHash(id.getNamespace(), id.getPath());
        if (externalPngs == null || externalPngs.contains(hash)) return true;
        for (int priority : sources.reversed()) {
            IntSet paths = pngPaths[priority];
            if (paths == null ? packs.get(priority).resourceExists(id) : paths.contains(hash)) {
                return true;
            }
        }
        return false;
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
        return Optional.of(pack instanceof LegacyV2Adapter adapter ? adapter.pack : pack);
    }

    /** Returns the pack's Forge order, with the last loaded pack having the highest value. */
    public int priority(ResourceLocation id) {
        return priorities.computeIfAbsent(id, key -> resolveAbove(key, discovered.getOrDefault(key, -1)));
    }

    void markDomainsIncomplete(Collection<String> domains) {
        incompleteDomains.addAll(domains);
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

    private record PackFiles(List<ResourceLocation> entries, IntSet pngPaths) {}

    private static PackFiles scanPack(AbstractResourcePack source, Path path, boolean standard) {
        try {
            if (standard && source instanceof FileResourcePack archive) {
                return ARCHIVES.computeIfAbsent(archive.getResourcePackZipFile(), zip -> scanArchive(zip, true));
            }
            if (Files.isDirectory(path)) {
                var ids = new ArrayList<ResourceLocation>();
                IntSet pngPaths = standard ? new IntOpenHashSet() : null;
                boolean complete = scanDirectory(path.resolve("assets"), source, pngPaths, (id, file) -> ids.add(id));
                return new PackFiles(ids, complete ? pngPaths : null);
            }
            if (Files.isRegularFile(path)) {
                try (var zip = new ZipFile(path.toFile())) {
                    return scanArchive(zip, false);
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("Failed to enumerate resource pack {} ({})", source.getPackName(), path, ex);
        }
        return new PackFiles(List.of(), null);
    }

    private static PackFiles scanArchive(ZipFile zip, boolean standard) {
        var ids = new ArrayList<ResourceLocation>();
        IntSet pngPaths = standard ? new IntOpenHashSet() : null;
        zip.stream().filter(entry -> !entry.isDirectory()).forEach(entry -> {
            String name = entry.getName();
            if (name.startsWith("assets/")) {
                var id = location(name.substring("assets/".length()), standard, pngPaths);
                if (id != null) ids.add(id);
            }
        });
        return new PackFiles(ids, pngPaths);
    }

    private static boolean scanDirectory(Path root, IResourcePack pack, IntSet pngPaths, IndexedFileConsumer consumer) {
        if (!Files.isDirectory(root)) {
            return false;
        }
        boolean vanilla = pack != null && pack.getClass() == FolderResourcePack.class;
        var visitor = new SimpleFileVisitor<Path>() {
            boolean complete = true;

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() || attributes.isSymbolicLink() && Files.isRegularFile(file)) {
                    String path = root.relativize(file).toString().replace('\\', '/');
                    var id = location(path, vanilla, pngPaths);
                    if (id == null) return FileVisitResult.CONTINUE;
                    boolean mixedCase = pack instanceof FMLFolderResourcePack
                            && (!path.startsWith(id.getNamespace() + "/") || !path.endsWith(id.getPath()));
                    if (pack != null && (attributes.isSymbolicLink() || mixedCase) && !pack.resourceExists(id)) {
                        return FileVisitResult.CONTINUE;
                    }
                    consumer.accept(id, file);
                } else if (attributes.isSymbolicLink()) {
                    // A directory link can hide PNGs from a walk that does not follow links.
                    complete = false;
                }
                return FileVisitResult.CONTINUE;
            }
        };
        try {
            Files.walkFileTree(root, visitor);
            return visitor.complete;
        } catch (IOException ex) {
            LOGGER.warn("Failed to enumerate resource directory {}", root, ex);
            return false;
        }
    }

    private static int pngHash(String namespace, String path) {
        return 31 * namespace.hashCode() + path.hashCode();
    }

    private static ResourceLocation location(String path, boolean exact, IntSet pngPaths) {
        int separator = path.indexOf('/');
        if (separator <= 0 || separator == path.length() - 1) {
            return null;
        }
        String file = path.substring(separator + 1);
        if (pngPaths != null && file.regionMatches(true, file.length() - 4, ".png", 0, 4)) {
            String namespace = path.substring(0, separator);
            pngPaths.add(exact ? pngHash(namespace, file)
                    : pngHash(namespace.toLowerCase(Locale.ROOT), file.toLowerCase(Locale.ROOT)));
        }
        if (file.startsWith("optifine/") || file.startsWith("mcpatcher/") || file.startsWith("ctm_logic/")
                || file.equals("ctm.json") || file.equals("color.properties") || file.endsWith(".png.mcmeta")
                || file.startsWith("models/") && file.endsWith(".json")
                || file.startsWith("dynamiclights/item/") && file.endsWith(".json")
                || file.startsWith("textures/font/") && (file.endsWith(".png") || file.endsWith(".properties"))) {
            String namespace = path.substring(0, separator);
            var id = new ResourceLocation(namespace, file);
            // ResourceLocation folds case, but ZIP entry names and vanilla folder validation are case-sensitive.
            if (exact && (!namespace.equals(id.getNamespace()) || !file.equals(id.getPath()))) return null;
            return id;
        }
        return null;
    }

    @FunctionalInterface
    private interface IndexedFileConsumer {
        void accept(ResourceLocation id, Path file);
    }
}
