package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics;
import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import org.apache.logging.log4j.Level;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class RenderStateDiagnosticsImpl implements RenderStateDiagnostics {
    private final GlStateAccess gl;
    private final BooleanSupplier enabled;
    private final Supplier<MainFramebuffer> mainFramebuffer;
    private final DiagnosticOutput output;
    private final IntBuffer viewport = BufferUtils.createIntBuffer(4);
    private final Map<List<Object>, Long> materialSampleCounts = new ConcurrentHashMap<>();
    private final Map<List<Object>, Long> entityPhaseSampleCounts = new ConcurrentHashMap<>();
    private final Map<List<Object>, Long> samplerInitCounts = new ConcurrentHashMap<>();
    private final Map<List<Object>, Long> glsmEventCounts = new ConcurrentHashMap<>();
    private String lastStage = "startup";

    public RenderStateDiagnosticsImpl(GlStateAccess gl, BooleanSupplier enabled,
                                      Supplier<MainFramebuffer> mainFramebuffer, DiagnosticOutput output) {
        this.gl = Objects.requireNonNull(gl);
        this.enabled = Objects.requireNonNull(enabled);
        this.mainFramebuffer = Objects.requireNonNull(mainFramebuffer);
        this.output = Objects.requireNonNull(output);
    }

    @Override
    public boolean isEnabled() {
        return enabled.getAsBoolean();
    }

    @Override
    public void logDebugInfo(String message, Object... params) {
        if (isEnabled()) {
            output.log(Level.INFO, message, null, params);
        }
    }

    @Override
    public void checkDrawError(String stage, String source, int drawMode, int vertexFlags, int stride, int vertexCount, String format, int vao, int vbo) {
        if (!isEnabled()) {
            return;
        }

        int error = gl.error();
        if (error == 0) {
            return;
        }

        List<Object> label = Arrays.asList("draw-error:", stage, source, error, drawMode, vertexFlags, stride);
        long count = glsmEventCounts.merge(label, 1L, Long::sum);

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);
        output.log(Level.ERROR,
            "draw-error stage={} source={} count={} error={} mode={} flags=0x{} stride={} vertices={} vao={} vbo={} currentVao={} currentVbo={} currentEbo={} program={} fb={} drawBuffer={} readBuffer={} viewport=[{},{},{},{}] format={}", null,
            stage,
            source,
            count,
            error,
            drawMode,
            Integer.toHexString(vertexFlags),
            stride,
            vertexCount,
            vao,
            vbo,
            gl.integer(GL30.GL_VERTEX_ARRAY_BINDING),
            gl.integer(GL15.GL_ARRAY_BUFFER_BINDING),
            gl.integer(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING),
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            gl.integer(GL11.GL_READ_BUFFER),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            format
        );
    }

    @Override
    public void logSamplerInitialization(int program, String mode, String name, int location, int assignedUnit) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("sampler-init:", program, mode, name, assignedUnit);
        long count = samplerInitCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "sampler-init program={} mode={} name={} count={} location={} unit={}",
            program,
            mode,
            name,
            count,
            location,
            assignedUnit
        );
    }

    @Override
    public void logSamplerIntercept(int program, String mode, int requestedUnit, boolean override, String... names) {
        if (!isEnabled()) {
            return;
        }

        String joinedNames = String.join(",", names);
        List<Object> label = Arrays.asList("sampler-intercept:", program, mode, requestedUnit, override, List.copyOf(Arrays.asList(names)));
        long count = samplerInitCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "sampler-intercept program={} mode={} requestedUnit={} override={} count={} names=[{}]",
            program,
            mode,
            requestedUnit,
            override,
            count,
            joinedNames
        );
    }

    @Override
    public void logPipelineInputs(String stage, String phase, String availability, boolean shadow, boolean mainBound, boolean fullscreen, boolean postChain) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("pipeline-inputs:", stage, phase, availability, shadow, mainBound, fullscreen, postChain);
        long count = samplerInitCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "pipeline-inputs stage={} phase={} availability={} count={} shadow={} mainBound={} fullscreen={} postChain={}",
            stage,
            phase,
            availability,
            count,
            shadow,
            mainBound,
            fullscreen,
            postChain
        );
    }

    @Override
    public void logProgramSamplerState(String stage, int program, String availability, String phase) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("program-sampler-state:", stage, program, availability, phase);
        long count = samplerInitCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "program-sampler-state stage={} program={} phase={} availability={} count={} values[tex={}, lightmap={}, gaux4={}, shadowtex0={}, shadowtex1={}, shadowcolor0={}]",
            stage,
            program,
            phase,
            availability,
            count,
            getSamplerUniform(program, "tex"),
            getSamplerUniform(program, "lightmap"),
            getSamplerUniform(program, "gaux4"),
            getSamplerUniform(program, "shadowtex0"),
            getSamplerUniform(program, "shadowtex1"),
            getSamplerUniform(program, "shadowcolor0")
        );
    }

    @Override
    public void markStage(String stage) {
        lastStage = stage;
    }

    @Override
    public void logMinecraftGlError(String message, int error) {
        if (error == 0) {
            return;
        }

        if (!isEnabled()) {
            return;
        }

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        MainFramebuffer main = mainFramebuffer.get();
        int mainFbo = main.framebuffer();
        int mainTex = main.texture();
        int mainWidth = main.width();
        int mainHeight = main.height();

        output.log(Level.ERROR,
            "message={} error={} lastStage={} fb={} readFb={} drawFb={} drawBuffer={} readBuffer={} program={} vao={} viewport=[{},{},{},{}] mainFbo={} mainTex={} mainSize={}x{} display={}x{}", null,
            message,
            error,
            lastStage,
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            gl.integer(GL11.GL_READ_BUFFER),
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_VERTEX_ARRAY_BINDING),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            mainFbo,
            mainTex,
            mainWidth,
            mainHeight,
            main.displayWidth(),
            main.displayHeight()
        );
    }

    @Override
    public void check(String stage) {
        if (!isEnabled()) {
            return;
        }

        markStage(stage);
        int error = gl.error();
        if (error != 0) {
            logGlState(stage, error);
        }
    }

    @Override
    public void logCeleritasProgram(String passName, int program, Collection<String> attributes) {
        if (!isEnabled()) {
            return;
        }

        String attributeLocations = attributes.stream()
            .map(attribute -> attribute + "=" + gl.attributeLocation(program, attribute))
            .collect(Collectors.joining(", "));

        logDebugInfo(
            "celeritas-program pass={} program={} attrs=[{}] uniforms=[tex={}, lightmap={}, colortex0={}, gaux4={}, shadowtex0={}, shadowtex1={}, shadowcolor0={}, iris_ModelViewMatrix={}, iris_ProjectionMatrix={}, iris_TextureMatrix={}, iris_LightmapTextureMatrix={}, iris_NormalMatrix={}, u_RegionOffset={}, frameMod={}, frameCounter={}, cameraPosition={}, previousCameraPosition={}, sunPosition={}, moonPosition={}, viewWidth={}, viewHeight={}, pixelSizeX={}, pixelSizeY={}, worldTime={}, gbufferModelView={}, gbufferProjection={}, gbufferPreviousModelView={}, gbufferPreviousProjection={}]",
            passName,
            program,
            attributeLocations,
            gl.uniformLocation(program, "tex"),
            gl.uniformLocation(program, "lightmap"),
            gl.uniformLocation(program, "colortex0"),
            gl.uniformLocation(program, "gaux4"),
            gl.uniformLocation(program, "shadowtex0"),
            gl.uniformLocation(program, "shadowtex1"),
            gl.uniformLocation(program, "shadowcolor0"),
            gl.uniformLocation(program, "iris_ModelViewMatrix"),
            gl.uniformLocation(program, "iris_ProjectionMatrix"),
            gl.uniformLocation(program, "iris_TextureMatrix"),
            gl.uniformLocation(program, "iris_LightmapTextureMatrix"),
            gl.uniformLocation(program, "iris_NormalMatrix"),
            gl.uniformLocation(program, "u_RegionOffset"),
            gl.uniformLocation(program, "frameMod"),
            gl.uniformLocation(program, "frameCounter"),
            gl.uniformLocation(program, "cameraPosition"),
            gl.uniformLocation(program, "previousCameraPosition"),
            gl.uniformLocation(program, "sunPosition"),
            gl.uniformLocation(program, "moonPosition"),
            gl.uniformLocation(program, "viewWidth"),
            gl.uniformLocation(program, "viewHeight"),
            gl.uniformLocation(program, "pixelSizeX"),
            gl.uniformLocation(program, "pixelSizeY"),
            gl.uniformLocation(program, "worldTime"),
            gl.uniformLocation(program, "gbufferModelView"),
            gl.uniformLocation(program, "gbufferProjection"),
            gl.uniformLocation(program, "gbufferPreviousModelView"),
            gl.uniformLocation(program, "gbufferPreviousProjection")
        );
    }

    @Override
    public void logCeleritasTerrainState(String passName, int program, boolean hasAlphaTestOverride, float expectedAlphaReference) {
        if (!isEnabled()) {
            return;
        }

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        int activeTexture = gl.integer(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0;
        int texSampler = getSamplerUniform(program, "tex");
        int lightmapSampler = getSamplerUniform(program, "lightmap");
        int shadow0Sampler = getSamplerUniform(program, "shadowtex0");
        int shadow1Sampler = getSamplerUniform(program, "shadowtex1");
        int shadowColorSampler = getSamplerUniform(program, "shadowcolor0");
        int texture0 = getBoundTexture2D(0);
        int texture1 = getBoundTexture2D(1);
        int texture2 = getBoundTexture2D(2);
        int texture3 = getBoundTexture2D(3);
        int frameMod = getIntUniform(program, "frameMod");
        int frameCounter = getIntUniform(program, "frameCounter");
        float viewWidth = getFloatUniform(program, "viewWidth");
        float viewHeight = getFloatUniform(program, "viewHeight");
        float pixelSizeX = getFloatUniform(program, "pixelSizeX");
        float pixelSizeY = getFloatUniform(program, "pixelSizeY");
        float actualAlphaTestReference = getFloatUniform(program, "iris_currentAlphaTest");
        String textureMatrix = getMatrixUniform(program, "iris_TextureMatrix");
        String lightmapTextureMatrix = getMatrixUniform(program, "iris_LightmapTextureMatrix");

        logDebugInfo(
            "celeritas-state pass={} program={} currentProgram={} fb={} readFb={} drawFb={} drawBuffer={} readBuffer={} viewport=[{},{},{},{}] activeTex={} samplers[tex={}, lightmap={}, shadow0={}, shadow1={}, shadowColor0={}] textures[0={}, 1={}, 2={}, 3={}] values[frameMod={}, frameCounter={}, viewWidth={}, viewHeight={}, pixelSizeX={}, pixelSizeY={}, hasAlphaTestOverride={}, expectedAlphaReference={}, actualAlphaTestReference={}] matrices[tex={}, lightmap={}]",
            passName,
            program,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            gl.integer(GL11.GL_READ_BUFFER),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            activeTexture,
            texSampler,
            lightmapSampler,
            shadow0Sampler,
            shadow1Sampler,
            shadowColorSampler,
            texture0,
            texture1,
            texture2,
            texture3,
            frameMod,
            frameCounter,
            viewWidth,
            viewHeight,
            pixelSizeX,
            pixelSizeY,
            hasAlphaTestOverride,
            expectedAlphaReference,
            actualAlphaTestReference,
            textureMatrix,
            lightmapTextureMatrix
        );

    }

    @Override
    public void logTerrainMaterialSample(String source, int blockId, int renderType, int lightValue, int localX, int localY, int localZ, float u, float v) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList(source, blockId, renderType);
        long count = materialSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "terrain-material source={} count={} blockId={} renderType={} lightValue={} local=[{},{},{}] uv=[{},{}]",
            source,
            count,
            blockId,
            renderType,
            lightValue,
            localX,
            localY,
            localZ,
            u,
            v
        );
    }

    @Override
    public void logTerrainMidTexSample(
        int blockId,
        int localX,
        int localY,
        int localZ,
        float midU,
        float midV,
        float[] vertexUs,
        float[] vertexVs
    ) {
        if (!isEnabled()) return;
        logDebugInfo(
            "terrain-mid-tex blockId={} local=[{},{},{}] midU={} midV={} vertices=[v0=({},{}), v1=({},{}), v2=({},{}), v3=({},{})]",
            blockId,
            localX,
            localY,
            localZ,
            midU,
            midV,
            vertexUs[0],
            vertexVs[0],
            vertexUs[1],
            vertexVs[1],
            vertexUs[2],
            vertexVs[2],
            vertexUs[3],
            vertexVs[3]
        );
    }

    @Override
    public void logShadowPassState(String stage, boolean terrain, boolean translucent, boolean entities, boolean player, boolean blockEntities, int visibleChunks, int renderedEntities, int renderedBlockEntities) {
        if (!isEnabled()) {
            return;
        }

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        logDebugInfo(
            "shadow-pass stage={} terrain={} translucent={} entities={} player={} blockEntities={} visibleChunks={} renderedEntities={} renderedBlockEntities={} program={} fb={} viewport=[{},{},{},{}]",
            stage,
            terrain,
            translucent,
            entities,
            player,
            blockEntities,
            visibleChunks,
            renderedEntities,
            renderedBlockEntities,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3)
        );
    }

    @Override
    public void logShadowTerrainLayer(String stage, String passName, int visibleChunks) {
        if (!isEnabled()) {
            return;
        }

        logDebugInfo(
            "shadow-terrain-layer stage={} pass={} visibleChunks={} program={} fb={} viewport=[{},{},{},{}]",
            stage,
            passName,
            visibleChunks,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logShadowEntityState(String stage, double cameraX, double cameraY, double cameraZ, double renderPosX, double renderPosY, double renderPosZ, double viewerPosX, double viewerPosY, double viewerPosZ, int entityCount) {
        if (!isEnabled()) {
            return;
        }

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        logDebugInfo(
            "shadow-entity-state stage={} camera=[{},{},{}] renderPos=[{},{},{}] viewerPos=[{},{},{}] entities={} modelviewDepth={} projectionDepth={} fb={} viewport=[{},{},{},{}]",
            stage,
            cameraX,
            cameraY,
            cameraZ,
            renderPosX,
            renderPosY,
            renderPosZ,
            viewerPosX,
            viewerPosY,
            viewerPosZ,
            entityCount,
            gl.integer(GL11.GL_MODELVIEW_STACK_DEPTH),
            gl.integer(GL11.GL_PROJECTION_STACK_DEPTH),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3)
        );
    }

    @Override
    public void logShadowEntityDraw(String entityType, double x, double y, double z, float yaw, float partialTicks) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList(entityType, gl.integer(GL20.GL_CURRENT_PROGRAM));
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "shadow-entity-draw entity={} count={} relative=[{},{},{}] yaw={} partialTicks={} program={} fb={} modelview={} projection={}",
            entityType,
            count,
            x,
            y,
            z,
            yaw,
            partialTicks,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            getMatrixModeMatrix(GL11.GL_MODELVIEW_MATRIX),
            getMatrixModeMatrix(GL11.GL_PROJECTION_MATRIX)
        );
    }

    @Override
    public void logEntityCullSample(String reason, String entityType, int pass) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("entity-cull:", reason, entityType, pass);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "entity-cull reason={} entity={} pass={} count={} program={} fb={} viewport=[{},{},{},{}]",
            reason,
            entityType,
            pass,
            count,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logEntityLoopSummary(String stage, int pass, int gathered, int rendered, int shadowSkipped, int frustumSkipped, int celeritasSkipped, int blockSkipped, boolean irisEntities, String phase) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("entity-loop:", stage, pass, gathered, rendered, shadowSkipped, frustumSkipped, celeritasSkipped, blockSkipped);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "entity-loop stage={} pass={} count={} gathered={} rendered={} skipped[shadow={}, frustum={}, celeritas={}, block={}] irisEntities={} phase={} program={} fb={} viewport=[{},{},{},{}]",
            stage,
            pass,
            count,
            gathered,
            rendered,
            shadowSkipped,
            frustumSkipped,
            celeritasSkipped,
            blockSkipped,
            irisEntities,
            phase,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logEntityPhase(String entityType, String previousPhase, boolean beganEntityPhase, String uniformModelView, String uniformProjection) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList(entityType, previousPhase, beganEntityPhase);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "entity-phase entity={} count={} previousPhase={} beganEntityPhase={} program={} fb={} viewport=[{},{},{},{}] uniforms[modelView={}, projection={}]",
            entityType,
            count,
            previousPhase,
            beganEntityPhase,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight(),
            uniformModelView,
            uniformProjection
        );
    }

    @Override
    public void logEntityRenderCall(String stage, String entityType, String rendererType, String phase, int entityId) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("entity-render:", stage, entityType, rendererType);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "entity-render stage={} entity={} renderer={} phase={} entityId={} count={} program={} fb={} viewport=[{},{},{},{}]",
            stage,
            entityType,
            rendererType,
            phase,
            entityId,
            count,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logWorldPassState(String stage, String phase, String subject) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("world-pass-state:", stage, phase, subject);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        final var blend = GLStateManager.getBlendState();
        final var alpha = GLStateManager.getAlphaState();
        final var depth = GLStateManager.getDepthState();
        final var alphaTest = GLStateManager.getAlphaTest();
        final var colorMask = GLStateManager.getColorMask();

        logDebugInfo(
            "world-pass-state stage={} subject={} phase={} count={} program={} fb={} viewport=[{},{},{},{}] blend[enabled={}, srcRgb={}, dstRgb={}, srcAlpha={}, dstAlpha={}] alphaTest[enabled={}, func={}, ref={}] depth[enabled={}, func={}, mask={}] colorMask=[{},{},{},{}] cullEnabled={}",
            stage,
            subject,
            phase,
            count,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight(),
            blend.isEnabled(),
            blend.getSrcRgb(),
            blend.getDstRgb(),
            blend.getSrcAlpha(),
            blend.getDstAlpha(),
            alphaTest.isEnabled(),
            alpha.getFunction(),
            alpha.getReference(),
            depth.isEnabled(),
            depth.getFunc(),
            gl.bool(GL11.GL_DEPTH_WRITEMASK),
            colorMask.red,
            colorMask.green,
            colorMask.blue,
            colorMask.alpha,
            gl.enabled(GL11.GL_CULL_FACE)
        );
    }

    @Override
    public void logActiveTextureBindings(String stage, String phase, String subject) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("texture-bindings:", stage, phase, subject);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        int program = gl.integer(GL20.GL_CURRENT_PROGRAM);
        int activeTexture = gl.integer(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0;
        int texUnit = getSamplerUniform(program, "tex");
        int lightmapUnit = getSamplerUniform(program, "lightmap");

        logDebugInfo(
            "texture-bindings stage={} subject={} phase={} count={} program={} activeTex={} samplers[tex={}, lightmap={}] textures[0={}, 1={}, 2={}, 3={}]",
            stage,
            subject,
            phase,
            count,
            program,
            activeTexture,
            texUnit,
            lightmapUnit,
            getBoundTexture2D(0),
            getBoundTexture2D(1),
            getBoundTexture2D(2),
            getBoundTexture2D(3)
        );
    }

    @Override
    public void logPipelineSkip(String stage, String phase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("pipeline-skip:", stage, phase, shadow, mainBound, renderingWorld, fullscreen, postChain);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "pipeline-skip stage={} count={} phase={} shadow={} mainBound={} world={} fullscreen={} postChain={} currentProgram={} fb={} viewport=[{},{},{},{}]",
            stage,
            count,
            phase,
            shadow,
            mainBound,
            renderingWorld,
            fullscreen,
            postChain,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logPassBind(String stage, String phase, int previousProgram, int nextProgram) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("pass-bind:", stage, phase, previousProgram, nextProgram);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "pass-bind stage={} count={} phase={} previousProgram={} nextProgram={} currentProgram={} fb={} viewport=[{},{},{},{}]",
            stage,
            count,
            phase,
            previousProgram,
            nextProgram,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logPhaseChange(String stage, String previousPhase, String nextPhase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, String inputs) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("phase-change:", stage, previousPhase, nextPhase, shadow, mainBound, fullscreen, postChain, inputs);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "phase-change stage={} count={} previousPhase={} nextPhase={} inputs={} shadow={} mainBound={} world={} fullscreen={} postChain={} currentProgram={} fb={} viewport=[{},{},{},{}]",
            stage,
            count,
            previousPhase,
            nextPhase,
            inputs,
            shadow,
            mainBound,
            renderingWorld,
            fullscreen,
            postChain,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logProgramOverrideDecision(String stage, String phase, int oldProgram, int newProgram, int activePassProgram, boolean shouldOverrideShaders, boolean renderingLevel, boolean ownedProgram, boolean unlockedDepthColor, boolean invokedOverride) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("program-override:", stage, phase, oldProgram, newProgram, activePassProgram, shouldOverrideShaders, renderingLevel, ownedProgram, unlockedDepthColor, invokedOverride);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "program-override stage={} count={} phase={} oldProgram={} newProgram={} activePassProgram={} shouldOverride={} renderingLevel={} ownedProgram={} unlockedDepthColor={} invokedOverride={} currentProgram={} fb={} viewport=[{},{},{},{}]",
            stage,
            count,
            phase,
            oldProgram,
            newProgram,
            activePassProgram,
            shouldOverrideShaders,
            renderingLevel,
            ownedProgram,
            unlockedDepthColor,
            invokedOverride,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logModProgramOverride(String stage, String phase, String inputs, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int previousProgram, int activePassProgram) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("mod-program-override:", stage, phase, previousProgram, activePassProgram, shadow, mainBound, fullscreen, postChain, inputs);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        logDebugInfo(
            "mod-program-override stage={} count={} phase={} inputs={} previousProgram={} activePassProgram={} shadow={} mainBound={} world={} fullscreen={} postChain={} currentProgram={} fb={} viewport=[{},{},{},{}]",
            stage,
            count,
            phase,
            inputs,
            previousProgram,
            activePassProgram,
            shadow,
            mainBound,
            renderingWorld,
            fullscreen,
            postChain,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight()
        );
    }

    @Override
    public void logCurrentFramebufferAttachments(String stage, String phase, int maxAttachments) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList("fb-attachments:", stage, phase);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        StringBuilder attachments = new StringBuilder();
        for (int i = 0; i < maxAttachments; i++) {
            int objectType = gl.framebufferAttachment(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_COLOR_ATTACHMENT0 + i,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
            );
            int objectName = gl.framebufferAttachment(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_COLOR_ATTACHMENT0 + i,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME
            );
            attachments.append(" att").append(i)
                .append("[type=").append(objectType)
                .append(", tex=").append(objectName)
                .append("]");
        }

        int depthType = gl.framebufferAttachment(
            GL30.GL_FRAMEBUFFER,
            GL30.GL_DEPTH_ATTACHMENT,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
        );
        int depthName = gl.framebufferAttachment(
            GL30.GL_FRAMEBUFFER,
            GL30.GL_DEPTH_ATTACHMENT,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME
        );

        logDebugInfo(
            "fb-attachments stage={} phase={} count={} fb={} drawBuffer={} readBuffer={}{} depth[type={}, tex={}]",
            stage,
            phase,
            count,
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            gl.integer(GL11.GL_READ_BUFFER),
            attachments,
            depthType,
            depthName
        );
    }

    @Override
    public void logPipelineMatch(String stage, String phase, String condition, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int program) {
        if (!isEnabled()) {
            return;
        }

        List<Object> label = Arrays.asList(stage, phase, condition, shadow, mainBound, program);
        long count = entityPhaseSampleCounts.merge(label, 1L, Long::sum);

        final var blend = GLStateManager.getBlendState();

        logDebugInfo(
            "pipeline-match stage={} count={} phase={} condition={} shadow={} mainBound={} world={} fullscreen={} postChain={} program={} currentProgram={} fb={} viewport=[{},{},{},{}] blendEnabled={} blend=[{},{},{},{}]",
            stage,
            count,
            phase,
            condition,
            shadow,
            mainBound,
            renderingWorld,
            fullscreen,
            postChain,
            program,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            currentViewportX(),
            currentViewportY(),
            currentViewportWidth(),
            currentViewportHeight(),
            GLStateManager.getBlendMode().isEnabled(),
            blend.getSrcRgb(),
            blend.getDstRgb(),
            blend.getSrcAlpha(),
            blend.getDstAlpha()
        );
    }

    @Override
    public void logFullscreenProgram(String stageName, String sourceName, int program, int[] drawBuffers) {
        if (!isEnabled()) {
            return;
        }

        logDebugInfo(
            "fullscreen-program stage={} source={} program={} drawBuffers={} uniforms=[colortex1={}, colortex3={}, colortex12={}, colortex14={}, depthtex1={}, dhDepthTex={}, dhDepthTex1={}, frameMod={}, cameraPosition={}, previousCameraPosition={}, gbufferProjection={}, gbufferProjectionInverse={}, dhProjection={}, dhProjectionInverse={}, gbufferModelViewInverse={}, gbufferPreviousModelView={}, gbufferPreviousProjection={}, dhNearPlane={}, dhFarPlane={}, dhRenderDistance={}, pixelSizeX={}, pixelSizeY={}]",
            stageName,
            sourceName,
            program,
            Arrays.toString(drawBuffers),
            gl.uniformLocation(program, "colortex1"),
            gl.uniformLocation(program, "colortex3"),
            gl.uniformLocation(program, "colortex12"),
            gl.uniformLocation(program, "colortex14"),
            gl.uniformLocation(program, "depthtex1"),
            gl.uniformLocation(program, "dhDepthTex"),
            gl.uniformLocation(program, "dhDepthTex1"),
            gl.uniformLocation(program, "frameMod"),
            gl.uniformLocation(program, "cameraPosition"),
            gl.uniformLocation(program, "previousCameraPosition"),
            gl.uniformLocation(program, "gbufferProjection"),
            gl.uniformLocation(program, "gbufferProjectionInverse"),
            gl.uniformLocation(program, "dhProjection"),
            gl.uniformLocation(program, "dhProjectionInverse"),
            gl.uniformLocation(program, "gbufferModelViewInverse"),
            gl.uniformLocation(program, "gbufferPreviousModelView"),
            gl.uniformLocation(program, "gbufferPreviousProjection"),
            gl.uniformLocation(program, "dhNearPlane"),
            gl.uniformLocation(program, "dhFarPlane"),
            gl.uniformLocation(program, "dhRenderDistance"),
            gl.uniformLocation(program, "pixelSizeX"),
            gl.uniformLocation(program, "pixelSizeY")
        );
    }

    @Override
    public void logFullscreenPassState(String stageName, String sourceName, int program, int[] drawBuffers, Set<Integer> readsFromAlt, TargetPair history, boolean dhLoaded, boolean dhRendering) {
        if (!isEnabled()) {
            return;
        }

        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        int historyRead = history == null ? -1 : (readsFromAlt.contains(3) ? history.altTexture() : history.mainTexture());
        int historyWrite = history == null ? -1 : (readsFromAlt.contains(3) ? history.mainTexture() : history.altTexture());

        logDebugInfo(
            "fullscreen-state stage={} source={} program={} currentProgram={} drawBuffers={} readsFromAlt={} fb={} drawBuffer={} viewport=[{},{},{},{}] colortex3[main={}, alt={}, sampled={}, written={}] samplers[colortex1={}, colortex3={}, colortex12={}, colortex14={}, depthtex1={}, dhDepthTex={}, dhDepthTex1={}] values[frameMod={}, pixelSizeX={}, pixelSizeY={}, dhNearPlane={}, dhFarPlane={}, dhRenderDistance={}] dhState[loaded={}, renderingEnabled={}]",
            stageName,
            sourceName,
            program,
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            Arrays.toString(drawBuffers),
            readsFromAlt,
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            history == null ? -1 : history.mainTexture(),
            history == null ? -1 : history.altTexture(),
            historyRead,
            historyWrite,
            getSamplerUniform(program, "colortex1"),
            getSamplerUniform(program, "colortex3"),
            getSamplerUniform(program, "colortex12"),
            getSamplerUniform(program, "colortex14"),
            getSamplerUniform(program, "depthtex1"),
            getSamplerUniform(program, "dhDepthTex"),
            getSamplerUniform(program, "dhDepthTex1"),
            getIntUniform(program, "frameMod"),
            getFloatUniform(program, "pixelSizeX"),
            getFloatUniform(program, "pixelSizeY"),
            getFloatUniform(program, "dhNearPlane"),
            getFloatUniform(program, "dhFarPlane"),
            getIntUniform(program, "dhRenderDistance"),
            dhLoaded,
            dhRendering
        );
    }

    private int currentViewportX() {
        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);
        return viewport.get(0);
    }

    private int currentViewportY() {
        return viewport.get(1);
    }

    private int currentViewportWidth() {
        return viewport.get(2);
    }

    private int currentViewportHeight() {
        return viewport.get(3);
    }

    private int getSamplerUniform(int program, String name) {
        if (program <= 0) {
            return -1;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1;
        }

        return gl.uniformInt(program, location);
    }

    private int getIntUniform(int program, String name) {
        if (program <= 0) {
            return -1;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1;
        }

        return gl.uniformInt(program, location);
    }

    private float getFloatUniform(int program, String name) {
        if (program <= 0) {
            return -1.0F;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1.0F;
        }

        return gl.uniformFloat(program, location);
    }

    private String getMatrixUniform(int program, String name) {
        if (program <= 0) {
            return "missing";
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return "missing";
        }

        FloatBuffer values = BufferUtils.createFloatBuffer(16);
        gl.uniformFloats(program, location, values);
        return String.format(
            Locale.ROOT,
            "[%.6f,%.6f,%.6f,%.6f|%.6f,%.6f,%.6f,%.6f|%.6f,%.6f,%.6f,%.6f|%.6f,%.6f,%.6f,%.6f]",
            values.get(0),
            values.get(1),
            values.get(2),
            values.get(3),
            values.get(4),
            values.get(5),
            values.get(6),
            values.get(7),
            values.get(8),
            values.get(9),
            values.get(10),
            values.get(11),
            values.get(12),
            values.get(13),
            values.get(14),
            values.get(15)
        );
    }

    private String getMatrixModeMatrix(int pname) {
        FloatBuffer values = BufferUtils.createFloatBuffer(16);
        gl.floats(pname, values);
        return String.format(
            Locale.ROOT,
            "[%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f]",
            values.get(0),
            values.get(1),
            values.get(2),
            values.get(3),
            values.get(4),
            values.get(5),
            values.get(6),
            values.get(7),
            values.get(8),
            values.get(9),
            values.get(10),
            values.get(11),
            values.get(12),
            values.get(13),
            values.get(14),
            values.get(15)
        );
    }

    private int getBoundTexture2D(int unit) {
        int previous = gl.integer(GL13.GL_ACTIVE_TEXTURE);
        try {
            gl.activeTexture(GL13.GL_TEXTURE0 + unit);
            return gl.integer(GL11.GL_TEXTURE_BINDING_2D);
        } finally {
            gl.activeTexture(previous);
        }
    }

    private void logGlState(String stage, int error) {
        viewport.clear();
        gl.integers(GL11.GL_VIEWPORT, viewport);

        MainFramebuffer main = mainFramebuffer.get();
        int mainFbo = main.framebuffer();
        int mainTex = main.texture();
        int mainWidth = main.width();
        int mainHeight = main.height();

        output.log(Level.ERROR,
            "checkpoint={} error={} fb={} readFb={} drawFb={} drawBuffer={} readBuffer={} program={} vao={} viewport=[{},{},{},{}] mainFbo={} mainTex={} mainSize={}x{} display={}x{}", null,
            stage,
            error,
            gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING),
            gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            gl.integer(GL11.GL_DRAW_BUFFER),
            gl.integer(GL11.GL_READ_BUFFER),
            gl.integer(GL20.GL_CURRENT_PROGRAM),
            gl.integer(GL30.GL_VERTEX_ARRAY_BINDING),
            viewport.get(0),
            viewport.get(1),
            viewport.get(2),
            viewport.get(3),
            mainFbo,
            mainTex,
            mainWidth,
            mainHeight,
            main.displayWidth(),
            main.displayHeight()
        );
    }
}
