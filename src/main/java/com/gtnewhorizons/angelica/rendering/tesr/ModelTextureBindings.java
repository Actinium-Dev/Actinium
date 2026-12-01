package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.mixinterface.features.iris.EntityTextureBinder;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;

/** Captures the existing entity texture callback without changing resource lookup or loading. */
public final class ModelTextureBindings {
    private static int captures;

    private ModelTextureBindings() {}

    /** Runs the original virtual lookup once and closes capture even if a texture loader throws. */
    public static boolean bindEntity(EntityTextureBinder renderer, Entity entity) {
        final boolean capturing = begin();
        try {
            return renderer.actinium$bindEntityTexture(entity);
        } finally {
            if (capturing) end();
        }
    }

    /** Opens a short capture only for the backend and model pass that can defer its base material. */
    public static boolean begin() {
        if (!ModelPartBatcher.INSTANCE.canDeferModelTexture()) return false;
        captures++;
        return true;
    }

    /** Closes the matching texture callback capture while retaining its selected material. */
    public static void end() { captures--; }

    /** Accepts only an existing ordinary texture; absent or specialized textures use vanilla loading. */
    public static boolean bindLoaded(TextureManager manager, ResourceLocation location) {
        if (captures == 0 || !GLStateManager.isMainThread() || GLSMTextures.getActiveTextureUnit() != 0) return false;
        final ITextureObject texture = manager.getTexture(location);
        if (texture == null || texture.getClass() != SimpleTexture.class) return false;
        final int id = texture.getGlTextureId();
        DeferredTextureBinding.defer(id);
        ModelPartBatcher.onTextureBind(location, id);
        return true;
    }
}
