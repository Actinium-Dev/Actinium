package com.dhj.actinium.render;

import com.dhj.actinium.mixin.vintage.core.terrain.AccessorActiveRenderInfo;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import net.minecraft.util.math.Vec3d;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Objects;

/** Saves the vanilla camera mirrors before a nested world updates ActiveRenderInfo. */
public final class ActiveRenderInfoState {
    private ActiveRenderInfoState() {}

    /** Keep the caller's position and billboard axes together with its matrix and viewport contents. */
    public static TerrainScope save() {
        return capture(true);
    }

    /** A caller already copying the buffer contents still needs the original bindings and billboard axes. */
    public static TerrainScope saveBindingsAndOrientation() {
        return capture(false);
    }

    private static TerrainScope capture(boolean copyContents) {
        var orientation = saveOrientation();
        var projection = AccessorActiveRenderInfo.getProjectionMatrix();
        var modelView = AccessorActiveRenderInfo.getModelViewMatrix();
        var coordinates = AccessorActiveRenderInfo.getObjectCoords();
        var viewport = AccessorActiveRenderInfo.getViewportBuffer();
        var buffers = copyContents ? saveBuffers(projection, modelView, coordinates, viewport) : null;
        return () -> {
            try (orientation; buffers) {
                AccessorActiveRenderInfo.setProjectionMatrix(projection);
                AccessorActiveRenderInfo.setModelViewMatrix(modelView);
                AccessorActiveRenderInfo.setObjectCoords(coordinates);
                AccessorActiveRenderInfo.setViewportBuffer(viewport);
            }
        };
    }

    /** Portal integrations may already own the lifetime of the matrix buffers. */
    public static TerrainScope saveOrientation() {
        Vec3d position = AccessorActiveRenderInfo.getPosition();
        float x = AccessorActiveRenderInfo.getRotationX();
        float xz = AccessorActiveRenderInfo.getRotationXZ();
        float z = AccessorActiveRenderInfo.getRotationZ();
        float yz = AccessorActiveRenderInfo.getRotationYZ();
        float xy = AccessorActiveRenderInfo.getRotationXY();
        return () -> {
            AccessorActiveRenderInfo.setPosition(position);
            AccessorActiveRenderInfo.setRotationX(x);
            AccessorActiveRenderInfo.setRotationXZ(xz);
            AccessorActiveRenderInfo.setRotationZ(z);
            AccessorActiveRenderInfo.setRotationYZ(yz);
            AccessorActiveRenderInfo.setRotationXY(xy);
        };
    }

    /** Preserve each buffer's contents, position and limit even when the child changes its readable range. */
    public static TerrainScope saveBuffers(FloatBuffer projection, FloatBuffer modelView, FloatBuffer coordinates,
                                           IntBuffer viewport) {
        var p = FloatBufferSnapshot.capture(projection, "projection");
        var m = FloatBufferSnapshot.capture(modelView, "modelView");
        var c = FloatBufferSnapshot.capture(coordinates, "coordinates");
        var v = IntBufferSnapshot.capture(viewport, "viewport");
        return () -> {
            p.restore();
            m.restore();
            c.restore();
            v.restore();
        };
    }

    private record FloatBufferSnapshot(FloatBuffer target, float[] values, int position, int limit) {
        private static FloatBufferSnapshot capture(FloatBuffer target, String name) {
            Objects.requireNonNull(target, name);
            FloatBuffer view = target.duplicate();
            view.clear();
            float[] values = new float[view.remaining()];
            view.get(values);
            return new FloatBufferSnapshot(target, values, target.position(), target.limit());
        }

        private void restore() {
            if (this.target.capacity() != this.values.length) {
                throw new IllegalStateException("Active render float buffer capacity changed during nested rendering");
            }

            FloatBuffer view = this.target.duplicate();
            view.clear();
            view.put(this.values);

            this.target.clear();
            this.target.limit(this.limit);
            this.target.position(this.position);
        }
    }

    private record IntBufferSnapshot(IntBuffer target, int[] values, int position, int limit) {
        private static IntBufferSnapshot capture(IntBuffer target, String name) {
            Objects.requireNonNull(target, name);
            IntBuffer view = target.duplicate();
            view.clear();
            int[] values = new int[view.remaining()];
            view.get(values);
            return new IntBufferSnapshot(target, values, target.position(), target.limit());
        }

        private void restore() {
            if (this.target.capacity() != this.values.length) {
                throw new IllegalStateException("Active render viewport buffer capacity changed during nested rendering");
            }

            IntBuffer view = this.target.duplicate();
            view.clear();
            view.put(this.values);

            this.target.clear();
            this.target.limit(this.limit);
            this.target.position(this.position);
        }
    }
}
