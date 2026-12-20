package com.dhj.actinium.render.world;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

/** Keeps geometry in submission order without retaining a renderer's mutable buffers or poses. */
final class MotionFrame {
    private final ArrayList<Surface> surfaces = new ArrayList<>();
    private final IdentityHashMap<Object, Surface> shadows = new IdentityHashMap<>();
    private final IdentityHashMap<Object, IdentityHashMap<Object, Surface>> owners = new IdentityHashMap<>();
    private final ArrayList<IdentityHashMap<Object, Surface>> indices = new ArrayList<>();
    private int size;

    int size() {
        return size;
    }

    Surface get(int index) {
        return surfaces.get(index);
    }

    Surface append(Object owner, Object part, Matrix4fc modelView, TemporalProjection hand, boolean shadow, int corners) {
        if (size == surfaces.size()) surfaces.add(new Surface());
        Surface surface = surfaces.get(size++);
        surface.owner = owner;
        surface.part = part;
        surface.pose.set(modelView);
        surface.hand = hand;
        surface.corners = corners;
        surface.shadow = shadow;
        if (shadow) surface.next = shadows.put(owner, surface);
        return surface;
    }

    /** Only a successful main-view replay makes geometry recorded in the shadow pass visible. */
    void replay(Object owner, Matrix4fc mainFromShadow) {
        for (Surface s = shadows.remove(owner); s != null; s = s.next) {
            mainFromShadow.mul(s.pose, s.pose);
            s.shadow = false;
        }
    }

    /** Index the last successful frame in reverse so equal parts are consumed in their original order. */
    private void index() {
        clearIndex();
        for (int i = size - 1; i >= 0; i--) {
            Surface s = get(i);
            if (s.shadow || s.count == 0) continue;
            var parts = owners.get(s.owner);
            if (parts == null) {
                if (owners.size() == indices.size()) indices.add(new IdentityHashMap<>());
                parts = indices.get(owners.size());
                owners.put(s.owner, parts);
            }
            s.next = parts.put(s.part, s);
        }
    }

    boolean match(MotionFrame previous) {
        if (size == 0) return false;
        previous.index();
        boolean matched = false;
        for (int i = 0; i < size; i++) {
            Surface s = get(i);
            s.previous = null;
            if (s.shadow || s.count == 0) continue;
            var parts = previous.owners.get(s.owner);
            if (parts == null) continue;
            Surface prior = null;
            Surface old = parts.get(s.part);
            // A renderer may add or remove a batch without changing its other vertex formats.
            while (old != null && !s.compatible(old)) {
                prior = old;
                old = old.next;
            }
            if (old == null) continue;
            if (prior == null) parts.put(s.part, old.next);
            else prior.next = old.next;
            s.previous = old;
            matched = true;
        }
        return matched;
    }

    void clear() {
        for (int i = 0; i < size; i++) {
            Surface s = get(i);
            s.owner = null;
            s.part = null;
            s.hand = null;
            s.next = null;
            s.previous = null;
            s.packed = null;
            s.count = 0;
        }
        clearIndex();
        shadows.clear();
        size = 0;
    }

    private void clearIndex() {
        for (int i = 0; i < owners.size(); i++) indices.get(i).clear();
        owners.clear();
    }

    /** One model part, item or contiguous group of triangles or quads submitted by an object. */
    static final class Surface {
        private Object owner;
        private Object part;
        private boolean shadow;
        private Surface next;
        final Matrix4f pose = new Matrix4f();
        TemporalProjection hand;
        Surface previous;
        double near;
        double far;
        int corners;
        int count;
        int[] packed;
        float[] positions = new float[0];

        private boolean compatible(Surface old) {
            return corners == old.corners && count == old.count && (hand == null) == (old.hand == null)
                && (packed == null) == (old.packed == null);
        }

        void reserve(int vertices) {
            int required = Math.multiplyExact(vertices, 3);
            if (positions.length < required) {
                positions = Arrays.copyOf(positions, Math.max(required, positions.length * 2));
            }
        }

        void vertex(float x, float y, float z) {
            positions[count++] = x;
            positions[count++] = y;
            positions[count++] = z;
        }
    }
}
