package com.dhj.actinium.test.font.fixture;

import com.dhj.actinium.test.font.HdFontProbe;
import com.dhj.actinium.test.font.mixinterface.FontTextureBinding;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.compat.fontrenderer.FontBatcherCompat;
import com.gtnewhorizons.angelica.client.font.BatchingFontRenderer;
import com.gtnewhorizons.angelica.lwjgl3.Lwjgl3GLRenderBackend;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Captures the actual vanilla vertices without creating a graphics device in CI. */
@Mixin(GlStateManager.class)
abstract class HdFontDriver {
    @Inject(method = {"glBegin", "glEnd", "color(FFFF)V", "enableAlpha"}, at = @At("HEAD"), cancellable = true)
    private static void omitDriverCall(CallbackInfo ci) {
        ci.cancel();
    }

    @Inject(method = "glTexCoord2f", at = @At("HEAD"), cancellable = true)
    private static void texture(float u, float v, CallbackInfo ci) {
        HdFontProbe.texture(u, v);
        ci.cancel();
    }

    @Inject(method = "glVertex3f", at = @At("HEAD"), cancellable = true)
    private static void vertex(float x, float y, float z, CallbackInfo ci) {
        HdFontProbe.vertex(x, y);
        ci.cancel();
    }
}

@Mixin(value = ResourcePackIndex.class, remap = false)
abstract class HdFontResourceRoots {
    @Redirect(method = "load", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/Loader;isModLoaded(Ljava/lang/String;)Z"))
    private static boolean useOnlyFixturePacks(String mod) {
        return false;
    }
}

@Mixin(value = FontBatcherCompat.class, remap = false)
abstract class HdFontCompat {
    @Inject(method = "resolveNeoFontRenderLoaded", at = @At("HEAD"), cancellable = true)
    private static void omitUnloadedRendererMods(CallbackInfoReturnable<Boolean> ci) {
        ci.setReturnValue(false);
    }

    @Inject(method = "resolveEmojicordLoaded", at = @At("HEAD"), cancellable = true)
    private static void selectEmojicord(CallbackInfoReturnable<Boolean> ci) {
        ci.setReturnValue(Boolean.getBoolean("fontTest.emojicord"));
    }
}

@Mixin(TextureUtil.class)
abstract class HdFontTextureUpload {
    @Inject(method = "glGenTextures", at = @At("HEAD"), cancellable = true)
    private static void textureName(CallbackInfoReturnable<Integer> ci) {
        ci.setReturnValue(1);
    }

    @Inject(method = {"allocateTextureImpl", "uploadTexture"}, at = @At("HEAD"), cancellable = true)
    private static void omitUpload(CallbackInfo ci) {
        ci.cancel();
    }
}

@Mixin(value = Lwjgl3GLRenderBackend.class, remap = false)
abstract class HdFontBackend {
    @Inject(method = "getInteger(I)I", at = @At("HEAD"), cancellable = true)
    private void textureUnits(int name, CallbackInfoReturnable<Integer> ci) {
        if (name != GL20.GL_MAX_TEXTURE_IMAGE_UNITS && name != GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) {
            throw new AssertionError("Unexpected driver query: " + name);
        }
        ci.setReturnValue(8);
    }
}

@Mixin(value = BatchingFontRenderer.class, remap = false)
abstract class HdFontBatchBinding implements FontTextureBinding {
    @Invoker("bindFontTexture")
    public abstract int actinium$bindFontTexture(ResourceLocation texture);

    @Redirect(method = "bindFontTexture", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glGetInteger(I)I"))
    private int boundTexture(int name) {
        return HdFontProbe.boundTexture(name);
    }
}

@Mixin(value = BatchingFontRenderer.class, remap = false)
abstract class HdFontBatchCapture {
    @Inject(method = "pushTexRect", at = @At("HEAD"))
    private void glyph(float x, float y, float width, float height, float italic, int color,
            float u, float v, float uSize, float vSize, CallbackInfo ci) {
        HdFontProbe.batchGlyph(x, y, width, u, uSize);
    }

    @Inject(method = "pushDrawCmd", at = @At("HEAD"))
    private void texture(int startIdx, int idxCount, ResourceLocation texture, boolean unicode, CallbackInfo ci) {
        HdFontProbe.batchTexture(texture);
    }

    @Inject(method = "flushBatch", at = @At("HEAD"), cancellable = true)
    private void omitSubmission(CallbackInfo ci) {
        ci.cancel();
    }
}
