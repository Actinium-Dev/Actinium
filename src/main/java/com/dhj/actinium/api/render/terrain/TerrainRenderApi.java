package com.dhj.actinium.api.render.terrain;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainAccess;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import net.minecraft.client.multiplayer.WorldClient;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Installs a client policy for newly created terrain renderers. Existing renderers keep their original policy. */
public final class TerrainRenderApi {
    private static volatile Factory factory;

    private TerrainRenderApi() {
    }

    /** A renderer owns its scheduling and publication policy for its entire lifetime. */
    @FunctionalInterface
    public interface Factory {
        /** Return null to leave this renderer on the native path. */
        @Nullable TerrainPipeline open(WorldClient world, TerrainAccess access);
    }

    /** Register one policy factory and return a handle that stops future registration on close. */
    public static synchronized TerrainScope register(Factory provider) {
        Objects.requireNonNull(provider, "provider");
        if (factory != null) {
            throw new IllegalStateException("A terrain policy factory is already registered");
        }
        factory = provider;
        return new TerrainScope() {
            private boolean closed;

            @Override
            public void close() {
                synchronized (TerrainRenderApi.class) {
                    if (!closed) {
                        closed = true;
                        factory = null;
                    }
                }
            }
        };
    }

    /** The host reads the factory once, after it has created the renderer's world resources. */
    public static @Nullable Factory factory() {
        return factory;
    }
}
