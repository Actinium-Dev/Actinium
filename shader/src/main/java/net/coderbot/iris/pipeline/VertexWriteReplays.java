package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.shader.OpaqueUniformTypes;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.LinkedUniforms;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VertexInput;
import net.coderbot.iris.samplers.IrisSamplers;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntSupplier;

/**
 * SDL-GPU only allows image writes from compute, so a gbuffers/shadow vertex shader that writes images gets a compute
 * twin that the backend runs over every draw made with the program.
 */
final class VertexWriteReplays {

    private final ObjectArrayList<ComputeProgram> twins = new ObjectArrayList<>();
    private final Int2ObjectMap<List<String>> writtenImagesByProgram = new Int2ObjectOpenHashMap<>();

    boolean writesImage(Program program, String image) {
        final List<String> images = writtenImagesByProgram.get(program.getProgramId());
        return images != null && images.contains(image);
    }

    boolean writesImages(Program program) {
        return writtenImagesByProgram.containsKey(program.getProgramId());
    }

    /** The pipeline takes ownership of the twin only after the graphics pass is ready. */
    final class Pending implements AutoCloseable {
        final ProgramBuilder.VertexReplay link;
        private final ComputeProgram twin;
        private final List<String> writtenImages;
        private boolean attached;

        Pending(ProgramBuilder.VertexReplay link, ComputeProgram twin, List<String> writtenImages) {
            this.link = link;
            this.twin = twin;
            this.writtenImages = writtenImages;
        }

        void attach(Program program) {
            writtenImagesByProgram.put(program.getProgramId(), writtenImages);
            twins.add(twin);
            attached = true;
        }

        @Override
        public void close() {
            if (!attached) twin.discard();
        }
    }

    @Nullable
    Pending prepare(String name, String source, BiConsumer<SamplerHolder, ImageHolder> wireResources) {
        if (RwImageStoreExtractor.parseSentinel(source) != RwImageStoreExtractor.RwExtractMode.VERTEX_REPLAY) return null;

        final ComputeProgram twin;
        try (var builder = ProgramBuilder.beginCompute(name + "_vertex_replay", source, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS)) {
            twin = builder.buildCompute();
        } catch (RuntimeException e) {
            throw new IllegalStateException("Failed to compile vertex image write replay for " + name, e);
        }

        try {
            final List<String> writtenImages = RwImageStoreExtractor.parseVertexReplayImages(source);
            final List<String> images = new ObjectArrayList<>(writtenImages);
            images.addAll(RwImageStoreExtractor.parseVertexReplayReadImages(source));
            final ResourceCollector resources = new ResourceCollector(twin.getProgramId(), images);
            wireResources.accept(resources, resources);
            if (resources.bindWorldDefault != null) resources.bindWorldDefault.run();
            for (int i = 0; i < resources.images.length; i++) {
                if (resources.images[i] == null) {
                    throw new IllegalStateException("Vertex image write replay for " + name
                        + " uses an unavailable image: " + resources.imageNames.get(i));
                }
            }

            final List<VertexInput> inputs = RwImageStoreExtractor.parseVertexReplayInputs(source);
            final String[] inputNames = new String[inputs.size()];
            final int[] inputLocations = new int[inputs.size()];
            for (int i = 0; i < inputs.size(); i++) {
                inputNames[i] = inputs.get(i).name();
                inputLocations[i] = inputs.get(i).location();
            }
            var setup = new VertexWriteReplaySetup(twin.getProgramId(),
                inputNames, inputLocations, resources.images, writtenImages.size(),
                resources.samplerNames.toArray(new String[0]), resources.samplerUnits, resources.samplerTextures, resources.samplerObjects,
                RwImageStoreExtractor.VG_REPLAY_VERTEX_BUFFER_BINDING, RwImageStoreExtractor.VG_REPLAY_VERTEX_BUFFER_COUNT,
                RwImageStoreExtractor.VG_REPLAY_INDEX_BUFFER_BINDING);
            return new Pending(new ProgramBuilder.VertexReplay(source, setup), twin, writtenImages);
        } catch (RuntimeException | Error failure) {
            PipelineConstruction.cleanup(failure, twin::discard);
            throw failure;
        }
    }

    void destroy() {
        release(null);
    }

    void release(@Nullable Throwable failure) {
        for (IntIterator it = writtenImagesByProgram.keySet().iterator(); it.hasNext(); ) {
            int program = it.nextInt();
            PipelineConstruction.cleanup(failure, () -> BackendManager.RENDER_BACKEND.setVertexWriteReplay(program, null));
        }
        writtenImagesByProgram.clear();
        for (ComputeProgram twin : twins) {
            if (failure == null) twin.destroy();
            else PipelineConstruction.cleanup(failure, twin::discard);
        }
        twins.clear();
    }

    private static final class ResourceCollector implements SamplerHolder, ImageHolder {
        final LinkedUniforms linked;
        final List<String> imageNames;
        final IntSupplier[] images;
        final List<String> samplerNames = new ObjectArrayList<>();
        private final Object2IntOpenHashMap<String> samplerIndices = new Object2IntOpenHashMap<>();
        final int[] samplerUnits;
        final IntSupplier[] samplerTextures;
        final IntSupplier[] samplerObjects;
        Runnable bindWorldDefault;

        ResourceCollector(int programId, List<String> imageNames) {
            this.linked = new LinkedUniforms(programId);
            this.imageNames = imageNames;
            this.images = new IntSupplier[imageNames.size()];
            // Linking also discovers samplers nested inside structures and excludes inactive declarations.
            samplerIndices.defaultReturnValue(-1);
            linked.inspect((name, size, type) -> {
                if (!OpaqueUniformTypes.isSampler(type)) return;
                int index = samplerNames.size();
                samplerNames.add(name);
                samplerIndices.put(name, index);
                if (name.endsWith("[0]")) samplerIndices.put(name.substring(0, name.length() - 3), index);
            });
            this.samplerUnits = new int[samplerNames.size()];
            Arrays.fill(samplerUnits, -1);
            this.samplerTextures = new IntSupplier[samplerNames.size()];
            this.samplerObjects = new IntSupplier[samplerNames.size()];
        }

        @Override
        public boolean hasImage(String name) {
            return imageNames.contains(name);
        }

        @Override
        public void addTextureImage(IntSupplier textureID, InternalTextureFormat internalFormat, String name) {
            final int index = imageNames.indexOf(name);
            if (index >= 0 && images[index] == null) images[index] = textureID;
        }

        @Override
        public LinkedUniforms getLinkedUniforms() {
            return linked;
        }

        @Override
        public boolean hasSampler(String name) {
            return samplerIndices.containsKey(name) || imageNames.contains(name);
        }

        @Override
        public void addExternalSampler(int textureUnit, String... names) {
            for (String name : names) {
                final int index = samplerIndices.getInt(name);
                if (index >= 0 && unassigned(index)) samplerUnits[index] = textureUnit;
            }
        }

        @Override
        public boolean addDefaultSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, GlSampler sampler, String... names) {
            bindWorldDefault = () -> addDynamicSampler(type, texture, notifier, sampler, linked.sampler2DNames().toArray(new String[0]));
            return addDynamicSampler(type, texture, notifier, sampler, names);
        }

        @Override
        public boolean addDynamicSampler(TextureType type, IntSupplier texture, GlSampler sampler, String... names) {
            return addDynamicSampler(type, texture, null, sampler, names);
        }

        @Override
        public boolean addDynamicSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, IntSupplier sampler, String... names) {
            boolean used = false;
            for (String name : names) {
                final int index = samplerIndices.getInt(name);
                if (index < 0) continue;
                used = true;
                if (unassigned(index)) {
                    samplerTextures[index] = texture;
                    samplerObjects[index] = sampler == null ? () -> 0 : sampler;
                }
            }
            return used;
        }

        private boolean unassigned(int index) {
            return samplerUnits[index] < 0 && samplerTextures[index] == null;
        }
    }
}
