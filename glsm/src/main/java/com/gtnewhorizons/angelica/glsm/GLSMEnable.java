package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableAlphaTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableBlend;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableColorMaterial;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableCull;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableDepthTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableFog;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableLight;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableLighting;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableRescaleNormal;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableScissorTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.disableTexture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableAlphaTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableBlend;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableColorMaterial;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableCull;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableDepthTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableFog;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableLight;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableLighting;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableRescaleNormal;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableScissorTest;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.enableTexture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.shouldBypassCache;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMEnable {

    private GLSMEnable() {}

    public static void glEnable(int cap) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(cap);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ClipPlaneBooleanState.isClipPlane(cap)) {
            ctx().clipPlaneStates[cap - GL11.GL_CLIP_PLANE0].enable();
            return;
        }

        switch (cap) {
            case GL30.GL_FRAMEBUFFER_SRGB -> ctx().framebufferSrgbState.enable();
            case GL30.GL_RASTERIZER_DISCARD -> ctx().rasterizerDiscard.enable();
            case GL32.GL_DEPTH_CLAMP -> ctx().depthClampState.enable();
            case GL32.GL_PROGRAM_POINT_SIZE -> ctx().programPointSizeState.enable();
            case GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS -> ctx().cubeMapSeamlessState.enable();
            case GL11.GL_ALPHA_TEST -> enableAlphaTest();
            case GL11.GL_AUTO_NORMAL -> ctx().autoNormalState.enable();
            case GL11.GL_BLEND -> enableBlend();
            case GL11.GL_COLOR_MATERIAL -> enableColorMaterial();
            case GL11.GL_COLOR_LOGIC_OP -> ctx().colorLogicOpState.enable();
            case GL14.GL_COLOR_SUM -> ctx().colorSumState.enable();
            case GL11.GL_CULL_FACE -> enableCull();
            case GL11.GL_DEPTH_TEST -> enableDepthTest();
            case GL11.GL_DITHER -> ctx().ditherState.enable();
            case GL11.GL_FOG -> enableFog();
            case GL11.GL_INDEX_LOGIC_OP -> ctx().indexLogicOpState.enable();
            case GL11.GL_LIGHTING -> enableLighting();
            case GL11.GL_LIGHT0 -> enableLight(0);
            case GL11.GL_LIGHT1 -> enableLight(1);
            case GL11.GL_LIGHT2 -> enableLight(2);
            case GL11.GL_LIGHT3 -> enableLight(3);
            case GL11.GL_LIGHT4 -> enableLight(4);
            case GL11.GL_LIGHT5 -> enableLight(5);
            case GL11.GL_LIGHT6 -> enableLight(6);
            case GL11.GL_LIGHT7 -> enableLight(7);
            case GL11.GL_LINE_SMOOTH -> ctx().lineSmoothState.enable();
            case GL11.GL_LINE_STIPPLE -> ctx().lineStippleState.enable();
            case GL31.GL_PRIMITIVE_RESTART -> ctx().primitiveRestartState.enable();
            case GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX -> ctx().primitiveRestartFixedIndexState.enable();
            case GL11.GL_MAP1_COLOR_4 -> ctx().map1Color4State.enable();
            case GL11.GL_MAP1_INDEX -> ctx().map1IndexState.enable();
            case GL11.GL_MAP1_NORMAL -> ctx().map1NormalState.enable();
            case GL11.GL_MAP1_TEXTURE_COORD_1 -> ctx().map1TextureCoord1State.enable();
            case GL11.GL_MAP1_TEXTURE_COORD_2 -> ctx().map1TextureCoord2State.enable();
            case GL11.GL_MAP1_TEXTURE_COORD_3 -> ctx().map1TextureCoord3State.enable();
            case GL11.GL_MAP1_TEXTURE_COORD_4 -> ctx().map1TextureCoord4State.enable();
            case GL11.GL_MAP1_VERTEX_3 -> ctx().map1Vertex3State.enable();
            case GL11.GL_MAP1_VERTEX_4 -> ctx().map1Vertex4State.enable();
            case GL11.GL_MAP2_COLOR_4 -> ctx().map2Color4State.enable();
            case GL11.GL_MAP2_INDEX -> ctx().map2IndexState.enable();
            case GL11.GL_MAP2_NORMAL -> ctx().map2NormalState.enable();
            case GL11.GL_MAP2_TEXTURE_COORD_1 -> ctx().map2TextureCoord1State.enable();
            case GL11.GL_MAP2_TEXTURE_COORD_2 -> ctx().map2TextureCoord2State.enable();
            case GL11.GL_MAP2_TEXTURE_COORD_3 -> ctx().map2TextureCoord3State.enable();
            case GL11.GL_MAP2_TEXTURE_COORD_4 -> ctx().map2TextureCoord4State.enable();
            case GL11.GL_MAP2_VERTEX_3 -> ctx().map2Vertex3State.enable();
            case GL11.GL_MAP2_VERTEX_4 -> ctx().map2Vertex4State.enable();
            case GL13.GL_MULTISAMPLE -> ctx().multisampleState.enable();
            case GL11.GL_NORMALIZE -> ctx().normalizeState.enable();
            case GL11.GL_POINT_SMOOTH -> ctx().pointSmoothState.enable();
            case GL11.GL_POLYGON_OFFSET_POINT -> ctx().polygonOffsetPointState.enable();
            case GL11.GL_POLYGON_OFFSET_LINE -> ctx().polygonOffsetLineState.enable();
            case GL11.GL_POLYGON_OFFSET_FILL -> ctx().polygonOffsetFillState.enable();
            case GL11.GL_POLYGON_SMOOTH -> ctx().polygonSmoothState.enable();
            case GL11.GL_POLYGON_STIPPLE -> ctx().polygonStippleState.enable();
            case GL12.GL_RESCALE_NORMAL -> enableRescaleNormal();
            case GL13.GL_SAMPLE_ALPHA_TO_COVERAGE -> ctx().sampleAlphaToCoverageState.enable();
            case GL13.GL_SAMPLE_ALPHA_TO_ONE -> ctx().sampleAlphaToOneState.enable();
            case GL13.GL_SAMPLE_COVERAGE -> ctx().sampleCoverageState.enable();
            case GL11.GL_SCISSOR_TEST -> enableScissorTest();
            case GL11.GL_STENCIL_TEST -> ctx().stencilTest.enable();
            case GL11.GL_TEXTURE_1D -> ctx().textures.getTexture1DStates(ctx().activeTextureUnit.getValue()).enable();
            case GL11.GL_TEXTURE_2D -> enableTexture();
            case GL12.GL_TEXTURE_3D -> ctx().textures.getTexture3DStates(ctx().activeTextureUnit.getValue()).enable();
            case GL13.GL_TEXTURE_CUBE_MAP -> ctx().textures.getTextureCubeMapStates(ctx().activeTextureUnit.getValue()).enable();
            case GL20.GL_POINT_SPRITE -> ctx().pointSpriteState.enable();
            case GL20.GL_VERTEX_PROGRAM_TWO_SIDE -> ctx().vertexProgramTwoSideState.enable();
            case GL11.GL_TEXTURE_GEN_S -> ctx().textures.getTexGenSStates(ctx().activeTextureUnit.getValue()).enable();
            case GL11.GL_TEXTURE_GEN_T -> ctx().textures.getTexGenTStates(ctx().activeTextureUnit.getValue()).enable();
            case GL11.GL_TEXTURE_GEN_R -> ctx().textures.getTexGenRStates(ctx().activeTextureUnit.getValue()).enable();
            case GL11.GL_TEXTURE_GEN_Q -> ctx().textures.getTexGenQStates(ctx().activeTextureUnit.getValue()).enable();
            default -> {
                ctx().exitCapture.reject();
                RENDER_BACKEND.enable(cap);
            }
        }
    }

    public static void glDisable(int cap) {
        final RecordMode mode = DisplayListManager.getRecordMode();        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(cap);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ClipPlaneBooleanState.isClipPlane(cap)) {
            ctx().clipPlaneStates[cap - GL11.GL_CLIP_PLANE0].disable();
            return;
        }

        switch (cap) {
            case GL30.GL_FRAMEBUFFER_SRGB -> ctx().framebufferSrgbState.disable();
            case GL30.GL_RASTERIZER_DISCARD -> ctx().rasterizerDiscard.disable();
            case GL32.GL_DEPTH_CLAMP -> ctx().depthClampState.disable();
            case GL32.GL_PROGRAM_POINT_SIZE -> ctx().programPointSizeState.disable();
            case GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS -> ctx().cubeMapSeamlessState.disable();
            case GL11.GL_ALPHA_TEST -> disableAlphaTest();
            case GL11.GL_AUTO_NORMAL -> ctx().autoNormalState.disable();
            case GL11.GL_BLEND -> disableBlend();
            case GL11.GL_COLOR_MATERIAL -> disableColorMaterial();
            case GL11.GL_COLOR_LOGIC_OP -> ctx().colorLogicOpState.disable();
            case GL14.GL_COLOR_SUM -> ctx().colorSumState.disable();
            case GL11.GL_CULL_FACE -> disableCull();
            case GL11.GL_DEPTH_TEST -> disableDepthTest();
            case GL11.GL_DITHER -> ctx().ditherState.disable();
            case GL11.GL_FOG -> disableFog();
            case GL11.GL_INDEX_LOGIC_OP -> ctx().indexLogicOpState.disable();
            case GL11.GL_LIGHTING -> disableLighting();
            case GL11.GL_LIGHT0 -> disableLight(0);
            case GL11.GL_LIGHT1 -> disableLight(1);
            case GL11.GL_LIGHT2 -> disableLight(2);
            case GL11.GL_LIGHT3 -> disableLight(3);
            case GL11.GL_LIGHT4 -> disableLight(4);
            case GL11.GL_LIGHT5 -> disableLight(5);
            case GL11.GL_LIGHT6 -> disableLight(6);
            case GL11.GL_LIGHT7 -> disableLight(7);
            case GL11.GL_LINE_SMOOTH -> ctx().lineSmoothState.disable();
            case GL11.GL_LINE_STIPPLE -> ctx().lineStippleState.disable();
            case GL31.GL_PRIMITIVE_RESTART -> ctx().primitiveRestartState.disable();
            case GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX -> ctx().primitiveRestartFixedIndexState.disable();
            case GL11.GL_MAP1_COLOR_4 -> ctx().map1Color4State.disable();
            case GL11.GL_MAP1_INDEX -> ctx().map1IndexState.disable();
            case GL11.GL_MAP1_NORMAL -> ctx().map1NormalState.disable();
            case GL11.GL_MAP1_TEXTURE_COORD_1 -> ctx().map1TextureCoord1State.disable();
            case GL11.GL_MAP1_TEXTURE_COORD_2 -> ctx().map1TextureCoord2State.disable();
            case GL11.GL_MAP1_TEXTURE_COORD_3 -> ctx().map1TextureCoord3State.disable();
            case GL11.GL_MAP1_TEXTURE_COORD_4 -> ctx().map1TextureCoord4State.disable();
            case GL11.GL_MAP1_VERTEX_3 -> ctx().map1Vertex3State.disable();
            case GL11.GL_MAP1_VERTEX_4 -> ctx().map1Vertex4State.disable();
            case GL11.GL_MAP2_COLOR_4 -> ctx().map2Color4State.disable();
            case GL11.GL_MAP2_INDEX -> ctx().map2IndexState.disable();
            case GL11.GL_MAP2_NORMAL -> ctx().map2NormalState.disable();
            case GL11.GL_MAP2_TEXTURE_COORD_1 -> ctx().map2TextureCoord1State.disable();
            case GL11.GL_MAP2_TEXTURE_COORD_2 -> ctx().map2TextureCoord2State.disable();
            case GL11.GL_MAP2_TEXTURE_COORD_3 -> ctx().map2TextureCoord3State.disable();
            case GL11.GL_MAP2_TEXTURE_COORD_4 -> ctx().map2TextureCoord4State.disable();
            case GL11.GL_MAP2_VERTEX_3 -> ctx().map2Vertex3State.disable();
            case GL11.GL_MAP2_VERTEX_4 -> ctx().map2Vertex4State.disable();
            case GL13.GL_MULTISAMPLE -> ctx().multisampleState.disable();
            case GL11.GL_NORMALIZE -> ctx().normalizeState.disable();
            case GL11.GL_POINT_SMOOTH -> ctx().pointSmoothState.disable();
            case GL11.GL_POLYGON_OFFSET_POINT -> ctx().polygonOffsetPointState.disable();
            case GL11.GL_POLYGON_OFFSET_LINE -> ctx().polygonOffsetLineState.disable();
            case GL11.GL_POLYGON_OFFSET_FILL -> ctx().polygonOffsetFillState.disable();
            case GL11.GL_POLYGON_SMOOTH -> ctx().polygonSmoothState.disable();
            case GL11.GL_POLYGON_STIPPLE -> ctx().polygonStippleState.disable();
            case GL12.GL_RESCALE_NORMAL -> disableRescaleNormal();
            case GL13.GL_SAMPLE_ALPHA_TO_COVERAGE -> ctx().sampleAlphaToCoverageState.disable();
            case GL13.GL_SAMPLE_ALPHA_TO_ONE -> ctx().sampleAlphaToOneState.disable();
            case GL13.GL_SAMPLE_COVERAGE -> ctx().sampleCoverageState.disable();
            case GL11.GL_SCISSOR_TEST -> disableScissorTest();
            case GL11.GL_STENCIL_TEST -> ctx().stencilTest.disable();
            case GL11.GL_TEXTURE_1D -> ctx().textures.getTexture1DStates(ctx().activeTextureUnit.getValue()).disable();
            case GL11.GL_TEXTURE_2D -> disableTexture();
            case GL12.GL_TEXTURE_3D -> ctx().textures.getTexture3DStates(ctx().activeTextureUnit.getValue()).disable();
            case GL13.GL_TEXTURE_CUBE_MAP -> ctx().textures.getTextureCubeMapStates(ctx().activeTextureUnit.getValue()).disable();
            case GL20.GL_POINT_SPRITE -> ctx().pointSpriteState.disable();
            case GL20.GL_VERTEX_PROGRAM_TWO_SIDE -> ctx().vertexProgramTwoSideState.disable();
            case GL11.GL_TEXTURE_GEN_S -> ctx().textures.getTexGenSStates(ctx().activeTextureUnit.getValue()).disable();
            case GL11.GL_TEXTURE_GEN_T -> ctx().textures.getTexGenTStates(ctx().activeTextureUnit.getValue()).disable();
            case GL11.GL_TEXTURE_GEN_R -> ctx().textures.getTexGenRStates(ctx().activeTextureUnit.getValue()).disable();
            case GL11.GL_TEXTURE_GEN_Q -> ctx().textures.getTexGenQStates(ctx().activeTextureUnit.getValue()).disable();
            default -> {
                ctx().exitCapture.reject();
                RENDER_BACKEND.disable(cap);
            }
        }
    }

    static boolean isEmulatedCapability(int cap) {
        return RenderSystem.isRasterCapabilityEmulated(cap)
            || (ClipPlaneBooleanState.isClipPlane(cap) && RenderSystem.isClipDistanceEmulated());
    }

    public static boolean glIsEnabled(int cap) {
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedCapability(cap)) {
            return RENDER_BACKEND.getBoolean(cap);
        }
        if (ClipPlaneBooleanState.isClipPlane(cap)) {
            return ctx().clipPlaneStates[cap - GL11.GL_CLIP_PLANE0].isEnabled();
        }

        return switch (cap) {
            case GL30.GL_FRAMEBUFFER_SRGB -> ctx().framebufferSrgbState.isEnabled();
            case GL30.GL_RASTERIZER_DISCARD -> ctx().rasterizerDiscard.isEnabled();
            case GL32.GL_DEPTH_CLAMP -> ctx().depthClampState.isEnabled();
            case GL32.GL_PROGRAM_POINT_SIZE -> ctx().programPointSizeState.isEnabled();
            case GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS -> ctx().cubeMapSeamlessState.isEnabled();
            case GL11.GL_ALPHA_TEST -> ctx().alphaTest.isEnabled();
            case GL11.GL_AUTO_NORMAL -> ctx().autoNormalState.isEnabled();
            case GL11.GL_BLEND -> isBufferBlendEnabled(ctx(), 0);
            case GL11.GL_COLOR_MATERIAL -> ctx().colorMaterial.isEnabled();
            case GL11.GL_COLOR_LOGIC_OP -> ctx().colorLogicOpState.isEnabled();
            case GL14.GL_COLOR_SUM -> ctx().colorSumState.isEnabled();
            case GL11.GL_CULL_FACE -> ctx().cullState.isEnabled();
            case GL11.GL_DEPTH_TEST -> ctx().depthTest.isEnabled();
            case GL11.GL_DITHER -> ctx().ditherState.isEnabled();
            case GL11.GL_FOG -> ctx().fogMode.isEnabled();
            case GL11.GL_INDEX_LOGIC_OP -> ctx().indexLogicOpState.isEnabled();
            case GL11.GL_LIGHTING -> ctx().lightingState.isEnabled();
            case GL11.GL_LIGHT0 -> ctx().lightStates[0].isEnabled();
            case GL11.GL_LIGHT1 -> ctx().lightStates[1].isEnabled();
            case GL11.GL_LIGHT2 -> ctx().lightStates[2].isEnabled();
            case GL11.GL_LIGHT3 -> ctx().lightStates[3].isEnabled();
            case GL11.GL_LIGHT4 -> ctx().lightStates[4].isEnabled();
            case GL11.GL_LIGHT5 -> ctx().lightStates[5].isEnabled();
            case GL11.GL_LIGHT6 -> ctx().lightStates[6].isEnabled();
            case GL11.GL_LIGHT7 -> ctx().lightStates[7].isEnabled();
            case GL11.GL_LINE_SMOOTH -> ctx().lineSmoothState.isEnabled();
            case GL11.GL_LINE_STIPPLE -> ctx().lineStippleState.isEnabled();
            case GL31.GL_PRIMITIVE_RESTART -> ctx().primitiveRestartState.isEnabled();
            case GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX -> ctx().primitiveRestartFixedIndexState.isEnabled();
            case GL11.GL_MAP1_COLOR_4 -> ctx().map1Color4State.isEnabled();
            case GL11.GL_MAP1_INDEX -> ctx().map1IndexState.isEnabled();
            case GL11.GL_MAP1_NORMAL -> ctx().map1NormalState.isEnabled();
            case GL11.GL_MAP1_TEXTURE_COORD_1 -> ctx().map1TextureCoord1State.isEnabled();
            case GL11.GL_MAP1_TEXTURE_COORD_2 -> ctx().map1TextureCoord2State.isEnabled();
            case GL11.GL_MAP1_TEXTURE_COORD_3 -> ctx().map1TextureCoord3State.isEnabled();
            case GL11.GL_MAP1_TEXTURE_COORD_4 -> ctx().map1TextureCoord4State.isEnabled();
            case GL11.GL_MAP1_VERTEX_3 -> ctx().map1Vertex3State.isEnabled();
            case GL11.GL_MAP1_VERTEX_4 -> ctx().map1Vertex4State.isEnabled();
            case GL11.GL_MAP2_COLOR_4 -> ctx().map2Color4State.isEnabled();
            case GL11.GL_MAP2_INDEX -> ctx().map2IndexState.isEnabled();
            case GL11.GL_MAP2_NORMAL -> ctx().map2NormalState.isEnabled();
            case GL11.GL_MAP2_TEXTURE_COORD_1 -> ctx().map2TextureCoord1State.isEnabled();
            case GL11.GL_MAP2_TEXTURE_COORD_2 -> ctx().map2TextureCoord2State.isEnabled();
            case GL11.GL_MAP2_TEXTURE_COORD_3 -> ctx().map2TextureCoord3State.isEnabled();
            case GL11.GL_MAP2_TEXTURE_COORD_4 -> ctx().map2TextureCoord4State.isEnabled();
            case GL11.GL_MAP2_VERTEX_3 -> ctx().map2Vertex3State.isEnabled();
            case GL11.GL_MAP2_VERTEX_4 -> ctx().map2Vertex4State.isEnabled();
            case GL13.GL_MULTISAMPLE -> ctx().multisampleState.isEnabled();
            case GL11.GL_NORMALIZE -> ctx().normalizeState.isEnabled();
            case GL11.GL_POINT_SMOOTH -> ctx().pointSmoothState.isEnabled();
            case GL11.GL_POLYGON_OFFSET_POINT -> ctx().polygonOffsetPointState.isEnabled();
            case GL11.GL_POLYGON_OFFSET_LINE -> ctx().polygonOffsetLineState.isEnabled();
            case GL11.GL_POLYGON_OFFSET_FILL -> ctx().polygonOffsetFillState.isEnabled();
            case GL11.GL_POLYGON_SMOOTH -> ctx().polygonSmoothState.isEnabled();
            case GL11.GL_POLYGON_STIPPLE -> ctx().polygonStippleState.isEnabled();
            case GL12.GL_RESCALE_NORMAL -> ctx().rescaleNormalState.isEnabled();
            case GL13.GL_SAMPLE_ALPHA_TO_COVERAGE -> ctx().sampleAlphaToCoverageState.isEnabled();
            case GL13.GL_SAMPLE_ALPHA_TO_ONE -> ctx().sampleAlphaToOneState.isEnabled();
            case GL13.GL_SAMPLE_COVERAGE -> ctx().sampleCoverageState.isEnabled();
            case GL11.GL_SCISSOR_TEST -> isScissorEnabled(ctx(), 0);
            case GL11.GL_STENCIL_TEST -> ctx().stencilTest.isEnabled();
            case GL11.GL_TEXTURE_1D -> ctx().textures.getTexture1DStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_2D -> ctx().textures.getTextureUnitStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL12.GL_TEXTURE_3D -> ctx().textures.getTexture3DStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL13.GL_TEXTURE_CUBE_MAP -> ctx().textures.getTextureCubeMapStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL20.GL_POINT_SPRITE -> ctx().pointSpriteState.isEnabled();
            case GL20.GL_VERTEX_PROGRAM_TWO_SIDE -> ctx().vertexProgramTwoSideState.isEnabled();
            case GL11.GL_TEXTURE_GEN_S -> ctx().textures.getTexGenSStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_T -> ctx().textures.getTexGenTStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_R -> ctx().textures.getTexGenRStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_Q -> ctx().textures.getTexGenQStates(ctx().activeTextureUnit.getValue()).isEnabled();
            default -> {
                final int conv = VAOManager.pnameToConventional(cap, ctx().clientActiveTextureUnit);
                yield conv >= 0 ? ctx().vaos.isConventionalEnabled(conv) : RENDER_BACKEND.getBoolean(cap);
            }
        };
    }

    public static boolean glIsEnabledi(int cap, int index) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (shouldBypassCache()) return RENDER_BACKEND.isEnabledIndexed(cap, index);
        if (!validIndexedCap(glCtx, cap, index)) return false;
        return switch (cap) {
            case GL11.GL_BLEND -> glCtx.blendMode.isStateKnown()
                ? isBufferBlendEnabled(glCtx, index) : RENDER_BACKEND.isEnabledIndexed(cap, index);
            case GL11.GL_SCISSOR_TEST -> glCtx.scissorTest.isStateKnown()
                ? isScissorEnabled(glCtx, index) : RENDER_BACKEND.isEnabledIndexed(cap, index);
            default -> false;
        };
    }

    static boolean isBufferBlendEnabled(GLContextState glCtx, int index) {
        final Boolean indexed = glCtx.bufferBlendEnables.get(index);
        return indexed == null ? glCtx.blendMode.isEnabled() : indexed;
    }

    static boolean isScissorEnabled(GLContextState glCtx, int index) {
        final Boolean indexed = glCtx.scissorEnables.get(index);
        return indexed == null ? glCtx.scissorTest.isEnabled() : indexed;
    }

    private static boolean validIndexedCap(GLContextState glCtx, int cap, int index) {
        return switch (cap) {
            case GL11.GL_BLEND -> GLSMBlend.validateDrawBufferIndex(glCtx, index);
            case GL11.GL_SCISSOR_TEST -> GLSMRasterizer.validViewportRange(index, 1);
            default -> {
                recordError(GL11.GL_INVALID_ENUM);
                yield false;
            }
        };
    }

    public static void glEnablei(int cap, int index) {
        setIndexedEnabled(cap, index, true);
    }

    public static void glDisablei(int cap, int index) {
        setIndexedEnabled(cap, index, false);
    }

    private static void setIndexedEnabled(int cap, int index, boolean enabled) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> setIndexedEnabled(cap, index, enabled));
            if (mode == RecordMode.COMPILE) return;
        }
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            if (!validIndexedCap(glCtx, cap, index)) return;
            final boolean blend = cap == GL11.GL_BLEND;
            final var baseline = blend ? glCtx.blendMode : glCtx.scissorTest;
            final var overrides = blend ? glCtx.bufferBlendEnables : glCtx.scissorEnables;
            final boolean current = blend ? isBufferBlendEnabled(glCtx, index) : isScissorEnabled(glCtx, index);
            if (!shouldBypassCache() && baseline.isStateKnown() && current == enabled) return;
            beforeUncapturedStateChange();
            overrides.set(index, enabled);
        }
        issueIndexedEnable(cap, index, enabled);
    }

    static void replayBufferBlendEnables(GLContextState glCtx) {
        for (var iterator = glCtx.bufferBlendEnables.entries().fastIterator(); iterator.hasNext(); ) {
            final var entry = iterator.next();
            issueIndexedEnable(GL11.GL_BLEND, entry.getIntKey(), entry.getValue());
        }
    }

    static void replayScissorEnables(GLContextState glCtx) {
        for (var iterator = glCtx.scissorEnables.entries().fastIterator(); iterator.hasNext(); ) {
            final var entry = iterator.next();
            issueIndexedEnable(GL11.GL_SCISSOR_TEST, entry.getIntKey(), entry.getValue());
        }
    }

    private static void issueIndexedEnable(int cap, int index, boolean enabled) {
        if (enabled) RENDER_BACKEND.enablei(cap, index);
        else RENDER_BACKEND.disablei(cap, index);
    }
}
