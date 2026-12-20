package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.world.DynamicMotion;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrMeshBuilder;
import com.gtnewhorizons.angelica.api.tesr.TesrMeshProvider;
import com.gtnewhorizons.angelica.api.tesr.TesrMeshSink;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.function.LongSupplier;

import static org.lwjgl.opengl.GL11.GL_QUADS;


public final class AngelicaTesrMeshCache {

    public static final long LRU_TIMEOUT_MS = 60_000L;

    private static final BatchRendererSink SINK = new BatchRendererSink();
    public static final AngelicaTesrMeshCache INSTANCE = new AngelicaTesrMeshCache(new GtnhMeshBackend(), System::currentTimeMillis);
    private static final Logger LOG = LogManager.getLogger("ActiniumTesrMeshCache");
    private final MeshBackend backend;
    private final LongSupplier clock;
    private final ReplaySink replaySink;
    private final Reference2ObjectOpenHashMap<Object, Entry> entries = new Reference2ObjectOpenHashMap<>();
    private boolean warnedEmptyCapture;


    public interface MeshBackend {
        DirectTessellator beginCapture(VertexFormat format);

        TemplateBuffer endCaptureToTemplate();
    }

    public interface ReplaySink {
        void beginScope();

        void endScope();

        void queue(TemplateBuffer template, ResourceLocation texture, TesrMaterial material);

        void retire(TemplateBuffer template);
    }

    private static final class BatchRendererSink implements ReplaySink {
        @Override
        public void beginScope() {
            TesrBatchRenderer.INSTANCE.beginScope();
        }

        @Override
        public void endScope() {
            TesrBatchRenderer.INSTANCE.endScope();
        }

        @Override
        public void queue(TemplateBuffer template, ResourceLocation texture, TesrMaterial material) {
            DynamicMotion.template(template, material);
            TesrBatchRenderer.INSTANCE.queue(template, texture, material);
        }

        @Override
        public void retire(TemplateBuffer template) {
            TesrBatchRenderer.INSTANCE.retire(template);
        }
    }

    private static final class Bucket {
        final ResourceLocation texture;
        final TesrMaterial material;
        final TemplateBuffer template;

        Bucket(ResourceLocation texture, TesrMaterial material, TemplateBuffer template) {
            this.texture = texture;
            this.material = material;
            this.template = template;
        }
    }

    void evict(long nowMs) {
        if (entries.isEmpty()) return;
        final ObjectIterator<Reference2ObjectMap.Entry<Object, Entry>> it = FastutilIterators.fastIterator(entries);
        while (it.hasNext()) {
            final Entry entry = it.next().getValue();
            if (entry.lastUsedMs + LRU_TIMEOUT_MS < nowMs) {
                retireBuckets(entry);
                it.remove();
            }
        }
    }

    private static final ProfilePoint Z_TESR_CAPTURE = new ProfilePoint("tesrCapture");

    AngelicaTesrMeshCache(MeshBackend backend, LongSupplier clock) {
        this(backend, clock, SINK);
    }

    AngelicaTesrMeshCache(MeshBackend backend, LongSupplier clock, ReplaySink replaySink) {
        this.backend = backend;
        this.clock = clock;
        this.replaySink = replaySink;
    }

    public void renderCached(Object key, boolean dirty, TesrMeshProvider provider, TileEntity te) {
        Entry entry = entries.get(key);
        if (entry == null || dirty) {
            RenderProfiling.add(ProfileCounter.TESR_MESH_CACHE_MISSES, 1);
            entry = capture(key, entry, sink -> provider.angelica$build(sink, te));
        } else {
            RenderProfiling.add(ProfileCounter.TESR_MESH_CACHE_HITS, 1);
        }
        replay(entry);
        entry.lastUsedMs = clock.getAsLong();
    }

    public void renderCached(Object key, TesrMeshBuilder builder) {
        Entry entry = entries.get(key);
        if (entry == null) {
            RenderProfiling.add(ProfileCounter.TESR_MESH_CACHE_MISSES, 1);
            entry = capture(key, null, builder);
        } else {
            RenderProfiling.add(ProfileCounter.TESR_MESH_CACHE_HITS, 1);
        }
        replay(entry);
        entry.lastUsedMs = clock.getAsLong();
    }

    public void invalidate(Object key) {
        final Entry entry = entries.remove(key);
        if (entry != null) {
            retireBuckets(entry);
        }
    }

    private void retireBuckets(Entry entry) {
        final ObjectArrayList<Bucket> buckets = entry.buckets;
        final var bucketsSize = buckets.size();
        final Object[] bucketsArray = buckets.elements();
        for (int i = 0; i < bucketsSize; i++) {
            replaySink.retire(((Bucket) bucketsArray[i]).template);
        }
        buckets.clear();
    }

    private Entry capture(Object key, Entry existing, TesrMeshBuilder builder) {
        long tesrCaptureToken = RenderProfiling.beginCpu(Z_TESR_CAPTURE);
        try {
            return captureInner(key, existing, builder);
        } finally {
            RenderProfiling.endCpu(tesrCaptureToken);
        }
    }

    private Entry captureInner(Object key, Entry existing, TesrMeshBuilder builder) {
        Entry entry = existing;
        if (entry == null) {
            entry = new Entry();
            entries.put(key, entry);
        } else {
            retireBuckets(entry);
        }
        final CaptureSink sink = new CaptureSink(entry);
        try {
            builder.angelica$build(sink);
            sink.close();
        } catch (RuntimeException | Error failure) {
            try {
                sink.close();
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            entries.remove(key);
            try {
                retireBuckets(entry);
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        if (entry.buckets.isEmpty() && sink.openedAnyBucket && !warnedEmptyCapture) {
            warnedEmptyCapture = true;
            LOG.debug("Capture produced 0 vertices across all buckets for {}", key.getClass().getName());
        }
        entry.version++;
        return entry;
    }

    private final class CaptureSink implements TesrMeshSink {
        private final Entry entry;
        private ResourceLocation openTexture;
        private TesrMaterial openMaterial;
        private boolean open;
        boolean openedAnyBucket;

        CaptureSink(Entry entry) {
            this.entry = entry;
        }

        @Override
        public DirectTessellator angelica$bucket(VertexFormat format, ResourceLocation texture, TesrMaterial material) {
            close();
            final DirectTessellator tessellator = backend.beginCapture(format);
            openTexture = texture;
            openMaterial = material != null ? material : TesrMaterial.CURRENT_STATE;
            open = true;
            openedAnyBucket = true;
            return tessellator;
        }

        void close() {
            if (open) {
                final ResourceLocation texture = openTexture;
                final TesrMaterial material = openMaterial;
                open = false;
                openTexture = null;
                openMaterial = null;
                final TemplateBuffer template = backend.endCaptureToTemplate();
                if (template != null) {
                    entry.buckets.add(new Bucket(texture, material, template));
                }
            }
        }
    }

    private void replay(Entry entry) {
        final ObjectArrayList<Bucket> buckets = entry.buckets;
        replaySink.beginScope();
        try {
            final var bucketsSize = buckets.size();
            final Object[] bucketsArray = buckets.elements();
            for (int i = 0; i < bucketsSize; i++) {
                final Bucket b = (Bucket) bucketsArray[i];
                replaySink.queue(b.template, b.texture, b.material);
            }
        } finally {
            replaySink.endScope();
        }
    }

    public static final class ReloadListener {
        @SubscribeEvent
        public void onTextureStitchPost(TextureStitchEvent.Post event) {
            INSTANCE.clear();
            DroppedItemInstancer.clear();
            ShaderGlint.invalidate();
            TesrShaderPrograms.invalidateAll();
        }
    }

    public void tick() {
        evict(clock.getAsLong());
    }

    public void clear() {
        for (final Entry entry : entries.values()) {
            retireBuckets(entry);
        }
        entries.clear();
    }

    public int size() {
        return entries.size();
    }

    private static final class Entry {
        final ObjectArrayList<Bucket> buckets = new ObjectArrayList<>();
        long version;
        long lastUsedMs;
    }

    long version(Object key) {
        final Entry entry = entries.get(key);
        return entry == null ? -1 : entry.version;
    }

    boolean hasEntry(Object key) {
        return entries.containsKey(key);
    }

    public static final class GtnhMeshBackend implements MeshBackend {
        private DirectTessellator direct;
        private boolean captureStarted;

        @Override
        public DirectTessellator beginCapture(VertexFormat format) {
            direct = TessellatorManager.startCapturingDirect();
            captureStarted = true;
            try {
                direct.setVertexFormat(format);
                direct.startDrawing(GL_QUADS);
                direct.draw();
                return direct;
            } catch (RuntimeException | Error failure) {
                try {
                    TessellatorManager.stopCapturingDirect();
                } catch (RuntimeException | Error cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                } finally {
                    direct = null;
                    captureStarted = false;
                }
                throw failure;
            }
        }

        @Override
        public TemplateBuffer endCaptureToTemplate() {
            if (!captureStarted) {
                throw new IllegalStateException("No GTNH mesh capture is active");
            }
            try {
                return TemplateCapture.toTemplate(direct);
            } finally {
                try {
                    TessellatorManager.stopCapturingDirect();
                } finally {
                    direct = null;
                    captureStarted = false;
                }
            }
        }
    }
}
