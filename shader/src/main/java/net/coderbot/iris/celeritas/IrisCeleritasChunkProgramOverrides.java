package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.ShaderTransformer;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.function.Function;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public class IrisCeleritasChunkProgramOverrides {
    // Programs embed per-pipeline state (custom uniforms, pass info), so each world pipeline gets
    // its own cached program set. Portal-style mods (BetterPortals) alternate dimensions within a
    // frame; rebuilding on every switch would stall the render loop.
    private final Reference2ObjectOpenHashMap<WorldRenderingPipeline, TerrainPrograms> programsPerPipeline = new Reference2ObjectOpenHashMap<>();
    private int versionCounterForShaderReload = -1;

    record TerrainPrograms(TerrainRenderPass layout, EnumMap<IrisTerrainPass, TerrainProgram> programs) {
        boolean matches(TerrainRenderPass pass) {
            return layout.vertexType() == pass.vertexType() && layout.primitiveType() == pass.primitiveType()
                    && layout.vertexFetchMode() == pass.vertexFetchMode();
        }

        void delete() {
            deletePrograms(programs);
        }

        void discard() {
            discardPrograms(programs);
        }
    }

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(String vertex, CeleritasTerrainPipeline.PassInfo info,
                                                   TerrainRenderPass terrainPass) {
        if (!ProgramBinaryCache.isEnabled()) return null;
        final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
        if (!terrainPass.vertexFetchMode().isPulled()) {
            int attrIndex = 0;
            for (var attr : terrainPass.vertexType().getVertexFormat().getAttributes()) {
                key.attribute(attr.getName(), attrIndex++);
            }
        }
        key.stage(ShaderType.VERTEX.id, vertex);
        for (PatchShaderType stage : PatchShaderType.VALUES) {
            if (stage == PatchShaderType.VERTEX || stage == PatchShaderType.COMPUTE) continue;
            info.sources().get(stage).ifPresent(source -> key.stage(stage.glShaderType.id, source));
        }
        return key;
    }

    static final class TerrainProgram extends GlProgram<IrisCeleritasChunkShaderInterface> {
        private RetainedPrograms.Sources sources;

        TerrainProgram(int program, RetainedPrograms.Sources sources, Function<ShaderBindingContext, IrisCeleritasChunkShaderInterface> factory) {
            super(program, factory);
            this.sources = sources;
        }

        void discard() {
            sources = null;
            delete();
        }

        @Override
        protected void destroyInternal() {
            getInterface().deleteUniformBindings();
            if (sources == null) GLSMPrograms.glDeleteProgram(handle());
            else RetainedPrograms.retain(sources, handle());
        }
    }

    @Nullable
    private TerrainProgram createShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, TerrainRenderPass terrainPass) {
        final CeleritasTerrainPipeline.PassInfo passInfo = pipeline.getPassInfo(pass);
        final String vertex = passInfo.sources().get(PatchShaderType.VERTEX).orElse(null);
        final String geometry = passInfo.sources().get(PatchShaderType.GEOMETRY).orElse(null);
        final String control = passInfo.sources().get(PatchShaderType.TESS_CONTROL).orElse(null);
        final String evaluation = passInfo.sources().get(PatchShaderType.TESS_EVAL).orElse(null);
        final String fragment = passInfo.sources().get(PatchShaderType.FRAGMENT).orElse(null);
        if (vertex == null || fragment == null) return null;

        final ChunkVertexType vertexType = terrainPass.vertexType();
        final String name = passInfo.sourceName();
        final String vertexSource;
        try {
            vertexSource = pipeline.getReplayLayout() == null ? ShaderTransformer.useTerrainVertexPulling(vertex, terrainPass) : vertex;
        } catch (RuntimeException e) {
            throw ShaderCompileException.wrap(ShaderType.VERTEX.fileName(name), e);
        }
        final Function<ShaderBindingContext, IrisCeleritasChunkShaderInterface> factory = context -> {
            IrisGlDebug.logCeleritasProgram(name, ((GlObject) context).handle(), vertexType.getVertexFormat().getAttributes());
            return new IrisCeleritasChunkShaderInterface(((GlObject) context).handle(), context, pipeline, passInfo);
        };

        var sources = new RetainedPrograms.Sources(vertexSource, geometry, control, evaluation, fragment, null, vertexType.getLayout());
        var lookup = RetainedPrograms.lookup(name, sources, () -> cacheKey(vertexSource, passInfo, terrainPass));
        int program = lookup.program();
        if (program == 0) {
            // Desktop AMD drivers need Celeritas' NUL-terminated source upload.
            program = ProgramBuilder.compileGraphics(name, lookup.key(), vertexSource, geometry, control, evaluation, fragment, LWJGL::glShaderSourceSafe, id -> {
                if (terrainPass.vertexFetchMode().isPulled()) return;
                int index = 0;
                for (var attr : vertexType.getVertexFormat().getAttributes()) {
                    GLSMPrograms.glBindAttribLocation(id, index++, attr.getName());
                }
            });
        }
        try {
            return new TerrainProgram(program, sources, factory);
        } catch (RuntimeException | Error failure) {
            GLSMPrograms.glDeleteProgram(program);
            throw failure;
        }
    }

    EnumMap<IrisTerrainPass, TerrainProgram> createShaders(CeleritasTerrainPipeline pipeline, RenderPassConfiguration<?> configuration) {
        return createShaders(pipeline, pass -> pass.toTerrainPass(configuration));
    }

    EnumMap<IrisTerrainPass, TerrainProgram> createShaders(CeleritasTerrainPipeline pipeline, TerrainRenderPass terrainPass) {
        return createShaders(pipeline, pass -> terrainPass);
    }

    private EnumMap<IrisTerrainPass, TerrainProgram> createShaders(CeleritasTerrainPipeline pipeline,
                                                                            Function<IrisTerrainPass, TerrainRenderPass> terrainPassOf) {
        final EnumMap<IrisTerrainPass, TerrainProgram> programs = new EnumMap<>(IrisTerrainPass.class);
        Iris.beginFolderTracking(Iris.getCurrentDimensionName());
        try {
            if (pipeline != null) {
                boolean profile = GLSMPerfDebug.isEnabled();
                long start = profile ? System.nanoTime() : 0L;
                int created = 0;
                int reused = 0;
                var prepared = pipeline.takePreparedGbuffers();
                if (prepared != null) {
                    programs.putAll(prepared.programs());
                    if (!prepared.matches(terrainPassOf.apply(IrisTerrainPass.GBUFFER_SOLID))) {
                        deletePrograms(programs);
                        programs.clear();
                    }
                }
                for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                    if (!pass.isShadow() && programs.containsKey(pass)) {
                        if (programs.get(pass) != null) reused++;
                        continue;
                    }
                    if (pass.isShadow() && !pipeline.hasShadowPass()) {
                        programs.put(pass, null);
                        continue;
                    }
                    try {
                        var program = createShader(pass, pipeline, terrainPassOf.apply(pass));
                        programs.put(pass, program);
                        if (program != null) created++;
                    } catch (RuntimeException e) {
                        throw ShaderCompileException.wrap(pipeline.getPassInfo(pass).sourceName(), e);
                    }
                }
                if (profile) {
                    Iris.logger.info("[IrisTerrainPrograms] shadow={} created={} reused={} elapsedUs={}",
                        pipeline.hasShadowPass(), created, reused, (System.nanoTime() - start) / 1_000L);
                }
            }
            return programs;
        } catch (RuntimeException | Error failure) {
            ProgramBinaryCache.abortFolderCompile();
            discardPrograms(programs);
            throw failure;
        } finally {
            Iris.endFolderTracking();
        }
    }

    void prepareShaders(WorldRenderingPipeline worldPipeline, CeleritasTerrainPipeline terrain, TerrainRenderPass layout) {
        updateReloadVersion();
        programsPerPipeline.put(worldPipeline, new TerrainPrograms(layout, createShaders(terrain, layout)));
    }

    @Nullable
    public GlProgram<? extends ChunkShaderInterface> getProgramOverride(TerrainRenderPass pass, RenderPassConfiguration<?> configuration) {
        updateReloadVersion();

        final WorldRenderingPipeline worldPipeline = Iris.getPipelineManager().getPipelineNullable();
        if (worldPipeline == null) {
            return null;
        }

        final CeleritasTerrainPipeline celeritasPipeline = worldPipeline.getCeleritasTerrainPipeline();
        final TerrainRenderPass layout = configuration.defaultSolidMaterial().pass;
        TerrainPrograms programs = programsPerPipeline.get(worldPipeline);
        if (programs != null && !programs.matches(layout)) {
            deleteShaders(worldPipeline);
            programs = null;
        }
        if (programs == null) {
            try {
                programs = new TerrainPrograms(layout, createShaders(celeritasPipeline, configuration));
            } catch (ShaderCompileException e) {
                Iris.terrainFailed(e);
                programs = new TerrainPrograms(layout, new EnumMap<>(IrisTerrainPass.class));
            }
            programsPerPipeline.put(worldPipeline, programs);
        }

        final boolean isShadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        if (isShadow) {
            if (celeritasPipeline != null && !celeritasPipeline.hasShadowPass()) {
                throw new IllegalStateException("Shadow program requested, but shader pack has no shadow pass");
            }
        }

        return programs.programs().get(IrisTerrainPass.fromTerrainPass(pass, isShadow));
    }

    private void updateReloadVersion() {
        int version = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
        if (versionCounterForShaderReload != version) {
            deleteShaders();
            versionCounterForShaderReload = version;
        }
    }

    void deleteShaders(WorldRenderingPipeline worldPipeline) {
        final TerrainPrograms programs = programsPerPipeline.remove(worldPipeline);
        if (programs != null) programs.delete();
    }

    public void deleteShaders() {
        programsPerPipeline.values().forEach(TerrainPrograms::delete);
        programsPerPipeline.clear();
    }

    static void deletePrograms(EnumMap<IrisTerrainPass, TerrainProgram> programs) {
        for (TerrainProgram program : programs.values()) {
            if (program != null) program.delete();
        }
    }

    private static void discardPrograms(EnumMap<IrisTerrainPass, TerrainProgram> programs) {
        for (TerrainProgram program : programs.values()) {
            if (program != null) program.discard();
        }
    }
}
