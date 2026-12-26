package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderBindingPoints;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public abstract class ShaderChunkRenderer implements ChunkRenderer {
    private static final Logger LOGGER = LogManager.getLogger(ShaderChunkRenderer.class);

    private final Map<ChunkShaderOptions, @Nullable GlProgram<ChunkShaderInterface>> programs = new Object2ObjectOpenHashMap<>();

    protected final RenderPassConfiguration<?> renderPassConfiguration;

    protected final RenderDevice device;

    protected GlProgram<ChunkShaderInterface> activeProgram;

    protected final boolean enableLegacyGLPatches;

    protected final ChunkShaderEnvironment environment;

    public ShaderChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration, FogService fogService) {
        this.device = device;
        this.environment = new ChunkShaderEnvironment(fogService);
        this.renderPassConfiguration = renderPassConfiguration;
        this.enableLegacyGLPatches = ShaderLoader.useLegacyGlsl();
        if (this.enableLegacyGLPatches) {
            LOGGER.warn("System does not support modern GLSL, will attempt to patch terrain shaders");
        }
    }

    protected @Nullable GlProgram<ChunkShaderInterface> compileProgram(ChunkShaderOptions options) {
        GlProgram<ChunkShaderInterface> program = this.programs.get(options);

        if (program != null || this.programs.containsKey(options)) {
            return program;
        }
        if (program == null && !this.programs.containsKey(options)) {
            try {
                program = this.createShader("blocks/block_layer_opaque", options);
            } catch(Exception e) {
                LOGGER.error("There was an error creating a chunk program. Terrain will not render until this is fixed.", e);
            }
            this.programs.put(options, program);
        }

        return program;
    }

    protected GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
        ShaderConstants constants = options.constants(!this.enableLegacyGLPatches);

        var pass = options.pass();
        var mode = pass.vertexFetchMode();
        var vertexSources = mode.isPulled()
                ? VertexFetchGenerator.sources(pass.vertexType().getLayout(), pass.primitiveType().getVerticesPerPrimitive(),
                        mode, this.enableLegacyGLPatches)
                : Map.of(VertexFetchGenerator.IMPORT_NAME, "");
        GlShader vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:" + path + ".vsh", constants,
                vertexSources, VertexFetchGenerator.requiredExtensions(mode));
        GlShader fragment = null;
        try {
            fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:" + path + ".fsh", constants);
            var builder = GlProgram.builder("sodium:chunk_shader");
            builder.attachShader(vertex);
            builder.attachShader(fragment);
            if (!mode.isPulled()) {
                int i = 0;
                for (var attr : pass.vertexType().getVertexFormat().getAttributes()) {
                    builder.bindAttribute(attr.getName(), i++);
                }
            }
            if (!this.enableLegacyGLPatches) {
                builder.bindFragmentData("fragColor", ChunkShaderBindingPoints.FRAG_COLOR);
            }
            return builder.link((shader) -> new DefaultChunkShaderInterface(shader, options, this.environment));
        } finally {
            vertex.delete();
            if (fragment != null) {
                fragment.delete();
            }
        }
    }

    protected List<ChunkShaderComponent.Factory<?>> getShaderComponents() {
        var componentFactories = new ObjectArrayList<ChunkShaderComponent.Factory<?>>(4);
        componentFactories.add(this.environment.fogService().getFogMode());
        return componentFactories;
    }

    protected final void precompileDefaultPrograms() {
        if (!ShaderProviderHolder.isActive()) {
            this.renderPassConfiguration.getAllKnownRenderPasses().forEach(pass ->
                    this.compileProgram(new ChunkShaderOptions(List.of(ChunkFogMode.SMOOTH), pass,
                            this.renderPassConfiguration.terrainSampling())));
        }
    }

    protected void begin(TerrainRenderPass pass) {
        pass.startDrawing();
        try {
            // A pack can omit the program for this pass. Its texture units still belong to the pack.
            ChunkShaderOptions options = new ChunkShaderOptions(getShaderComponents(), pass,
                    ShaderProviderHolder.isActive() ? TerrainSampling.NATIVE : this.renderPassConfiguration.terrainSampling());
            this.activeProgram = this.compileProgram(options);
            if (this.activeProgram != null) {
                this.activeProgram.bind();
                this.activeProgram.getInterface().setupState(pass);
            }
            pass.setupDrawingState();
        } catch (RuntimeException | Error failure) {
            endFailedPass(pass, failure);
            throw failure;
        }
    }

    protected void end(TerrainRenderPass pass) {
        try {
            if (this.activeProgram != null) {
                try {
                    this.activeProgram.getInterface().restoreState();
                } finally {
                    this.activeProgram.unbind();
                }
            }
        } finally {
            this.activeProgram = null;
            pass.endDrawing();
        }
    }

    protected final void endFailedPass(TerrainRenderPass pass, Throwable failure) {
        try {
            // Dispatch to the renderer that owns the active terrain program.
            this.end(pass);
        } catch (RuntimeException | Error cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    @Override
    public void delete(CommandList commandList) {
        this.programs.values().stream().filter(Objects::nonNull)
                .forEach(GlProgram::delete);
        this.renderPassConfiguration.getAllKnownRenderPasses().forEach(TerrainRenderPass::delete);
        this.renderPassConfiguration.terrainSampling().delete();
    }

    @Override
    public RenderPassConfiguration<?> getRenderPassConfiguration() {
        return this.renderPassConfiguration;
    }
}

