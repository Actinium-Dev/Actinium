package com.dhj.actinium.resourcepack;

import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.terrain.TerrainReload;
import com.dhj.actinium.render.terrain.compile.pipeline.TerrainPackGeometry;
import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.rendering.tesr.AngelicaTesrMeshCache;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Coordinates pack state with the atlas and models that depend on it. */
public final class ResourcePackReload {
    private static final List<Module<?, ?>> MODULES = new ArrayList<>();
    private static volatile Object[] published = new Object[0];
    private static volatile PackStack activePacks = new PackStack(null, List.of());
    private static volatile Frame current;

    private ResourcePackReload() {
    }

    /** Defines the preparation and publication steps for one type of pack rule. */
    public interface Module<P, S> {
        /** Returns the client option controlling this module. */
        String option();

        /** Parses all enabled rules using the resources for this reload. */
        P prepare(ResourcePackIndex index);

        /** Registers dependencies before the block atlas is stitched. */
        default void registerSprites(P prepared, TextureMap atlas) {
        }

        /** Contributes models while the result of baking is still mutable. */
        default void modelBake(P prepared, ModelBakeEvent event) {
        }

        /** Adds pack metadata before Forge applies model variant operations. */
        default IModel modelLoad(P prepared, ResourceLocation location, IModel model) {
            return model;
        }

        /** Resolves the prepared rules against the stitched atlas and returns renderable state. */
        S finish(P prepared, ResourcePackIndex index, TextureMap atlas);

        /** Returns whether the module's snapshot contains atlas-dependent data. */
        default boolean requiresAtlas() {
            return false;
        }
    }

    /** Gives render code access to the last fully published result for one module. */
    public record Handle<S>(int index) {
        @SuppressWarnings("unchecked")
        public S get() {
            Object[] snapshot = published;
            return index < snapshot.length ? (S) snapshot[index] : null;
        }

        /** Reads the preparation value during a synchronous listener call for modules with identical P and S. */
        @SuppressWarnings("unchecked")
        public S getDuringReload() {
            Frame frame = current;
            if (frame != null && frame.owner == Thread.currentThread() && index < frame.prepared.size()) {
                Prepared<?, ?> prepared = frame.prepared.get(index);
                return prepared == null ? null : (S) prepared.value();
            }
            return get();
        }
    }

    /** Registers a module before Minecraft loads its models. */
    public static <P, S> Handle<S> register(Module<P, S> module) {
        var handle = new Handle<S>(MODULES.size());
        MODULES.add(module);
        return handle;
    }

    public static void install() {
        MinecraftForge.EVENT_BUS.register(new ResourcePackReload());
    }

    public static void loadPackLanguages(IResourceManager manager, List<String> languages, Map<String, String> translations) {
        if (manager == Minecraft.getMinecraft().getResourceManager()) {
            PackLanguages.load(activePacks.packs, languages, translations);
        }
    }

    /** Runs the full resource manager reload with the actual active pack list. */
    public static void reload(IResourceManager manager, List<IResourcePack> packs, Runnable action) {
        if (manager != Minecraft.getMinecraft().getResourceManager()) {
            action.run();
            return;
        }
        PackStack previous = activePacks;
        activePacks = new PackStack(manager, List.copyOf(packs));
        try {
            runFrame(manager, action, false);
        } catch (RuntimeException | Error failure) {
            activePacks = new PackStack(previous.manager, previous.packs);
            throw failure;
        }
    }

    /** Indexes resources after Forge installs the packs and before its listeners run. */
    public static void beforeListeners(IResourceManager manager) {
        if (current != null && current.manager == manager && !current.ready) {
            current.prepare();
        }
    }

    /** Shares the active pack index with reload listeners registered outside the module lifecycle. */
    public static ResourcePackIndex indexFor(IResourceManager manager) {
        PackStack stack = activePacks;
        return stack.manager == manager ? stack.index() : new ResourcePackIndex(manager, List.of(), List.of());
    }

    /** Reuses the domains that Minecraft consulted when installing each pack. */
    public static void registerDomains(IResourceManager manager, IResourcePack pack, Set<String> domains) {
        PackStack stack = activePacks;
        if (stack.manager == manager) stack.registerDomains(pack, domains);
    }

    /** Handles the initial model listener registration, which runs outside a full reload. */
    public static void bakeModels(IResourceManager manager, Runnable action) {
        if (current != null) {
            action.run();
        } else {
            if (manager == Minecraft.getMinecraft().getResourceManager() && activePacks.manager != manager) {
                activePacks = new PackStack(manager, List.of());
            }
            runFrame(manager, action, true);
        }
    }

    /** Retains model-local pack rules through Forge's unbaked model transformations. */
    public static IModel modelLoad(ResourceLocation location, IModel model) {
        Frame frame = current;
        if (frame != null) {
            for (var prepared : frame.prepared) {
                if (prepared != null) {
                    model = prepared.modelLoad(location, model);
                }
            }
        }
        return model;
    }

    private static void runFrame(IResourceManager manager, Runnable action, boolean prepareImmediately) {
        if (manager != Minecraft.getMinecraft().getResourceManager()) {
            action.run();
            return;
        }
        if (current != null) {
            throw new IllegalStateException("Nested client resource pack reload");
        }
        try (var subscribed = TerrainReload.suspendSubscribed()) {
            if (MODULES.isEmpty()) {
                action.run();
                return;
            }
            var renderer = Minecraft.getMinecraft().world != null ? ActiniumWorldRenderer.instanceNullable() : null;
            try (TerrainScope primary = renderer != null && renderer.suspendForResourceReload()
                    ? renderer::resumeAfterResourceReload : null) {
                try {
                    current = new Frame(manager);
                    if (prepareImmediately) {
                        current.prepare();
                    }
                    action.run();
                    if (current.ready) {
                        publish(current);
                    }
                } finally {
                    current = null;
                }
            }
        }
    }

    private static void publish(Frame frame) {
        Object[] previous = published;
        Object[] next = new Object[frame.prepared.size()];
        for (int i = 0; i < next.length; i++) {
            Prepared<?, ?> prepared = frame.prepared.get(i);
            if (prepared != null) {
                if (prepared.module.requiresAtlas() && !frame.atlasStitched) {
                    next[i] = i < previous.length ? previous[i] : null;
                } else {
                    next[i] = prepared.finish(frame.index, frame.atlas);
                }
            }
        }
        FastLitItemDisplayListCache.clear();
        AngelicaTesrMeshCache.INSTANCE.clear();
        DroppedItemInstancer.clear();
        published = next;
        TerrainPackGeometry.refresh();
        ResourcePackHd.refreshAnimations();
        ResourcePackModels.refresh();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void registerSprites(TextureStitchEvent.Pre event) {
        if (current != null && event.getMap() == Minecraft.getMinecraft().getTextureMapBlocks()) {
            current.atlas = event.getMap();
            for (var prepared : current.prepared) {
                if (prepared != null) {
                    prepared.registerSprites(current.atlas);
                }
            }
        }
    }

    @SubscribeEvent
    public void markStitched(TextureStitchEvent.Post event) {
        if (current != null && event.getMap() == current.atlas) {
            current.atlasStitched = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onModelBake(ModelBakeEvent event) {
        if (current != null) {
            for (var prepared : current.prepared) {
                if (prepared != null) {
                    prepared.modelBake(event);
                }
            }
        }
    }

    private static final class PackStack {
        private final Map<IResourcePack, Set<String>> domains = new IdentityHashMap<>();
        private final IResourceManager manager;
        private final List<IResourcePack> packs;
        private ResourcePackIndex index;

        private PackStack(IResourceManager manager, List<IResourcePack> packs) {
            this.manager = manager;
            this.packs = packs;
        }

        private synchronized ResourcePackIndex index() {
            if (index == null) {
                index = ResourcePackIndex.load(manager, packs, domains);
                domains.clear();
            }
            return index;
        }

        private synchronized void registerDomains(IResourcePack pack, Set<String> names) {
            if (index == null) domains.put(pack, Set.copyOf(names));
            else index.markDomainsIncomplete(names);
        }
    }

    private static final class Frame {
        private final Thread owner = Thread.currentThread();
        private final IResourceManager manager;
        private final List<Prepared<?, ?>> prepared = new ArrayList<>(MODULES.size());
        private ResourcePackIndex index;
        private boolean ready;
        private TextureMap atlas;
        private boolean atlasStitched;

        private Frame(IResourceManager manager) {
            this.manager = manager;
        }

        private void prepare() {
            for (var module : MODULES) {
                if (ResourcePackOptions.enabled(module.option())) {
                    if (index == null) index = indexFor(manager);
                    prepared.add(prepare(module, index));
                } else {
                    prepared.add(null);
                }
            }
            ready = true;
        }

        private static <P, S> Prepared<P, S> prepare(Module<P, S> module, ResourcePackIndex index) {
            return new Prepared<>(module, module.prepare(index));
        }
    }

    private record Prepared<P, S>(Module<P, S> module, P value) {
        void registerSprites(TextureMap atlas) {
            module.registerSprites(value, atlas);
        }

        void modelBake(ModelBakeEvent event) {
            module.modelBake(value, event);
        }

        IModel modelLoad(ResourceLocation location, IModel model) {
            return module.modelLoad(value, location, model);
        }

        S finish(ResourcePackIndex index, TextureMap atlas) {
            return module.finish(value, index, atlas);
        }
    }
}
