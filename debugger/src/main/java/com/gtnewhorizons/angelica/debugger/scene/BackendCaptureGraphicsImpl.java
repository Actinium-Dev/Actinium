package com.gtnewhorizons.angelica.debugger.scene;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

/** Copies GLSM state directly so diagnostic reads do not flush pending rendering state. */
public final class BackendCaptureGraphicsImpl implements CaptureGraphics {
    @Override
    public boolean mark(String label) {
        RenderBackend backend = BackendManager.RENDER_BACKEND;
        if (!backend.hasContextOnThread() || !backend.isOpenGL() || !backend.supportsDebugOutput()) return false;
        backend.debugMessageInsert(GL43.GL_DEBUG_SOURCE_APPLICATION, GL43.GL_DEBUG_TYPE_MARKER, 0,
            GL43.GL_DEBUG_SEVERITY_NOTIFICATION, label);
        return true;
    }

    @Override
    public Map<String, ?> snapshot() {
        RenderBackend backend = BackendManager.RENDER_BACKEND;
        if (!backend.hasContextOnThread()) return Map.of("available", false, "reason", "no_current_context");
        GLContextState context = GLStateManager.ctx();
        Map<String, Object> cached = cached(context);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("available", true);
        result.put("backend", backend.getName());
        result.put("cached", cached);
        result.put("alphaStateSource", "glsm_fixed_function_emulation");
        result.put("resourceIdentityScope", "graphics_context");
        result.put("resourceIdentityAvailable", GLStateManager.getBoundContextToken() != null);
        result.put("cacheEnabled", GLStateManager.isCachingEnabled() && !GLStateManager.BYPASS_CACHE);
        result.put("knownState", Map.of("depthTest", context.depthTest.isStateKnown(),
            "alphaTest", context.alphaTest.isStateKnown(), "cull", context.cullState.isStateKnown(),
            "scissor", context.scissorTest.isStateKnown(), "blend", context.blendMode.isStateKnown(),
            "blendFunc", !context.blendState.isFuncUnknown()));
        result.put("resourceIds", Map.of(
            "program", CaptureResources.reference("program", context.activeProgram),
            "framebufferDraw", CaptureResources.reference("framebuffer", context.drawFramebuffer),
            "framebufferRead", CaptureResources.reference("framebuffer", context.readFramebuffer),
            "textureBinding", CaptureResources.reference("texture", context.textures.getTextureUnitBindings(context.activeTextureUnit.getValue()).getBinding()),
            "vertexArray", CaptureResources.reference("vertex_array", context.boundVAO),
            "arrayBuffer", CaptureResources.reference("buffer", context.boundVBO),
            "elementBuffer", CaptureResources.reference("buffer", context.vaos.boundEBO)));
        result.put("driverQueries", backend.isOpenGL());
        if (!backend.isOpenGL()) return result;
        Map<String, Object> driver = driver(backend);
        result.put("driver", driver);
        List<Map<String, Object>> differences = new ArrayList<>();
        if (GLStateManager.isCachingEnabled() && !GLStateManager.BYPASS_CACHE) {
            for (var field : driver.entrySet()) {
                String name = field.getKey();
                if (!cached.containsKey(name)) continue;
                if (name.equals("depthTest") && !context.depthTest.isStateKnown()) continue;
                if (name.equals("alphaTest") && !context.alphaTest.isStateKnown()) continue;
                if (name.equals("cull") && !context.cullState.isStateKnown()) continue;
                if (name.equals("scissor") && !context.scissorTest.isStateKnown()) continue;
                if (name.equals("blend") && !context.blendMode.isStateKnown()) continue;
                if ((name.startsWith("blendSrc") || name.startsWith("blendDst")) && context.blendState.isFuncUnknown()) continue;
                if (name.equals("program") && context.activeProgram == 0 && context.ffp.isActive()) continue;
                if (name.equals("texture2d") && (context.deferredTexture2D >= 0
                    || context.textures.getTextureUnitBindings(context.activeTextureUnit.getValue()).getTarget() != GL11.GL_TEXTURE_2D
                    || !cached.get("activeTexture").equals(driver.get("activeTexture")))) continue;
                Object expected = cached.get(name);
                if (!expected.equals(field.getValue())) differences.add(Map.of(
                    "field", name, "cached", expected, "driver", field.getValue()));
            }
        }
        result.put("differences", differences);
        result.put("comparison", "cached_vs_driver");
        return result;
    }

    private static Map<String, Object> cached(GLContextState context) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("program", context.activeProgram);
        state.put("framebufferDraw", context.drawFramebuffer);
        state.put("framebufferRead", context.readFramebuffer);
        state.put("vertexArray", context.boundVAO);
        state.put("arrayBuffer", context.boundVBO);
        state.put("elementBuffer", context.vaos.boundEBO);
        int unit = context.activeTextureUnit.getValue();
        state.put("activeTexture", GL13.GL_TEXTURE0 + unit);
        var texture = context.textures.getTextureUnitBindings(unit);
        state.put("textureBinding", texture.getBinding());
        state.put("textureTarget", texture.getTarget());
        if (texture.getTarget() == GL11.GL_TEXTURE_2D) state.put("texture2d", texture.getBinding());
        state.put("deferredTexture2d", context.deferredTexture2D);
        state.put("depthTest", context.depthTest.isEnabled());
        state.put("depthWrite", context.depthState.isMaskEnabled());
        state.put("depthFunc", context.depthState.getFunc());
        state.put("alphaTest", context.alphaTest.isEnabled());
        state.put("alphaFunc", context.alphaState.getFunction());
        state.put("alphaReference", context.alphaState.getReference());
        state.put("cull", context.cullState.isEnabled());
        state.put("cullFace", context.polygonState.getCullFaceMode());
        state.put("scissor", context.scissorTest.isEnabled());
        var scissor = context.scissorState;
        state.put("scissorBox", List.of(scissor.x, scissor.y, scissor.width, scissor.height));
        state.put("blend", context.blendMode.isEnabled());
        state.put("blendSrcRgb", context.blendState.getSrcRgb());
        state.put("blendDstRgb", context.blendState.getDstRgb());
        state.put("blendSrcAlpha", context.blendState.getSrcAlpha());
        state.put("blendDstAlpha", context.blendState.getDstAlpha());
        state.put("blendEquationRgb", context.blendState.getEquationRgb());
        state.put("blendEquationAlpha", context.blendState.getEquationAlpha());
        var viewport = context.viewportState;
        state.put("viewport", List.of(viewport.x, viewport.y, viewport.width, viewport.height));
        var mask = context.colorMask;
        state.put("colorMask", List.of(mask.red, mask.green, mask.blue, mask.alpha));
        return state;
    }

    private static Map<String, Object> driver(RenderBackend backend) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("program", backend.getInteger(GL20.GL_CURRENT_PROGRAM));
        state.put("framebufferDraw", backend.getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        state.put("framebufferRead", backend.getInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        state.put("vertexArray", backend.getInteger(GL30.GL_VERTEX_ARRAY_BINDING));
        state.put("arrayBuffer", backend.getInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        state.put("elementBuffer", backend.getInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
        state.put("activeTexture", backend.getInteger(GL13.GL_ACTIVE_TEXTURE));
        state.put("texture2d", backend.getInteger(GL11.GL_TEXTURE_BINDING_2D));
        state.put("depthTest", backend.getBoolean(GL11.GL_DEPTH_TEST));
        state.put("depthWrite", backend.getBoolean(GL11.GL_DEPTH_WRITEMASK));
        state.put("depthFunc", backend.getInteger(GL11.GL_DEPTH_FUNC));
        state.put("cull", backend.getBoolean(GL11.GL_CULL_FACE));
        state.put("cullFace", backend.getInteger(GL11.GL_CULL_FACE_MODE));
        state.put("scissor", backend.getBoolean(GL11.GL_SCISSOR_TEST));
        state.put("blend", backend.getBoolean(GL11.GL_BLEND));
        state.put("blendSrcRgb", backend.getInteger(GL14.GL_BLEND_SRC_RGB));
        state.put("blendDstRgb", backend.getInteger(GL14.GL_BLEND_DST_RGB));
        state.put("blendSrcAlpha", backend.getInteger(GL14.GL_BLEND_SRC_ALPHA));
        state.put("blendDstAlpha", backend.getInteger(GL14.GL_BLEND_DST_ALPHA));
        state.put("blendEquationRgb", backend.getInteger(GL14.GL_BLEND_EQUATION));
        state.put("blendEquationAlpha", backend.getInteger(GL20.GL_BLEND_EQUATION_ALPHA));
        IntBuffer values = BufferUtils.createIntBuffer(4);
        backend.getInteger(GL11.GL_SCISSOR_BOX, values);
        state.put("scissorBox", List.of(values.get(0), values.get(1), values.get(2), values.get(3)));
        backend.getInteger(GL11.GL_VIEWPORT, values);
        state.put("viewport", List.of(values.get(0), values.get(1), values.get(2), values.get(3)));
        backend.getInteger(GL11.GL_COLOR_WRITEMASK, values);
        state.put("colorMask", List.of(values.get(0) != 0, values.get(1) != 0, values.get(2) != 0, values.get(3) != 0));
        state.put("framebufferStatus", backend.checkFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER));
        return state;
    }
}
