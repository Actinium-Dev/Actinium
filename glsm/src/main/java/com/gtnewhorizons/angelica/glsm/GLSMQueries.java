package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.ARBImaging;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.OpenGLException;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.ARRAY_QUERY_FLOAT_SCRATCH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ARRAY_QUERY_SCRATCH_SIZE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.CLIENT_ATTRIB_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.HAS_MULTIPLE_SET;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_ATTRIB_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_CLIP_PLANES;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_COLOR_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_LEGACY_TEXTURE_UNITS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_MODELVIEW_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_PROJECTION_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_TEXTURE_COORDS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_TEXTURE_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.copyTrackedVector;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.drawFramebufferAttachmentSize;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getActiveTextureUnit;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getActiveTextureUnitForServerState;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getFogMode;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getListMode;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getMatrixStackDepth;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.glGetBooleani_v;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.glIsEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.hasContext;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.hintMode;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.indexedIntegerOrBackend;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isDriverHint;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isEnableCap;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.maxPointSize;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.queryDriverVector;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.shouldBypassCache;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.widenFromFloat;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.requireContext;

public final class GLSMQueries {

    private GLSMQueries() {}

    private static boolean isEmulatedQuery(int pname) {
        if (pname == GL11.GL_MAX_CLIP_PLANES) return RenderSystem.isClipDistanceEmulated();
        return GLSMEnable.isEmulatedCapability(pname) || (RenderSystem.isCoreProfile() && !isDriverHint(pname));
    }

    /** Keeps indexed buffer offsets and lengths at full width. */
    public static long glGetInteger64i(int pname, int index) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return 0L;
        if (count != 0) return longComponent(pname, index, 0);
        final long value = indexedLong(pname, index);
        return value != INVALID_VERTEX_BINDING_QUERY ? value : 0L;
    }

    private static long longComponent(int pname, int index, int field) {
        if (GLSMBuffers.indexedBufferTarget(pname) != 0) return GLSMBuffers.indexedBufferValue(pname, index);
        return integerRasterComponent(pname, index, field);
    }

    private static long indexedLong(int pname, int index) {
        if (isVertexBindingQuery(pname)) return vertexBinding(pname, index);
        return RENDER_BACKEND.getInteger64Indexed(pname, index);
    }

    public static void glGetInteger64i_v(int pname, int index, LongBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return;
        if (count != 0) {
            for (int i = 0; i < count; i++) params.put(params.position() + i, longComponent(pname, index, i));
            return;
        }
        final long value = indexedLong(pname, index);
        if (value != INVALID_VERTEX_BINDING_QUERY) params.put(params.position(), value);
    }

    public static void glGetInteger64i_v(int pname, int index, long[] params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0 || params.length == 0) return;
        if (count != 0) {
            for (int i = 0; i < Math.min(count, params.length); i++) params[i] = longComponent(pname, index, i);
            return;
        }
        final long value = indexedLong(pname, index);
        if (value != INVALID_VERTEX_BINDING_QUERY) params[0] = value;
    }

    public static long glGetInteger64(int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        return integerQuery(pname, true);
    }

    public static void glGetInteger64(int pname, LongBuffer params) {
        if (!params.hasRemaining()) return;
        if (!HAS_MULTIPLE_SET.contains(pname)) {
            params.put(params.position(), glGetInteger64(pname));
            return;
        }
        final IntBuffer scratch = ctx().integer64Scratch;
        scratch.clear();
        for (int i = 0; i < scratch.capacity(); i++) scratch.put(i, 0);
        glGetInteger(pname, scratch);
        final int count = Math.min(scratch.capacity(), params.remaining());
        for (int i = 0; i < count; i++) params.put(params.position() + i, scratch.get(i));
    }

    public static void glGetInteger64v(int pname, LongBuffer params) {
        glGetInteger64(pname, params);
    }

    public static void glGetInteger64v(int pname, long[] params) {
        glGetInteger64(pname, LongBuffer.wrap(params));
    }

    public static boolean glGetBoolean(int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            return RENDER_BACKEND.getBoolean(pname);
        }
        if (ClipPlaneBooleanState.isClipPlane(pname)) {
            return ctx().clipPlaneStates[pname - GL11.GL_CLIP_PLANE0].isEnabled();
        }
        final int textureSlot = TextureTargets.queryIndex(pname);
        if (textureSlot >= 0) return cachedTextureBinding(textureSlot) != 0;

        return switch (pname) {
            case GL11.GL_ALPHA_TEST -> ctx().alphaTest.isEnabled();
            case GL11.GL_AUTO_NORMAL -> ctx().autoNormalState.isEnabled();
            case GL11.GL_BLEND -> GLSMEnable.isBufferBlendEnabled(ctx(), 0);
            case GL11.GL_COLOR_MATERIAL -> ctx().colorMaterial.isEnabled();
            case GL11.GL_COLOR_LOGIC_OP -> ctx().colorLogicOpState.isEnabled();
            case GL14.GL_COLOR_SUM -> ctx().colorSumState.isEnabled();
            case GL11.GL_CULL_FACE -> ctx().cullState.isEnabled();
            case GL11.GL_DEPTH_TEST -> ctx().depthTest.isEnabled();
            case GL11.GL_MAX_CLIP_PLANES -> true;
            case GL11.GL_DEPTH_WRITEMASK -> ctx().depthState.isMaskEnabled();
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
            case GL13.GL_SAMPLE_COVERAGE_INVERT -> ctx().sampleCoverage.getInt(1) != 0;
            case GL11.GL_SCISSOR_TEST -> GLSMEnable.isScissorEnabled(ctx(), 0);
            case GL11.GL_STENCIL_TEST -> ctx().stencilTest.isEnabled();
            case GL11.GL_TEXTURE_1D -> ctx().textures.getTexture1DStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_2D -> ctx().textures.getTextureUnitStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL12.GL_TEXTURE_3D -> ctx().textures.getTexture3DStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL13.GL_TEXTURE_CUBE_MAP -> ctx().textures.getTextureCubeMapStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_S -> ctx().textures.getTexGenSStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_T -> ctx().textures.getTexGenTStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_R -> ctx().textures.getTexGenRStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_TEXTURE_GEN_Q -> ctx().textures.getTexGenQStates(ctx().activeTextureUnit.getValue()).isEnabled();
            case GL11.GL_LIGHT_MODEL_LOCAL_VIEWER -> ctx().lightModel.localViewer != 0.0f;
            case GL11.GL_LIGHT_MODEL_TWO_SIDE -> ctx().lightModel.twoSide != 0.0f;
            case GL20.GL_POINT_SPRITE -> ctx().pointSpriteState.isEnabled();
            case GL20.GL_VERTEX_PROGRAM_TWO_SIDE -> ctx().vertexProgramTwoSideState.isEnabled();
            case GL11.GL_EDGE_FLAG -> ctx().edgeFlagState.isEnabled();
            default -> {
                final int conv = VAOManager.pnameToConventional(pname, ctx().clientActiveTextureUnit);
                if (conv >= 0) yield ctx().vaos.isConventionalEnabled(conv);
                final int desc = LegacyQueries.desc(pname);
                yield desc != 0 ? LegacyQueries.getBoolean(ctx(), pname, desc) : RENDER_BACKEND.getBoolean(pname);
            }
        };
    }

    public static void glGetBoolean(int pname, ByteBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            RENDER_BACKEND.getBoolean(pname, params);
            return;
        }

        switch (pname) {
            case GL11.GL_COLOR_WRITEMASK -> {
                final int pos = params.position();
                final int bits = GLSMBlend.bufferColorMask(ctx(), 0);
                for (int i = 0; i < 4; i++) params.put(pos + i, (byte) ((bits >> i) & 1));
            }
            default -> {
                if (!HAS_MULTIPLE_SET.contains(pname)) {
                    params.put(params.position(), (byte) (glGetBoolean(pname) ? GL11.GL_TRUE : GL11.GL_FALSE));
                } else if (!LegacyQueries.getBooleanv(ctx(), pname, params)) {
                    RENDER_BACKEND.getBoolean(pname, params);
                }
            }
        }
    }

    public static int glGetInteger(int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        return (int) integerQuery(pname, false);
    }

    private static long integerQuery(int pname, boolean wide) {
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            return wide ? RENDER_BACKEND.getInteger64(pname) : RENDER_BACKEND.getInteger(pname);
        }

        if (isEnableCap(pname)) {
            return glIsEnabled(pname) ? GL11.GL_TRUE : GL11.GL_FALSE;
        }
        final int drawBuffer = pname - GL20.GL_DRAW_BUFFER0;
        if (drawBuffer >= 0 && drawBuffer < GLStateManager.MAX_DRAW_BUFFERS) {
            return ctx().drawBuffer.current().drawBuffers[drawBuffer];
        }

        final int textureSlot = TextureTargets.queryIndex(pname);
        if (textureSlot >= 0) return cachedTextureBinding(textureSlot);

        return switch (pname) {
            case GL11.GL_ALPHA_TEST_FUNC -> ctx().alphaState.getFunction();
            case GL11.GL_DEPTH_FUNC -> ctx().depthState.getFunc();
            case GL11.GL_DEPTH_WRITEMASK -> ctx().depthState.isMaskEnabled() ? 1 : 0;
            case GL11.GL_LIST_BASE -> ctx().listBase;
            case GL11.GL_LIST_MODE -> DisplayListManager.getListMode();
            case GL11.GL_MATRIX_MODE -> ctx().matrixMode.getMode();
            case GL11.GL_SHADE_MODEL -> ctx().shadeModelState.getValue();
            case GL13.GL_ACTIVE_TEXTURE -> GL13.GL_TEXTURE0 + getActiveTextureUnitForServerState();
            case GL11.GL_COLOR_MATERIAL_FACE -> ctx().colorMaterialFace.getValue();
            case GL11.GL_COLOR_MATERIAL_PARAMETER -> ctx().colorMaterialParameter.getValue();
            case GL11.GL_MODELVIEW_STACK_DEPTH -> getMatrixStackDepth(ctx().modelViewMatrix);
            case GL11.GL_PROJECTION_STACK_DEPTH -> getMatrixStackDepth(ctx().projectionMatrix);
            case GL11.GL_TEXTURE_STACK_DEPTH -> getMatrixStackDepth(ctx().textures.getTextureUnitMatrix(getActiveTextureUnit()));
            case ARBImaging.GL_COLOR_MATRIX_STACK_DEPTH -> getMatrixStackDepth(ctx().colorMatrix);
            case ARBImaging.GL_MAX_COLOR_MATRIX_STACK_DEPTH -> MAX_COLOR_STACK_DEPTH;
            case GL11.GL_MAX_MODELVIEW_STACK_DEPTH -> MAX_MODELVIEW_STACK_DEPTH;
            case GL11.GL_MAX_PROJECTION_STACK_DEPTH -> MAX_PROJECTION_STACK_DEPTH;
            case GL11.GL_MAX_TEXTURE_STACK_DEPTH -> MAX_TEXTURE_STACK_DEPTH;
            case GL11.GL_MAX_ATTRIB_STACK_DEPTH -> MAX_ATTRIB_STACK_DEPTH;
            case GL11.GL_MAX_CLIENT_ATTRIB_STACK_DEPTH -> CLIENT_ATTRIB_STACK_DEPTH;
            case GL11.GL_ATTRIB_STACK_DEPTH -> ctx().attribDepth + DisplayListManager.virtualStateDepth(DisplayListManager.getRecordMode());
            case GL11.GL_CLIENT_ATTRIB_STACK_DEPTH -> ctx().clientAttribStackPointer;
            case GL11.GL_MAX_LIGHTS -> ctx().lightStates.length;
            case GL11.GL_MAX_CLIP_PLANES -> MAX_CLIP_PLANES;
            case GL20.GL_MAX_TEXTURE_COORDS -> MAX_TEXTURE_COORDS;
            case GL20.GL_MAX_VERTEX_ATTRIBS -> GLSMVertexInput.maxVertexAttribs;
            case GL43.GL_MAX_VERTEX_ATTRIB_BINDINGS -> GLSMVertexInput.maxVertexAttribBindings;
            case GL43.GL_MAX_VERTEX_ATTRIB_RELATIVE_OFFSET -> GLSMVertexInput.maxVertexAttribRelativeOffset;
            case GL44.GL_MAX_VERTEX_ATTRIB_STRIDE -> GLSMVertexInput.maxVertexAttribStride;
            case GL13.GL_MAX_TEXTURE_UNITS -> MAX_LEGACY_TEXTURE_UNITS;
            case GL13.GL_CLIENT_ACTIVE_TEXTURE -> GL13.GL_TEXTURE0 + ctx().clientActiveTextureUnit;
            case GL11.GL_RENDER_MODE -> FeedbackManager.getRenderMode();
            case GL20.GL_POINT_SPRITE_COORD_ORIGIN -> ctx().pointState.getSpriteCoordOrigin();
            case GL11.GL_FOG_HINT, GL11.GL_PERSPECTIVE_CORRECTION_HINT, GL11.GL_POINT_SMOOTH_HINT,
                 GL11.GL_LINE_SMOOTH_HINT, GL11.GL_POLYGON_SMOOTH_HINT, GL13.GL_TEXTURE_COMPRESSION_HINT,
                 GL14.GL_GENERATE_MIPMAP_HINT, GL20.GL_FRAGMENT_SHADER_DERIVATIVE_HINT -> hintMode(ctx(), pname);
            case GL11.GL_CULL_FACE_MODE -> ctx().polygonState.getCullFaceMode();
            case GL11.GL_FRONT_FACE -> ctx().polygonState.getFrontFace();
            case GL11.GL_POLYGON_MODE -> ctx().polygonState.getFrontMode();
            case GL11.GL_UNPACK_ALIGNMENT -> ctx().pixelUnpackState.alignment();
            case GL11.GL_UNPACK_ROW_LENGTH -> ctx().pixelUnpackState.rowLength();
            case GL11.GL_UNPACK_SKIP_ROWS -> ctx().pixelUnpackState.skipRows();
            case GL11.GL_UNPACK_SKIP_PIXELS -> ctx().pixelUnpackState.skipPixels();
            case GL12.GL_UNPACK_IMAGE_HEIGHT -> ctx().pixelUnpackState.imageHeight();
            case GL12.GL_UNPACK_SKIP_IMAGES -> ctx().pixelUnpackState.skipImages();
            case GL11.GL_UNPACK_SWAP_BYTES -> ctx().pixelUnpackState.swapBytes() ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_UNPACK_LSB_FIRST -> ctx().pixelUnpackState.lsbFirst() ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_PACK_ALIGNMENT -> ctx().pixelPackState.alignment();
            case GL11.GL_PACK_ROW_LENGTH -> ctx().pixelPackState.rowLength();
            case GL11.GL_PACK_SKIP_ROWS -> ctx().pixelPackState.skipRows();
            case GL11.GL_PACK_SKIP_PIXELS -> ctx().pixelPackState.skipPixels();
            case GL12.GL_PACK_IMAGE_HEIGHT -> ctx().pixelPackState.imageHeight();
            case GL12.GL_PACK_SKIP_IMAGES -> ctx().pixelPackState.skipImages();
            case GL11.GL_PACK_SWAP_BYTES -> ctx().pixelPackState.swapBytes() ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_PACK_LSB_FIRST -> ctx().pixelPackState.lsbFirst() ? GL11.GL_TRUE : GL11.GL_FALSE;

            case GL12.GL_LIGHT_MODEL_COLOR_CONTROL -> ctx().lightModel.colorControl;

            case GL14.GL_BLEND_DST_ALPHA -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);
            case GL14.GL_BLEND_DST_RGB -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);
            case GL14.GL_BLEND_SRC_ALPHA -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);
            case GL14.GL_BLEND_SRC_RGB -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);
            case GL14.GL_BLEND_EQUATION -> GLSMBlend.bufferBlendEquation(ctx(), 0, false);
            case GL20.GL_BLEND_EQUATION_ALPHA -> GLSMBlend.bufferBlendEquation(ctx(), 0, true);

            // Legacy blend-factor aliases (GL_BLEND_SRC/GL_BLEND_DST) differ from the GL14 RGB
            // tokens and are rejected by the core-profile backend; map to the RGB factors.
            case GL11.GL_BLEND_SRC -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);
            case GL11.GL_BLEND_DST -> GLSMBlend.getBufferBlendFactor(ctx(), 0, pname);

            case GL11.GL_LOGIC_OP_MODE -> ctx().logicOpMode.getValue();
            case GL11.GL_DRAW_BUFFER -> ctx().drawBuffer.getValue();
            case GL11.GL_READ_BUFFER -> ctx().readBuffer.getValue();

            case GL11.GL_STENCIL_FUNC -> ctx().stencilState.getFuncFront();
            case GL11.GL_STENCIL_REF -> ctx().stencilState.getRefFront();
            case GL11.GL_STENCIL_VALUE_MASK -> ctx().stencilState.getValueMaskFront();
            case GL11.GL_STENCIL_FAIL -> ctx().stencilState.getFailOpFront();
            case GL11.GL_STENCIL_PASS_DEPTH_FAIL -> ctx().stencilState.getZFailOpFront();
            case GL11.GL_STENCIL_PASS_DEPTH_PASS -> ctx().stencilState.getZPassOpFront();
            case GL11.GL_STENCIL_WRITEMASK -> ctx().stencilState.getWriteMaskFront();
            case GL11.GL_STENCIL_CLEAR_VALUE -> ctx().stencilState.getClearValue();

            case GL31.GL_UNIFORM_BUFFER_BINDING -> ctx().boundOtherBuffers.get(GL31.GL_UNIFORM_BUFFER);
            case GL43.GL_SHADER_STORAGE_BUFFER_BINDING -> ctx().boundStorageBuffer;
            case GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING -> ctx().boundOtherBuffers.get(GL42.GL_ATOMIC_COUNTER_BUFFER);
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING -> ctx().boundOtherBuffers.get(GL30.GL_TRANSFORM_FEEDBACK_BUFFER);
            case GL15.GL_ARRAY_BUFFER_BINDING -> ctx().boundVBO;
            case GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING -> ctx().vaos.boundEBO;
            case GL21.GL_PIXEL_UNPACK_BUFFER_BINDING -> ctx().boundPixelUnpackBuffer;
            case GL21.GL_PIXEL_PACK_BUFFER_BINDING -> ctx().boundPixelPackBuffer;

            case GL20.GL_CURRENT_PROGRAM -> ctx().activeProgram;
            case GL31.GL_PRIMITIVE_RESTART_INDEX -> ctx().primitiveRestartIndex;
            case GL32.GL_PROVOKING_VERTEX -> ctx().provokingVertex;
            case GL30.GL_CLAMP_READ_COLOR -> ctx().clampReadColor.getValue();
            case GL45.GL_CLIP_ORIGIN -> ctx().clipControl.getInt(0);
            case GL45.GL_CLIP_DEPTH_MODE -> ctx().clipControl.getInt(1);
            case GL40.GL_PATCH_VERTICES -> ctx().patchVertices;
            case GL43.GL_DEBUG_GROUP_STACK_DEPTH -> ctx().debugGroupDepth + 1;

            case GL30.GL_VERTEX_ARRAY_BINDING -> ctx().boundVAO;

            case GL30.GL_DRAW_FRAMEBUFFER_BINDING -> ctx().drawFramebuffer;
            case GL30.GL_READ_FRAMEBUFFER_BINDING -> ctx().readFramebuffer;

            default -> switch (pname) {
                case GL11.GL_FOG_MODE -> ctx().fogState.getFogMode();
                case GL11.GL_LINE_STIPPLE_PATTERN -> ctx().lineState.getStipplePattern() & 0xFFFF;
                case GL11.GL_LINE_STIPPLE_REPEAT -> ctx().lineState.getStippleFactor();
                case GL11.GL_DEPTH_BITS -> drawFramebufferAttachmentSize(false);
                case GL11.GL_STENCIL_BITS -> drawFramebufferAttachmentSize(true);
                default -> {
                    final int field = VAOManager.clientArrayField(pname, ctx().clientActiveTextureUnit);
                    if (field >= 0 && (field & ~0xFF) != VAOManager.FIELD_POINTER) yield ctx().vaos.clientArrayParam(field);
                    final int desc = LegacyQueries.desc(pname);
                    if (desc != 0) yield LegacyQueries.getInteger(ctx(), pname, desc);
                    yield wide ? RENDER_BACKEND.getInteger64(pname) : RENDER_BACKEND.getInteger(pname);
                }
            };
        };
    }

    public static void glGetInteger(int pname, IntBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            RENDER_BACKEND.getInteger(pname, params);
            return;
        }

        switch (pname) {
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX, GL11.GL_COLOR_WRITEMASK -> {
                for (int i = 0; i < 4; i++) params.put(params.position() + i, integerRasterComponent(pname, 0, i));
            }

            case GL11.GL_POLYGON_MODE -> {
                final int pos = params.position();
                params.put(pos, ctx().polygonState.getFrontMode());
                params.put(pos + 1, ctx().polygonState.getBackMode());
            }
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL, GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> {
                final float[] levels = GLSMDraws.patchLevels(ctx(), pname);
                for (int i = 0; i < levels.length; i++) params.put(params.position() + i, LegacyQueries.lround(levels[i]));
            }
            default -> {
                if (!HAS_MULTIPLE_SET.contains(pname)) {
                    params.put(params.position(), glGetInteger(pname));
                } else if (!LegacyQueries.getIntegerv(ctx(), pname, params)) {
                    RENDER_BACKEND.getInteger(pname, params);
                }
            }
        }
    }

    /**
     * Array flavour of {@link #glGetInteger(int, IntBuffer)}. Callers whose GL queries GLSM redirects
     * pass arrays, so this overload has to exist.
     *
     * <p>Only the elements the query produces are written, so the tail of a caller array keeps its own
     * values instead of what an earlier query left there: a single-valued pname fills one slot, a
     * tracked vector fills its own width (capped by {@code params.length}), and the driver answers a
     * pname GLSM does not track through a direct scratch cleared before the query.
     */
    public static void glGetInteger(int pname, int[] params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (params.length == 0) return;
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            queryDriverVector(pname, params);
            return;
        }

        switch (pname) {
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX, GL11.GL_COLOR_WRITEMASK -> copyTrackedVector(pname, 4, params);
            case GL11.GL_POLYGON_MODE -> copyTrackedVector(pname, 2, params);
            default -> {
                if (LegacyQueries.desc(pname) != 0) {
                    LegacyQueries.getIntegerv(ctx(), pname, params);
                } else if (HAS_MULTIPLE_SET.contains(pname)) {
                    queryDriverVector(pname, params);
                } else {
                    params[0] = glGetInteger(pname);
                }
            }
        }
    }

    public static void glGetFloat(int pname, FloatBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            RENDER_BACKEND.getFloat(pname, params);
            return;
        }

        switch (pname) {
            case GL11.GL_MODELVIEW_MATRIX -> ctx().modelViewMatrix.get(params.position(), params);
            case GL11.GL_PROJECTION_MATRIX -> ctx().projectionMatrix.get(params.position(), params);
            case GL11.GL_TEXTURE_MATRIX -> ctx().textures.getTextureUnitMatrix(getActiveTextureUnit()).get(params.position(), params);
            case ARBImaging.GL_COLOR_MATRIX -> ctx().colorMatrix.get(params.position(), params);
            case GL11.GL_COLOR_CLEAR_VALUE -> ctx().clearColor.get(params);
            case GL11.GL_CURRENT_COLOR -> ctx().color.get(params);
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL, GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> {
                final float[] levels = GLSMDraws.patchLevels(ctx(), pname);
                params.put(params.position(), levels);
            }
            case GL14.GL_CURRENT_SECONDARY_COLOR -> ctx().secondaryColor.get(params);
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX, GL11.GL_COLOR_WRITEMASK -> {
                for (int i = 0; i < 4; i++) params.put(params.position() + i, (float) rasterComponent(pname, 0, i));
            }
            case GL11.GL_DEPTH_RANGE -> {
                final int pos = params.position();
                params.put(pos, (float) ctx().viewportState.depthRangeNear);
                params.put(pos + 1, (float) ctx().viewportState.depthRangeFar);
            }
            case GL14.GL_BLEND_COLOR -> {
                final int pos = params.position();
                params.put(pos, ctx().blendState.getBlendColorR());
                params.put(pos + 1, ctx().blendState.getBlendColorG());
                params.put(pos + 2, ctx().blendState.getBlendColorB());
                params.put(pos + 3, ctx().blendState.getBlendColorA());
            }
            case GL11.GL_CURRENT_NORMAL -> {
                final Vector3f normal = ShaderManager.getCurrentNormal();
                final int pos = params.position();
                params.put(pos, normal.x);
                params.put(pos + 1, normal.y);
                params.put(pos + 2, normal.z);
            }
            case GL11.GL_CURRENT_TEXTURE_COORDS -> {
                // Legacy GL reports the coordinates of the active texture unit; unit 1 is the
                // lightmap slot, whose per-vertex value lives in the brightness fields.
                final GLContextState glCtx = ctx();
                final int unit = glCtx.activeTextureUnit.getValue();
                final int pos = params.position();
                if (unit == 1) {
                    params.put(pos, glCtx.lastBrightnessX);
                    params.put(pos + 1, glCtx.lastBrightnessY);
                    params.put(pos + 2, 0.0f);
                    params.put(pos + 3, 1.0f);
                } else if (unit >= 0 && unit < glCtx.ffp.currentTexCoords.length) {
                    final Vector4f tc = glCtx.ffp.currentTexCoords[unit];
                    params.put(pos, tc.x);
                    params.put(pos + 1, tc.y);
                    params.put(pos + 2, tc.z);
                    params.put(pos + 3, tc.w);
                } else {
                    // Units beyond the tracked slots start at the GL initial value.
                    params.put(pos, 0.0f);
                    params.put(pos + 1, 0.0f);
                    params.put(pos + 2, 0.0f);
                    params.put(pos + 3, 1.0f);
                }
            }
            case GL11.GL_FOG_COLOR -> {
                final FloatBuffer fogBuf = ctx().fogState.getFogColorBuffer();
                final int pos = params.position();
                params.put(pos, fogBuf.get(0));
                params.put(pos + 1, fogBuf.get(1));
                params.put(pos + 2, fogBuf.get(2));
                params.put(pos + 3, fogBuf.get(3));
            }
            case GL11.GL_LIGHT_MODEL_AMBIENT -> ctx().lightModel.ambient.get(params.position(), params);
            case GL14.GL_POINT_DISTANCE_ATTENUATION -> {
                final int pos = params.position();
                params.put(pos, ctx().pointState.getAttenuationConstant());
                params.put(pos + 1, ctx().pointState.getAttenuationLinear());
                params.put(pos + 2, ctx().pointState.getAttenuationQuadratic());
            }
            default -> {
                if (!HAS_MULTIPLE_SET.contains(pname)) {
                    params.put(params.position(), glGetFloat(pname));
                } else {
                    RENDER_BACKEND.getFloat(pname, params);
                }
            }
        }
    }

    /**
     * Array flavour of {@link #glGetFloat(int, FloatBuffer)}. Callers whose GL queries GLSM redirects
     * pass arrays, so this overload has to exist. The scratch buffer is sized for the widest query GLSM
     * answers (a 4x4 matrix) so the backend can never overflow a shorter caller array.
     */
    public static void glGetFloat(int pname, float[] params) {
        DeferredTextureBinding.consume();
        if (params.length == 0) return;
        final FloatBuffer buffer = params.length <= ARRAY_QUERY_SCRATCH_SIZE
            ? ARRAY_QUERY_FLOAT_SCRATCH
            : BufferUtils.createFloatBuffer(params.length);
        buffer.clear();
        for (int i = 0; i < buffer.capacity(); i++) {
            buffer.put(i, 0.0f);
        }
        glGetFloat(pname, buffer);
        buffer.get(0, params, 0, params.length);
    }

    public static double glGetDouble(int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int textureSlot = TextureTargets.queryIndex(pname);
        if (textureSlot >= 0 && !shouldBypassCache()) return cachedTextureBinding(textureSlot);
        return switch (pname) {
            case GL11.GL_DEPTH_CLEAR_VALUE -> ctx().depthState.getClearValue();
            default -> glGetFloat(pname);
        };
    }

    public static void glGetDouble(int pname, DoubleBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!isCachingEnabled() && !isEmulatedQuery(pname)) {
            RENDER_BACKEND.getDouble(pname, params);
            return;
        }

        final int pos = params.position();
        switch (pname) {
            case GL11.GL_DEPTH_CLEAR_VALUE -> params.put(pos, glCtx.depthState.getClearValue());
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX, GL11.GL_COLOR_WRITEMASK -> {
                for (int i = 0; i < 4; i++) params.put(pos + i, rasterComponent(pname, 0, i));
            }
            case GL11.GL_DEPTH_RANGE -> {
                params.put(pos, glCtx.viewportState.depthRangeNear);
                params.put(pos + 1, glCtx.viewportState.depthRangeFar);
            }
            case GL11.GL_MODELVIEW_MATRIX, GL11.GL_PROJECTION_MATRIX, GL11.GL_TEXTURE_MATRIX -> widenFromFloat(pname, params, 16);
            case GL11.GL_COLOR_CLEAR_VALUE, GL11.GL_CURRENT_COLOR, GL11.GL_CURRENT_TEXTURE_COORDS, GL11.GL_FOG_COLOR,
                GL11.GL_LIGHT_MODEL_AMBIENT, GL14.GL_BLEND_COLOR, GL14.GL_CURRENT_SECONDARY_COLOR -> widenFromFloat(pname, params, 4);
            case GL11.GL_CURRENT_NORMAL, GL14.GL_POINT_DISTANCE_ATTENUATION -> widenFromFloat(pname, params, 3);
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL -> widenFromFloat(pname, params, 2);
            case GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> widenFromFloat(pname, params, 4);
            default -> {
                if (!HAS_MULTIPLE_SET.contains(pname)) {
                    params.put(pos, glGetDouble(pname));
                } else {
                    RENDER_BACKEND.getDouble(pname, params);
                }
            }
        }
    }

    public static void glGetDouble(int pname, double[] params) {
        DeferredTextureBinding.consume();
        final DoubleBuffer scratch = ctx().queryScratchDouble;
        final DoubleBuffer buf;
        if (params.length <= scratch.capacity()) {
            buf = scratch;
            buf.clear();
            buf.limit(params.length);
        } else {
            buf = BufferUtils.createDoubleBuffer(params.length);
        }
        glGetDouble(pname, buf);
        buf.position(0);
        buf.get(params);
    }

    public static float glGetFloat(int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (shouldBypassCache() && !isEmulatedQuery(pname)) {
            return RENDER_BACKEND.getFloat(pname);
        }
        if (isEnableCap(pname)) {
            return glIsEnabled(pname) ? 1.0F : 0.0F;
        }
        final int textureSlot = TextureTargets.queryIndex(pname);
        if (textureSlot >= 0) return cachedTextureBinding(textureSlot);

        return switch (pname) {
            case GL40.GL_MIN_SAMPLE_SHADING_VALUE -> ctx().minSampleShadingValue;
            case GL13.GL_SAMPLE_COVERAGE_INVERT -> ctx().sampleCoverage.getInt(1);
            case GL13.GL_SAMPLE_COVERAGE_VALUE -> ctx().sampleCoverage.getFloat(0);
            case GL11.GL_ALPHA_TEST_REF -> ctx().alphaState.getReference();
            case GL11.GL_FOG_DENSITY -> ctx().fogState.getDensity();
            case GL11.GL_FOG_START -> ctx().fogState.getStart();
            case GL11.GL_FOG_END -> ctx().fogState.getEnd();
            case GL11.GL_DEPTH_CLEAR_VALUE -> (float) ctx().depthState.getClearValue();
            case GL11.GL_LINE_WIDTH -> ctx().lineState.getWidth();
            case GL11.GL_MAX_CLIP_PLANES -> MAX_CLIP_PLANES;
            case GL11.GL_POINT_SIZE -> ctx().pointState.getSize();
            case GL14.GL_POINT_SIZE_MIN -> ctx().pointState.getMinSize();
            case GL14.GL_POINT_SIZE_MAX -> {
                final GLContextState glCtx = ctx();
                yield Float.isNaN(glCtx.pointState.getMaxSize()) ? maxPointSize() : glCtx.pointState.getMaxSize();
            }
            case GL14.GL_POINT_FADE_THRESHOLD_SIZE -> ctx().pointState.getFadeThreshold();
            default -> {
                final int desc = LegacyQueries.desc(pname);
                yield desc != 0 ? LegacyQueries.getFloat(ctx(), pname, desc) : RENDER_BACKEND.getFloat(pname);
            }
        };
    }

    private static int cachedTextureBinding(int slot) {
        final GLContextState glCtx = ctx();
        if (slot == TextureTargets.TEXTURE_2D) return GLSMTextures.getBoundTextureForServerState(glCtx);
        return glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue()).getBindingAt(slot);
    }

    public static int glGetError() {
        rejectExitCapture();
        if (!RENDER_BACKEND.hasContext()) return 0;
        final GLSMInitConfig config = initConfig;
        if (config != null && config.isNoErrorChecks()) return 0;
        if (isCachingEnabled()) {
            if (DisplayListManager.getRecordMode() == DisplayListManager.RecordMode.NONE && ImmediateModeRecorder.isDrawing()) {
                GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
                return GL11.GL_NO_ERROR;
            }
            final int error = ctx().takeError();
            if (error != GL11.GL_NO_ERROR) return error;
        }
        return RENDER_BACKEND.getError();
    }

    public static String glGetString(int pname) {
        rejectExitCapture();
        if (!RENDER_BACKEND.hasContext()) return "no valid GL/render context";
        return RENDER_BACKEND.getString(pname);
    }

    public static String glGetStringi(int name, int index) {
        rejectExitCapture();
        if (!RENDER_BACKEND.hasContext()) return "no valid GL/render context";
        return RENDER_BACKEND.getStringi(name, index);
    }

    public static int glGetInteger(int pname, int index) {
        return glGetIntegeri(pname, index);
    }

    public static void glGetBoolean(int pname, int index, ByteBuffer params) {
        DeferredTextureBinding.consume();
        glGetBooleani_v(pname, index, params);
    }

    public static void checkGLError() {
            final int error = glGetError();
            if (error != GL11.GL_NO_ERROR) {
                throw new OpenGLException(error);
            }
        }

    public static void glGenQueries(IntBuffer ids) { RENDER_BACKEND.genQueries(ids); }

    public static void glGenQueries(int[] ids) {
            requireContext("glGenQueries");
            for (int i = 0; i < ids.length; i++) ids[i] = RENDER_BACKEND.genQueries();
        }

    public static int glGenQueries() {
            requireContext("glGenQueries");
            return RENDER_BACKEND.genQueries();
        }

    public static int glGetIntegeri(int pname, int index) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBinding(pname, index);
            return value != INVALID_VERTEX_BINDING_QUERY ? vertexBindingInt(pname, value) : 0;
        }
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return 0;
        return count == 0 ? indexedIntegerOrBackend(pname, index) : integerRasterComponent(pname, index, 0);
    }

    public static void glGetIntegeri(int pname, int index, IntBuffer params) {
        glGetIntegeri_v(pname, index, params);
    }

    public static void glGetIntegeri_v(int pname, int index, IntBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBinding(pname, index);
            if (value != INVALID_VERTEX_BINDING_QUERY) params.put(params.position(), vertexBindingInt(pname, value));
            return;
        }
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return;
        if (count != 0) {
            for (int i = 0; i < count; i++) params.put(params.position() + i, integerRasterComponent(pname, index, i));
            return;
        }
        params.put(params.position(), indexedIntegerOrBackend(pname, index));
    }

    public static void glGetIntegeri_v(int pname, int index, int[] params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (params.length == 0) return;
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBinding(pname, index);
            if (value != INVALID_VERTEX_BINDING_QUERY) params[0] = vertexBindingInt(pname, value);
            return;
        }
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return;
        if (count != 0) {
            for (int i = 0; i < Math.min(count, params.length); i++) params[i] = integerRasterComponent(pname, index, i);
            return;
        }
        params[0] = indexedIntegerOrBackend(pname, index);
    }

    public static void glGetBooleani_v(int pname, int index, ByteBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBinding(pname, index);
            if (value != INVALID_VERTEX_BINDING_QUERY) params.put(params.position(), (byte) (value != 0L ? GL11.GL_TRUE : GL11.GL_FALSE));
            return;
        }
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return;
        if (count != 0) {
            for (int i = 0; i < count; i++) params.put(params.position() + i, (byte) (rasterComponent(pname, index, i) != 0 ? GL11.GL_TRUE : GL11.GL_FALSE));
            return;
        }
        params.put(params.position(), (byte) (indexedIntegerOrBackend(pname, index) != 0 ? GL11.GL_TRUE : GL11.GL_FALSE));
    }

    public static boolean glGetBooleani(int pname, int index) {
        DeferredTextureBinding.consume();
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBinding(pname, index);
            return value != INVALID_VERTEX_BINDING_QUERY && value != 0L;
        }
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return false;
        return count == 0 ? indexedIntegerOrBackend(pname, index) != 0 : rasterComponent(pname, index, 0) != 0;
    }

    public static void glGetBooleani(int pname, int index, ByteBuffer params) {
        glGetBooleani_v(pname, index, params);
    }

    private static int indexedComponentCount(int pname, int index) {
        final int target = GLSMBuffers.indexedBufferTarget(pname);
        if (target != 0) {
            if (GLSMBuffers.checkIndexedBinding(target, index) == null) return -1;
            return shouldBypassCache() || index >= GLStateManager.INDEXED_BUFFER_SLOTS ? 0 : 1;
        }
        if (!isCachingEnabled()) return 0;
        final GLContextState glCtx = ctx();
        return switch (pname) {
            case GL11.GL_COLOR_WRITEMASK -> GLSMBlend.validateDrawBufferIndex(glCtx, index) ? 4 : -1;
            case GL11.GL_BLEND, GL11.GL_BLEND_SRC, GL11.GL_BLEND_DST, GL14.GL_BLEND_SRC_RGB,
                 GL14.GL_BLEND_DST_RGB, GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA,
                 GL14.GL_BLEND_EQUATION, GL20.GL_BLEND_EQUATION_ALPHA -> GLSMBlend.validateDrawBufferIndex(glCtx, index) ? 1 : -1;
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX -> GLSMRasterizer.validViewportRange(index, 1) ? 4 : -1;
            case GL11.GL_DEPTH_RANGE -> GLSMRasterizer.validViewportRange(index, 1) ? 2 : -1;
            case GL11.GL_SCISSOR_TEST -> GLSMRasterizer.validViewportRange(index, 1) ? 1 : -1;
            case GL32.GL_SAMPLE_MASK_VALUE -> {
                if (index == 0) yield 1;
                recordError(GL11.GL_INVALID_VALUE);
                yield -1;
            }
            default -> 0;
        };
    }

    private static double rasterComponent(int pname, int index, int field) {
        final GLContextState glCtx = ctx();
        return switch (pname) {
            case GL11.GL_COLOR_WRITEMASK -> (GLSMBlend.bufferColorMask(glCtx, index) >> field) & 1;
            case GL11.GL_BLEND -> GLSMEnable.isBufferBlendEnabled(glCtx, index) ? 1 : 0;
            case GL11.GL_SCISSOR_TEST -> GLSMEnable.isScissorEnabled(glCtx, index) ? 1 : 0;
            case GL32.GL_SAMPLE_MASK_VALUE -> glCtx.sampleMaskValue;
            case GL11.GL_BLEND_SRC, GL11.GL_BLEND_DST, GL14.GL_BLEND_SRC_RGB,
                 GL14.GL_BLEND_DST_RGB, GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA -> GLSMBlend.getBufferBlendFactor(glCtx, index, pname);
            case GL14.GL_BLEND_EQUATION -> GLSMBlend.bufferBlendEquation(glCtx, index, false);
            case GL20.GL_BLEND_EQUATION_ALPHA -> GLSMBlend.bufferBlendEquation(glCtx, index, true);
            case GL11.GL_VIEWPORT -> GLSMRasterizer.viewportValue(glCtx, index, field);
            case GL11.GL_SCISSOR_BOX -> GLSMRasterizer.scissorValue(glCtx, index, field);
            case GL11.GL_DEPTH_RANGE -> GLSMDepthStencilAlpha.depthRangeValue(glCtx, index, field != 0);
            default -> GLSMBuffers.indexedBufferValue(pname, index);
        };
    }

    private static int integerRasterComponent(int pname, int index, int field) {
        final double value = rasterComponent(pname, index, field);
        return switch (pname) {
            case GL11.GL_VIEWPORT -> LegacyQueries.lround((float) value);
            case GL11.GL_DEPTH_RANGE -> (int) (Integer.MAX_VALUE * value);
            default -> (int) value;
        };
    }

    public static boolean glGetBoolean(int pname, int index) {
        return glGetBooleani(pname, index);
    }

    public static void glGetInteger(int pname, int index, IntBuffer params) {
        glGetIntegeri_v(pname, index, params);
    }

    public static float glGetFloati(int pname, int index) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return 0;
        return count == 0 ? RENDER_BACKEND.getFloatIndexed(pname, index) : (float) rasterComponent(pname, index, 0);
    }

    public static void glGetFloati_v(int pname, int index, FloatBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count == 0) params.put(params.position(), RENDER_BACKEND.getFloatIndexed(pname, index));
        for (int i = 0, length = Math.min(count, params.remaining()); i < length; i++) {
            params.put(params.position() + i, (float) rasterComponent(pname, index, i));
        }
    }

    public static void glGetFloati_v(int pname, int index, float[] params) {
        if (params.length == 0) return;
        glGetFloati_v(pname, index, FloatBuffer.wrap(params));
    }

    public static void glGetFloat(int pname, int index, FloatBuffer params) {
        glGetFloati_v(pname, index, params);
    }

    public static float glGetFloat(int pname, int index) {
        return glGetFloati(pname, index);
    }

    public static void glGetFloati(int pname, int index, FloatBuffer params) {
        glGetFloati_v(pname, index, params);
    }

    public static double glGetDoublei(int pname, int index) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count < 0) return 0;
        return count == 0 ? RENDER_BACKEND.getDoubleIndexed(pname, index) : rasterComponent(pname, index, 0);
    }

    public static void glGetDoublei_v(int pname, int index, DoubleBuffer params) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final int count = indexedComponentCount(pname, index);
        if (count == 0) params.put(params.position(), RENDER_BACKEND.getDoubleIndexed(pname, index));
        for (int i = 0, length = Math.min(count, params.remaining()); i < length; i++) {
            params.put(params.position() + i, rasterComponent(pname, index, i));
        }
    }

    public static void glGetDoublei_v(int pname, int index, double[] params) {
        if (params.length == 0) return;
        glGetDoublei_v(pname, index, DoubleBuffer.wrap(params));
    }

    public static void glGetDouble(int pname, int index, DoubleBuffer params) {
        glGetDoublei_v(pname, index, params);
    }

    public static double glGetDouble(int pname, int index) {
        return glGetDoublei(pname, index);
    }

    public static void glGetDoublei(int pname, int index, DoubleBuffer params) {
        glGetDoublei_v(pname, index, params);
    }

    static final int GL_VERTEX_BINDING_BUFFER = 0x8F4F;
    private static final long INVALID_VERTEX_BINDING_QUERY = Long.MIN_VALUE;

    private static boolean useVertexQueryCache() {
        return isCachingEnabled() && (!shouldBypassCache() || !RENDER_BACKEND.isOpenGL());
    }

    static boolean isVertexBindingQuery(int pname) {
        return switch (pname) {
            case GL_VERTEX_BINDING_BUFFER, GL43.GL_VERTEX_BINDING_OFFSET,
                 GL43.GL_VERTEX_BINDING_STRIDE, GL43.GL_VERTEX_BINDING_DIVISOR -> useVertexQueryCache() && ctx().vaos.isInitialized();
            default -> false;
        };
    }

    private static long vertexBinding(int pname, int index) {
        if (!GLSMVertexInput.isValidBinding(index)) {
            recordError(GL11.GL_INVALID_VALUE);
            return INVALID_VERTEX_BINDING_QUERY;
        }
        final VAOManager vaos = ctx().vaos;
        return switch (pname) {
            case GL_VERTEX_BINDING_BUFFER -> vaos.bindingBuffer(index);
            case GL43.GL_VERTEX_BINDING_OFFSET -> vaos.bindingOffset(index);
            case GL43.GL_VERTEX_BINDING_STRIDE -> vaos.bindingStride(index);
            case GL43.GL_VERTEX_BINDING_DIVISOR -> vaos.bindingDivisor(index);
            default -> throw new IllegalArgumentException("Not a vertex binding query: " + pname);
        };
    }

    private static int vertexBindingInt(int pname, long value) {
        if (pname == GL43.GL_VERTEX_BINDING_OFFSET) return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
        return (int) value;
    }

    private static int vertexAttribQuerySize(int index, int pname) {
        if (!GLSMVertexInput.isValidAttrib(index)) {
            recordError(GL11.GL_INVALID_VALUE);
            return 0;
        }
        return switch (pname) {
            case GL20.GL_CURRENT_VERTEX_ATTRIB -> {
                if (index != 0) yield 4;
                recordError(GL11.GL_INVALID_OPERATION);
                yield 0;
            }
            case GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE,
                 GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE,
                 GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING,
                 GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER, GL43.GL_VERTEX_ATTRIB_ARRAY_LONG,
                 GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR, GL43.GL_VERTEX_ATTRIB_BINDING,
                 GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET -> 1;
            default -> {
                recordError(GL11.GL_INVALID_ENUM);
                yield 0;
            }
        };
    }

    private static boolean useVertexAttribCache(int pname) {
        return useVertexQueryCache() && (pname == GL20.GL_CURRENT_VERTEX_ATTRIB || ctx().vaos.isInitialized());
    }

    private static int vertexAttribParam(VAOManager vaos, int index, int pname) {
        final VAOManager.Attrib attrib = vaos.generic(index);
        return switch (pname) {
            case GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED -> vaos.isGenericEnabled(index) ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE -> attrib != null && attrib.size != 0 ? attrib.size : 4;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE -> attrib != null && attrib.size != 0 ? attrib.type : GL11.GL_FLOAT;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE -> attrib != null ? attrib.stride : 0;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED -> attrib != null && attrib.normalized ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING -> vaos.bindingBuffer(vaos.attribBinding(index));
            case GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER -> attrib != null && attrib.integer ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL43.GL_VERTEX_ATTRIB_ARRAY_LONG -> GL11.GL_FALSE;
            case GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR -> vaos.bindingDivisor(vaos.attribBinding(index));
            case GL43.GL_VERTEX_ATTRIB_BINDING -> vaos.attribBinding(index);
            case GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET -> vaos.attribRelativeOffset(index);
            default -> throw new IllegalArgumentException("Not a vertex attribute query: " + pname);
        };
    }

    private static double vertexAttribValue(GLContextState glCtx, int index, int pname, int lane) {
        if (pname != GL20.GL_CURRENT_VERTEX_ATTRIB) return vertexAttribParam(glCtx.vaos, index, pname);
        final int value = glCtx.genericCurrent[index * 4 + lane];
        return switch (glCtx.genericCurrentKind[index]) {
            case GLSMCurrentAttribs.KIND_INT -> value;
            case GLSMCurrentAttribs.KIND_UINT -> Integer.toUnsignedLong(value);
            default -> Float.intBitsToFloat(value);
        };
    }

    private static int vertexAttribIntValue(GLContextState glCtx, int index, int pname, int lane, int kind) {
        if (pname != GL20.GL_CURRENT_VERTEX_ATTRIB) return vertexAttribParam(glCtx.vaos, index, pname);
        if (kind != GLSMCurrentAttribs.KIND_FLOAT && glCtx.genericCurrentKind[index] != GLSMCurrentAttribs.KIND_FLOAT) {
            return glCtx.genericCurrent[index * 4 + lane];
        }
        return (int) vertexAttribValue(glCtx, index, pname, lane);
    }

    private static void backendVertexAttribInt(int index, int pname, IntBuffer params, int kind) {
        switch (kind) {
            case GLSMCurrentAttribs.KIND_INT -> RENDER_BACKEND.getVertexAttribIiv(index, pname, params);
            case GLSMCurrentAttribs.KIND_UINT -> RENDER_BACKEND.getVertexAttribIuiv(index, pname, params);
            default -> RENDER_BACKEND.getVertexAttribi(index, pname, params);
        }
    }

    private static int vertexAttribInt(int index, int pname, int kind) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (useVertexAttribCache(pname)) {
            return vertexAttribQuerySize(index, pname) == 0 ? 0 : vertexAttribIntValue(glCtx, index, pname, 0, kind);
        }
        final IntBuffer scratch = glCtx.vertexAttribQueryScratch;
        scratch.clear().put(0, 0);
        backendVertexAttribInt(index, pname, scratch, kind);
        return scratch.get(0);
    }

    private static void vertexAttribInt(int index, int pname, IntBuffer params, int kind) {
        rejectExitCapture();
        if (!useVertexAttribCache(pname)) {
            backendVertexAttribInt(index, pname, params, kind);
            return;
        }
        final int count = vertexAttribQuerySize(index, pname);
        final GLContextState glCtx = ctx();
        final int position = params.position();
        for (int i = 0; i < count; i++) params.put(position + i, vertexAttribIntValue(glCtx, index, pname, i, kind));
    }

    private static void vertexAttribInt(int index, int pname, int[] params, int kind) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!useVertexAttribCache(pname)) {
            final IntBuffer scratch = glCtx.vertexAttribQueryScratch;
            scratch.clear();
            backendVertexAttribInt(index, pname, scratch, kind);
            final int count = Math.min(params.length, pname == GL20.GL_CURRENT_VERTEX_ATTRIB ? 4 : 1);
            for (int i = 0; i < count; i++) params[i] = scratch.get(i);
            return;
        }
        final int count = Math.min(vertexAttribQuerySize(index, pname), params.length);
        for (int i = 0; i < count; i++) params[i] = vertexAttribIntValue(glCtx, index, pname, i, kind);
    }

    public static void glGetVertexAttribfv(int index, int pname, FloatBuffer params) {
        rejectExitCapture();
        if (!useVertexAttribCache(pname)) {
            RENDER_BACKEND.getVertexAttribfv(index, pname, params);
            return;
        }
        final int count = vertexAttribQuerySize(index, pname);
        final GLContextState glCtx = ctx();
        final int position = params.position();
        for (int i = 0; i < count; i++) params.put(position + i, (float) vertexAttribValue(glCtx, index, pname, i));
    }

    public static void glGetVertexAttribfv(int index, int pname, float[] params) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!useVertexAttribCache(pname)) {
            final FloatBuffer scratch = glCtx.queryScratch;
            scratch.clear();
            RENDER_BACKEND.getVertexAttribfv(index, pname, scratch);
            final int count = Math.min(params.length, pname == GL20.GL_CURRENT_VERTEX_ATTRIB ? 4 : 1);
            for (int i = 0; i < count; i++) params[i] = scratch.get(i);
            return;
        }
        final int count = Math.min(vertexAttribQuerySize(index, pname), params.length);
        for (int i = 0; i < count; i++) params[i] = (float) vertexAttribValue(glCtx, index, pname, i);
    }

    public static void glGetVertexAttribdv(int index, int pname, DoubleBuffer params) {
        rejectExitCapture();
        if (!useVertexAttribCache(pname)) {
            RENDER_BACKEND.getVertexAttribdv(index, pname, params);
            return;
        }
        final int count = vertexAttribQuerySize(index, pname);
        final GLContextState glCtx = ctx();
        final int position = params.position();
        for (int i = 0; i < count; i++) params.put(position + i, vertexAttribValue(glCtx, index, pname, i));
    }

    public static void glGetVertexAttribdv(int index, int pname, double[] params) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!useVertexAttribCache(pname)) {
            final DoubleBuffer scratch = glCtx.queryScratchDouble;
            scratch.clear();
            RENDER_BACKEND.getVertexAttribdv(index, pname, scratch);
            final int count = Math.min(params.length, pname == GL20.GL_CURRENT_VERTEX_ATTRIB ? 4 : 1);
            for (int i = 0; i < count; i++) params[i] = scratch.get(i);
            return;
        }
        final int count = Math.min(vertexAttribQuerySize(index, pname), params.length);
        for (int i = 0; i < count; i++) params[i] = vertexAttribValue(glCtx, index, pname, i);
    }

    private static boolean validVertexAttribPointerQuery(int index, int pname) {
        if (!useVertexAttribCache(pname)) return true;
        if (!GLSMVertexInput.isValidAttrib(index)) {
            recordError(GL11.GL_INVALID_VALUE);
            return false;
        }
        if (pname == GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER) return true;
        recordError(GL11.GL_INVALID_ENUM);
        return false;
    }

    private static long vertexAttribPointer(int index, int pname) {
        return useVertexAttribCache(pname) ? ctx().vaos.attribPointer(index) : RENDER_BACKEND.getVertexAttribPointer(index, pname);
    }

    public static long glGetVertexAttribPointer(int index, int pname) {
        rejectExitCapture();
        return validVertexAttribPointerQuery(index, pname) ? vertexAttribPointer(index, pname) : 0L;
    }

    public static ByteBuffer glGetVertexAttribPointer(int index, int pname, long resultSize) {
        final long pointer = glGetVertexAttribPointer(index, pname);
        return pointer == 0L ? null : MemoryUtilities.memByteBuffer(pointer, Math.toIntExact(resultSize));
    }

    public static void glGetVertexAttribPointer(int index, int pname, ByteBuffer params) {
        rejectExitCapture();
        if (validVertexAttribPointerQuery(index, pname)) {
            MemoryUtilities.memPutAddress(MemoryUtilities.memAddress(params), vertexAttribPointer(index, pname));
        }
    }

    public static void glGetVertexAttribPointerv(int index, int pname, PointerBuffer params) {
        rejectExitCapture();
        if (validVertexAttribPointerQuery(index, pname)) params.put(params.position(), vertexAttribPointer(index, pname));
    }

    public static int glGetVertexAttribi(int index, int pname) {
        return vertexAttribInt(index, pname, GLSMCurrentAttribs.KIND_FLOAT);
    }

    public static void glGetVertexAttribiv(int index, int pname, IntBuffer params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_FLOAT);
    }

    public static void glGetVertexAttribiv(int index, int pname, int[] params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_FLOAT);
    }

    public static void glGetVertexAttrib(int index, int pname, IntBuffer params) {
        glGetVertexAttribiv(index, pname, params);
    }

    public static void glGetVertexAttrib(int index, int pname, FloatBuffer params) {
        glGetVertexAttribfv(index, pname, params);
    }

    public static void glGetVertexAttrib(int index, int pname, DoubleBuffer params) {
        glGetVertexAttribdv(index, pname, params);
    }

    public static int glGetVertexAttribIi(int index, int pname) {
        return vertexAttribInt(index, pname, GLSMCurrentAttribs.KIND_INT);
    }

    public static int glGetVertexAttribIui(int index, int pname) {
        return vertexAttribInt(index, pname, GLSMCurrentAttribs.KIND_UINT);
    }

    public static void glGetVertexAttribIiv(int index, int pname, IntBuffer params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_INT);
    }

    public static void glGetVertexAttribIiv(int index, int pname, int[] params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_INT);
    }

    public static void glGetVertexAttribIuiv(int index, int pname, IntBuffer params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_UINT);
    }

    public static void glGetVertexAttribIuiv(int index, int pname, int[] params) {
        vertexAttribInt(index, pname, params, GLSMCurrentAttribs.KIND_UINT);
    }

    public static void glGetVertexAttribI(int index, int pname, IntBuffer params) {
        glGetVertexAttribIiv(index, pname, params);
    }

    public static void glGetVertexAttribIu(int index, int pname, IntBuffer params) {
        glGetVertexAttribIuiv(index, pname, params);
    }

    public static void glBeginQuery(int target, int id) {
        rejectExitCapture();
        if (!DepthEcho.replaying()) RENDER_BACKEND.beginQuery(target, id);
    }

    public static void glEndQuery(int target) {
        rejectExitCapture();
        if (!DepthEcho.replaying()) RENDER_BACKEND.endQuery(target);
    }

    public static void glDeleteQueries(int id) { rejectExitCapture(); RENDER_BACKEND.deleteQueries(id); }

    public static void glGetQueryObjectui(int id, int pname, IntBuffer params) { rejectExitCapture(); RENDER_BACKEND.getQueryObjectui(id, pname, params); }

    public static int glGetQueryObjecti(int id, int pname) { rejectExitCapture(); return RENDER_BACKEND.getQueryObjecti(id, pname); }

    public static void glQueryCounter(int id, int target) { rejectExitCapture(); RENDER_BACKEND.queryCounter(id, target); }

    public static long glGetQueryObjectui64(int id, int pname) { rejectExitCapture(); return RENDER_BACKEND.getQueryObjectui64(id, pname); }

    public static boolean glIsQuery(int query) { rejectExitCapture(); return RENDER_BACKEND.isQuery(query); }
}
