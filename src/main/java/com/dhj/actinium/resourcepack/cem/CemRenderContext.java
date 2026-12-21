package com.dhj.actinium.resourcepack.cem;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;

/** Keeps animation inputs scoped across nested entity and block entity rendering. */
public final class CemRenderContext implements AutoCloseable {
    private static final ThreadLocal<CemRenderContext> CURRENT = ThreadLocal.withInitial(() -> new CemRenderContext(null));
    private final CemRenderContext previous;
    private CemRenderContext nested;
    private EntityLivingBase entity;
    private float partialTicks;
    private float limbSwing;
    private float limbSpeed;
    private float age;
    private float headYaw;
    private float headPitch;
    private float scale;
    private boolean eyes;

    private CemRenderContext(CemRenderContext previous) {
        this.previous = previous;
    }

    public CemRenderContext(Entity entity, float partialTicks) {
        this(CURRENT.get());
        activate(entity, partialTicks);
    }

    /** Borrows the next depth on this thread. The root is inactive between draws. */
    public static CemRenderContext enter(Entity entity, float partialTicks) {
        CemRenderContext parent = CURRENT.get();
        if (parent.nested == null) parent.nested = new CemRenderContext(parent);
        parent.nested.activate(entity, partialTicks);
        return parent.nested;
    }

    private static CemRenderContext current() {
        CemRenderContext context = CURRENT.get();
        return context.previous == null ? null : context;
    }

    private void activate(Entity entity, float partialTicks) {
        this.entity = entity instanceof EntityLivingBase living ? living : null;
        this.partialTicks = partialTicks;
        CURRENT.set(this);
    }

    public static void animation(float limbSwing, float limbSpeed, float age, float headYaw, float headPitch, float scale) {
        CemRenderContext context = current();
        if (context != null) {
            context.limbSwing = limbSwing;
            context.limbSpeed = limbSpeed;
            context.age = age;
            context.headYaw = headYaw;
            context.headPitch = headPitch;
            context.scale = scale;
        }
    }

    public static CemExpression parameter(String name) {
        CemExpression.Type type = switch (name) {
            case "limb_swing", "limb_speed", "age", "head_yaw", "head_pitch", "scale", "health", "hurt_time",
                 "idle_time", "max_health", "move_forward", "move_strafing", "partial_ticks", "pos_x", "pos_y",
                 "pos_z", "revenge_time", "swing_progress" -> CemExpression.Type.FLOAT;
            case "is_alive", "is_burning", "is_child", "is_glowing", "is_hurt", "is_in_lava", "is_in_water",
                 "is_invisible", "is_on_ground", "is_ridden", "is_riding", "is_sneaking", "is_sprinting", "is_wet" -> CemExpression.Type.BOOL;
            default -> null;
        };
        return type == null ? null : CemExpressionCompiler.value(type, () -> {
            CemRenderContext context = current();
            return context == null || context.entity == null ? 0 : context.evaluate(name);
        });
    }

    public static double time() {
        var client = Minecraft.getMinecraft();
        return client.world == null ? 0 : client.world.getTotalWorldTime() % 24000L + client.getRenderPartialTicks();
    }

    public static boolean eyes() {
        CemRenderContext context = current();
        return context != null && context.eyes;
    }

    public static void eyes(Runnable draw) {
        CemRenderContext context = current();
        if (context == null) {
            try (var nested = enter(null, 0)) {
                nested.eyes = true;
                draw.run();
            }
            return;
        }
        boolean previous = context.eyes;
        try {
            context.eyes = true;
            draw.run();
        } finally {
            context.eyes = previous;
        }
    }

    private float evaluate(String name) {
        return switch (name) {
            case "limb_swing" -> limbSwing;
            case "limb_speed" -> limbSpeed;
            case "age" -> age;
            case "head_yaw" -> headYaw;
            case "head_pitch" -> headPitch;
            case "scale" -> scale;
            case "health" -> entity.getHealth();
            case "hurt_time" -> entity.hurtTime;
            case "idle_time" -> entity.getIdleTime();
            case "max_health" -> entity.getMaxHealth();
            case "move_forward" -> entity.moveForward;
            case "move_strafing" -> entity.moveStrafing;
            case "partial_ticks" -> 0;
            case "pos_x" -> (float) entity.posX;
            case "pos_y" -> (float) entity.posY;
            case "pos_z" -> (float) entity.posZ;
            case "revenge_time" -> entity.getRevengeTimer();
            case "swing_progress" -> entity.getSwingProgress(partialTicks);
            case "is_alive" -> bool(entity.isEntityAlive());
            case "is_burning" -> bool(entity.isBurning());
            case "is_child" -> bool(entity.isChild());
            case "is_glowing" -> bool(entity.isGlowing());
            case "is_hurt" -> bool(entity.hurtTime > 0);
            case "is_in_lava" -> bool(entity.isInLava());
            case "is_in_water" -> bool(entity.isInWater());
            case "is_invisible" -> bool(entity.isInvisible());
            case "is_on_ground" -> bool(entity.onGround);
            case "is_ridden" -> bool(entity.isBeingRidden());
            case "is_riding" -> bool(entity.isRiding());
            case "is_sneaking" -> bool(entity.isSneaking());
            case "is_sprinting" -> bool(entity.isSprinting());
            case "is_wet" -> bool(entity.isWet());
            default -> throw new IllegalArgumentException("Unknown CEM parameter: " + name);
        };
    }

    private static float bool(boolean value) {
        return value ? 1 : 0;
    }

    @Override
    public void close() {
        if (CURRENT.get() != this) throw new IllegalStateException("CEM render contexts closed out of order");
        entity = null;
        partialTicks = limbSwing = limbSpeed = age = headYaw = headPitch = scale = 0;
        eyes = false;
        CURRENT.set(previous);
    }
}
