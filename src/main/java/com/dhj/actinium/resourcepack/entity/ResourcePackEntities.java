package com.dhj.actinium.resourcepack.entity;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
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
    private static final ThreadLocal<ScopeStack> STACKS = ThreadLocal.withInitial(ScopeStack::new);
    private static volatile ScopeStack renderStack;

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
        return enter(entity, null, !outline, true);
    }

    public static Scope enter(TileEntity tile, int destroyStage) {
        return enter(null, tile, destroyStage < 0, destroyStage < 0);
    }

    private static Scope enter(Entity entity, TileEntity tile, boolean allowEmissive, boolean allowModelTexture) {
        ScopeStack stack = stack();
        Scope parent = stack.top;
        if (parent.nested == null) parent.nested = new Scope(parent);
        Scope scope = parent.nested;
        scope.entity = entity;
        scope.tile = tile;
        scope.allowEmissive = allowEmissive;
        scope.allowModelTexture = allowModelTexture;
        stack.top = scope;
        return scope;
    }

    /** An owner change never transfers an open scope to the next render thread. */
    private static ScopeStack stack() {
        final ScopeStack cached = renderStack;
        final Thread caller = Thread.currentThread();
        if (cached != null && cached.owner == caller) return cached;
        final ScopeStack local = STACKS.get();
        if (caller == ClientRenderThread.get()) renderStack = local;
        return local;
    }

    private static Scope current() {
        Scope scope = stack().top;
        return scope.previous == null ? null : scope;
    }

    private static final class ScopeStack {
        final Thread owner = Thread.currentThread();
        Scope top = new Scope(null);
    }

    public static ResourceLocation select(ResourceLocation original) {
        Scope scope = current();
        RandomTexturePack rules = random == null ? null : random.get();
        if (scope == null || rules == null || GLSMTextures.getActiveTextureUnit() != 0) return original;
        return scope.select(rules, original);
    }

    public static void bound(TextureManager textures, ResourceLocation selected) {
        Scope scope = current();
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
        Scope scope = current();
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

   /** Reports whether the active texture scope belongs to a block entity render. */
    public static boolean renderingTile() {
        Scope scope = current();
        return scope != null && scope.tile != null;
    }
    public static boolean allowsModelTexture() {
        Scope scope = current();
        return scope == null || scope.allowModelTexture;
    }

    static IndependentEmissive.Draw activeDraw() {
        Scope scope = current();
        return scope == null ? null : scope.draw;
    }

    /** Each thread retains one cleared scope per nesting depth under an inactive root. */
    public static final class Scope implements AutoCloseable {
        private final Scope previous;
        private Scope nested;
        private Entity entity;
        private TileEntity tile;
        private boolean allowEmissive;
        private boolean allowModelTexture;
        private RandomTextureRules.Subject subject;
        private IndependentEmissive.Draw draw;

        private Scope(Scope previous) {
            this.previous = previous;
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
            ScopeStack stack = stack();
            if (stack.top != this) throw new IllegalStateException("Entity texture scopes closed out of order");
            entity = null;
            tile = null;
            subject = null;
            draw = null;
            stack.top = previous;
        }
    }
}
