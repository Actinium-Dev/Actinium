package com.dhj.actinium.render.model;

import net.minecraft.client.model.ModelBase;
import net.minecraft.entity.Entity;

import java.util.Arrays;

/** Reuses a vanilla model's prepared angles during its immediately following main-model draw. */
public final class PreparedModelAnimation {
    private static final Eligibility ELIGIBLE = new Eligibility();
    private static final Scope PREPARED = new Scope();
    private static Scope[] scopes = createScopes(8);
    private static int depth;

    private PreparedModelAnimation() {
    }

    /** Calculates angles at the original renderer call site and records their exact inputs. */
    public static void prepare(ModelBase model, float swing, float amount, float age, float yaw,
                               float pitch, float scale, Entity entity) {
        clearPrepared();
        invalidate(model);
        model.setRotationAngles(swing, amount, age, yaw, pitch, scale, entity);
        if (ELIGIBLE.get(model.getClass())) {
            PREPARED.set(model, entity, swing, amount, age, yaw, pitch, scale, true);
        }
    }

    /** Opens a nested draw scope and consumes the pending preparation record. */
    public static void begin(ModelBase model, Entity entity) {
        if (depth == scopes.length) {
            final int previousLength = scopes.length;
            scopes = Arrays.copyOf(scopes, previousLength * 2);
            for (int i = previousLength; i < scopes.length; i++) {
                scopes[i] = new Scope();
            }
        }
        final Scope scope = scopes[depth++];
        scope.model = model;
        scope.available = PREPARED.available && PREPARED.model == model && PREPARED.entity == entity;
        if (scope.available) {
            scope.set(model, entity, PREPARED.swing, PREPARED.amount, PREPARED.age,
                PREPARED.yaw, PREPARED.pitch, PREPARED.scale, true);
        }
        clearPrepared();
    }

    /** Releases this draw's references even when model rendering throws. */
    public static void end() {
        scopes[--depth].clear();
    }

    /** Executes transformed vanilla angle calls unless the same prepared result is still available. */
    public static void apply(ModelBase model, float swing, float amount, float age, float yaw,
                             float pitch, float scale, Entity entity) {
        if (depth != 0) {
            final Scope scope = scopes[depth - 1];
            if (scope.model == model) {
                final boolean prepared = scope.matches(model, entity, swing, amount, age, yaw, pitch, scale);
                scope.available = false;
                if (prepared) {
                    return;
                }
            }
        }
        invalidate(model);
        model.setRotationAngles(swing, amount, age, yaw, pitch, scale, entity);
    }

    /** Discards an unused preparation when visibility or outline rules omit the main-model draw. */
    public static void clearPrepared() {
        PREPARED.clear();
    }

    private static void invalidate(ModelBase model) {
        if (PREPARED.model == model) {
            clearPrepared();
        }
        for (int i = 0; i < depth; i++) {
            if (scopes[i].model == model) {
                scopes[i].available = false;
            }
        }
    }

    private static Scope[] createScopes(int count) {
        final Scope[] result = new Scope[count];
        for (int i = 0; i < count; i++) {
            result[i] = new Scope();
        }
        return result;
    }

    private static final class Eligibility extends ClassValue<Boolean> {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return VanillaModelAnimationTargets.contains(type.getName());
        }
    }

    private static final class Scope {
        private ModelBase model;
        private Entity entity;
        private float swing;
        private float amount;
        private float age;
        private float yaw;
        private float pitch;
        private float scale;
        private boolean available;

        private void set(ModelBase model, Entity entity, float swing, float amount, float age,
                         float yaw, float pitch, float scale, boolean available) {
            this.model = model;
            this.entity = entity;
            this.swing = swing;
            this.amount = amount;
            this.age = age;
            this.yaw = yaw;
            this.pitch = pitch;
            this.scale = scale;
            this.available = available;
        }

        private boolean matches(ModelBase model, Entity entity, float swing, float amount, float age,
                                float yaw, float pitch, float scale) {
            return available && this.model == model && this.entity == entity
                && this.swing == swing && this.amount == amount && this.age == age
                && this.yaw == yaw && this.pitch == pitch && this.scale == scale;
        }

        private void clear() {
            model = null;
            entity = null;
            available = false;
        }
    }
}
