package com.gtnewhorizons.angelica.rendering.particles;

import com.dhj.actinium.mixinterface.features.iris.ParticleIdSource;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.particle.Barrier;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleBlockDust;
import net.minecraft.client.particle.ParticleBreaking;
import net.minecraft.client.particle.ParticleBubble;
import net.minecraft.client.particle.ParticleCloud;
import net.minecraft.client.particle.ParticleCrit;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.client.particle.ParticleDragonBreath;
import net.minecraft.client.particle.ParticleEnchantmentTable;
import net.minecraft.client.particle.ParticleEndRod;
import net.minecraft.client.particle.ParticleExplosion;
import net.minecraft.client.particle.ParticleExplosionHuge;
import net.minecraft.client.particle.ParticleExplosionLarge;
import net.minecraft.client.particle.ParticleFallingDust;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.particle.ParticleFlame;
import net.minecraft.client.particle.ParticleFootStep;
import net.minecraft.client.particle.ParticleHeart;
import net.minecraft.client.particle.ParticleLava;
import net.minecraft.client.particle.ParticleMobAppearance;
import net.minecraft.client.particle.ParticleNote;
import net.minecraft.client.particle.ParticlePortal;
import net.minecraft.client.particle.ParticleRain;
import net.minecraft.client.particle.ParticleRedstone;
import net.minecraft.client.particle.ParticleSmokeLarge;
import net.minecraft.client.particle.ParticleSmokeNormal;
import net.minecraft.client.particle.ParticleSnowShovel;
import net.minecraft.client.particle.ParticleSpell;
import net.minecraft.client.particle.ParticleSpit;
import net.minecraft.client.particle.ParticleSplash;
import net.minecraft.client.particle.ParticleSuspend;
import net.minecraft.client.particle.ParticleSuspendedTown;
import net.minecraft.client.particle.ParticleSweepAttack;
import net.minecraft.client.particle.ParticleTotem;
import net.minecraft.client.particle.ParticleWaterWake;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;

/** Maps the 1.12 factory IDs and directly constructed vanilla particles to shader-pack names. */
public final class ParticleIds {
    private static final EnumMap<EnumParticleTypes, NamespacedId> FACTORIES = new EnumMap<>(EnumParticleTypes.class);
    private static final Reference2ObjectOpenHashMap<Class<?>, NamespacedId> DIRECT = new Reference2ObjectOpenHashMap<>();
    private static final ResourceLocation RAIN_TEXTURE = new ResourceLocation("textures/environment/rain.png");
    private static final ResourceLocation SNOW_TEXTURE = new ResourceLocation("textures/environment/snow.png");
    private static final NamespacedId WEATHER_RAIN = new NamespacedId("weather_rain");
    private static final NamespacedId WEATHER_SNOW = new NamespacedId("weather_snow");

    static {
        factory(EnumParticleTypes.EXPLOSION_NORMAL, "poof", ParticleExplosion.class);
        factory(EnumParticleTypes.EXPLOSION_LARGE, "explosion", ParticleExplosionLarge.class);
        factory(EnumParticleTypes.EXPLOSION_HUGE, "explosion_emitter", ParticleExplosionHuge.class);
        factory(EnumParticleTypes.FIREWORKS_SPARK, "firework", ParticleFirework.Spark.class);
        factory(EnumParticleTypes.WATER_BUBBLE, "bubble", ParticleBubble.class);
        factory(EnumParticleTypes.WATER_SPLASH, "splash", ParticleSplash.class);
        factory(EnumParticleTypes.WATER_WAKE, "fishing", ParticleWaterWake.class);
        factory(EnumParticleTypes.SUSPENDED, "underwater", ParticleSuspend.class);
        factory(EnumParticleTypes.SUSPENDED_DEPTH, "depthsuspend");
        factory(EnumParticleTypes.CRIT, "crit", ParticleCrit.class);
        factory(EnumParticleTypes.CRIT_MAGIC, "enchanted_hit");
        factory(EnumParticleTypes.SMOKE_NORMAL, "smoke", ParticleSmokeNormal.class);
        factory(EnumParticleTypes.SMOKE_LARGE, "large_smoke", ParticleSmokeLarge.class);
        factory(EnumParticleTypes.SPELL, "effect", ParticleSpell.class);
        factory(EnumParticleTypes.SPELL_INSTANT, "instant_effect");
        factory(EnumParticleTypes.SPELL_MOB, "entity_effect");
        factory(EnumParticleTypes.SPELL_MOB_AMBIENT, "entity_effect");
        factory(EnumParticleTypes.SPELL_WITCH, "witch");
        factory(EnumParticleTypes.DRIP_WATER, "dripping_water");
        factory(EnumParticleTypes.DRIP_LAVA, "dripping_lava");
        factory(EnumParticleTypes.VILLAGER_ANGRY, "angry_villager");
        factory(EnumParticleTypes.VILLAGER_HAPPY, "happy_villager");
        factory(EnumParticleTypes.TOWN_AURA, "mycelium", ParticleSuspendedTown.class);
        factory(EnumParticleTypes.NOTE, "note", ParticleNote.class);
        factory(EnumParticleTypes.PORTAL, "portal", ParticlePortal.class);
        factory(EnumParticleTypes.ENCHANTMENT_TABLE, "enchant", ParticleEnchantmentTable.class);
        factory(EnumParticleTypes.FLAME, "flame", ParticleFlame.class);
        factory(EnumParticleTypes.LAVA, "lava", ParticleLava.class);
        factory(EnumParticleTypes.FOOTSTEP, "footstep", ParticleFootStep.class);
        factory(EnumParticleTypes.CLOUD, "cloud", ParticleCloud.class);
        factory(EnumParticleTypes.REDSTONE, "dust", ParticleRedstone.class);
        factory(EnumParticleTypes.SNOWBALL, "item_snowball");
        factory(EnumParticleTypes.SNOW_SHOVEL, "poof", ParticleSnowShovel.class);
        factory(EnumParticleTypes.SLIME, "item_slime");
        factory(EnumParticleTypes.HEART, "heart", ParticleHeart.class);
        factory(EnumParticleTypes.BARRIER, "block_marker", Barrier.class);
        factory(EnumParticleTypes.ITEM_CRACK, "item", ParticleBreaking.class);
        factory(EnumParticleTypes.BLOCK_CRACK, "block", ParticleDigging.class);
        factory(EnumParticleTypes.BLOCK_DUST, "block", ParticleBlockDust.class);
        factory(EnumParticleTypes.WATER_DROP, "rain", ParticleRain.class);
        factory(EnumParticleTypes.MOB_APPEARANCE, "elder_guardian", ParticleMobAppearance.class);
        factory(EnumParticleTypes.DRAGON_BREATH, "dragon_breath", ParticleDragonBreath.class);
        factory(EnumParticleTypes.END_ROD, "end_rod", ParticleEndRod.class);
        factory(EnumParticleTypes.DAMAGE_INDICATOR, "damage_indicator");
        factory(EnumParticleTypes.SWEEP_ATTACK, "sweep_attack", ParticleSweepAttack.class);
        factory(EnumParticleTypes.FALLING_DUST, "falling_dust", ParticleFallingDust.class);
        factory(EnumParticleTypes.TOTEM, "totem_of_undying", ParticleTotem.class);
        factory(EnumParticleTypes.SPIT, "spit", ParticleSpit.class);
        DIRECT.put(ParticleFirework.Overlay.class, new NamespacedId("flash"));
    }

    private ParticleIds() {}

    private static void factory(EnumParticleTypes type, String name) {
        FACTORIES.put(type, new NamespacedId(name));
    }

    private static void factory(EnumParticleTypes type, String name, Class<? extends Particle> direct) {
        factory(type, name);
        DIRECT.put(direct, FACTORIES.get(type));
    }

    @Nullable
    static NamespacedId factoryName(int factoryId) {
        return FACTORIES.get(EnumParticleTypes.getParticleFromId(factoryId));
    }

    @Nullable
    static NamespacedId directName(Class<?> type) {
        return DIRECT.get(type);
    }

    public static void tagFactory(@Nullable Particle particle, int factoryId, int[] arguments) {
        if (particle == null) return;
        final NamespacedId type = factoryName(factoryId);
        if (type == null) return;
        final ParticleIdSource source = (ParticleIdSource) particle;
        final EnumParticleTypes factory = EnumParticleTypes.getParticleFromId(factoryId);
        IBlockState block = source.actinium$particleBlock();
        if (factory == EnumParticleTypes.FALLING_DUST && arguments.length != 0) {
            block = Block.getStateById(arguments[0]);
        } else if (factory == EnumParticleTypes.BARRIER) {
            block = Blocks.BARRIER.getDefaultState();
        }
        source.actinium$tagParticle(type, block);
    }

    public static void tagDigging(ParticleIdSource source, IBlockState block) {
        source.actinium$tagParticle(FACTORIES.get(EnumParticleTypes.BLOCK_CRACK), block);
    }

    public static int of(Particle particle) {
        final DeferredWorldRenderingPipeline pipeline = activePipeline();
        if (pipeline == null) return 0;
        final ParticleIdSource source = (ParticleIdSource) particle;
        final NamespacedId type = source.actinium$particleType();
        final IBlockState state = source.actinium$particleBlock();
        final int blockId = state == null ? -1 : pipeline.getParticleBlockId(state);
        return resolve(pipeline.getParticleIdMap(), type == null ? directName(particle.getClass()) : type, blockId);
    }

    static int resolve(Object2IntMap<NamespacedId> ids, @Nullable NamespacedId type, int blockId) {
        return pack(type == null ? -1 : ids.getOrDefault(type, -1), blockId);
    }

    static int pack(int particleId, int blockId) {
        return ((particleId + 1) & 0xFFFF) | (((blockId + 1) & 0xFFFF) << 16);
    }

    static int particleId(int packedIds) {
        return (packedIds & 0xFFFF) - 1;
    }

    static int blockId(int packedIds) {
        return (packedIds >>> 16) - 1;
    }

    @Nullable
    private static DeferredWorldRenderingPipeline activePipeline() {
        if (!Iris.enabled) return null;
        final var manager = Iris.getPipelineManagerNullable();
        return manager != null && manager.getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline ? pipeline : null;
    }

    public static boolean programReadsMaterial() {
        final DeferredWorldRenderingPipeline pipeline = activePipeline();
        return pipeline != null && pipeline.readsParticleMaterial();
    }

    public static boolean isBound(int packedIds) {
        return GLSMCurrentAttribs.entityAttribEquals(particleId(packedIds), blockId(packedIds), 0, 1);
    }

    /** Saves the enclosing attribute when a shader-pack draw can write particle IDs. */
    public static boolean push() {
        if (activePipeline() == null) return false;
        GLSMCurrentAttribs.pushEntityAttrib();
        return true;
    }

    /** Flushes captured geometry with its IDs before restoring the enclosing attribute. */
    public static void pop(boolean saved) {
        if (!saved) return;
        final boolean resumeBatch = DeferredDrawBatcher.hasPendingDraws();
        try {
            if (resumeBatch) DeferredDrawBatcher.exitAndFlush();
        } finally {
            try {
                GLSMCurrentAttribs.popEntityAttrib();
            } finally {
                if (resumeBatch) DeferredDrawBatcher.enter();
            }
        }
    }

    public static void bind(int packedIds) {
        final boolean resumeBatch = DeferredDrawBatcher.hasPendingDraws();
        if (resumeBatch) DeferredDrawBatcher.exitAndFlush();
        try {
            GLSMCurrentAttribs.glVertexAttrib4f(ProgramCreator.MC_ENTITY, particleId(packedIds), blockId(packedIds), 0, 1);
        } finally {
            if (resumeBatch) DeferredDrawBatcher.enter();
        }
    }

    public static void bindWeather(ResourceLocation texture) {
        final DeferredWorldRenderingPipeline pipeline = activePipeline();
        if (pipeline != null) bindWeather(pipeline, texture);
    }

    public enum Precipitation {
        RAIN, SNOW, DUST
    }

    public static void bindWeather(Precipitation precipitation) {
        final DeferredWorldRenderingPipeline pipeline = activePipeline();
        if (pipeline == null) return;
        final NamespacedId type = switch (precipitation) {
            case RAIN -> WEATHER_RAIN;
            case SNOW -> WEATHER_SNOW;
            case DUST -> null;
        };
        bind(resolve(pipeline.getParticleIdMap(), type, -1));
    }

    public static void bindWeather(DeferredWorldRenderingPipeline pipeline, ResourceLocation texture) {
        final NamespacedId type = RAIN_TEXTURE.equals(texture) ? WEATHER_RAIN : SNOW_TEXTURE.equals(texture) ? WEATHER_SNOW : null;
        bind(resolve(pipeline.getParticleIdMap(), type, -1));
    }
}
