package com.dhj.actinium.render.terrain;

import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Settings;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.rendertarget.SingleColorTexture;
import net.coderbot.iris.samplers.IrisSamplers;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/** Owns Better Glass rasterization state while the terrain shader owns the target and program. */
final class BetterGlassPipeline implements TerrainRenderPass.PipelineState {
    private final TerrainRenderPass.PipelineState textures;
    private final Pass pass;
    private final Settings settings;
    private final BlendModeOverride overlayBlend;
    private boolean blendApplied;
    private SingleColorTexture unlitTexture;

    BetterGlassPipeline(TerrainRenderPass.PipelineState textures, Pass pass, Settings settings) {
        this.textures = textures;
        this.pass = pass;
        this.settings = settings;
        var blend = settings.blend();
        this.overlayBlend = new BlendModeOverride(blend.enabled()
                ? new BlendState(blend.source(), blend.destination(), GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA) : null);
    }

    @Override
    public void setup() {
        textures.setup();
        GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_POLYGON_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_TEXTURE_BIT);
    }

    @Override
    public int atlasAnisotropy() {
        return textures.atlasAnisotropy();
    }

    @Override
    public void afterShaderSetup() {
        if (!settings.culls(pass)) GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        if (pass == Pass.OVERLAY && !ShaderProviderHolder.isShadowPass()) {
            if (settings.culls(pass)) GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            GLSMRasterizer.glPolygonOffset(-2.0f, -2.0f);
            GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            overlayBlend.apply();
            blendApplied = true;
            if (!settings.lightmap()) {
                if (unlitTexture == null) {
                    GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
                    try {
                        unlitTexture = new SingleColorTexture(255, 255, 255, 255);
                    } finally {
                        GLSMAttribStack.glPopClientAttrib();
                    }
                }
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + IrisSamplers.LIGHTMAP_TEXTURE_UNIT);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, unlitTexture.getTextureId());
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            }
        }
    }

    @Override
    public void clear() {
        try {
            if (blendApplied) {
                BlendModeOverride.restore();
                blendApplied = false;
            }
        } finally {
            GLSMAttribStack.glPopAttrib();
            textures.clear();
        }
    }

    @Override
    public boolean allowsBlockFaceCulling() {
        return settings.culls(pass);
    }

    @Override
    public void delete() {
        if (unlitTexture != null) {
            unlitTexture.destroy();
            unlitTexture = null;
        }
    }
}
