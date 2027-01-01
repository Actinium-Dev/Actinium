package com.dhj.actinium.mixin.vintage.features.textures;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.texture.SpriteGrid;
import com.dhj.actinium.texture.TextureMapExtension;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.llamalad7.mixinextras.sugar.Local;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.util.collections.quadtree.QuadTree;
import dhj.embeddedt.embeddium.impl.util.collections.quadtree.Rect2i;
import net.coderbot.iris.texture.SpriteAnimationGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.Stitcher;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@Mixin(TextureMap.class)
public class MixinTextureAtlas implements TextureMapExtension, SpriteAnimationGate {
    @Shadow
    @Final
    private Map<String, TextureAtlasSprite> mapUploadedSprites;

    @Shadow
    private int mipmapLevels;

    private QuadTree<TextureAtlasSprite> celeritas$quadTree;
    private SpriteGrid celeritas$spriteGrid;

    private int celeritas$width, celeritas$height, celeritas$mipLevel;

    // Outlands prefetch has no sprite identity or frame-wide alpha classification for modern filtering.
    @ModifyArg(method = "loadTextureAtlas", index = 2, require = 0,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lnet/minecraftforge/client/textures/SpritePrefetch;start(Lnet/minecraft/client/resources/IResourceManager;Ljava/util/Collection;ILnet/minecraftforge/client/textures/Mipmaps$Blend;)V"))
    private int actinium$prefetchMipLevels(int levels) {
        return ActiniumRuntime.options().quality.mipmapGeneration == MipmapGeneration.MODERN ? 0 : levels;
    }

    @Inject(method = "loadTextureAtlas", at = @At("RETURN"))
    private void generateQuadTree(CallbackInfo ci, @Local(ordinal = 0) Stitcher stitcher) {
        this.celeritas$width = stitcher.getCurrentWidth();
        this.celeritas$height = stitcher.getCurrentHeight();
        this.celeritas$mipLevel = this.mipmapLevels;
        Rect2i treeRect = new Rect2i(0, 0, celeritas$width, celeritas$height);
        int minSize = this.mapUploadedSprites.values().stream().mapToInt(sprite -> Math.max(sprite.getIconWidth(), sprite.getIconHeight())).min().getAsInt();
        this.celeritas$quadTree = new QuadTree<>(treeRect, minSize, this.mapUploadedSprites.values(), sprite -> new Rect2i(sprite.getOriginX(), sprite.getOriginY(), sprite.getIconWidth(), sprite.getIconHeight()));
        this.celeritas$spriteGrid = new SpriteGrid(celeritas$width, celeritas$height, this.mapUploadedSprites.values());
        // Sprites are padded by 2^mipmapLevels texels, which is the area the supersampling snippet keeps its
        // samples inside; without mipmaps there is no gutter and the shader stays on plain sampling.
        GLStateManager.markTextureAsAtlas(((TextureMap) (Object) this).getGlTextureId(),
            1 << Minecraft.getMinecraft().gameSettings.mipmapLevels);
    }

    @Override
    public QuadTree<TextureAtlasSprite> celeritas$getQuadTree() {
        return celeritas$quadTree;
    }

    @Override
    public TextureAtlasSprite celeritas$findFromUV(float u, float v) {
        int x = Math.round(u * this.celeritas$width), y = Math.round(v * this.celeritas$height);

        return this.celeritas$spriteGrid.find(x, y);
    }

    @Override
    public int celeritas$getAtlasWidth() {
        return this.celeritas$width;
    }

    @Override
    public int celeritas$getAtlasHeight() {
        return this.celeritas$height;
    }

    @Override
    public int celeritas$getMipLevel() {
        return this.celeritas$mipLevel;
    }

    @Override
    public int[] celeritas$getSpriteRects() {
        int[] rects = new int[this.mapUploadedSprites.size() * 4];
        int i = 0;
        for (TextureAtlasSprite sprite : this.mapUploadedSprites.values()) {
            rects[i++] = sprite.getOriginX();
            rects[i++] = sprite.getOriginY();
            rects[i++] = sprite.getIconWidth();
            rects[i++] = sprite.getIconHeight();
        }
        return rects;
    }

    @Override
    public boolean isAnimatingOnlyVisibleSprites() {
        return ActiniumRuntime.options().performance.animateOnlyVisibleTextures;
    }

    /**
     * Replaces the per-sprite animation step with the visibility-aware tick, so a sprite that was not
     * marked visible keeps its frame counters in step while its frame upload is skipped.
     */
    @Redirect(method = "updateAnimations", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;updateAnimation()V"))
    private void actinium$tickAnimation(TextureAtlasSprite sprite) {
        ((IPatchedTextureAtlasSprite) sprite).angelica$tickAnimation(isAnimatingOnlyVisibleSprites());
    }
}
