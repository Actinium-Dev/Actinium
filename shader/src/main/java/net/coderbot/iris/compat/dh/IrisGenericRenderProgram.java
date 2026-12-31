package net.coderbot.iris.compat.dh;

import com.google.common.primitives.Ints;
import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.PostProcessingBridge;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.mitchej123.lwjgl.MemoryStack;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderableBoxGroup;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3d;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBox;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBoxGroupShading;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.program.ProgramImages;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.builtin.BuiltinReplacementUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Map;

public class IrisGenericRenderProgram implements IDhApiGenericObjectShaderProgram {
    public final int modelViewUniform;
    public final int modelViewInverseUniform;
    public final int projectionUniform;
    public final int projectionInverseUniform;
    public final int normalMatrix3fUniform;
    private final boolean shadow;
    private final int id;
    private final ProgramUniforms uniforms;
    private final CustomUniforms customUniforms;
    private final ProgramSamplers samplers;
    private final ProgramImages images;
    private final BlendModeOverride blend;
    private final BufferBlendOverride[] bufferBlendOverrides;
    private final Matrix4f tempModel = new Matrix4f();
    private final Matrix4f tempProj = new Matrix4f();
    private final Matrix4f tempMat4 = new Matrix4f();
    private final Matrix3f tempMat3 = new Matrix3f();

    private final int instancedShaderOffsetChunkUniform;
    private final int instancedShaderOffsetSubChunkUniform;
    private final int instancedShaderCameraChunkPosUniform;
    private final int instancedShaderCameraSubChunkPosUniform;
    private final int instancedShaderProjectionModelViewMatrixUniform;
    private final int va;
    private final int uBlockLight;
    private final int uSkyLight;
    private String groupPath;

    private IrisGenericRenderProgram(int id, ProgramUniforms.Builder uniformBuilder, boolean isShadowPass, boolean translucent,
                                     BlendModeOverride override, BufferBlendOverride[] bufferBlendOverrides,
                                     CustomUniforms customUniforms, DeferredWorldRenderingPipeline pipeline, ProgramSource source) {
        shadow = isShadowPass;
        this.id = id;
        this.bufferBlendOverrides = bufferBlendOverrides;

        blend = override;
        ProgramSamplers.Builder samplerBuilder = ProgramSamplers.builder(uniformBuilder.getLinkedUniforms(), IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
        CommonUniforms.addNonDynamicUniforms(uniformBuilder, source.getParent().getPack().getIdMap(), source.getParent().getPackDirectives(), pipeline.getFrameUpdateNotifier());
        CommonUniforms.addDynamicUniforms(uniformBuilder, FogMode.PER_VERTEX,
            () -> phaseForGroup(groupPath, GbufferPrograms.getCurrentPhase()).ordinal());
        customUniforms.assignTo(uniformBuilder);
        BuiltinReplacementUniforms.addBuiltinReplacementUniforms(uniformBuilder);
        ProgramImages.Builder builder = ProgramImages.builder(uniformBuilder.getLinkedUniforms());
        pipeline.addGbufferOrShadowSamplers(samplerBuilder, builder,
            isShadowPass ? pipeline::getFlippedBeforeShadow : () -> translucent ? pipeline.getFlippedAfterTranslucent() : pipeline.getFlippedAfterPrepare(),
            isShadowPass, false, true, false);
        this.uniforms = uniformBuilder.buildUniforms();
        this.customUniforms = customUniforms;
        samplers = samplerBuilder.build();
        images = builder.build();

        projectionUniform = tryGetUniformLocation2("iris_ProjectionMatrix");
        projectionInverseUniform = tryGetUniformLocation2("iris_ProjectionMatrixInverse");
        modelViewUniform = tryGetUniformLocation2("iris_ModelViewMatrix");
        modelViewInverseUniform = tryGetUniformLocation2("iris_ModelViewMatrixInverse");
        normalMatrix3fUniform = tryGetUniformLocation2("iris_NormalMatrix");

        this.instancedShaderOffsetChunkUniform = this.tryGetUniformLocation2("uOffsetChunk");
        this.instancedShaderOffsetSubChunkUniform = this.tryGetUniformLocation2("uOffsetSubChunk");
        this.instancedShaderCameraChunkPosUniform = this.tryGetUniformLocation2("uCameraPosChunk");
        this.instancedShaderCameraSubChunkPosUniform = this.tryGetUniformLocation2("uCameraPosSubChunk");
        this.instancedShaderProjectionModelViewMatrixUniform = this.tryGetUniformLocation2("uProjectionMvm");
        this.uBlockLight = this.tryGetUniformLocation2("uBlockLight");
        this.uSkyLight = this.tryGetUniformLocation2("uSkyLight");
        this.va = DhProgramResources.createVertexArray(1);
    }

    public static IrisGenericRenderProgram createProgram(String name, boolean isShadowPass, boolean translucent, ProgramSource source, CustomUniforms uniforms, DeferredWorldRenderingPipeline pipeline) {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchDHGeneric(source, pipeline.getTextureMap());
        String vertex = transformed.get(PatchShaderType.VERTEX);
        String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
        String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
        String geometry = transformed.get(PatchShaderType.GEOMETRY);
        String fragment = transformed.get(PatchShaderType.FRAGMENT);
        PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_g", vertex, geometry, tessControl, tessEval, fragment);

        List<BufferBlendOverride> bufferOverrides = new ObjectArrayList<>();

        source.getDirectives().getBufferBlendOverrides().forEach(information -> {
            int index = Ints.indexOf(source.getDirectives().getDrawBuffers(), information.getIndex());
            if (index > -1) {
                bufferOverrides.add(new BufferBlendOverride(index, information.getBlendMode()));
            }
        });

        return DhProgramResources.createProgram(source.getName(), name, transformed, uniforms,
            (id, builder) -> new IrisGenericRenderProgram(id, builder, isShadowPass, translucent,
                source.getDirectives().getBlendModeOverride().orElse(null),
                bufferOverrides.toArray(BufferBlendOverride[]::new), uniforms, pipeline, source),
            "vPosition", "iris_color", "aScale", "aTranslateChunk", "aTranslateSubChunk", "aMaterial");
    }


    private static int getChunkPosFromDouble(double value) {
        return (int) Math.floor(value / 16);
    }

    private static float getSubChunkPosFromDouble(double value) {
        double chunkPos = Math.floor(value / 16);
        return (float) (value - chunkPos * 16);
    }

    public int tryGetUniformLocation2(CharSequence name) {
        return GLSMPrograms.glGetUniformLocation(this.id, name);
    }

    public void setUniform(int index, Matrix4f matrix) {
        if (index == -1 || matrix == null) return;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer buffer = stack.callocFloat(16);
            matrix.get(buffer);
            buffer.rewind();

            GLSMPrograms.glUniformMatrix4(index, false, buffer);
        }
    }

    public void setUniform(int index, Matrix3f matrix) {
        if (index == -1) return;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer buffer = stack.callocFloat(9);
            matrix.get(buffer);
            buffer.rewind();

            GLSMPrograms.glUniformMatrix3(index, false, buffer);
        }
    }

    static WorldRenderingPhase phaseForGroup(String path, WorldRenderingPhase current) {
        return "Clouds".equalsIgnoreCase(path) ? WorldRenderingPhase.CLOUDS : current;
    }

    public void bind(DhApiRenderParam renderParam) {
        bindGroup(null);
    }

    // DH draws after fillIndirectUniformData returns, so the stage belongs to this program.
    private void bindGroup(String path) {
        groupPath = path;
        GLSMVertexInput.glBindVertexArray(va);
        GLSMPrograms.glUseProgram(id);
        if (blend != null) blend.apply();

        for (BufferBlendOverride override : bufferBlendOverrides) {
            override.apply();
        }

        if (shadow) {
            tempModel.set(ShadowRenderer.MODELVIEW);
            tempProj.set(ShadowRenderer.PROJECTION);
        } else {
            tempModel.set(Camera.INSTANCE.getModelViewMatrix());
            tempProj.set(DHCompat.getProjection());
        }

        setUniform(modelViewUniform, tempModel);
        setUniform(projectionUniform, tempProj);
        this.setUniform(this.instancedShaderProjectionModelViewMatrixUniform, tempMat4.set(tempProj).mul(tempModel));
        tempModel.invert();
        tempProj.invert();
        setUniform(modelViewInverseUniform, tempModel);
        setUniform(projectionInverseUniform, tempProj);
        setUniform(normalMatrix3fUniform, tempModel.transpose3x3(tempMat3));
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + IrisSamplers.LIGHTMAP_TEXTURE_UNIT);
        DynamicTexture lightmapTexture = PostProcessingBridge.getLightmapTexture(Minecraft.getMinecraft().entityRenderer);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, lightmapTexture.getGlTextureId());

        samplers.update();
        uniforms.update();

        customUniforms.push(this);

        images.update();
    }

    public void unbind() {
        groupPath = null;
        GLSMVertexInput.glBindVertexArray(0);
        GLSMPrograms.glUseProgram(0);
        ProgramUniforms.clearActiveUniforms();
        ProgramSamplers.clearActiveSamplers();
        BlendModeOverride.restore();
    }

    @Override
    public void bindVertexBuffer(int i) {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, i);
        GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0);
    }

    @Override
    public boolean overrideThisFrame() {
        return IrisApi.getInstance().isShaderPackInUse();
    }

    @Override
    public int getId() {
        return id;
    }

    public void free() {
        customUniforms.removePass(this);
        GLSMPrograms.glDeleteProgram(id);
        GLSMVertexInput.glDeleteVertexArrays(va);
    }

    public void fillIndirectUniformData(DhApiRenderParam dhApiRenderParam, DhApiRenderableBoxGroupShading dhApiRenderableBoxGroupShading, IDhApiRenderableBoxGroup boxGroup, DhApiVec3d dhCameraPos) {
        var camPos = Camera.INSTANCE.getPos();
        bindGroup(boxGroup.getResourceLocationPath());
        GLStateManager.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        this.setUniform(this.instancedShaderOffsetChunkUniform,
            getChunkPosFromDouble(boxGroup.getOriginBlockPos().x),
            getChunkPosFromDouble(boxGroup.getOriginBlockPos().y),
            getChunkPosFromDouble(boxGroup.getOriginBlockPos().z)
        );
        this.setUniform(this.instancedShaderOffsetSubChunkUniform,
            getSubChunkPosFromDouble(boxGroup.getOriginBlockPos().x),
            getSubChunkPosFromDouble(boxGroup.getOriginBlockPos().y),
            getSubChunkPosFromDouble(boxGroup.getOriginBlockPos().z)
        );

        this.setUniform(this.instancedShaderCameraChunkPosUniform,
            getChunkPosFromDouble(camPos.x),
            getChunkPosFromDouble(camPos.y),
            getChunkPosFromDouble(camPos.z)
        );
        this.setUniform(this.instancedShaderCameraSubChunkPosUniform,
            getSubChunkPosFromDouble(camPos.x),
            getSubChunkPosFromDouble(camPos.y),
            getSubChunkPosFromDouble(camPos.z)
        );
        this.setUniform(this.uBlockLight,
            boxGroup.getBlockLight());
        this.setUniform(this.uSkyLight,
            boxGroup.getSkyLight());

    }

    @Override
    public void fillSharedDirectUniformData(DhApiRenderParam dhApiRenderParam, DhApiRenderableBoxGroupShading dhApiRenderableBoxGroupShading, IDhApiRenderableBoxGroup iDhApiRenderableBoxGroup, DhApiVec3d dhApiVec3d) {
        throw new IllegalStateException("Only indirect is supported with Iris.");
    }

    @Override
    public void fillDirectUniformData(DhApiRenderParam dhApiRenderParam, IDhApiRenderableBoxGroup iDhApiRenderableBoxGroup, DhApiRenderableBox dhApiRenderableBox, DhApiVec3d dhApiVec3d) {
        throw new IllegalStateException("Only indirect is supported with Iris.");
    }

    private void setUniform(int index, int value) {
        GLSMPrograms.glUniform1i(index, value);
    }

    private void setUniform(int index, float value) {
        GLSMPrograms.glUniform1f(index, value);
    }

    private void setUniform(int index, float x, float y, float z) {
        GLSMPrograms.glUniform3f(index, x, y, z);
    }

    private void setUniform(int index, int x, int y, int z) {
        GLSMPrograms.glUniform3i(index, x, y, z);
    }

}

