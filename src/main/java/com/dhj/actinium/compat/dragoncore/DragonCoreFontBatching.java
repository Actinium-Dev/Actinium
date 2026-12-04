package com.dhj.actinium.compat.dragoncore;

import com.dhj.actinium.compat.fontrenderer.FontBatcherCompat;
import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.gtnewhorizon.gtnhlib.compat.Mods;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

/** Routes the audited DragonCore parser and vanilla glyph operations to one thread-local session. */
public final class DragonCoreFontBatching {
    private static final String RENDERER_CLASS = "eos.moe.dragoncore.bt";
    private static final ThreadLocal<DragonCoreFontSession> SESSIONS = new ThreadLocal<>();

    private DragonCoreFontBatching() {
    }

    /** Opens every parser call so an unknown subclass drains and temporarily disables its parent. */
    public static DragonCoreFontSession enter(Object renderer) {
        DragonCoreFontSession session = SESSIONS.get();
        if (session == null) {
            session = NativeFontGeometryImpl.createSession();
            SESSIONS.set(session);
        }
        session.enter(renderer, Mods.DRAGONCORE && FontBatcherCompat.isNativeGeometryBatchingAllowed()
            && renderer.getClass().getName().equals(RENDERER_CLASS));
        return session;
    }

    /** Returns the existing session without allocating font buffers for unrelated vanilla rendering. */
    public static DragonCoreFontSession current() {
        DragonCoreFontSession session = SESSIONS.get();
        return session != null && session.hasScope() ? session : null;
    }

    /** Allows only a previously loaded vanilla SimpleTexture to keep the preceding run pending. */
    public static boolean canBindWithoutDrain(TextureManager textures, ResourceLocation location, ResourceLocation font) {
        String path = location.getPath();
        boolean knownFont = location.equals(font) || (location.getNamespace().equals("minecraft")
            && path.startsWith("textures/font/unicode_page_") && path.endsWith(".png"));
        if (!knownFont || textures.getClass() != TextureManager.class) return false;
        ITextureObject texture = textures.getTexture(ResourcePackHd.fontTexture(location));
        if (texture == null || texture.getClass() != SimpleTexture.class || ((SimpleTexture) texture).glTextureId <= 0
                || !GLStateManager.isMainThread() || GLStateManager.BYPASS_CACHE || !GLStateManager.isCachingEnabled()
                || GLStateManager.ctx().activeTextureUnit.getValue() != 0) return false;
        TextureBindingStack binding = GLStateManager.ctx().textures.getTextureUnitBindings(0);
        return binding.getTarget() == GL11.GL_TEXTURE_2D && binding.getBinding() == ((SimpleTexture) texture).glTextureId;
    }
}
