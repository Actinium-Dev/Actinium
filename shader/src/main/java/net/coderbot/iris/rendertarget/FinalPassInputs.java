package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.rendertarget.ShaderFrame.ColorSpace;
import net.coderbot.iris.shaderpack.TemporalDirectives;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL42;

/** Publishes the completed side of each composite buffer and scopes any replacement to the final programs. */
public final class FinalPassInputs {
    private final TemporalDirectives inputs;
    private final RenderTargets targets;
    private final IntSet flipped;
    private final CustomUniforms uniforms;
    private final @Nullable Vector2fc jitter;
    private final int sceneFormat;
    private int replacement;
    private int replacementFilter;

    public FinalPassInputs(TemporalDirectives inputs, RenderTargets targets, IntSet flipped, CustomUniforms uniforms) {
        this.inputs = inputs;
        this.targets = targets;
        this.flipped = flipped;
        this.uniforms = uniforms;
        validateSizes();
        this.sceneFormat = inputs.scene() < 0 ? 0 : switch (targets.get(inputs.scene()).getInternalFormat()) {
            case RGBA, RGBA8 -> GL11.GL_RGBA8;
            case RGBA16F, RGBA32F -> targets.get(inputs.scene()).getInternalFormat().getGlFormat();
            default -> throw new IllegalArgumentException("actinium.temporal.scene requires RGBA8, RGBA16F or RGBA32F");
        };
        if (inputs.motion() >= 0 && targets.get(inputs.motion()).getInternalFormat() != InternalTextureFormat.RG16F) {
            throw new IllegalArgumentException("actinium.temporal.motion requires RG16F");
        }
        this.jitter = inputs.jitter() == null ? null : uniforms.retainTemporalJitter(inputs.jitter());
    }

    /** PackDirectives validates resize behavior. Check the actual attachments once at pipeline creation. */
    private void validateSizes() {
        int width = targets.getCurrentWidth();
        int height = targets.getCurrentHeight();
        validate(inputs.scene(), width, height);
        validate(inputs.motion(), width, height);
        validate(inputs.motionMask(), width, height);
        validate(inputs.exposure(), 1, 1);
        validate(inputs.reactiveMask(), width, height);
        validate(inputs.transparencyMask(), width, height);
    }

    private void validate(int index, int width, int height) {
        if (index < 0) return;
        if (index >= targets.getRenderTargetCount()) {
            throw new IllegalArgumentException("Temporal colortex" + index + " is not available in this pack");
        }
        RenderTarget target = targets.getOrCreate(index);
        if (target.getWidth() != width || target.getHeight() != height) {
            throw new IllegalArgumentException("Temporal colortex" + index + " must be " + width + "x" + height
                + ", got " + target.getWidth() + "x" + target.getHeight());
        }
        if (target.getInternalFormat().getPixelFormat().isInteger()) {
            throw new IllegalArgumentException("Temporal colortex" + index + " cannot use an integer sampler");
        }
    }

    /** Requests reconstruction before tone mapping only for packs that explicitly select a scene buffer. */
    public void beforeFinal() {
        if (inputs.scene() < 0 || !WorldViewBridge.temporalActive()) return;
        replacement = publish(true);
        if (replacement != 0) {
            targets.setFinalScene(inputs.scene(), replacement);
            uniforms.refreshViewport();
        }
    }

    /** The auxiliary-only path observes final compute writes and the completed history copies. */
    public void afterFinal() {
        if (replacement == 0 && WorldViewBridge.temporalActive()) publish(false);
    }

    /** Returns the native-sized scene for the final copy when a pack omits final.fsh. */
    public int replacement() {
        return replacement;
    }

    /** Generates levels from the image the final program will sample, including an upscaled scene. */
    public void setupMipmapping(int index) {
        RenderTarget target = targets.get(index);
        if (target == null) return;
        if (replacement == 0 || index != inputs.scene()) {
            target.setupMipmapping(flipped.contains(index));
            return;
        }
        replacementFilter = RenderSystem.getTexParameteri(replacement, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        RenderSystem.generateMipmaps(replacement, GL11.GL_TEXTURE_2D);
        int filter = target.getInternalFormat().allowsLinearFiltering()
            ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_NEAREST;
        RenderSystem.texParameteri(replacement, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
    }

    /** Drops the host's borrowed texture even when the final shader fails. */
    public void release() {
        if (replacement != 0) {
            targets.setFinalScene(-1, 0);
            int texture = replacement;
            replacement = 0;
            if (replacementFilter != 0) {
                int filter = replacementFilter;
                replacementFilter = 0;
                RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
            }
        }
    }

    private int texture(int index) {
        return index < 0 ? 0 : targets.getColorTexture(index, flipped);
    }

    private int publish(boolean scene) {
        RenderSystem.imageMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT
            | GL42.GL_FRAMEBUFFER_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        ColorSpace space = scene || inputs.scene() < 0 ? inputs.colorSpace() : ColorSpace.UNKNOWN;
        return WorldViewBridge.processShaderFrame(new ShaderFrame(scene ? texture(inputs.scene()) : 0,
            scene ? sceneFormat : 0, targets.getCurrentWidth(), targets.getCurrentHeight(), texture(inputs.motion()),
            inputs.coverage(), texture(inputs.exposure()), texture(inputs.reactiveMask()), texture(inputs.transparencyMask()),
            space, jitter == null ? 0 : jitter.x(), jitter == null ? 0 : jitter.y(), targets.depthBeforeHand(),
            targets.depthBeforeTranslucents(), texture(inputs.motionMask())));
    }
}
