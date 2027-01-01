package com.gtnewhorizons.angelica.compat.mojang;

import com.gtnewhorizons.angelica.rendering.RenderingState;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

@Getter
public class Camera {
    public static final Camera INSTANCE = new Camera();

    private final CameraCoordinates coordinates = new CameraCoordinates();
    private final Vector3d pos = coordinates.getPosition();
    private final Vector3d entityPos = coordinates.getEyePosition();
    private BlockPos blockPos = BlockPos.ORIGIN;
    private final Vector3f offset = coordinates.getOffset();

    private float pitch;
    private float yaw;
    private boolean isSleeping;
    private boolean thirdPerson;
    private float partialTicks;

    private Camera() {}

    /** Capture the camera and its matrix mirrors before a dependent world updates ActiveRenderInfo. */
    public Runnable saveState() {
        Camera saved = new Camera();
        saved.copyFrom(this);
        var state = RenderingState.INSTANCE;
        var projection = new Matrix4f(state.getProjectionMatrix());
        var modelView = new Matrix4f(state.getModelViewMatrix());
        var position = new Vector3d(state.getCameraPosition());
        float fov = state.getFov();
        return () -> {
            copyFrom(saved);
            state.setProjectionMatrix(projection);
            state.setModelViewMatrix(modelView);
            state.setCameraPosition(position.x, position.y, position.z);
            state.setFov(fov);
        };
    }

    private void copyFrom(Camera source) {
        coordinates.set(source.coordinates);
        blockPos = source.blockPos;
        pitch = source.pitch;
        yaw = source.yaw;
        isSleeping = source.isSleeping;
        thirdPerson = source.thirdPerson;
        partialTicks = source.partialTicks;
    }

    /** Returns the captured main-view matrix, independent of temporary shadow render state. */
    public Matrix4fc getModelViewMatrix() {
        return coordinates.getModelView();
    }

    /** Returns the main view's world-space forward direction for camera-relative sampling. */
    public Vector3fc getForwardDirection() {
        return coordinates.getForwardDirection();
    }

    public void update(EntityLivingBase entity, float partialTicks) {
        update(entity, partialTicks, Minecraft.getMinecraft().gameSettings.thirdPersonView > 0);
    }

    public void update(Entity entity, float partialTicks, boolean thirdPerson) {
        this.partialTicks = partialTicks;
        this.thirdPerson = thirdPerson;
        this.isSleeping = entity instanceof EntityLivingBase living && living.isPlayerSleeping();

        final double entityX = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
        final double entityY = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
        final double entityZ = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;
        coordinates.update(RenderingState.INSTANCE.getModelViewMatrix(), entityX, entityY, entityZ, entity.getEyeHeight());
        blockPos = new BlockPos(MathHelper.floor(pos.x), MathHelper.floor(pos.y), MathHelper.floor(pos.z));
        pitch = entity.rotationPitch;
        yaw = entity.rotationYaw;
    }
}
