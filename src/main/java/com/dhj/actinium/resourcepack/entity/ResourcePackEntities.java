package com.dhj.actinium.resourcepack.entity;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

public final class ResourcePackEntities {
    private static ResourcePackReload.Handle<RandomTexturePack> random;
    private static ResourcePackReload.Handle<IndependentEmissive> emissive;
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private ResourcePackEntities() {}

    public static void register() {
        random = ResourcePackReload.register(new ResourcePackReload.Module<RandomTexturePack, RandomTexturePack>() {
            @Override public String option() { return "randomEntities"; }
            @Override public RandomTexturePack prepare(ResourcePackIndex index) { return RandomTexturePack.load(index); }
            @Override public RandomTexturePack finish(RandomTexturePack prepared, ResourcePackIndex index, TextureMap atlas) { return prepared; }
        });
        emissive = ResourcePackReload.register(new ResourcePackReload.Module<IndependentEmissive, IndependentEmissive>() {
            @Override public String option() { return "emissive"; }
            @Override public IndependentEmissive prepare(ResourcePackIndex index) { return IndependentEmissive.load(index); }
            @Override public IndependentEmissive finish(IndependentEmissive prepared, ResourcePackIndex index, TextureMap atlas) { return prepared; }
        });
        LegacyEntityLines.register();
    }

    public static void entityAdded(Entity entity) { RandomTextureSubjects.entityAdded(entity); }

    /** Reports whether a legacy overlay was supplied by the active pack stack. */
    public static boolean hasOverlay(ResourceLocation id) {
        RandomTexturePack snapshot = random == null ? null : random.get();
        return snapshot != null && snapshot.contains(id);
    }

    public static Scope enter(Entity entity, boolean outline) {
        return new Scope(entity, null, !outline, true);
    }

    public static Scope enter(TileEntity tile, int destroyStage) {
        return new Scope(null, tile, destroyStage < 0, destroyStage < 0);
    }

    public static ResourceLocation select(ResourceLocation original) {
        Scope scope = CURRENT.get();
        RandomTexturePack rules = random == null ? null : random.get();
        if (scope == null || rules == null || GLSMTextures.getActiveTextureUnit() != 0) return original;
        return scope.select(rules, original);
    }

    public static void bound(TextureManager textures, ResourceLocation selected) {
        Scope scope = CURRENT.get();
        IndependentEmissive pack = emissive == null ? null : emissive.get();
        if (scope != null && scope.allowEmissive && pack != null && GLSMTextures.getActiveTextureUnit() == 0) {
            scope.draw = pack.bound(textures, selected);
        }
    }

    /** Restores the texture and emissive selection after a model part's local texture. */
    public static void withTexture(ResourceLocation texture, Runnable draw) {
        int previousUnit = GLSMTextures.getActiveTextureUnit();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        DeferredTextureBinding.consumeNow();
        int previousId = GLSMTextures.getBoundTextureForServerState(0);
        var batchTexture = new ModelPartBatcher.BoundTexture();
        batchTexture.capture();
        Scope scope = CURRENT.get();
        IndependentEmissive.Draw previousDraw = scope == null ? null : scope.draw;
        var textures = Minecraft.getMinecraft().getTextureManager();
        try {
            textures.bindTexture(texture);
            draw.run();
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousId);
            batchTexture.apply();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previousUnit);
            if (scope != null) {
                scope.draw = previousDraw;
            }
        }
    }

    /** Nested entity renders have their own material scope even during a tile pass. */
    public static boolean renderingTile() {
        Scope scope = CURRENT.get();
        return scope != null && scope.tile != null;
    }

    public static boolean allowsModelTexture() {
        Scope scope = CURRENT.get();
        return scope == null || scope.allowModelTexture;
    }

    static IndependentEmissive.Draw activeDraw() {
        Scope scope = CURRENT.get();
        return scope == null ? null : scope.draw;
    }

    public static final class Scope implements AutoCloseable {
        private final Scope previous = CURRENT.get();
        private final Entity entity;
        private final TileEntity tile;
        private final boolean allowEmissive;
        private final boolean allowModelTexture;
        private RandomTextureRules.Subject subject;
        private IndependentEmissive.Draw draw;

        private Scope(Entity entity, TileEntity tile, boolean allowEmissive, boolean allowModelTexture) {
            this.entity = entity;
            this.tile = tile;
            this.allowEmissive = allowEmissive;
            this.allowModelTexture = allowModelTexture;
            CURRENT.set(this);
        }

        ResourceLocation select(RandomTexturePack rules, ResourceLocation original) {
            ResourceLocation base = original;
            if (entity instanceof EntityHorse horse && original.getNamespace().equals("minecraft")
                    && original.getPath().startsWith("horse/") && original.getPath().equals(horse.getHorseTexture())) {
                base = new ResourceLocation(horse.getVariantTexturePaths()[0]);
            }
            if (!rules.contains(base)) return original;
            if (subject == null) subject = entity == null ? RandomTextureSubjects.tile(tile) : RandomTextureSubjects.entity(entity, rules.usesCareer());
            return subject == null ? original : rules.select(base, subject, original);
        }

        @Override
        public void close() {
            // A null value releases the outermost subject without recreating the entry for every draw.
            CURRENT.set(previous);
        }
    }
}
