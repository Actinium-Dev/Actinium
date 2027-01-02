package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightModelStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.MaterialStateStack;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.glMaterialBack;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.glMaterialFront;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.putLightingInts;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;

public final class GLSMLighting {

    private GLSMLighting() {}

    public static void glGetMaterial(int face, int pname, FloatBuffer params) {
        rejectExitCapture();
        final MaterialStateStack state;
        if (face == GL11.GL_FRONT) {
            state = ctx().frontMaterial;
        } else if (face == GL11.GL_BACK) {
            state = ctx().backMaterial;
        } else {
            throw new RuntimeException("Invalid face parameter specified to glGetMaterial: " + face);
        }

        switch (pname) {
            case GL11.GL_AMBIENT -> state.ambient.get(params.position(), params);
            case GL11.GL_DIFFUSE -> state.diffuse.get(params.position(), params);
            case GL11.GL_SPECULAR -> state.specular.get(params.position(), params);
            case GL11.GL_EMISSION -> state.emission.get(params.position(), params);
            case GL11.GL_SHININESS -> params.put(params.position(), state.shininess);
            case GL11.GL_COLOR_INDEXES -> state.colorIndexes.get(params.position(), params);
            default -> {
            }
        }
    }

    public static void glGetMaterial(int face, int pname, IntBuffer params) {
        final FloatBuffer scratch = ctx().queryScratch;
        scratch.clear();
        glGetMaterial(face, pname, scratch);
        putLightingInts(scratch, pname, true, params);
    }

    public static void glGetLight(int light, int pname, FloatBuffer params) {
        rejectExitCapture();
        final LightStateStack state = ctx().lightDataStates[light - GL11.GL_LIGHT0];
        switch (pname) {
            case GL11.GL_AMBIENT -> state.ambient.get(params.position(), params);
            case GL11.GL_DIFFUSE -> state.diffuse.get(params.position(), params);
            case GL11.GL_SPECULAR -> state.specular.get(params.position(), params);
            case GL11.GL_POSITION -> state.position.get(params.position(), params);
            case GL11.GL_SPOT_DIRECTION -> state.spotDirection.get(params.position(), params);
            case GL11.GL_SPOT_EXPONENT -> params.put(params.position(), state.spotExponent);
            case GL11.GL_SPOT_CUTOFF -> params.put(params.position(), state.spotCutoff);
            case GL11.GL_CONSTANT_ATTENUATION -> params.put(params.position(), state.constantAttenuation);
            case GL11.GL_LINEAR_ATTENUATION -> params.put(params.position(), state.linearAttenuation);
            case GL11.GL_QUADRATIC_ATTENUATION -> params.put(params.position(), state.quadraticAttenuation);
            default -> {
            }
        }
    }

    public static void glGetLight(int light, int pname, IntBuffer params) {
        final FloatBuffer scratch = ctx().queryScratch;
        scratch.clear();
        glGetLight(light, pname, scratch);
        putLightingInts(scratch, pname, false, params);
    }

    public static void glMaterial(int face, int pname, FloatBuffer params) {
        ctx().exitCapture.material(face, pname);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordMaterial(face, pname, params);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (face == GL11.GL_FRONT) {
            mod(ctx().frontMaterial);
            glMaterialFront(pname, params);
        } else if (face == GL11.GL_BACK) {
            mod(ctx().backMaterial);
            glMaterialBack(pname, params);
        } else if (face == GL11.GL_FRONT_AND_BACK) {
            mod(ctx().frontMaterial);
            mod(ctx().backMaterial);
            glMaterialFront(pname, params);
            glMaterialBack(pname, params);
        } else {
            throw new RuntimeException("Unsupported face value for glMaterial: " + face);
        }
        ctx().lightingGeneration++;
    }

    public static void glMaterial(int face, int pname, IntBuffer params) {
        ctx().exitCapture.material(face, pname);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final float[] floatParams = new float[params.remaining()];
            params.mark();
            for (int i = 0; i < floatParams.length; i++) {
                floatParams[i] = GLStateManager.i2f(params.get());
            }
            params.reset();
            DisplayListManager.recordMaterial(face, pname, FloatBuffer.wrap(floatParams));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (face == GL11.GL_FRONT) {
            mod(ctx().frontMaterial);
            glMaterialFront(pname, params);
        } else if (face == GL11.GL_BACK) {
            mod(ctx().backMaterial);
            glMaterialBack(pname, params);
        } else if (face == GL11.GL_FRONT_AND_BACK) {
            mod(ctx().frontMaterial);
            mod(ctx().backMaterial);
            glMaterialFront(pname, params);
            glMaterialBack(pname, params);
        } else {
            throw new RuntimeException("Unsupported face value for glMaterial: " + face);
        }
        ctx().lightingGeneration++;
    }

    public static void glMaterialf(int face, int pname, float val) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordMaterialf(face, pname, val);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (pname != GL11.GL_SHININESS) {
            // it is only valid to call glMaterialf for the GL_SHININESS parameter
            return;
        }

        if (face == GL11.GL_FRONT) {
            mod(ctx().frontMaterial).setShininess(val);
        } else if (face == GL11.GL_BACK) {
            mod(ctx().backMaterial).setShininess(val);
        } else if (face == GL11.GL_FRONT_AND_BACK) {
            mod(ctx().frontMaterial).setShininess(val);
            mod(ctx().backMaterial).setShininess(val);
        } else {
            throw new RuntimeException("Unsupported face value for glMaterial: " + face);
        }
        ctx().lightingGeneration++;
    }

    public static void glLight(int light, int pname, FloatBuffer params) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLight(light, pname, params);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final LightStateStack lightState = ctx().lightDataStates[light - GL11.GL_LIGHT0];
        mod(lightState);
        switch (pname) {
            case GL11.GL_AMBIENT -> lightState.setAmbient(params);
            case GL11.GL_DIFFUSE -> lightState.setDiffuse(params);
            case GL11.GL_SPECULAR -> lightState.setSpecular(params);
            case GL11.GL_POSITION -> lightState.setPosition(params);
            case GL11.GL_SPOT_DIRECTION -> lightState.setSpotDirection(params);
            case GL11.GL_SPOT_EXPONENT -> lightState.setSpotExponent(params);
            case GL11.GL_SPOT_CUTOFF -> lightState.setSpotCutoff(params);
            case GL11.GL_CONSTANT_ATTENUATION -> lightState.setConstantAttenuation(params);
            case GL11.GL_LINEAR_ATTENUATION -> lightState.setLinearAttenuation(params);
            case GL11.GL_QUADRATIC_ATTENUATION -> lightState.setQuadraticAttenuation(params);
            default -> {}
        }
        ctx().lightingGeneration++;
    }

    public static void glLight(int light, int pname, IntBuffer params) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final float[] floatParams = new float[params.remaining()];
            params.mark();
            for (int i = 0; i < floatParams.length; i++) {
                floatParams[i] = GLStateManager.i2f(params.get());
            }
            params.reset();
            DisplayListManager.recordLight(light, pname, FloatBuffer.wrap(floatParams));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final LightStateStack lightState = ctx().lightDataStates[light - GL11.GL_LIGHT0];
        mod(lightState);
        switch (pname) {
            case GL11.GL_AMBIENT -> lightState.setAmbient(params);
            case GL11.GL_DIFFUSE -> lightState.setDiffuse(params);
            case GL11.GL_SPECULAR -> lightState.setSpecular(params);
            case GL11.GL_POSITION -> lightState.setPosition(params);
            case GL11.GL_SPOT_DIRECTION -> lightState.setSpotDirection(params);
            case GL11.GL_SPOT_EXPONENT -> lightState.setSpotExponent(params);
            case GL11.GL_SPOT_CUTOFF -> lightState.setSpotCutoff(params);
            case GL11.GL_CONSTANT_ATTENUATION -> lightState.setConstantAttenuation(params);
            case GL11.GL_LINEAR_ATTENUATION -> lightState.setLinearAttenuation(params);
            case GL11.GL_QUADRATIC_ATTENUATION -> lightState.setQuadraticAttenuation(params);
            default -> {}
        }
        ctx().lightingGeneration++;
    }

    public static void glLightf(int light, int pname, float param) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLightf(light, pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final LightStateStack lightState = ctx().lightDataStates[light - GL11.GL_LIGHT0];
        mod(lightState);
        switch (pname) {
            case GL11.GL_SPOT_EXPONENT -> lightState.setSpotExponent(param);
            case GL11.GL_SPOT_CUTOFF -> lightState.setSpotCutoff(param);
            case GL11.GL_CONSTANT_ATTENUATION -> lightState.setConstantAttenuation(param);
            case GL11.GL_LINEAR_ATTENUATION -> lightState.setLinearAttenuation(param);
            case GL11.GL_QUADRATIC_ATTENUATION -> lightState.setQuadraticAttenuation(param);
            default -> {}
        }
        ctx().lightingGeneration++;
    }

    public static void glLighti(int light, int pname, int param) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLighti(light, pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final LightStateStack lightState = ctx().lightDataStates[light - GL11.GL_LIGHT0];
        mod(lightState);
        switch (pname) {
            case GL11.GL_SPOT_EXPONENT -> lightState.setSpotExponent(param);
            case GL11.GL_SPOT_CUTOFF -> lightState.setSpotCutoff(param);
            case GL11.GL_CONSTANT_ATTENUATION -> lightState.setConstantAttenuation(param);
            case GL11.GL_LINEAR_ATTENUATION -> lightState.setLinearAttenuation(param);
            case GL11.GL_QUADRATIC_ATTENUATION -> lightState.setQuadraticAttenuation(param);
            default -> {
            }
        }
        ctx().lightingGeneration++;
    }

    public static void glLightModel(int pname, FloatBuffer params) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLightModel(pname, params);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        mod(ctx().lightModel);
        switch (pname) {
            case GL11.GL_LIGHT_MODEL_AMBIENT -> ctx().lightModel.setAmbient(params);
            case GL11.GL_LIGHT_MODEL_LOCAL_VIEWER -> ctx().lightModel.setLocalViewer(params);
            case GL11.GL_LIGHT_MODEL_TWO_SIDE -> ctx().lightModel.setTwoSide(params);
            default -> {
            }
        }
        ctx().lightingGeneration++;
    }

    public static void glLightModel(int pname, IntBuffer params) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final float[] floatParams = new float[params.remaining()];
            params.mark();
            for (int i = 0; i < floatParams.length; i++) {
                floatParams[i] = GLStateManager.i2f(params.get());
            }
            params.reset();
            DisplayListManager.recordLightModel(pname, FloatBuffer.wrap(floatParams));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        mod(ctx().lightModel);
        switch (pname) {
            case GL11.GL_LIGHT_MODEL_AMBIENT -> ctx().lightModel.setAmbient(params);
            case GL12.GL_LIGHT_MODEL_COLOR_CONTROL -> ctx().lightModel.setColorControl(params);
            case GL11.GL_LIGHT_MODEL_LOCAL_VIEWER -> ctx().lightModel.setLocalViewer(params);
            case GL11.GL_LIGHT_MODEL_TWO_SIDE -> ctx().lightModel.setTwoSide(params);
            default -> {
            }
        }
        ctx().lightingGeneration++;
    }

    public static void glLightModelf(int pname, float param) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLightModelf(pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }

        if (isCachingEnabled()) {
            mod(ctx().lightModel);
            switch (pname) {
                case GL11.GL_LIGHT_MODEL_LOCAL_VIEWER -> ctx().lightModel.setLocalViewer(param);
                case GL11.GL_LIGHT_MODEL_TWO_SIDE -> ctx().lightModel.setTwoSide(param);
                default -> {
                }
            }
            ctx().lightingGeneration++;
        }
    }

    public static void glLightModeli(int pname, int param) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLightModeli(pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }

        if (isCachingEnabled()) {
            mod(ctx().lightModel);
            switch (pname) {
                case GL12.GL_LIGHT_MODEL_COLOR_CONTROL -> ctx().lightModel.setColorControl(param);
                case GL11.GL_LIGHT_MODEL_LOCAL_VIEWER -> ctx().lightModel.setLocalViewer(param);
                case GL11.GL_LIGHT_MODEL_TWO_SIDE -> ctx().lightModel.setTwoSide(param);
                default -> {
                }
            }
            ctx().lightingGeneration++;
        }
    }

    public static void glColorMaterial(int face, int mode) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordColorMaterial(face, mode);
            if (recordMode == RecordMode.COMPILE) return;
        }
        final GLContextState context = ctx();
        final boolean changed = context.colorMaterialFace.getValue() != face || context.colorMaterialParameter.getValue() != mode;
        if (changed) context.invalidateModelDrawInputs();
        final boolean caching = isCachingEnabled();
        final boolean tracking = caching && changed && context.colorMaterial.isEnabled();
        if (tracking) bakeCurrentColorIntoTrackedMaterial(context);
        context.exitCapture.write(ExitStateCapture.COLOR_MATERIAL_SETTINGS);
        if (caching && (BYPASS_CACHE || changed)) {
            mod(context.colorMaterialFace).setValue(face);
            mod(context.colorMaterialParameter).setValue(mode);
            context.lightingGeneration++;
            if (tracking) bakeCurrentColorIntoTrackedMaterial(context);
        }
    }

    public static float i2f(int i) {return ((i - Integer.MIN_VALUE) & 0xFFFFFFFFL) / 4294967295.0F;}

    public static void enableLighting() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_LIGHTING);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().lightingState.enable();
        }

    public static void enableLight(int light) {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_LIGHT0 + light);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().lightStates[light].enable();
        }

    public static void enableColorMaterial() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_COLOR_MATERIAL);
            if (mode == RecordMode.COMPILE) return;
        }
        GLContextState context = ctx();
        context.colorMaterial.enable();
        bakeCurrentColorIntoTrackedMaterial(context);
    }

    public static void disableColorMaterial() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_COLOR_MATERIAL);
            if (mode == RecordMode.COMPILE) return;
        }
        GLContextState context = ctx();
        if (context.colorMaterial.isEnabled()) bakeCurrentColorIntoTrackedMaterial(context);
        context.colorMaterial.disable();
    }

    static void bakeCurrentColorIntoTrackedMaterial(GLContextState context) {
        context.exitCapture.requireMaterialBakeInputs();
        final int face = context.colorMaterialFace.getValue();
        if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
            bakeMaterialColor(context, context.frontMaterial);
        }
        if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
            bakeMaterialColor(context, context.backMaterial);
        }
    }

    private static void bakeMaterialColor(GLContextState context, MaterialStateStack material) {
        final int param = context.colorMaterialParameter.getValue();
        context.exitCapture.material(material.face, param);
        final Vector4f target = switch (param) {
            case GL11.GL_AMBIENT, GL11.GL_AMBIENT_AND_DIFFUSE -> material.ambient;
            case GL11.GL_DIFFUSE -> material.diffuse;
            case GL11.GL_SPECULAR -> material.specular;
            case GL11.GL_EMISSION -> material.emission;
            default -> throw new IllegalArgumentException("Unsupported color material parameter: " + param);
        };

        final float r = context.color.getRed();
        final float g = context.color.getGreen();
        final float b = context.color.getBlue();
        final float a = context.color.getAlpha();
        final boolean both = param == GL11.GL_AMBIENT_AND_DIFFUSE;
        if (target.equals(r, g, b, a) && (!both || material.diffuse.equals(r, g, b, a))) return;
        mod(material);
        target.set(r, g, b, a);
        if (both) material.diffuse.set(r, g, b, a);
        context.lightingGeneration++;
    }

    public static void disableLighting() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_LIGHTING);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().lightingState.disable();
        }

    public static void disableLight(int light) {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_LIGHT0 + light);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().lightStates[light].disable();
        }

    public static void enableRescaleNormal() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL12.GL_RESCALE_NORMAL);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().rescaleNormalState.enable();
        }

    public static void disableRescaleNormal() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL12.GL_RESCALE_NORMAL);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().rescaleNormalState.disable();
        }

    public static void glMateriali(int face, int pname, int val) {
            // This will end up no-opping if pname != GL_SHININESS, it is invalid to call this with another pname
            // Command recording happens in glMaterialf
            glMaterialf(face, pname, (float) val);
        }

    public static int getLightingGeneration() {
            return ctx().lightingGeneration;
        }

    public static BooleanStateStack getLightingState() {
            return ctx().lightingState;
        }

    public static BooleanStateStack getRescaleNormalState() {
            return ctx().rescaleNormalState;
        }

    public static BooleanStateStack getNormalizeState() {
            return ctx().normalizeState;
        }

    public static BooleanStateStack[] getLightStates() {
            return ctx().lightStates;
        }

    public static LightStateStack[] getLightDataStates() {
            return ctx().lightDataStates;
        }

    public static BooleanStateStack getColorMaterial() {
            return ctx().colorMaterial;
        }

    public static IntegerStateStack getColorMaterialFace() {
            return ctx().colorMaterialFace;
        }

    public static IntegerStateStack getColorMaterialParameter() {
            return ctx().colorMaterialParameter;
        }

    public static LightModelStateStack getLightModel() {
            return ctx().lightModel;
        }

    public static MaterialStateStack getFrontMaterial() {
            return ctx().frontMaterial;
        }

    public static MaterialStateStack getBackMaterial() {
            return ctx().backMaterial;
        }

    public static void captureLighting(LightingSnapshot out) {
        final GLContextState glCtx = ctx();
        for (int i = 0; i < out.lights.length; i++) {
            out.lightEnabled[i] = glCtx.lightStates[i].isEnabled();
            out.lights[i].set(glCtx.lightDataStates[i]);
        }
        out.lightModel.set(glCtx.lightModel);
        out.frontMaterial.set(glCtx.frontMaterial);
        out.backMaterial.set(glCtx.backMaterial);
        out.colorMaterial = glCtx.colorMaterial.isEnabled();
        out.colorMaterialFace = glCtx.colorMaterialFace.getValue();
        out.colorMaterialParameter = glCtx.colorMaterialParameter.getValue();
        out.normalize = glCtx.normalizeState.isEnabled();
        out.rescaleNormal = glCtx.rescaleNormalState.isEnabled();
    }

    public static void applyLighting(LightingSnapshot in) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        boolean changed = false;
        for (int i = 0; i < in.lights.length; i++) {
            glCtx.lightStates[i].setEnabled(in.lightEnabled[i]);
            if (!glCtx.lightDataStates[i].sameAs(in.lights[i])) {
                mod(glCtx.lightDataStates[i]).set(in.lights[i]);
                changed = true;
            }
        }
        if (!glCtx.lightModel.sameAs(in.lightModel)) {
            mod(glCtx.lightModel).set(in.lightModel);
            changed = true;
        }
        if (!glCtx.frontMaterial.sameAs(in.frontMaterial)) {
            mod(glCtx.frontMaterial).set(in.frontMaterial);
            changed = true;
        }
        if (!glCtx.backMaterial.sameAs(in.backMaterial)) {
            mod(glCtx.backMaterial).set(in.backMaterial);
            changed = true;
        }
        if (glCtx.colorMaterialFace.getValue() != in.colorMaterialFace || glCtx.colorMaterialParameter.getValue() != in.colorMaterialParameter) {
            mod(glCtx.colorMaterialFace).setValue(in.colorMaterialFace);
            mod(glCtx.colorMaterialParameter).setValue(in.colorMaterialParameter);
            changed = true;
        }

        glCtx.colorMaterial.setEnabled(in.colorMaterial);
        glCtx.normalizeState.setEnabled(in.normalize);
        glCtx.rescaleNormalState.setEnabled(in.rescaleNormal);
        if (changed) glCtx.lightingGeneration++;
    }
}
