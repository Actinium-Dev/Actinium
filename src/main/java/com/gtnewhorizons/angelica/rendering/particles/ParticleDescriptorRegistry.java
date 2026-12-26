package com.gtnewhorizons.angelica.rendering.particles;

import com.dhj.actinium.mixinterface.features.iris.ParticleRenderData;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Method;

/** Resolves explicit particle renderers first, then distinguishes inherited vanilla billboards from custom draws. */
public final class ParticleDescriptorRegistry {

    private static final Logger LOGGER = LogManager.getLogger("Actinium/Particles");

    /**
     * Names the particle draw method can carry at runtime. The mod jar is reobfuscated, so the source
     * name is only present in dev; {@code func_180434_a} is the 1.12.2 SRG name and
     * {@code func_70539_a} the one 1.7.10 ports were written against.
     */
    private static final String[] RENDER_PARTICLE_NAMES = { "renderParticle", "func_180434_a", "func_70539_a" };

    private static final Class<?>[] RENDER_PARTICLE_PARAMETERS = {
        BufferBuilder.class, Entity.class, float.class, float.class, float.class, float.class, float.class, float.class
    };

    /** Custom geometry is inspected after the renderer writes into the shared run. */
    public static final ParticleDescriptor CAPTURE = (particle, partialTicks, out, state) -> false;

    /** Descriptor of a particle that draws the plain billboarded quad at its current scale. */
    public static final ParticleDescriptor VANILLA = (particle, partialTicks, out, state) -> {
        ParticleQuads.vanillaQuad(particle, partialTicks, particle.particleScale, out);
        return true;
    };

    private static final Object2ObjectOpenHashMap<String, ParticleDescriptor> BY_NAME = new Object2ObjectOpenHashMap<>();
    private static final Reference2ObjectOpenHashMap<Class<?>, Binding> BY_CLASS = new Reference2ObjectOpenHashMap<>();

    private static Class<?> lastClass;
    private static Binding lastBinding;

    /** A single invalidation also releases the old renderer from particles that remain off screen. */
    public static final class Binding {
        /** Null after a registry change, including a world or shader reload. */
        private volatile ParticleDescriptor descriptor;

        private Binding(ParticleDescriptor descriptor) {
            this.descriptor = descriptor;
        }
    }

    static {
        VanillaParticleDescriptors.registerAll();
    }

    private ParticleDescriptorRegistry() {}

    public static synchronized void register(String className, ParticleDescriptor descriptor) {
        BY_NAME.put(className, descriptor);
        clearCache();
    }

    /** Mixed particle lists resolve a class once per particle instead of repeating the identity hash every frame. */
    public static ParticleDescriptor forParticle(Particle particle) {
        if (!(particle instanceof ParticleRenderData data)) return forClass(particle.getClass());
        final Binding binding = data.actinium$descriptorBinding();
        final ParticleDescriptor descriptor = binding == null ? null : binding.descriptor;
        if (descriptor != null) return descriptor;
        return bind(data, particle.getClass());
    }

    /** Serialize cache misses with registration and invalidation. Existing bindings need just one volatile read. */
    private static synchronized ParticleDescriptor bind(ParticleRenderData data, Class<?> cls) {
        final Binding binding = bindingFor(cls);
        data.actinium$setDescriptorBinding(binding);
        return binding.descriptor;
    }

    public static synchronized ParticleDescriptor forClass(Class<?> cls) {
        return bindingFor(cls).descriptor;
    }

    private static Binding bindingFor(Class<?> cls) {
        if (cls == lastClass) return lastBinding;
        Binding binding = BY_CLASS.get(cls);
        if (binding == null) {
            binding = new Binding(resolve(cls));
            BY_CLASS.put(cls, binding);
        }
        lastClass = cls;
        lastBinding = binding;
        return binding;
    }

    public static synchronized void clearCache() {
        for (Binding binding : BY_CLASS.values()) binding.descriptor = null;
        BY_CLASS.clear();
        lastClass = null;
        lastBinding = null;
    }

    private static ParticleDescriptor resolve(Class<?> cls) {
        final ParticleDescriptor registered = BY_NAME.get(cls.getName());
        if (registered != null) return registered;

        final Method render = renderParticleMethod(cls);
        if (render == null) {
            LOGGER.warn("Could not locate renderParticle on particle class {}, using the capture path", cls.getName());
            return CAPTURE;
        }
        return render.getDeclaringClass() == Particle.class ? VANILLA : CAPTURE;
    }

    /**
     * @return the particle draw method found under any of its runtime names, or {@code null}
     */
    static Method renderParticleMethod(Class<?> cls) {
        for (String name : RENDER_PARTICLE_NAMES) {
            try {
                return cls.getMethod(name, RENDER_PARTICLE_PARAMETERS);
            } catch (NoSuchMethodException ignored) {
                // Try the next runtime name.
            }
        }
        return null;
    }
}
