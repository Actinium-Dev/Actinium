package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

/** Converts only the completed display image, after reconstruction and vanilla post-processing. */
public final class ColorSpaceConverter implements AutoCloseable {
    private final boolean packCorrectsColors;
    private DisplayColorSpace colorSpace = DisplayColorSpace.SRGB;
    private int program;
    private int vao;
    private GlFramebuffer output;
    private int texture;
    private int width;
    private int height;
    private int format;

    public ColorSpaceConverter(boolean packCorrectsColors) {
        this.packCorrectsColors = packCorrectsColors;
    }

    public void process(Framebuffer display, DisplayColorSpace requested) {
        if (packCorrectsColors) return;
        if (requested == DisplayColorSpace.SRGB) {
            if (program != 0) close();
            return;
        }

        BatchStateGuard.beforeChange();
        DeferredTextureBinding.consumeNow();
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int read = GLSMFramebuffer.getReadFramebuffer();
        int previousProgram = GLSMPrograms.getActiveProgram();
        int previousVao = GLSMVertexInput.getBoundVAO();
        int activeUnit = GLSMTextures.getActiveTextureUnitForServerState();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        int previousTexture = GLSMTextures.getBoundTextureForServerState();
        int previousSampler = RenderSystem.getBoundSampler(0);
        boolean discard = GLSMEnable.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
        boolean layers = GLSMBlend.isLayerBlending();
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_ENABLE_BIT
            | GL11.GL_POLYGON_BIT | GL11.GL_SCISSOR_BIT | GL11.GL_VIEWPORT_BIT);
        try {
            RenderSystem.bindSamplerToUnit(0, 0);
            if (requested != colorSpace) selectProgram(requested);
            prepareOutput(display);
            output.bind();
            GLSMRasterizer.glViewport(0, 0, width, height);
            GLSMRasterizer.disableScissorTest();
            GLSMRasterizer.disableCull();
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            if (discard) GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            if (GLSMRasterizer.anyClipPlaneEnabled()) {
                for (int i = 0; i < GLStateManager.MAX_CLIP_PLANES; i++) GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0 + i);
            }
            GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
            GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
            GLSMDepthStencilAlpha.disableDepthTest();
            GLSMDepthStencilAlpha.disableAlphaTest();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMBlend.setLayerBlending(false);
            GLSMBlend.disableBlend();
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, display.framebufferTexture);
            GLSMPrograms.glUseProgram(program);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            RenderSystem.copyTexSubImage2D(display.framebufferTexture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMVertexInput.glBindVertexArray(previousVao);
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            RenderSystem.bindSamplerToUnit(0, previousSampler);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + activeUnit);
            GLSMBlend.setLayerBlending(layers);
            if (discard) GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GLSMAttribStack.glPopAttrib();
        }
    }

    private void selectProgram(DisplayColorSpace requested) {
        var defines = ShaderConstants.builder().add(requested.name()).build();
        String vertex = ShaderLoader.getShaderSource("actinium:fullscreen.vert");
        String fragment = ShaderParser.parseShader(ShaderLoader.getShaderSource("actinium:display_color.frag"),
            ShaderLoader::getShaderSource, defines);
        int next = ProgramBuilder.compileGraphics("iris_display_" + requested.name(), null, vertex, null, null, null,
            fragment, GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        destroyProgram();
        program = next;
        DepthColorStorage.registerOwnedProgram(program);
        GLSMPrograms.glUseProgram(program);
        RenderSystem.uniform1i(RenderSystem.getUniformLocation(program, "inputColor"), 0);
        colorSpace = requested;
        if (GLSMPerfDebug.isEnabled()) Iris.logger.info("[IrisDisplayColor] space={} program={}", colorSpace, program);
    }

    private void prepareOutput(Framebuffer display) {
        int sourceFormat = TextureInfoCache.INSTANCE.getInfo(display.framebufferTexture).getInternalFormat();
        int outputFormat = switch (sourceFormat) {
            case GL30.GL_RGBA16F, GL30.GL_RGBA32F -> sourceFormat;
            default -> GL11.GL_RGBA8;
        };
        if (output != null && width == display.framebufferWidth && height == display.framebufferHeight
                && format == outputFormat) return;
        if (output == null) {
            output = new GlFramebuffer();
            vao = GLSMVertexInput.glGenVertexArrays();
            texture = GLSMTextures.glGenTextures();
            output.drawBuffers(new int[]{0});
            output.readBuffer(0);
        }
        RenderSystem.texImage2D(texture, GL11.GL_TEXTURE_2D, 0, outputFormat, display.framebufferWidth,
            display.framebufferHeight, 0, GL11.GL_RGBA, outputFormat == GL11.GL_RGBA8 ? GL11.GL_UNSIGNED_BYTE : GL11.GL_FLOAT, null);
        RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        output.addColorAttachment(0, texture);
        int status = output.checkStatus();
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Incomplete color conversion framebuffer 0x" + Integer.toHexString(status));
        }
        width = display.framebufferWidth;
        height = display.framebufferHeight;
        format = outputFormat;
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisDisplayColor] output={}x{} format=0x{} texture={}", width, height,
                Integer.toHexString(format), texture);
        }
    }

    private void destroyProgram() {
        if (program == 0) return;
        DepthColorStorage.unregisterOwnedProgram(program);
        GLSMPrograms.glDeleteProgram(program);
        program = 0;
    }

    @Override
    public void close() {
        destroyProgram();
        if (output != null) {
            output.destroy();
            GLSMTextures.glDeleteTextures(texture);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            output = null;
        }
        colorSpace = DisplayColorSpace.SRGB;
    }
}
