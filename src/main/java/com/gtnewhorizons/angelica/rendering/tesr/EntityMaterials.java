package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial.AlphaBlend;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import javax.annotation.Nullable;
import java.util.function.Supplier;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;

public final class EntityMaterials {

    private static final TexturedMaterials NO_ALPHA_TEST = new TexturedMaterials(0);
    private static final TexturedMaterials ENTITY_ALPHA = new TexturedMaterials(0.1f);
    private static final TexturedMaterials HALF_ALPHA = new TexturedMaterials(0.5f);
    private static final TexturedMaterials INVISIBLE_MODEL_ALPHA = new TexturedMaterials(1f / 255f);
    private static final TranslucentMaterials DROPPED_ITEMS = new TranslucentMaterials(
        () -> TesrMaterial.builder().cutout(0.1f).unfilteredAtlas().stream());
    private static final TranslucentMaterials OVERLAYS = new TranslucentMaterials(
        () -> TesrMaterial.builder().depthEqual().stream());
    private static final TranslucentMaterials OVERLAYS_NO_DEPTH_WRITE = new TranslucentMaterials(
        () -> TesrMaterial.builder().depthEqual().noDepthWrite().stream());

    static final TesrMaterial CUTOUT = ENTITY_ALPHA.opaque;
    static final TesrMaterial CUTOUT_HALF = HALF_ALPHA.opaque;
    static final TesrMaterial SOLID = NO_ALPHA_TEST.opaque;
    static final TesrMaterial TRANSLUCENT = ENTITY_ALPHA.translucentNoDepthWrite.replace;
    static final TesrMaterial TRANSLUCENT_DEPTH_WRITE = ENTITY_ALPHA.translucent.replace;
    static final TesrMaterial ADDITIVE = TesrMaterial.builder().additive().stream().build();
    static final TesrMaterial ADDITIVE_NO_DEPTH_WRITE = TesrMaterial.builder().additive().noDepthWrite().stream().build();
    static final TesrMaterial ADDITIVE_CUTOUT = TesrMaterial.builder().additive().cutout(0.1f).stream().build();
    static final TesrMaterial ADDITIVE_CUTOUT_NO_DEPTH_WRITE = TesrMaterial.builder().additive().cutout(0.1f).noDepthWrite().stream().build();
    static final TesrMaterial ADDITIVE_ALPHA = TesrMaterial.builder().additiveAlpha().stream().build();
    static final TesrMaterial ADDITIVE_ALPHA_NO_DEPTH_WRITE = TesrMaterial.builder().additiveAlpha().noDepthWrite().stream().build();
    static final TesrMaterial ADDITIVE_ALPHA_CUTOUT = TesrMaterial.builder().additiveAlpha().cutout(0.1f).stream().build();
    static final TesrMaterial ADDITIVE_ALPHA_CUTOUT_NO_DEPTH_WRITE = TesrMaterial.builder().additiveAlpha().cutout(0.1f).noDepthWrite().stream().build();
    static final TesrMaterial SHADOW = TesrMaterial.builder().translucent().cutout(0.1f).noDepthWrite().unlit().stream().build();
    public static final TesrMaterial DROPPED_ITEM_CUTOUT = TesrMaterial.builder().cutout(0.1f).stream().unfilteredAtlas().build();
    public static final TesrMaterial DROPPED_ITEM_TRANSLUCENT = DROPPED_ITEMS.replace;
    public static final TesrMaterial HELD_BLOCK_CUTOUT = CUTOUT;
    public static final TesrMaterial HELD_BLOCK_TRANSLUCENT = TRANSLUCENT_DEPTH_WRITE;
    static final TesrMaterial DEPTH_ONLY = TesrMaterial.builder().depthOnly().stream().build();
    static final TesrMaterial DEPTH_ONLY_CUTOUT = TesrMaterial.builder().depthOnly().cutout(0.1f).stream().build();
    static final TesrMaterial OVERLAY = OVERLAYS.sourceOver;
    public static final TesrMaterial GLINT = glintMaterial(TesrMaterial.SpecialRender.GLINT, CUTOUT.cutoutAlpha());
    public static final TesrMaterial ITEM_GLINT = glintMaterial(TesrMaterial.SpecialRender.ITEM_GLINT, CUTOUT.cutoutAlpha());
    private static final TesrMaterial GLINT_NO_ALPHA_TEST = glintMaterial(TesrMaterial.SpecialRender.GLINT, 0);

    private static final BlendState effectiveBlend = new BlendState();
    private static final AlphaState effectiveAlpha = new AlphaState();
    private static final ColorMask effectiveColorMask = new ColorMask();

    private EntityMaterials() {}

    private static TesrMaterial glintMaterial(TesrMaterial.SpecialRender special, float cutoff) {
        return TesrMaterial.builder().glint().cutout(cutoff).depthEqual().noDepthWrite().unlit().stream().special(special).build();
    }

    /** Vanilla changes the blend factors and the depth function but inherits these tests from the model. */
    static boolean canSkipVanillaGlint(GLContextState ctx) {
        GLStateManager.requireExitDrawState(true);
        if (!ctx.depthTest.isEnabled() || !ctx.alphaTest.isEffectivelyEnabled()
            || !writesAllChannels(ctx.colorMask.readEffective(effectiveColorMask))) return false;
        final AlphaState alpha = ctx.alphaState.readEffective(effectiveAlpha);
        return alpha.getFunction() == GL11.GL_GREATER && ENTITY_ALPHA.matches(alpha.getReference())
            && usesAddEquations(ctx.blendState.readEffective(effectiveBlend));
    }

    static boolean isOverlay(TesrMaterial material) {
        return material.isDepthEqual() && (OVERLAYS.contains(material) || OVERLAYS_NO_DEPTH_WRITE.contains(material));
    }

    /** These layouts fit the shared vertex stream and have no item or block upload hooks. */
    static boolean supportsVertexFormat(VertexFormat format) {
        return format != null && (format.equals(DefaultVertexFormats.POSITION_TEX)
            || format.equals(DefaultVertexFormats.POSITION_TEX_COLOR)
            || format.equals(DefaultVertexFormats.POSITION_TEX_NORMAL)
            || format.equals(DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL)
            || format.equals(DefaultVertexFormats.POSITION_TEX_LMAP_COLOR)
            || format.equals(DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP)
            || format.equals(DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL));
    }

    /** Packed vertices carry unit normals, while an unscaled normal matrix preserves the input length. */
    static boolean hasUnitNormals(ITessellatorData tess) {
        if (!tess.hasNormals()) return Math.abs(ShaderManager.getCurrentNormal().lengthSquared() - 1) <= 1.0e-5f;
        final int[] vertices = tess.getBorrowedRawBuffer();
        final int limit = tess.getVertexCount() * VERTEX_SIZE;
        for (int i = NORMAL_INDEX; i < limit; i += VERTEX_SIZE) {
            final int normal = vertices[i];
            final int x = (byte) normal, y = (byte) (normal >> 8), z = (byte) (normal >> 16);
            if (x * x + y * y + z * z != Byte.MAX_VALUE * Byte.MAX_VALUE) return false;
        }
        return true;
    }

    /** Uniform scale changes the inverse-transpose length unless the draw compensates for it. */
    static boolean supportsTransform(Matrix4fc pose, boolean allowUniformScale) {
        if (!pose.isAffine() || !pose.isFinite()) return false;
        if ((pose.properties() & Matrix4fc.PROPERTY_ORTHONORMAL) != 0) return true;
        final float ax = pose.m00(), ay = pose.m01(), az = pose.m02();
        final float bx = pose.m10(), by = pose.m11(), bz = pose.m12();
        final float cx = pose.m20(), cy = pose.m21(), cz = pose.m22();
        final float squared = ax * ax + ay * ay + az * az;
        final float tolerance = squared * 1.0e-5f;
        return squared > 0 && Float.isFinite(squared)
            && (allowUniformScale || Math.abs(squared - 1) <= tolerance)
            && Math.abs(bx * bx + by * by + bz * bz - squared) <= tolerance
            && Math.abs(cx * cx + cy * cy + cz * cz - squared) <= tolerance
            && Math.abs(ax * bx + ay * by + az * bz) <= tolerance
            && Math.abs(ax * cx + ay * cy + az * cz) <= tolerance
            && Math.abs(bx * cx + by * cy + bz * cz) <= tolerance;
    }

    @Nullable
    private static BlendState activeBlend(GLContextState ctx) {
        return ctx.blendMode.isEffectivelyEnabled() ? ctx.blendState.readEffective(effectiveBlend) : null;
    }

    static TesrMaterial fromCurrentState(boolean texIdentity) {
        return fromCurrentState(GLStateManager.ctx(), texIdentity);
    }

    static TesrMaterial fromCurrentState(GLContextState ctx, boolean texIdentity) {
        GLStateManager.requireExitDrawState(true);
        if (!ctx.depthTest.isEnabled()) return null;
        final boolean textured = ctx.textures.getTextureUnitStates(0).isEnabled();
        final AlphaState alpha = ctx.alphaState.readEffective(effectiveAlpha);
        final ColorMask colorMask = ctx.colorMask.readEffective(effectiveColorMask);
        if (!colorMask.red && !colorMask.green && !colorMask.blue && !colorMask.alpha) {
            return depthOnlyFromState(textured, ctx.alphaTest.isEffectivelyEnabled(), alpha.getFunction(), alpha.getReference(),
                ctx.depthState.getFunc(), ctx.depthState.isEffectiveMaskEnabled());
        }
        if (!writesAllChannels(colorMask)) return null;
        return fromState(textured, textured && !texIdentity, activeBlend(ctx),
            ctx.alphaTest.isEffectivelyEnabled(), alpha.getFunction(), alpha.getReference(), ctx.depthState.getFunc(),
            ctx.depthState.isEffectiveMaskEnabled());
    }

    public static TesrMaterial itemFromCurrentState(boolean unfilteredAtlas) {
        return itemFromCurrentState(GLStateManager.ctx(), unfilteredAtlas);
    }

    public static TesrMaterial itemFromCurrentState(GLContextState ctx, boolean unfilteredAtlas) {
        GLStateManager.requireExitDrawState(true);
        if (!ctx.depthTest.isEnabled() || !writesAllChannels(ctx.colorMask.readEffective(effectiveColorMask))) return null;
        final AlphaState alpha = ctx.alphaState.readEffective(effectiveAlpha);
        return itemFromState(unfilteredAtlas, activeBlend(ctx),
            ctx.alphaTest.isEffectivelyEnabled(), alpha.getFunction(), alpha.getReference(), ctx.depthState.getFunc(),
            ctx.depthState.isEffectiveMaskEnabled());
    }

    private static boolean writesAllChannels(ColorMask mask) {
        return mask.red && mask.green && mask.blue && mask.alpha;
    }

    static TesrMaterial itemFromState(boolean unfilteredAtlas, @Nullable BlendState blend, boolean alphaTest,
                                      int alphaFunc, float alphaRef, int depthFunc, boolean depthMask) {
        if (depthFunc != GL11.GL_LEQUAL) return null;
        if (!depthMask) return null;
        if (!alphaTest) return null;
        if (alphaFunc != GL11.GL_GREATER || !ENTITY_ALPHA.matches(alphaRef)) return null;
        if (blend == null) return unfilteredAtlas ? DROPPED_ITEM_CUTOUT : HELD_BLOCK_CUTOUT;
        return (unfilteredAtlas ? DROPPED_ITEMS : ENTITY_ALPHA.translucent).select(blend);
    }

    static TesrMaterial depthOnlyFromState(boolean textured, boolean alphaTest, int alphaFunc, float alphaRef, int depthFunc, boolean depthMask) {
        if (!textured || !depthMask) return null;
        if (depthFunc != GL11.GL_LEQUAL) return null;
        if (!alphaTest || alphaFunc == GL11.GL_ALWAYS) return DEPTH_ONLY;
        if (alphaFunc == GL11.GL_GREATER && ENTITY_ALPHA.matches(alphaRef)) return DEPTH_ONLY_CUTOUT;
        return null;
    }

    private static boolean hasTranslucentRgb(BlendState blend) {
        return blend.getSrcRgb() == GL11.GL_SRC_ALPHA && blend.getDstRgb() == GL11.GL_ONE_MINUS_SRC_ALPHA;
    }

    private static boolean usesAddEquations(BlendState blend) {
        return blend.getEquationRgb() == GL14.GL_FUNC_ADD && blend.getEquationAlpha() == GL14.GL_FUNC_ADD;
    }

    private static boolean hasSharedFactors(BlendState blend) {
        return blend.getSrcAlpha() == blend.getSrcRgb() && blend.getDstAlpha() == blend.getDstRgb() && usesAddEquations(blend);
    }

    static TesrMaterial fromState(boolean textured, boolean texAnimated, @Nullable BlendState blend, boolean alphaTest,
                                  int alphaFunc, float alphaRef, int depthFunc, boolean depthMask) {
        if (!textured) {
            if (blend == null || depthFunc != GL11.GL_EQUAL || (alphaTest && alphaFunc != GL11.GL_ALWAYS)) return null;
            return (depthMask ? OVERLAYS : OVERLAYS_NO_DEPTH_WRITE).select(blend);
        }
        if (texAnimated) {
            if (blend == null) return null;
            if (!depthMask && depthFunc == GL11.GL_EQUAL && blend.getSrcRgb() == GL11.GL_SRC_COLOR && blend.getDstRgb() == GL11.GL_ONE) {
                if (!hasSharedFactors(blend)) return null;
                if (!alphaTest || alphaFunc == GL11.GL_ALWAYS) return GLINT_NO_ALPHA_TEST;
                return alphaFunc == GL11.GL_GREATER && ENTITY_ALPHA.matches(alphaRef) ? GLINT : null;
            }
        }
        if (depthFunc != GL11.GL_LEQUAL) return null;
        if (blend != null && (texAnimated || !hasTranslucentRgb(blend))) {
            return additiveFromState(blend, alphaTest, alphaFunc, alphaRef, depthMask);
        }
        if (!alphaTest || alphaFunc == GL11.GL_ALWAYS) return NO_ALPHA_TEST.select(blend, depthMask);
        if (alphaFunc != GL11.GL_GREATER) return null;
        if (ENTITY_ALPHA.matches(alphaRef)) return ENTITY_ALPHA.select(blend, depthMask);
        if (HALF_ALPHA.matches(alphaRef)) return HALF_ALPHA.select(blend, depthMask);
        if (INVISIBLE_MODEL_ALPHA.matches(alphaRef)) return INVISIBLE_MODEL_ALPHA.select(blend, depthMask);
        return null;
    }

    private record TexturedMaterials(TesrMaterial opaque, TesrMaterial opaqueNoDepthWrite,
                                     TranslucentMaterials translucent, TranslucentMaterials translucentNoDepthWrite) {
        private TexturedMaterials(float cutoff) {
            this(TesrMaterial.builder().cutout(cutoff).stream().build(),
                TesrMaterial.builder().cutout(cutoff).noDepthWrite().stream().build(),
                new TranslucentMaterials(() -> TesrMaterial.builder().cutout(cutoff).stream()),
                new TranslucentMaterials(() -> TesrMaterial.builder().cutout(cutoff).noDepthWrite().stream()));
        }

        private boolean matches(float reference) {
            return opaque.cutoutAlpha() == reference;
        }

        private TesrMaterial select(@Nullable BlendState blend, boolean depthWrite) {
            if (blend == null) return depthWrite ? opaque : opaqueNoDepthWrite;
            return (depthWrite ? translucent : translucentNoDepthWrite).select(blend);
        }
    }

    private record TranslucentMaterials(TesrMaterial matchRgb, TesrMaterial replace, TesrMaterial sourceOver) {
        private TranslucentMaterials(Supplier<TesrMaterial.Builder> material) {
            this(material.get().translucent(AlphaBlend.MATCH_RGB).build(),
                material.get().translucent(AlphaBlend.REPLACE).build(),
                material.get().translucent(AlphaBlend.SOURCE_OVER).build());
        }

        private boolean contains(TesrMaterial material) {
            return material == matchRgb || material == replace || material == sourceOver;
        }

        private TesrMaterial select(BlendState blend) {
            if (!hasTranslucentRgb(blend) || !usesAddEquations(blend)) return null;
            if (blend.getSrcAlpha() == GL11.GL_ONE) {
                if (blend.getDstAlpha() == GL11.GL_ZERO) return replace;
                if (blend.getDstAlpha() == GL11.GL_ONE_MINUS_SRC_ALPHA) return sourceOver;
            }
            if (blend.getSrcAlpha() == GL11.GL_SRC_ALPHA && blend.getDstAlpha() == GL11.GL_ONE_MINUS_SRC_ALPHA) {
                return matchRgb;
            }
            return null;
        }
    }

    private static TesrMaterial additiveFromState(BlendState blend, boolean alphaTest, int alphaFunc, float alphaRef, boolean depthMask) {
        if (blend.getDstRgb() != GL11.GL_ONE || !hasSharedFactors(blend)) return null;
        final boolean cutout;
        if (!alphaTest || alphaFunc == GL11.GL_ALWAYS) {
            cutout = false;
        } else if (alphaFunc == GL11.GL_GREATER && ENTITY_ALPHA.matches(alphaRef)) {
            cutout = true;
        } else {
            return null;
        }
        if (blend.getSrcRgb() == GL11.GL_ONE) {
            if (cutout) return depthMask ? ADDITIVE_CUTOUT : ADDITIVE_CUTOUT_NO_DEPTH_WRITE;
            return depthMask ? ADDITIVE : ADDITIVE_NO_DEPTH_WRITE;
        }
        if (blend.getSrcRgb() == GL11.GL_SRC_ALPHA) {
            if (cutout) return depthMask ? ADDITIVE_ALPHA_CUTOUT : ADDITIVE_ALPHA_CUTOUT_NO_DEPTH_WRITE;
            return depthMask ? ADDITIVE_ALPHA : ADDITIVE_ALPHA_NO_DEPTH_WRITE;
        }
        return null;
    }
}
