package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Copies SDL pipeline evidence into the selected manual render operation. */
public final class SdlDrawCapture {
    private final ResourceManager resources;

    public SdlDrawCapture(ResourceManager resources) {
        this.resources = resources;
    }

    public void draw(ContextState state, String kind, int mode, int count, int indexType,
                     int first, int baseVertex, int instances) {
        RenderCaptures.event(CaptureEvidence.STATE, "sdl_draw", () -> {
            Map<String, Object> values = snapshot(state);
            values.put("kind", kind);
            values.put("mode", mode);
            values.put("count", count);
            values.put("indexType", indexType);
            values.put("first", first);
            values.put("baseVertex", baseVertex);
            values.put("instances", instances);
            return values;
        }, CaptureStackSite.DETECTION);
    }

    public void indirect(ContextState state, int mode, int type, long offset, int draws, int stride) {
        indirect(state, mode, type, offset, draws, stride, 1);
    }

    public void indirect(ContextState state, int mode, int type, long offset, int draws, int stride, int submissions) {
        RenderCaptures.event(CaptureEvidence.STATE, "sdl_draw_indirect", () -> {
            Map<String, Object> values = snapshot(state);
            values.put("mode", mode);
            values.put("indexType", type);
            values.put("indirectBuffer", state.boundIndirectBuffer);
            values.put("offset", offset);
            values.put("draws", draws);
            values.put("stride", stride);
            values.put("sdlDrawCalls", submissions);
            return values;
        }, CaptureStackSite.DETECTION);
    }

    Map<String, Object> snapshot(ContextState state) {
        PipelineCache pipeline = state.pipeline;
        ContextState.VAOState vao = state.currentVao;
        ShaderManager.ProgramObject program = state.boundProgramObj;
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("source", "sdl_context_state");
        values.put("program", state.boundProgram);
        if (program != null) {
            values.put("ffpUboBinding", program.uniformBlocks.firstBinding());
            values.put("fragmentSamplers", new ArrayList<>(program.fragmentSamplerNames));
            Map<String, Object> inputs = new LinkedHashMap<>();
            for (int index = 0; index < program.vertexInputName.length; index++) {
                if (program.vertexInputName[index] != null) inputs.put(Integer.toString(index), program.vertexInputName[index]);
            }
            values.put("vertexInputs", inputs);
            Map<String, Object> uniforms = new LinkedHashMap<>();
            UniformStaging staging = state.uniformStaging(program);
            if (program.drawParametersOffset >= 0) {
                values.put("drawIdOffset", staging.vsUniformBuf.getInt(program.drawParametersOffset));
                values.put("arrayDraw", staging.vsUniformBuf.getInt(program.drawParametersOffset + Integer.BYTES) != 0);
            }
            for (String name : List.of("u_AlphaRef", "u_MVPMatrix", "u_LightmapTextureMatrix")) {
                int location = program.nameToLocation.getInt(name);
                if (location >= 0 && location < staging.uniformDataBySlot.length) {
                    float[] data = staging.uniformDataBySlot[location];
                    uniforms.put(name, data == null ? null : data.clone());
                }
            }
            values.put("uniforms", uniforms);
        }
        values.put("framebuffer", state.boundFboId);
        values.put("viewport", new float[]{state.viewportX, state.viewportY, state.viewportW, state.viewportH});
        values.put("scissor", Map.of("enabled", state.scissorEnabled,
            "box", new int[]{state.scissorX, state.scissorY, state.scissorW, state.scissorH}));
        values.put("cull", Map.of("enabled", pipeline.cullEnabled, "mode", pipeline.cullFaceMode,
            "front", pipeline.frontFace, "all", pipeline.cullAll));
        values.put("depth", Map.of("enabled", pipeline.depthTestEnabled, "function", pipeline.depthCompareOp,
            "write", pipeline.depthWriteEnabled));
        values.put("blend", Map.of("enabled", pipeline.blendEnabledPerDrawBuffer[0],
            "srcColor", pipeline.srcColorFactors[0], "dstColor", pipeline.dstColorFactors[0],
            "srcAlpha", pipeline.srcAlphaFactors[0], "dstAlpha", pipeline.dstAlphaFactors[0],
            "colorOp", pipeline.colorBlendOps[0], "alphaOp", pipeline.alphaBlendOps[0]));
        values.put("colorMask", pipeline.colorWriteMasks[0]);
        values.put("primitiveType", pipeline.primitiveType);
        values.put("textures", List.of(texture(state, 0), texture(state, 1)));
        List<Map<String, ?>> attributes = new ArrayList<>();
        int enabled = vao.attribEnabledMask;
        while (enabled != 0) {
            int index = Integer.numberOfTrailingZeros(enabled);
            enabled &= enabled - 1;
            int binding = vao.attribBinding[index];
            attributes.add(Map.of("index", index, "size", vao.attribSize[index], "type", vao.attribType[index],
                "normalized", vao.attribNormalized[index], "integer", vao.attribIsInteger[index],
                "stride", vao.attribStride[index], "offset", vao.attribOffset[index],
                "buffer", vao.bindingBuffer[binding], "bufferOffset", vao.bindingOffset[binding]));
        }
        values.put("attributes", attributes);
        values.put("vao", state.boundVAO);
        values.put("enabledMask", vao.attribEnabledMask);
        values.put("shaderInputMask", pipeline.shaderInputMask);
        values.put("elementBuffer", vao.elementBuffer);
        return values;
    }

    private Map<String, Object> texture(ContextState state, int unit) {
        int id = state.boundTexture(unit, GL11.GL_TEXTURE_2D);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("unit", unit);
        values.put("texture", id);
        values.put("ffpEnabled", GLSMTextures.getTextures().getTextureUnitStates(unit).isEnabled());
        if (id != 0) {
            values.put("hasHandle", resources.getTextureHandle(id) != 0);
            ResourceManager.TextureMeta meta = resources.getTextureMeta(id);
            if (meta != null) {
                values.put("width", meta.width());
                values.put("height", meta.height());
                values.put("levels", meta.levels());
                values.put("sdlFormat", meta.sdlFormat());
                values.put("glFormat", meta.glFormat());
            }
        }
        return values;
    }
}
