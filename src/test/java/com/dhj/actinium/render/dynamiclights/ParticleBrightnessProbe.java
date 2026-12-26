package com.dhj.actinium.render.dynamiclights;

import com.dhj.actinium.mixinterface.features.iris.ParticleRenderData;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptorRegistry;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.entity.projectile.EntitySpectralArrow;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.joml.Vector3d;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Exercises the transformed particle against a world that retains the sampled position. */
public final class ParticleBrightnessProbe {
    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        var world = new LightWorld();
        var light = new EntitySpectralArrow(world);
        light.setPosition(-0.5, 64.5, -16.5);
        world.loadedEntityList.add(light);
        var settings = DynamicLightsSettings.load(Path.of("dynamiclights.cfg").toFile());
        settings.mode = DynamicLightsSettings.Mode.OFF;
        settings.adaptiveTicking = false;
        settings.waterSensitiveCheck = false;
        DynamicLights.initialize(new SimpleReloadableResourceManager(new MetadataSerializer()), settings);
        settings.mode = DynamicLightsSettings.Mode.REALTIME;
        var viewport = new Viewport((x, y, z, x2, y2, z2) -> true, new Vector3d());
        DynamicLights.update(world, null, viewport, (x, y, z) -> true, false);

        var particle = new Particle(world, -0.1, 64.5, -16.1) {};
        var nested = new Particle(world, 32, 64, 32) {};
        var position = new BlockPos(-1, 64, -17);
        boolean inlined = (boolean) Launch.blackboard.get("particleLightInlined");
        int sample = (5 << 20) | (inlined ? 0 : 3 << 4);
        int adjustment = inlined ? 0 : (1 << 20) + 1;
        int wrapped = sample + adjustment;
        int illuminated = DynamicLights.merge(world, position, sample) + adjustment;
        assertNotEquals(wrapped, illuminated);
        assertEquals(0, particle.getBrightnessForRender(0));
        assertEquals(0, world.samples);
        world.loaded = true;
        assertEquals(illuminated, particle.getBrightnessForRender(0.5f));
        assertEquals(position, world.checked);
        BlockPos retained = world.checked;

        world.duringSample = () -> assertEquals(wrapped, nested.getBrightnessForRender(0.75f));
        assertEquals(illuminated, particle.getBrightnessForRender(0.5f));
        assertEquals(new BlockPos(32, 64, 32), world.checked);

        world.duringSample = () -> {
            particle.setPosition(32, 64, 32);
            assertEquals(wrapped, particle.getBrightnessForRender(0.75f));
        };
        assertEquals(illuminated, particle.getBrightnessForRender(0.5f));
        assertEquals(position, retained);
        particle.setPosition(-0.1, 64.5, -16.1);
        light.setPosition(32, 64, 32);
        DynamicLights.tick();
        DynamicLights.update(world, null, viewport, (x, y, z) -> true, false);
        assertEquals(wrapped, particle.getBrightnessForRender(1));
        particle.setPosition(32, 64, 32);
        settings.mode = DynamicLightsSettings.Mode.OFF;
        assertEquals(wrapped, particle.getBrightnessForRender(0.25f));
        assertEquals(position, retained);
        assertEquals(7, world.samples);
        assertEquals(8, world.checks);
        checkPositions(world, particle, inlined, wrapped);
        checkReload(particle, nested);
        Files.writeString(Path.of(inlined ? "particle-inlined.ok" : "particle-wrapped.ok"), "passed");
    }

    private static void checkPositions(LightWorld world, Particle particle, boolean inlined, int expected) {
        int samples = world.samples;
        int checks = world.checks;
        BlockPos previous = world.checked;
        for (double x : new double[] {-1.0, -0.75, -0.5, -Double.MIN_VALUE, 0, Math.nextDown(1.0),
                1.0, -30_000_001.25, 30_000_000.25, Integer.MIN_VALUE - 0.5, Integer.MAX_VALUE + 1.0}) {
            double y = x - 64, z = -x;
            particle.setPosition(x, y, z);
            BlockPos actualPosition = new BlockPos(particle.posX, particle.posY, particle.posZ);
            assertEquals(expected, particle.getBrightnessForRender(0.25f));
            assertEquals(actualPosition, world.checked);
            if (inlined && previous.equals(actualPosition)) assertSame(previous, world.checked);
            else assertNotSame(previous, world.checked);
            previous = world.checked;
            world.loaded = false;
            assertEquals(0, particle.getBrightnessForRender(0.75f));
            assertEquals(actualPosition, world.checked);
            if (inlined) assertSame(previous, world.checked);
            else assertNotSame(previous, world.checked);
            world.loaded = true;
            assertEquals(++samples, world.samples);
            checks += 2;
            assertEquals(checks, world.checks);
        }
    }

    private static void checkReload(Particle particle, Particle other) {
        ParticleRenderData state = assertInstanceOf(ParticleRenderData.class, particle);
        assertSame(ParticleDescriptorRegistry.VANILLA, ParticleDescriptorRegistry.forParticle(particle));
        var first = state.actinium$descriptorBinding();
        assertSame(ParticleDescriptorRegistry.VANILLA, ParticleDescriptorRegistry.forParticle(other));
        assertSame(ParticleDescriptorRegistry.VANILLA, ParticleDescriptorRegistry.forParticle(particle));
        assertSame(first, state.actinium$descriptorBinding());
        ParticleDescriptorRegistry.register(particle.getClass().getName(), ParticleDescriptorRegistry.CAPTURE);
        assertSame(ParticleDescriptorRegistry.CAPTURE, ParticleDescriptorRegistry.forParticle(particle));
        assertSame(ParticleDescriptorRegistry.VANILLA, ParticleDescriptorRegistry.forParticle(other));
        var second = state.actinium$descriptorBinding();
        assertNotSame(first, second);
        ParticleDescriptorRegistry.clearCache();
        assertSame(ParticleDescriptorRegistry.CAPTURE, ParticleDescriptorRegistry.forParticle(particle));
        assertNotSame(second, state.actinium$descriptorBinding());
    }

    private static final class LightWorld extends World {
        boolean loaded;
        Runnable duringSample;
        BlockPos checked;
        int checks;
        int samples;

        LightWorld() {
            super(new SaveHandlerMP(), new WorldInfo(
                    new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "ParticleBrightness"),
                    new WorldProviderSurface(), new Profiler(), true);
        }

        @Override public boolean isBlockLoaded(BlockPos pos) {
            checked = pos;
            checks++;
            return loaded;
        }

        @Override public int getCombinedLight(BlockPos pos, int minimum) {
            assertSame(checked, pos);
            assertEquals(Boolean.TRUE.equals(Launch.blackboard.get("particleLightInlined")) ? 0 : 3, minimum);
            samples++;
            if (duringSample != null) {
                Runnable nested = duringSample;
                duringSample = null;
                nested.run();
            }
            return (5 << 20) | (minimum << 4);
        }

        @Override protected IChunkProvider createChunkProvider() {
            throw new UnsupportedOperationException();
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            throw new UnsupportedOperationException();
        }
    }
}
