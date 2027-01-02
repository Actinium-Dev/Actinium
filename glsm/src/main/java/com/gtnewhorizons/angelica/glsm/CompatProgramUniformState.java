package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.states.GenerationTrackedState;

import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.LIGHT_FIELDS;
import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.LOC_LIGHT_BASE;
import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.LOC_MAT_BASE;
import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.LOC_SCENE_COLOR;
import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.MAT_FIELDS;
import static com.gtnewhorizons.angelica.glsm.CompatUniformManager.hasUniformLocation;

/**
 * Records compat uniform locations and successful uploads for one linked OpenGL program.
 *
 * <p>Uniform values belong to a program object. Keeping the uploaded generations beside that program preserves valid
 * uploads when rendering returns to a program after another program was active.</p>
 */
final class CompatProgramUniformState extends GenerationTrackedState {

    private static final int MODEL_VIEW = 0;
    private static final int PROJECTION = 1;
    private static final int TEXTURE_MATRIX = 2;
    private static final int FRAGMENT = 3;
    private static final int COLOR = 4;
    private static final int LIGHTING = 5;
    private static final int CLIP_PLANE = 6;
    private static final int TEX_COORD = 7;

    private final int[] locations;
    final int lightMask;
    final boolean material;

    CompatProgramUniformState(int[] locations) {
        super(TEX_COORD + 1);
        this.locations = locations;
        material = locations.length >= LOC_MAT_BASE + MAT_FIELDS
            && (locations[LOC_SCENE_COLOR] != -1 || hasUniformLocation(locations, LOC_MAT_BASE, MAT_FIELDS));
        int mask = 0;
        for (int i = 0, base = LOC_LIGHT_BASE; base + LIGHT_FIELDS <= locations.length; i++, base += LIGHT_FIELDS) {
            if (hasUniformLocation(locations, base, LIGHT_FIELDS)) mask |= 1 << i;
        }
        lightMask = mask;
    }

    int[] getLocations() {
        return locations;
    }

    boolean needsModelViewUpload(int generation) {
        return needsUpload(MODEL_VIEW, generation);
    }

    void markModelViewUploaded(int generation) {
        markUploaded(MODEL_VIEW, generation);
    }

    boolean needsProjectionUpload(int generation) {
        return needsUpload(PROJECTION, generation);
    }

    void markProjectionUploaded(int generation) {
        markUploaded(PROJECTION, generation);
    }

    boolean needsTextureMatrixUpload(int generation) {
        return needsUpload(TEXTURE_MATRIX, generation);
    }

    void markTextureMatrixUploaded(int generation) {
        markUploaded(TEXTURE_MATRIX, generation);
    }

    boolean needsFragmentUpload(int generation) {
        return needsUpload(FRAGMENT, generation);
    }

    void markFragmentUploaded(int generation) {
        markUploaded(FRAGMENT, generation);
    }

    boolean needsColorUpload(int generation) {
        return needsUpload(COLOR, generation);
    }

    void markColorUploaded(int generation) {
        markUploaded(COLOR, generation);
    }

    boolean needsLightingUpload(int generation) {
        return needsUpload(LIGHTING, generation);
    }

    void markLightingUploaded(int generation) {
        markUploaded(LIGHTING, generation);
    }

    boolean needsClipPlaneUpload(int generation) {
        return needsUpload(CLIP_PLANE, generation);
    }

    void markClipPlaneUploaded(int generation) {
        markUploaded(CLIP_PLANE, generation);
    }

    boolean needsTexCoordUpload(int generation) {
        return needsUpload(TEX_COORD, generation);
    }

    void markTexCoordUploaded(int generation) {
        markUploaded(TEX_COORD, generation);
    }
}
