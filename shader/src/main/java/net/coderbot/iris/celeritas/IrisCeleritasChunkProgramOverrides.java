package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.ShaderTransformer;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.KHRDebug;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

public class IrisCeleritasChunkProgramOverrides {
    // Programs embed per-pipeline state (custom uniforms, pass info), so each world pipeline gets
    // its own cached program set. Portal-style mods (BetterPortals) alternate dimensions within a
    // frame; rebuilding on every switch would stall the render loop.
    private final Reference2ObjectOpenHashMap<WorldRenderingPipeline, TerrainPrograms> programsPerPipeline = new Reference2ObjectOpenHashMap<>();
    private int versionCounterForShaderReload = -1;

    private record TerrainPrograms(TerrainRenderPass layout, EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> programs) {
        boolean matches(TerrainRenderPass pass) {
            return layout.vertexType() == pass.vertexType() && layout.primitiveType() == pass.primitiveType()
                    && layout.vertexFetchMode() == pass.vertexFetchMode();
        }

        void delete() {
            deletePrograms(programs);
        }
    }

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(String vertex, @Nullable String geometry, String fragment,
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
        if (geometry != null) key.stage(ShaderType.GEOM.id, geometry);
        key.stage(ShaderType.FRAGMENT.id, fragment);
        return key;
    }

    private static final class SavedProgram extends GlProgram<IrisCeleritasChunkShaderInterface> {
        SavedProgram(int program, Function<ShaderBindingContext, IrisCeleritasChunkShaderInterface> factory) {
            super(program, factory);
        }
    }

    @Nullable
    private GlProgram<IrisCeleritasChunkShaderInterface> createShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, TerrainRenderPass terrainPass) {
        final CeleritasTerrainPipeline.PassInfo passInfo = pipeline.getPassInfo(pass);
        final String vertex = passInfo.sources().get(PatchShaderType.VERTEX).orElse(null);
        final String geometry = passInfo.sources().get(PatchShaderType.GEOMETRY).orElse(null);
        final String fragment = passInfo.sources().get(PatchShaderType.FRAGMENT).orElse(null);
        if (vertex == null || fragment == null) return null;

        final ChunkVertexType vertexType = terrainPass.vertexType();
        final String vertexSource = ShaderTransformer.useTerrainVertexPulling(vertex, terrainPass);
        final String name = "iris:celeritas-chunk-" + pass.getName();
        final BlendModeOverride blendOverride = passInfo.blendModeOverride();
        final List<BufferBlendOverride> bufferOverrides = passInfo.bufferBlendOverrides();
        final Function<ShaderBindingContext, IrisCeleritasChunkShaderInterface> factory = context -> {
            IrisGlDebug.logCeleritasProgram(pass.getName(), ((GlObject) context).handle(), vertexType.getVertexFormat().getAttributes());
            return new IrisCeleritasChunkShaderInterface(((GlObject) context).handle(), context, pipeline, pass.isShadow(), passInfo.alphaTestOverride(), passInfo.alphaReference(), blendOverride, bufferOverrides, pipeline.getCustomUniforms());
        };

        final ProgramBinaryCache.Key cacheKey = cacheKey(vertexSource, geometry, fragment, terrainPass);
        if (cacheKey != null) {
            final int saved = ProgramBinaryCache.load(cacheKey);
            if (saved != 0) {
                try {
                    GLDebug.nameObject(KHRDebug.GL_PROGRAM, saved, name);
                    return new SavedProgram(saved, factory);
                } catch (RuntimeException | Error failure) {
                    GLSMPrograms.glDeleteProgram(saved);
                    throw failure;
                }
            }
        }

        final String sourceName = "iris:celeritas-terrain-" + pass.name().toLowerCase(Locale.ROOT);
        GlShader vertShader = null;
        GlShader geomShader = null;
        GlShader fragShader = null;
        try {
            vertShader = new GlShader(ShaderType.VERTEX, sourceName + ".vsh", vertexSource);
            geomShader = geometry == null ? null : new GlShader(ShaderType.GEOM, sourceName + ".gsh", geometry);
            fragShader = new GlShader(ShaderType.FRAGMENT, sourceName + ".fsh", fragment);
            final GlProgram.Builder builder = GlProgram.builder(name);

            builder.attachShader(vertShader);
            if (geomShader != null) {
                builder.attachShader(geomShader);
            }
            builder.attachShader(fragShader);

            if (!terrainPass.vertexFetchMode().isPulled()) {
                int attrIndex = 0;
                for (var attr : vertexType.getVertexFormat().getAttributes()) {
                    builder.bindAttribute(attr.getName(), attrIndex++);
                }
            }

            final GlProgram<IrisCeleritasChunkShaderInterface> program = builder.link(factory);
            if (cacheKey != null) {
                ProgramBinaryCache.save(cacheKey, program.handle());
            }
            return program;
        } finally {
            if (vertShader != null) vertShader.delete();
            if (geomShader != null) geomShader.delete();
            if (fragShader != null) fragShader.delete();
        }
    }

    /**
     * Create shaders for all Iris terrain passes of one pipeline.
     */
    EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> createShaders(CeleritasTerrainPipeline pipeline, RenderPassConfiguration<?> configuration) {
        return createShaders(pipeline, pass -> pass.toTerrainPass(configuration));
    }

    EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> createShaders(CeleritasTerrainPipeline pipeline, TerrainRenderPass terrainPass) {
        return createShaders(pipeline, pass -> terrainPass);
    }

    private EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> createShaders(CeleritasTerrainPipeline pipeline,
                                                                                                 Function<IrisTerrainPass, TerrainRenderPass> terrainPassOf) {
        final EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> programs = new EnumMap<>(IrisTerrainPass.class);
        Iris.beginFolderTracking(Iris.getCurrentDimensionName());
        try {
            if (pipeline != null) {
                for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                    if (pass.isShadow() && !pipeline.hasShadowPass()) {
                        programs.put(pass, null);
                        continue;
                    }
                    programs.put(pass, createShader(pass, pipeline, terrainPassOf.apply(pass)));
                }
            }
            return programs;
        } catch (RuntimeException | Error failure) {
            deletePrograms(programs);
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
            programs = new TerrainPrograms(layout, createShaders(celeritasPipeline, configuration));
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

    static void deletePrograms(EnumMap<IrisTerrainPass, GlProgram<IrisCeleritasChunkShaderInterface>> programs) {
        for (GlProgram<IrisCeleritasChunkShaderInterface> program : programs.values()) {
            if (program != null) {
                program.getInterface().deleteUniformBindings();
                program.delete();
            }
        }
    }
}
