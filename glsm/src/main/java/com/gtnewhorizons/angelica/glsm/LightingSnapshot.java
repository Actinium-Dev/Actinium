package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.VertexKey;
import com.gtnewhorizons.angelica.glsm.states.LightModelState;
import com.gtnewhorizons.angelica.glsm.states.LightState;
import com.gtnewhorizons.angelica.glsm.states.MaterialState;
import org.lwjgl.opengl.GL11;

/** Holds the fixed-function lighting state so a capture can be saved and re-applied without touching the live context. */
public final class LightingSnapshot {
    final boolean[] lightEnabled = new boolean[VertexKey.FFP_LIGHT_COUNT];
    final LightState[] lights = new LightState[VertexKey.FFP_LIGHT_COUNT];
    final LightModelState lightModel = new LightModelState();
    final MaterialState frontMaterial = new MaterialState(GL11.GL_FRONT);
    final MaterialState backMaterial = new MaterialState(GL11.GL_BACK);
    boolean colorMaterial;
    int colorMaterialFace;
    int colorMaterialParameter;
    boolean normalize;
    boolean rescaleNormal;

    public LightingSnapshot() {
        for (int i = 0; i < lights.length; i++) {
            lights[i] = new LightState(GL11.GL_LIGHT0 + i);
        }
    }

    /** Batched vertices already carry transformed normals, but still use the pass lights and materials. */
    public boolean matchesVertexLighting(GLContextState state) {
        if (colorMaterial != state.colorMaterial.isEnabled()
            || colorMaterialFace != state.colorMaterialFace.getValue()
            || colorMaterialParameter != state.colorMaterialParameter.getValue()
            || !lightModel.sameAs(state.lightModel)
            || !frontMaterial.sameAs(state.frontMaterial) || !backMaterial.sameAs(state.backMaterial)) return false;
        for (int i = 0; i < lights.length; i++) {
            if (lightEnabled[i] != state.lightStates[i].isEnabled()) return false;
            if (lightEnabled[i] && !lights[i].sameAs(state.lightDataStates[i])) return false;
        }
        return true;
    }
}
