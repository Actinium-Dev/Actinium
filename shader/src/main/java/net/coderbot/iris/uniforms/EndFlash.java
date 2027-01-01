package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.MatrixStack;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import java.util.Random;

import static com.gtnewhorizons.angelica.compat.mojang.Constants.DEGREES_TO_RADIANS;

/** Reconstructs the End sky flash from the world clock on clients without EndFlashState. */
public final class EndFlash {
    private static final int INTERVAL = 600;
    private final Vector4f direction = new Vector4f(0.0f);
    private long cycle = Long.MIN_VALUE;
    private int offset;
    private int duration;
    private float pitch;
    private float yaw;
    private float previousIntensity;
    private float intensity;
    private boolean castsShadows;

    void update(boolean end, long clock, float partialTicks, boolean shadows) {
        castsShadows = end && shadows;
        if (!end) {
            if (cycle != Long.MIN_VALUE) {
                cycle = Long.MIN_VALUE;
                direction.zero();
                previousIntensity = intensity = 0.0f;
            }
            return;
        }

        long seed = Math.floorDiv(clock, (long) INTERVAL);
        if (cycle != seed) {
            cycle = seed;
            Random random = new Random(seed);
            random.nextFloat(); // The modern client advances the sequence before choosing the offset.
            offset = random.nextInt(201);
            duration = 100 + random.nextInt(281);
            pitch = -(5.0f + 55.0f * random.nextFloat()) * DEGREES_TO_RADIANS;
            yaw = (-180.0f + 360.0f * random.nextFloat()) * DEGREES_TO_RADIANS;
            direction.set(0, 0, 100, 0).rotateX(pitch).rotateY(-yaw);
        }
        int tick = (int) (clock - seed * INTERVAL) - offset;
        float before = sample(tick - 1);
        previousIntensity = intensity;
        intensity = before + partialTicks * (sample(tick) - before);
    }

    private float sample(int tick) {
        return tick <= 0 || tick >= duration ? 0.0f : MathHelper.sin(tick * (float) Math.PI / duration);
    }

    float intensity() {
        return intensity;
    }

    float previousIntensity() {
        return previousIntensity;
    }

    Vector4f position(Matrix4fc view, Vector4f result) {
        return view.transform(direction, result);
    }

    public boolean castsShadows() {
        return castsShadows;
    }

    public long shadowCycle() {
        return castsShadows ? cycle : Long.MIN_VALUE;
    }

    public void rotateShadowCamera(MatrixStack target) {
        target.rotateX(-pitch);
        target.rotateY(yaw);
    }
}
