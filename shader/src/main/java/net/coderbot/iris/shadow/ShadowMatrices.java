package net.coderbot.iris.shadow;

import net.coderbot.iris.gl.MatrixStack;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.uniforms.EndFlash;
import net.coderbot.iris.uniforms.WorldTimeUniforms;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.function.IntSupplier;

import static com.gtnewhorizons.angelica.compat.mojang.Constants.DEGREES_TO_RADIANS;

public class ShadowMatrices {
	private static final float SHADOW_CAMERA_OFFSET = 100.0f;
	private static final float NEAR = 0.05f;
	private static final float FAR = 256.0f;

	/** The shadow pass and both projection uniforms must use the same light-space clip planes. */
	public static Matrix4f createProjection(PackShadowDirectives settings, IntSupplier renderDistanceBlocks) {
		Float fov = settings.getFov();
		if (fov != null) return createPerspectiveMatrix(fov);

		float near = settings.getNearPlane();
		float far = settings.getFarPlane();
		boolean dynamicNear = MathHelper.epsilonEquals(near, -1.0f);
		boolean dynamicFar = MathHelper.epsilonEquals(far, -1.0f);
		if (dynamicNear || dynamicFar) {
			float distance = renderDistanceBlocks.getAsInt();
			if (dynamicNear) near = -distance;
			if (dynamicFar) far = distance;
		}
		return createOrthoMatrix(settings.getDistance(), near, far);
	}

	public static Matrix4f createOrthoMatrix(float halfPlaneLength, float nearPlane, float farPlane) {
		return new Matrix4f(
				1.0f / halfPlaneLength, 0f, 0f, 0f,
				0f, 1.0f / halfPlaneLength, 0f, 0f,
				0f, 0f, 2.0f / (nearPlane - farPlane), 0f,
				0f, 0f, -(farPlane + nearPlane) / (farPlane - nearPlane), 1f
		);
	}

	public static Matrix4f createPerspectiveMatrix(float fov) {
		final float yScale = (float) (1.0f / Math.tan(Math.toRadians(fov) * 0.5f));
		return new Matrix4f(
				yScale, 0f, 0f, 0f,
				0f, yScale, 0f, 0f,
				0f, 0f, (FAR + NEAR) / (NEAR - FAR), -1.0F,
				0f, 0f, 2.0F * FAR * NEAR / (NEAR - FAR), 1f
		);
	}

	private static void createBaselineModelViewMatrix(MatrixStack target, float shadowAngle, float sunPathRotation,
			boolean cameraRelative) {
		target.loadIdentity();
		if (!cameraRelative) target.translate(0.0f, 0.0f, -SHADOW_CAMERA_OFFSET);

		EndFlash flash = WorldTimeUniforms.getEndFlash();
		if (flash.castsShadows()) {
			flash.rotateShadowCamera(target);
			return;
		}
		float skyAngle = shadowAngle < 0.25f ? shadowAngle + 0.75f : shadowAngle - 0.25f;
		target.rotateX(90F * DEGREES_TO_RADIANS);
		target.rotateZ(skyAngle * -360.0f * DEGREES_TO_RADIANS);
		target.rotateX(sunPathRotation * DEGREES_TO_RADIANS);
	}

	public static void snapModelViewToGrid(MatrixStack target, float shadowIntervalSize, double cameraX, double cameraY, double cameraZ) {
		if (shadowIntervalSize == 0.0F) return;

		// Iris uses the signed remainder for negative world coordinates.
		float offsetX = (float) cameraX % shadowIntervalSize;
		float offsetY = (float) cameraY % shadowIntervalSize;
		float offsetZ = (float) cameraZ % shadowIntervalSize;

		final float halfIntervalSize = shadowIntervalSize / 2.0f;
		offsetX -= halfIntervalSize;
		offsetY -= halfIntervalSize;
		offsetZ -= halfIntervalSize;

		target.translate(offsetX, offsetY, offsetZ);
	}

	public static void createModelViewMatrix(MatrixStack target, float shadowAngle, PackShadowDirectives settings,
			float sunPathRotation, double cameraX, double cameraY, double cameraZ) {
		createBaselineModelViewMatrix(target, shadowAngle, sunPathRotation, settings.usesCameraRelativePlanes());
		snapModelViewToGrid(target, settings.getIntervalSize(), cameraX, cameraY, cameraZ);
	}

	public static void createModelViewMatrix(MatrixStack target, float shadowAngle, float shadowIntervalSize,
			float sunPathRotation, double cameraX, double cameraY, double cameraZ) {
		createBaselineModelViewMatrix(target, shadowAngle, sunPathRotation, false);
		snapModelViewToGrid(target, shadowIntervalSize, cameraX, cameraY, cameraZ);
	}
}
