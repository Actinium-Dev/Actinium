package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureGraphics;
import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import java.nio.FloatBuffer;
import java.util.Collection;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.apache.logging.log4j.Level;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/** Adds shader decisions and uniforms to the selected manual rendering operation. */
public final class RenderStateDiagnosticsImpl implements RenderStateDiagnostics {
    private final CaptureSession capture;
    private final GlStateAccess gl;
    private final CaptureGraphics graphics;
    private final Supplier<MainFramebuffer> mainFramebuffer;
    private final DiagnosticOutput output;
    private final ThreadLocal<String> lastStage = ThreadLocal.withInitial(() -> "startup");

    public RenderStateDiagnosticsImpl(CaptureSession capture, GlStateAccess gl, CaptureGraphics graphics,
                                      Supplier<MainFramebuffer> mainFramebuffer, DiagnosticOutput output) {
        this.capture = Objects.requireNonNull(capture);
        this.gl = Objects.requireNonNull(gl);
        this.graphics = Objects.requireNonNull(graphics);
        this.mainFramebuffer = Objects.requireNonNull(mainFramebuffer);
        this.output = Objects.requireNonNull(output);
    }

    @Override public boolean isEnabled() { return capture.wants(CaptureEvidence.STATE); }
    @Override public void markStage(String stage) { lastStage.set(stage); }

    @Override
    public void checkDrawError(String stage, String source, int drawMode, int vertexFlags, int stride, int vertexCount, String format, int vao, int vbo) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("source", source);
            data.put("drawMode", drawMode);
            data.put("vertexFlags", vertexFlags);
            data.put("stride", stride);
            data.put("vertexCount", vertexCount);
            data.put("format", format);
            data.put("vao", vao);
            data.put("vbo", vbo);
            int error = gl.error();
            if (error == 0) return;
            data.put("error", error);
            reportError("draw_error", data);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logSamplerInitialization(int program, String mode, String name, int location, int assignedUnit) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("program", program);
            data.put("mode", mode);
            data.put("name", name);
            data.put("location", location);
            data.put("assignedUnit", assignedUnit);

            capture.event(CaptureEvidence.STATE, "sampler_initialization", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logSamplerIntercept(int program, String mode, int requestedUnit, boolean override, String... names) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("program", program);
            data.put("mode", mode);
            data.put("requestedUnit", requestedUnit);
            data.put("override", override);
            data.put("names", List.of(names));

            capture.event(CaptureEvidence.STATE, "sampler_intercept", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logPipelineInputs(String stage, String phase, String availability, boolean shadow, boolean mainBound, boolean fullscreen, boolean postChain) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("availability", availability);
            data.put("shadow", shadow);
            data.put("mainBound", mainBound);
            data.put("fullscreen", fullscreen);
            data.put("postChain", postChain);

            capture.event(CaptureEvidence.STATE, "pipeline_inputs", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logProgramSamplerState(String stage, int program, String availability, String phase) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("program", program);
            data.put("availability", availability);
            data.put("phase", phase);
            data.put("samplers", integers(program, "tex", "lightmap", "gaux4", "shadowtex0", "shadowtex1", "shadowcolor0"));
            capture.event(CaptureEvidence.STATE, "program_sampler_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logMinecraftGlError(String message, int error) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", message);
            data.put("error", error);
            if (error == 0) return;
            data.put("lastStage", lastStage.get());
            data.put("mainFramebuffer", mainFramebufferData());
            reportError("game_gl_error", data);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void check(String stage) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            markStage(stage);
            int error = gl.error();
            if (error == 0) return;
            data.put("error", error);
            data.put("mainFramebuffer", mainFramebufferData());
            reportError("gl_checkpoint_error", data);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logCeleritasProgram(String passName, int program, Collection<String> attributes) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("passName", passName);
            data.put("program", program);
            data.put("attributes", attributes);
            data.put("uniformLocations", locations(program, "tex", "lightmap", "colortex0", "gaux4", "shadowtex0", "shadowtex1", "shadowcolor0", "iris_ModelViewMatrix", "iris_ProjectionMatrix", "iris_TextureMatrix", "iris_LightmapTextureMatrix", "iris_NormalMatrix", "u_RegionOffset", "frameMod", "frameCounter", "cameraPosition", "previousCameraPosition", "sunPosition", "moonPosition", "viewWidth", "viewHeight", "pixelSizeX", "pixelSizeY", "worldTime", "gbufferModelView", "gbufferProjection", "gbufferPreviousModelView", "gbufferPreviousProjection"));
            Map<String, Integer> locations = new LinkedHashMap<>();
            for (String attribute : attributes) locations.put(attribute, gl.attributeLocation(program, attribute));
            data.put("attributeLocations", locations);
            capture.event(CaptureEvidence.STATE, "celeritas_program", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logCeleritasTerrainState(String passName, int program, boolean hasAlphaTestOverride, float expectedAlphaReference) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("passName", passName);
            data.put("program", program);
            data.put("hasAlphaTestOverride", hasAlphaTestOverride);
            data.put("expectedAlphaReference", expectedAlphaReference);
            data.put("integerUniforms", integers(program, "tex", "lightmap", "shadowtex0", "shadowtex1", "shadowcolor0", "frameMod", "frameCounter"));
            data.put("floatUniforms", floats(program, "viewWidth", "viewHeight", "pixelSizeX", "pixelSizeY", "iris_currentAlphaTest"));
            data.put("textureMatrix", matrix(program, "iris_TextureMatrix"));
            data.put("lightmapMatrix", matrix(program, "iris_LightmapTextureMatrix"));
            capture.event(CaptureEvidence.STATE, "celeritas_terrain_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logTerrainMaterialSample(String source, int blockId, int renderType, int lightValue, int localX, int localY, int localZ, float u, float v) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("source", source);
            data.put("blockId", blockId);
            data.put("renderType", renderType);
            data.put("lightValue", lightValue);
            data.put("localX", localX);
            data.put("localY", localY);
            data.put("localZ", localZ);
            data.put("u", u);
            data.put("v", v);

            capture.event(CaptureEvidence.STATE, "terrain_material_sample", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logTerrainMidTexSample(int blockId, int localX, int localY, int localZ, float midU, float midV, float[] vertexUs, float[] vertexVs) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("blockId", blockId);
            data.put("localX", localX);
            data.put("localY", localY);
            data.put("localZ", localZ);
            data.put("midU", midU);
            data.put("midV", midV);
            data.put("vertexUs", vertexUs);
            data.put("vertexVs", vertexVs);

            capture.event(CaptureEvidence.STATE, "terrain_mid_tex_sample", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logShadowPassState(String stage, boolean terrain, boolean translucent, boolean entities, boolean player, boolean blockEntities, int visibleChunks, int renderedEntities, int renderedBlockEntities) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("terrain", terrain);
            data.put("translucent", translucent);
            data.put("entities", entities);
            data.put("player", player);
            data.put("blockEntities", blockEntities);
            data.put("visibleChunks", visibleChunks);
            data.put("renderedEntities", renderedEntities);
            data.put("renderedBlockEntities", renderedBlockEntities);

            capture.event(CaptureEvidence.STATE, "shadow_pass_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logShadowTerrainLayer(String stage, String passName, int visibleChunks) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("passName", passName);
            data.put("visibleChunks", visibleChunks);

            capture.event(CaptureEvidence.STATE, "shadow_terrain_layer", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logShadowEntityState(String stage, double cameraX, double cameraY, double cameraZ, double renderPosX, double renderPosY, double renderPosZ, double viewerPosX, double viewerPosY, double viewerPosZ, int entityCount) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("cameraX", cameraX);
            data.put("cameraY", cameraY);
            data.put("cameraZ", cameraZ);
            data.put("renderPosX", renderPosX);
            data.put("renderPosY", renderPosY);
            data.put("renderPosZ", renderPosZ);
            data.put("viewerPosX", viewerPosX);
            data.put("viewerPosY", viewerPosY);
            data.put("viewerPosZ", viewerPosZ);
            data.put("entityCount", entityCount);
            data.put("matrixSource", "glsm");
            data.put("modelviewDepth", gl.integer(GL11.GL_MODELVIEW_STACK_DEPTH));
            data.put("projectionDepth", gl.integer(GL11.GL_PROJECTION_STACK_DEPTH));
            capture.event(CaptureEvidence.STATE, "shadow_entity_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logWorldPassState(String stage, String phase, String subject) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("subject", subject);

            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "world_pass_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logPipelineSkip(String stage, String phase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("shadow", shadow);
            data.put("mainBound", mainBound);
            data.put("renderingWorld", renderingWorld);
            data.put("fullscreen", fullscreen);
            data.put("postChain", postChain);

            capture.event(CaptureEvidence.STATE, "pipeline_skip", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logPassBind(String stage, String phase, int previousProgram, int nextProgram) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("previousProgram", previousProgram);
            data.put("nextProgram", nextProgram);

            capture.event(CaptureEvidence.STATE, "pass_bind", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logPhaseChange(String stage, String previousPhase, String nextPhase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, String inputs) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("previousPhase", previousPhase);
            data.put("nextPhase", nextPhase);
            data.put("shadow", shadow);
            data.put("mainBound", mainBound);
            data.put("renderingWorld", renderingWorld);
            data.put("fullscreen", fullscreen);
            data.put("postChain", postChain);
            data.put("inputs", inputs);

            capture.event(CaptureEvidence.STATE, "phase_change", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logProgramOverrideDecision(String stage, String phase, int oldProgram, int newProgram, int activePassProgram, boolean shouldOverrideShaders, boolean renderingLevel, boolean ownedProgram, boolean unlockedDepthColor, boolean invokedOverride) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("oldProgram", oldProgram);
            data.put("newProgram", newProgram);
            data.put("activePassProgram", activePassProgram);
            data.put("shouldOverrideShaders", shouldOverrideShaders);
            data.put("renderingLevel", renderingLevel);
            data.put("ownedProgram", ownedProgram);
            data.put("unlockedDepthColor", unlockedDepthColor);
            data.put("invokedOverride", invokedOverride);

            capture.event(CaptureEvidence.STATE, "program_override_decision", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logModProgramOverride(String stage, String phase, String inputs, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int previousProgram, int activePassProgram) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("inputs", inputs);
            data.put("shadow", shadow);
            data.put("mainBound", mainBound);
            data.put("renderingWorld", renderingWorld);
            data.put("fullscreen", fullscreen);
            data.put("postChain", postChain);
            data.put("previousProgram", previousProgram);
            data.put("activePassProgram", activePassProgram);

            capture.event(CaptureEvidence.STATE, "mod_program_override", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logPipelineMatch(String stage, String phase, String condition, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int program) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stage", stage);
            data.put("phase", phase);
            data.put("condition", condition);
            data.put("shadow", shadow);
            data.put("mainBound", mainBound);
            data.put("renderingWorld", renderingWorld);
            data.put("fullscreen", fullscreen);
            data.put("postChain", postChain);
            data.put("program", program);

            capture.event(CaptureEvidence.STATE, "pipeline_match", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logFullscreenProgram(String stageName, String sourceName, int program, int[] drawBuffers) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stageName", stageName);
            data.put("sourceName", sourceName);
            data.put("program", program);
            data.put("drawBuffers", drawBuffers);
            data.put("uniformLocations", locations(program, "colortex1", "colortex3", "colortex12", "colortex14", "depthtex1", "dhDepthTex", "dhDepthTex1", "frameMod", "cameraPosition", "previousCameraPosition", "gbufferProjection", "gbufferProjectionInverse", "dhProjection", "dhProjectionInverse", "gbufferModelViewInverse", "gbufferPreviousModelView", "gbufferPreviousProjection", "dhNearPlane", "dhFarPlane", "dhRenderDistance", "pixelSizeX", "pixelSizeY"));
            capture.event(CaptureEvidence.STATE, "fullscreen_program", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logFullscreenPassState(String stageName, String sourceName, int program, int[] drawBuffers, Set<Integer> readsFromAlt, TargetPair history, boolean dhLoaded, boolean dhRendering) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stageName", stageName);
            data.put("sourceName", sourceName);
            data.put("program", program);
            data.put("drawBuffers", drawBuffers);
            data.put("readsFromAlt", readsFromAlt);
            data.put("history", history == null ? null : Map.of("mainTexture", history.mainTexture(), "altTexture", history.altTexture()));
            data.put("dhLoaded", dhLoaded);
            data.put("dhRendering", dhRendering);
            data.put("historyRead", history == null ? -1 : readsFromAlt.contains(3) ? history.altTexture() : history.mainTexture());
            data.put("historyWrite", history == null ? -1 : readsFromAlt.contains(3) ? history.mainTexture() : history.altTexture());
            data.put("integerUniforms", integers(program, "colortex1", "colortex3", "colortex12", "colortex14", "depthtex1", "dhDepthTex", "dhDepthTex1", "frameMod", "dhRenderDistance"));
            data.put("floatUniforms", floats(program, "pixelSizeX", "pixelSizeY", "dhNearPlane", "dhFarPlane"));
            capture.event(CaptureEvidence.STATE, "fullscreen_pass_state", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    private Map<String, ?> mainFramebufferData() {
        MainFramebuffer main = mainFramebuffer.get();
        return Map.of("framebuffer", main.framebuffer(), "texture", main.texture(),
            "width", main.width(), "height", main.height(),
            "displayWidth", main.displayWidth(), "displayHeight", main.displayHeight());
    }

    private void reportError(String type, Map<String, Object> data) {
        output.log(Level.ERROR, "{} {}", null, type, data);
        data.put("state", graphics.snapshot());
        capture.event(CaptureEvidence.STATE, type, data, CaptureStackSite.DETECTION);
    }

    private Map<String, Integer> locations(int program, String... names) {
        Map<String, Integer> values = new LinkedHashMap<>();
        for (String name : names) values.put(name, program > 0 ? gl.uniformLocation(program, name) : -1);
        return values;
    }

    private Map<String, Object> integers(int program, String... names) {
        Map<String, Object> values = new LinkedHashMap<>();
        locations(program, names).forEach((name, location) -> values.put(name,
            location < 0 ? null : gl.uniformInt(program, location)));
        return values;
    }

    private Map<String, Object> floats(int program, String... names) {
        Map<String, Object> values = new LinkedHashMap<>();
        locations(program, names).forEach((name, location) -> values.put(name,
            location < 0 ? null : finite(gl.uniformFloat(program, location))));
        return values;
    }

    private Object matrix(int program, String name) {
        int location = program > 0 ? gl.uniformLocation(program, name) : -1;
        if (location < 0) return null;
        FloatBuffer buffer = BufferUtils.createFloatBuffer(16);
        gl.uniformFloats(program, location, buffer);
        List<Object> values = new ArrayList<>(16);
        for (int i = 0; i < 16; i++) values.add(finite(buffer.get(i)));
        return values;
    }

    private static Object finite(float value) { return Float.isFinite(value) ? value : Float.toString(value); }
}
