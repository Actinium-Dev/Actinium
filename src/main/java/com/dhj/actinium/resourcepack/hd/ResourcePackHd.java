package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.hd.mixinterface.PackMipmappedTexture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Loads independent texture animations, mipmap rules, HD fonts and generated item atlas frames. */
public final class ResourcePackHd {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");
    private static ResourcePackReload.Handle<Snapshot> handle;
    private static Snapshot animationSnapshot;
    private static List<Playback> playback = List.of();
    private static List<HdDialEditor> dialEditors = List.of();
    private static IntBuffer upload = BufferUtils.createIntBuffer(0);

    private ResourcePackHd() {}

    public static void register() { handle = ResourcePackReload.register(new Module()); }

    private static Snapshot snapshot() { return handle == null ? null : handle.get(); }

    /** Resolves the mip chain size before a named PNG is uploaded. */
    public static int standaloneMipmapLevels(ResourceLocation path, int width, int height) {
        Snapshot prepared = handle == null ? null : handle.getDuringReload();
        if (prepared == null || !prepared.mipmaps.textureEnabled(path)) return 0;
        return HdMipmapRules.imageLevels(width, height, Minecraft.getMinecraft().gameSettings.mipmapLevels);
    }

    /** Tests whether an upcoming or active animation needs the named texture's CPU pixels. */
    public static boolean hasAnimationTarget(ResourceLocation path) {
        Snapshot prepared = handle == null ? null : handle.getDuringReload();
        return prepared != null && prepared.animationTargets.contains(path);
    }

    /** Tests whether the current pack disables mipmaps on the combined block and item atlas. */
    public static boolean disablesAtlasMipmaps(TextureMap atlas) {
        Snapshot prepared = handle == null ? null : handle.getDuringReload();
        return prepared != null && atlas == Minecraft.getMinecraft().getTextureMapBlocks()
            && !prepared.mipmaps.atlasEnabled();
    }

    /** Starts pack-local animation clocks once the new target textures are available. */
    public static void refreshAnimations() {
        Snapshot current = snapshot();
        if (animationSnapshot == current) return;
        animationSnapshot = current;
        playback = current == null ? List.of() : current.animations.stream().map(Playback::new).toList();
        dialEditors = current == null ? List.of() : current.dials.entrySet().stream()
                .map(entry -> new HdDialEditor(entry.getKey(), entry.getValue())).filter(HdDialEditor::active)
                .collect(Collectors.toCollection(ArrayList::new));
        if (playback.stream().noneMatch(state -> state.animation.frames().tickOnReload())) return;
        TextureManager manager = Minecraft.getMinecraft().getTextureManager();
        GLStateManager.pushState(GL11.GL_TEXTURE_BIT);
        try {
            for (Playback state : playback) {
                if (state.animation.frames().tickOnReload()) state.tick(manager);
            }
        } finally {
            GLStateManager.popState();
        }
    }

    public static void tick(TextureManager manager) {
        if (playback.isEmpty() && dialEditors.isEmpty()) return;
        GLStateManager.pushState(GL11.GL_TEXTURE_BIT);
        try {
            for (Playback state : playback) state.tick(manager);
            if (!dialEditors.isEmpty() && manager.getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE) instanceof TextureMap atlas) {
                for (HdDialEditor editor : dialEditors) editor.tick(atlas, Minecraft.getMinecraft().gameDir.toPath(), Keyboard::isKeyDown);
                dialEditors.removeIf(editor -> !editor.active());
            }
        } finally {
            GLStateManager.popState();
        }
    }

    public static ResourceLocation fontTexture(ResourceLocation original) {
        HdFont font = font(original);
        return font == null ? original : font.texture();
    }

    /** Selects the PNG used to compute font metrics inside the reload listener. */
    public static ResourceLocation fontTextureDuringReload(ResourceLocation original) {
        Snapshot prepared = handle == null ? null : handle.getDuringReload();
        HdFont font = font(prepared, original);
        return font == null ? original : font.texture();
    }

    public static float fontWidth(ResourceLocation original, int index, float vanilla) {
        HdFont font = font(original);
        return font == null ? vanilla : font.widths().getOrDefault(index, vanilla);
    }

    public static boolean fontBlend(ResourceLocation original) {
        HdFont font = font(original);
        return font != null && font.blend();
    }

    /** Identifies fonts whose layout uses resource-pack metrics. */
    public static boolean hasFont(ResourceLocation original) {
        return font(original) != null;
    }

    /** Returns the horizontal displacement of a bold ASCII glyph. */
    public static float fontBoldOffset(ResourceLocation original, float vanilla) {
        HdFont font = font(original);
        return font == null ? vanilla : font.boldOffset();
    }

    /** Publishes rounded widths to vanilla callers after the selected PNG has been read. */
    public static void fontWidthsDuringReload(ResourceLocation original, int[] widths) {
        Snapshot prepared = handle == null ? null : handle.getDuringReload();
        HdFont font = font(prepared, original);
        if (font != null) {
            font.widths().forEach((glyph, advance) -> widths[glyph] = Math.round(advance));
        }
    }

    private static HdFont font(ResourceLocation original) {
        return font(snapshot(), original);
    }

    private static HdFont font(Snapshot snapshot, ResourceLocation original) {
        return snapshot == null ? null : snapshot.fonts.get(original);
    }

    record Snapshot(List<HdTextureAnimation> animations, Set<ResourceLocation> animationTargets,
                            Map<ResourceLocation, HdFont> fonts, Map<String, HdDial> dials, HdMipmapRules mipmaps) {}

    private static final class Playback {
        private final HdTextureAnimation animation;
        private final HdAnimation.Cursor cursor;
        private ITextureObject texture;
        private int textureId;
        private Object uploadIdentity;

        private Playback(HdTextureAnimation animation) {
            this.animation = animation;
            this.cursor = animation.frames().cursor();
        }

        private void tick(TextureManager manager) {
            ITextureObject current = manager.getTexture(animation.target());
            if (current == null && animation.frames().tickOnReload()) {
                current = new SimpleTexture(animation.target());
                if (!manager.loadTexture(animation.target(), current)) return;
            }
            if (current == null || current == TextureUtil.MISSING_TEXTURE) {
                texture = null;
                uploadIdentity = null;
                return;
            }
            int id = current.getGlTextureId();
            var animatedImage = current instanceof PackMipmappedTexture mipped ? mipped.actinium$getAnimatedImage() : null;
            Object identity = animatedImage == null ? null : animatedImage.uploadIdentity;
            if (current != texture || id != textureId || identity != uploadIdentity) {
                texture = current;
                textureId = id;
                uploadIdentity = identity;
                cursor.reset();
            }
            int[] pixels = cursor.tick();
            if (pixels == null) return;
            if (upload.capacity() < pixels.length) upload = BufferUtils.createIntBuffer(pixels.length);
            manager.bindTexture(animation.target());
            HdMipmapTextures.uploadAnimation(animation.frames(), pixels, upload, animatedImage);
        }
    }

    static final class Module implements ResourcePackReload.Module<Snapshot, Snapshot> {
        @Override public String option() { return "extendedTextures"; }

        @Override
        public Snapshot prepare(ResourcePackIndex index) {
            List<HdTextureAnimation> animations = HdTextureAnimation.load(index);
            Map<ResourceLocation, HdFont> fonts = HdFont.load(index);
            Map<String, HdDial> dials = HdDial.load(index);
            Set<ResourceLocation> animationTargets = animations.stream().map(HdTextureAnimation::target).collect(Collectors.toUnmodifiableSet());
            return new Snapshot(List.copyOf(animations), animationTargets, Map.copyOf(fonts), Map.copyOf(dials), HdMipmapRules.load(index, LOGGER));
        }

        @Override
        public void registerSprites(Snapshot prepared, TextureMap atlas) {
            prepared.dials.forEach((name, dial) -> {
                int count = name.equals("clock") ? 64 : 32;
                for (int i = 0; i < count; i++) {
                    String id = "minecraft:items/" + name + "_" + (i < 10 ? "0" : "") + i;
                    if (!atlas.setTextureEntry(new DialSprite(id, dial, 360.0 * i / count))) {
                        LOGGER.warn("Cannot replace already registered dial sprite {}", id);
                    }
                }
            });
        }

        @Override public Snapshot finish(Snapshot prepared, ResourcePackIndex index, TextureMap atlas) { return prepared; }
    }
}
