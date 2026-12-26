package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredAlphaHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.EXTTextureMirrorClamp;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParameterValidationGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void enableCaching() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("ParameterValidationGLTest");
    }

    private static void rejected(int expected, Runnable call) {
        call.run();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(expected, GLSMQueries.glGetError());
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    @Test
    void invalidBlendAndAlphaNeverReachDeferredOverrides() {
        DeferredBlendHandler previousBlend = GLSMHooks.blendHandler;
        DeferredAlphaHandler previousAlpha = GLSMHooks.alphaHandler;
        DeferredBlendHandler blend = mock(DeferredBlendHandler.class);
        DeferredAlphaHandler alpha = mock(DeferredAlphaHandler.class);
        when(blend.isBlendLocked()).thenReturn(true);
        when(alpha.isAlphaTestLocked()).thenReturn(true);
        GLSMHooks.blendHandler = blend;
        GLSMHooks.alphaHandler = alpha;
        try {
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMBlend.glBlendFunc(GL11.GL_ONE, -1));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, -1, GL11.GL_ONE));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glAlphaFunc(-1, 0.5f));
            verify(blend, never()).deferBlendFunc(anyInt(), anyInt(), anyInt(), anyInt());
            verify(alpha, never()).deferAlphaFunc(anyInt(), anyFloat());
        } finally {
            GLSMHooks.blendHandler = previousBlend;
            GLSMHooks.alphaHandler = previousAlpha;
        }
    }

    @Test
    void invalidEnumsPreserveBlendDepthAndStencilState() {
        GLContextState state = GLStateManager.ctx();
        int equation = state.blendState.getEquationRgb();
        int depth = state.depthState.getFunc();
        int stencil = state.stencilState.getFuncBack();
        int pass = state.stencilState.getZPassOpFront();
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMBlend.glBlendEquation(-1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMBlend.glBlendEquationSeparate(GL14.GL_MAX, -1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMBlend.glLogicOp(-1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glDepthFunc(-1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilFunc(-1, 1, 0));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, -1, 1, 0));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(-1, 0));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, -1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, -1, GL11.GL_KEEP, GL11.GL_REPLACE));
        assertEquals(equation, state.blendState.getEquationRgb());
        assertEquals(depth, state.depthState.getFunc());
        assertEquals(stencil, state.stencilState.getFuncBack());
        assertEquals(pass, state.stencilState.getZPassOpFront());
    }

    @Test
    void rasterErrorsKeepFirstErrorAndPreserveValuesWithChecksDisabled() {
        float width = GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH);
        float size = GLSMQueries.glGetFloat(GL11.GL_POINT_SIZE);
        rejected(GL11.GL_INVALID_VALUE, () -> {
            GLSMRasterizer.glLineWidth(0);
            GLSMRasterizer.glFrontFace(-1);
        });
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glHint(-1, GL11.GL_FASTEST));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glCullFace(-1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT, -1));
        rejected(GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glClipPlane(-1, BufferUtils.createDoubleBuffer(4)));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glPointParameterf(GL14.GL_POINT_SIZE_MIN, -1));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, -1));
        GLStateManager.applyInitConfig(GLSMInitConfig.builder().noErrorChecks(true).build());
        try {
            GLSMRasterizer.glPointSize(-1);
            GLSMRasterizer.glLineWidth(-1);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(width, GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH));
            assertEquals(size, GLSMQueries.glGetFloat(GL11.GL_POINT_SIZE));
        } finally {
            installDefaultGlsmConfig();
        }
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    @Test
    void filterAndWrapAreCheckedBeforeTextureCacheWrites() {
        int texture = GLSMTextures.glGenTextures();
        int target = GL11.GL_TEXTURE_2D;
        try {
            GLSMTextures.glBindTexture(target, texture);
            GLSMTextures.glTexParameterf(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameterf(target, GL11.GL_TEXTURE_WRAP_S, -1));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameteri(GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameterf(GL32.GL_TEXTURE_2D_MULTISAMPLE, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR));
            rejected(GL11.GL_INVALID_ENUM, () -> new DSAARB().texParameteri(texture, target, GL14.GL_TEXTURE_COMPARE_FUNC, -1));
            assertEquals(GL11.GL_NEAREST, GLSMTextures.glGetTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER));
            assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER));
            assertEquals(GL12.GL_CLAMP_TO_EDGE, GLSMTextures.glGetTexParameteri(target, GL11.GL_TEXTURE_WRAP_S));
            if (!GL.getCapabilities().GL_EXT_texture_mirror_clamp) {
                rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_S,
                    EXTTextureMirrorClamp.GL_MIRROR_CLAMP_TO_BORDER_EXT));
                assertEquals(GL12.GL_CLAMP_TO_EDGE, GLSMTextures.glGetTexParameteri(target, GL11.GL_TEXTURE_WRAP_S));
            }
        } finally {
            GLSMTextures.glBindTexture(target, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void rejectedAnisotropyLeavesTheIntegerSettingIntact() {
        assumeTrue(GL.getCapabilities().GL_EXT_texture_filter_anisotropic || GL.getCapabilities().GL_ARB_texture_filter_anisotropic);
        int target = GL11.GL_TEXTURE_2D;
        int parameter = EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT;
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(target, texture);
            GLSMTextures.glTexParameteri(target, parameter, 2);
            rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glTexParameterf(target, parameter, 0.5f));
            assertEquals(2f, GLSMTextures.glGetTexParameterf(target, parameter));
            assertEquals(2f, GL11.glGetTexParameterf(target, parameter));
        } finally {
            GLSMTextures.glBindTexture(target, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void pendingEntityDrawsKeepTheirParametersUntilAValidTextureChange() {
        assumeTrue(GL.getCapabilities().OpenGL45 || GL.getCapabilities().GL_ARB_direct_state_access);
        final int target = GL11.GL_TEXTURE_2D;
        final int texture = GLSMTextures.glGenTextures();
        final int previousBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final Runnable previousDraw = BatchStateGuard.framebufferDraw;
        try {
            GLSMTextures.glBindTexture(target, texture);
            GLStateManager.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            final List<Integer> observed = new ArrayList<>();
            BatchStateGuard.framebufferDraw = () -> observed.add(GL11.glGetTexParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R));
            rejected(GL11.GL_INVALID_ENUM, () -> GLStateManager.glTextureParameteriv(texture,
                GL33.GL_TEXTURE_SWIZZLE_RGBA, new int[]{GL11.GL_BLUE, GL11.GL_GREEN, GL11.GL_RED, -1}));
            GLStateManager.glTextureParameterf(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            assertTrue(observed.isEmpty());

            GLStateManager.glTextureParameteriv(texture, GL33.GL_TEXTURE_SWIZZLE_RGBA,
                new int[]{GL11.GL_BLUE, GL11.GL_GREEN, GL11.GL_RED, GL11.GL_ALPHA});
            assertEquals(List.of(GL11.GL_RED), observed);
            GLStateManager.glTextureParameterf(texture, GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_GREEN);
            assertEquals(List.of(GL11.GL_RED, GL11.GL_BLUE), observed);
            assertEquals(GL11.GL_GREEN, GL11.glGetTexParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            BatchStateGuard.framebufferDraw = previousDraw;
            GLSMTextures.glBindTexture(target, previousBinding);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void vectorWritesShareTheScalarCacheAndRejectNegativeMipLevels() {
        assumeTrue(GL.getCapabilities().OpenGL45 || GL.getCapabilities().GL_ARB_direct_state_access);
        int target = GL11.GL_TEXTURE_2D;
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(target, texture);
            GLStateManager.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            IntBuffer values = BufferUtils.createIntBuffer(2).put(-1).put(GL11.GL_LINEAR).position(1);
            new DSAARB().texParameteriv(texture, target, GL11.GL_TEXTURE_MAG_FILTER, values);
            assertEquals(1, values.position());
            assertEquals(GL11.GL_LINEAR, GLSMTextures.glGetTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER));
            GLStateManager.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER));
            GLStateManager.glTextureParameterfv(texture, GL11.GL_TEXTURE_MAG_FILTER, new float[]{GL11.GL_LINEAR});
            assertEquals(GL11.GL_LINEAR, GLSMTextures.glGetTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER));
            GLStateManager.glTextureParameteriv(texture, GL12.GL_TEXTURE_MAX_LEVEL, new int[]{2});
            rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, -1));
            rejected(GL11.GL_INVALID_VALUE, () -> GLStateManager.glTextureParameterfv(texture, GL12.GL_TEXTURE_BASE_LEVEL, new float[]{-1}));
            assertEquals(2, GLSMTextures.glGetTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL));
            assertEquals(2, GL11.glGetTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL));
            assertEquals(0, GL11.glGetTexParameteri(target, GL12.GL_TEXTURE_BASE_LEVEL));
        } finally {
            GLSMTextures.glBindTexture(target, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void swizzleChecksEveryComponentFromTheCurrentBufferPosition() {
        assumeTrue(GL.getCapabilities().OpenGL33);
        int texture = GLSMTextures.glGenTextures();
        int target = GL11.GL_TEXTURE_2D;
        int rgba = GL33.GL_TEXTURE_SWIZZLE_RGBA;
        try {
            GLSMTextures.glBindTexture(target, texture);
            IntBuffer ints = BufferUtils.createIntBuffer(5);
            ints.put(new int[]{-1, GL11.GL_BLUE, GL11.GL_GREEN, GL11.GL_RED, -1}).position(1);
            FloatBuffer floats = BufferUtils.createFloatBuffer(4);
            floats.put(new float[]{GL11.GL_RED, GL11.GL_BLUE, -1, GL11.GL_ONE}).flip();
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameter(target, rgba, ints));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameter(target, rgba, floats));
            rejected(GL11.GL_INVALID_ENUM, () -> new DSAARB().texParameteriv(texture, target, rgba, ints));
            rejected(GL11.GL_INVALID_ENUM, () -> GLStateManager.glTextureParameteriv(texture, rgba,
                new int[]{GL11.GL_RED, GL11.GL_GREEN, GL11.GL_BLUE, -1}));
            rejected(GL11.GL_INVALID_ENUM, () -> GLStateManager.glTextureParameterfv(texture, rgba,
                new float[]{GL11.GL_RED, GL11.GL_GREEN, -1, GL11.GL_ONE}));
            rejected(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glTexParameteri(target, rgba, GL11.GL_RED));
            ints.put(4, GL11.GL_ONE);
            GLSMTextures.glTexParameter(target, rgba, ints);
            assertEquals(1, ints.position());
            assertEquals(GL11.GL_BLUE, GL11.glGetTexParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R));
            assertThrows(IllegalArgumentException.class, () -> GLStateManager.glTexParameteriv(target, rgba, new int[]{GL11.GL_RED}));
            GLStateManager.glTexParameterfv(target, rgba, new float[]{GL11.GL_GREEN, GL11.GL_RED, GL11.GL_BLUE, GL11.GL_ONE});
            assertEquals(GL11.GL_GREEN, GL11.glGetTexParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMTextures.glBindTexture(target, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void imageErrorsLeaveTheBindingIntact() {
        ImageUnitBinding unit = GLStateManager.getImageUnitBinding(0);
        ImageUnitBinding previous = new ImageUnitBinding().set(unit);
        int pastEnd = GLStateManager.getImageUnits().size();
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindImageTexture(pastEnd, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindImageTexture(0, 0, -1, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, -1, GL15.GL_READ_ONLY, GL30.GL_R8));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, -1, GL30.GL_R8));
        rejected(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGB8));
        assertTrue(previous.sameAs(unit));
    }
}
