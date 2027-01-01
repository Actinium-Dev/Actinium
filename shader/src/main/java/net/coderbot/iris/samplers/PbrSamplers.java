package net.coderbot.iris.samplers;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.texture.format.TextureFormat;
import net.coderbot.iris.texture.pbr.PBRTextureHolder;
import net.coderbot.iris.texture.pbr.PBRType;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;

/** Owns the current albedo's two PBR bindings and their shared filters for one world pipeline. */
public final class PbrSamplers {
    private int normalTexture;
    private int specularTexture;
    private TextureFormat format;
    private int anisotropy = 1;
    private GlSampler terrain;
    private GlSampler discrete;
    private GlSampler singleLevel;
    private boolean profiling;
    private long texturePairs;
    private long textureParameterPairs;
    private long samplerRequests;
    private int createdSamplers;

    /** The terrain pass has already applied the device limit and the pack's breaksAnisotropy directive. */
    public void beginFrame(int terrainAnisotropy) {
        profiling = GLSMPerfDebug.isEnabled();
        if (anisotropy == terrainAnisotropy) return;
        anisotropy = terrainAnisotropy;
        if (terrain != null) {
            terrain.delete();
            terrain = null;
        }
    }

    public void bind(PBRTextureHolder holder, @Nullable TextureFormat format) {
        normalTexture = holder.getNormalTexture().getGlTextureId();
        specularTexture = holder.getSpecularTexture().getGlTextureId();
        this.format = format;
        if (profiling) texturePairs++;
        if (format != null && !RenderSystem.supportsSamplerObjects()) {
            format.setupTextureParameters(PBRType.NORMAL, holder.getNormalTexture());
            format.setupTextureParameters(PBRType.SPECULAR, holder.getSpecularTexture());
            if (profiling) textureParameterPairs++;
        }
    }

    public int texture(PBRType type) {
        return type == PBRType.NORMAL ? normalTexture : specularTexture;
    }

    public int sampler(PBRType type) {
        int texture = texture(type);
        if (texture == 0 || !RenderSystem.supportsSamplerObjects()) return 0;
        if (profiling) samplerRequests++;
        boolean interpolate = format == null || format.canInterpolateValues(type);
        // Entity maps may have only a base level, even when the terrain atlas uses mipmaps.
        int minFilter = TextureInfoCache.INSTANCE.getInfo(texture).getMinFilter();
        if (minFilter == GL11.GL_NEAREST || minFilter == GL11.GL_LINEAR) {
            if (interpolate) return 0;
            if (singleLevel == null) singleLevel = create(false, false);
            return singleLevel.getId();
        }
        if (!interpolate) {
            if (discrete == null) discrete = create(true, false);
            return discrete.getId();
        }
        if (terrain == null) terrain = create(true, true);
        return terrain.getId();
    }

    private GlSampler create(boolean mipmapped, boolean interpolate) {
        GlSampler sampler = new GlSampler(false, mipmapped, interpolate, false);
        int level = interpolate ? anisotropy : 1;
        if (level > 1) {
            RenderSystem.samplerParameteri(sampler.getId(), EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, level);
        }
        if (profiling) {
            createdSamplers++;
            Iris.logger.info("[IrisPBR] sampler={} mipmapped={} interpolate={} anisotropy={}",
                sampler.getId(), mipmapped, interpolate, level);
        }
        return sampler;
    }

    public void destroy() {
        if (terrain != null) terrain.delete();
        if (discrete != null) discrete.delete();
        if (singleLevel != null) singleLevel.delete();
        if (profiling && texturePairs != 0 && GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisPBR] texturePairs={} textureParameterPairs={} samplerRequests={} createdSamplers={}",
                texturePairs, textureParameterPairs, samplerRequests, createdSamplers);
        }
    }
}
