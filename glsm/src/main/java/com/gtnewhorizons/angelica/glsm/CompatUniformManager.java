package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.Uniforms;
import com.gtnewhorizons.angelica.glsm.stacks.FogStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightStateStack;
import com.gtnewhorizons.angelica.glsm.states.ClipPlaneState;
import com.gtnewhorizons.angelica.glsm.states.LightModelState;
import com.gtnewhorizons.angelica.glsm.states.LightState;
import com.gtnewhorizons.angelica.glsm.states.MaterialState;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.FloatBuffer;

/**
 * Per-program compat uniform location cache and upload manager.
 *
 * <p>Manages {@code actinium_*} uniforms injected by {@link CompatShaderTransformer} and {@code iris_*} matrix uniforms used by Iris/celeritas shader
 * programs.
 */
public class CompatUniformManager {

    static final int LOC_MODELVIEW = 0;
    static final int LOC_MODELVIEW_INVERSE = 1;
    static final int LOC_PROJECTION = 2;
    static final int LOC_PROJECTION_INVERSE = 3;
    static final int LOC_NORMAL = 4;
    static final int LOC_LIGHTMAP_TEXTURE_MATRIX = 5;
    static final int LOC_FOG_DENSITY = 6;
    static final int LOC_FOG_START = 7;
    static final int LOC_FOG_END = 8;
    static final int LOC_FOG_COLOR = 9;
    static final int LOC_IRIS_MODELVIEW = 10;
    static final int LOC_IRIS_PROJECTION = 11;
    static final int LOC_IRIS_NORMAL = 12;
    static final int LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX = 13;
    static final int LOC_IRIS_TEXTURE_MATRIX = 14;
    static final int LOC_ALPHA_TEST_REF = 15;
    static final int LOC_SCENE_COLOR = 16;
    static final int LOC_CLIP_PLANES = 17;
    static final int LOC_CLIP_PLANES_ENABLED = 18;
    static final int LOC_IRIS_CURRENT_COLOR = 19;

    static final int LIGHT_FIELDS = 12;
    static final int LF_AMBIENT = 0, LF_DIFFUSE = 1, LF_SPECULAR = 2, LF_POSITION = 3;
    static final int LF_HALF_VECTOR = 4, LF_SPOT_DIRECTION = 5, LF_SPOT_EXPONENT = 6;
    static final int LF_SPOT_CUTOFF = 7, LF_SPOT_COS_CUTOFF = 8;
    static final int LF_CONSTANT_ATTEN = 9, LF_LINEAR_ATTEN = 10, LF_QUADRATIC_ATTEN = 11;

    static final int MF_EMISSION = 0, MF_AMBIENT = 1, MF_DIFFUSE = 2, MF_SPECULAR = 3, MF_SHININESS = 4;
    static final int MAT_FIELDS = 5;
    static final int LOC_MAT_BASE = LOC_IRIS_CURRENT_COLOR + 1;

    static final int LOC_CLIP_PLANE_MASK = LOC_MAT_BASE + MAT_FIELDS;
    static final int LOC_NORMAL_SCALE = LOC_CLIP_PLANE_MASK + 1;
    static final int LOC_CURRENT_TEX_COORD_2 = LOC_NORMAL_SCALE + 1;
    static final int LOC_CURRENT_TEX_COORD_3 = LOC_CURRENT_TEX_COORD_2 + 1;
    static final int LOC_IRIS_MODELVIEW_INVERSE = LOC_CURRENT_TEX_COORD_3 + 1;
    static final int LOC_IRIS_PROJECTION_INVERSE = LOC_IRIS_MODELVIEW_INVERSE + 1;
    static final int LOC_LIGHT_BASE = LOC_IRIS_PROJECTION_INVERSE + 1;
    static final int LOC_COUNT = LOC_LIGHT_BASE + GLContextState.LIGHT_COUNT * LIGHT_FIELDS;

    private static final String[] LIGHT_FIELD_NAMES = {
        "ambient", "diffuse", "specular", "position", "halfVector",
        "spotDirection", "spotExponent", "spotCutoff", "spotCosCutoff",
        "constantAttenuation", "linearAttenuation", "quadraticAttenuation",
    };
    private static final String[] MAT_FIELD_NAMES = {
        "emission", "ambient", "diffuse", "specular", "shininess",
    };

    private static final String[] UNIFORM_NAMES;

    static {
        UNIFORM_NAMES = new String[LOC_COUNT];
        UNIFORM_NAMES[LOC_MODELVIEW] = "actinium_ModelViewMatrix";
        UNIFORM_NAMES[LOC_MODELVIEW_INVERSE] = "actinium_ModelViewMatrixInverse";
        UNIFORM_NAMES[LOC_PROJECTION] = "actinium_ProjectionMatrix";
        UNIFORM_NAMES[LOC_PROJECTION_INVERSE] = "actinium_ProjectionMatrixInverse";
        UNIFORM_NAMES[LOC_NORMAL] = "actinium_NormalMatrix";
        UNIFORM_NAMES[LOC_NORMAL_SCALE] = "actinium_NormalScale";
        UNIFORM_NAMES[LOC_CURRENT_TEX_COORD_2] = "actinium_CurrentTexCoord2";
        UNIFORM_NAMES[LOC_CURRENT_TEX_COORD_3] = "actinium_CurrentTexCoord3";
        UNIFORM_NAMES[LOC_LIGHTMAP_TEXTURE_MATRIX] = "actinium_LightmapTextureMatrix";
        UNIFORM_NAMES[LOC_FOG_DENSITY] = "actinium_FogDensity";
        UNIFORM_NAMES[LOC_FOG_START] = "actinium_FogStart";
        UNIFORM_NAMES[LOC_FOG_END] = "actinium_FogEnd";
        UNIFORM_NAMES[LOC_FOG_COLOR] = "actinium_FogColor";
        UNIFORM_NAMES[LOC_IRIS_MODELVIEW] = "iris_ModelViewMatrix";
        UNIFORM_NAMES[LOC_IRIS_MODELVIEW_INVERSE] = "iris_ModelViewMatrixInverse";
        UNIFORM_NAMES[LOC_IRIS_PROJECTION] = "iris_ProjectionMatrix";
        UNIFORM_NAMES[LOC_IRIS_PROJECTION_INVERSE] = "iris_ProjectionMatrixInverse";
        UNIFORM_NAMES[LOC_IRIS_NORMAL] = "iris_NormalMatrix";
        UNIFORM_NAMES[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX] = "iris_LightmapTextureMatrix";
        UNIFORM_NAMES[LOC_IRIS_TEXTURE_MATRIX] = "iris_TextureMatrix";
        UNIFORM_NAMES[LOC_ALPHA_TEST_REF] = "actinium_currentAlphaTest";
        UNIFORM_NAMES[LOC_SCENE_COLOR] = "actinium_SceneColor";
        UNIFORM_NAMES[LOC_CLIP_PLANES] = "actinium_ClipPlane[0]";
        UNIFORM_NAMES[LOC_CLIP_PLANES_ENABLED] = "actinium_ClipPlanesEnabled";
        UNIFORM_NAMES[LOC_CLIP_PLANE_MASK] = "actinium_ClipPlaneMask";
        // Iris owns iris_ColorModulator. Only draws without vertex colors read the legacy current color.
        UNIFORM_NAMES[LOC_IRIS_CURRENT_COLOR] = "iris_CurrentColor";
        for (int li = 0; li < GLContextState.LIGHT_COUNT; li++) {
            for (int fi = 0; fi < LIGHT_FIELDS; fi++) {
                UNIFORM_NAMES[LOC_LIGHT_BASE + li * LIGHT_FIELDS + fi] = "actinium_LightSource[" + li + "]." + LIGHT_FIELD_NAMES[fi];
            }
        }
        for (int fi = 0; fi < MAT_FIELDS; fi++) {
            UNIFORM_NAMES[LOC_MAT_BASE + fi] = "actinium_FrontMaterial." + MAT_FIELD_NAMES[fi];
        }
    }

    /** Per-program compat uniform locations and upload generations. */
    private static final CompatProgramUniformStates programStates = new CompatProgramUniformStates();

    /** Upload scratch state is thread-local because a shared drawable can be current on another thread. */
    private static final ThreadLocal<UploadBuffers> UPLOAD_BUFFERS = ThreadLocal.withInitial(UploadBuffers::new);

    private static final float LIGHTMAP_SCALE = 1.0f / 256.0f;
    private CompatUniformManager() {}

    public static long beforeLinkProgram(int program) {
        return programStates.invalidate(program);
    }

    public static void onLinkProgram(int program, long linkEpoch) {
        onLinkProgram(program, linkEpoch, GlslTransformUtils.LIGHT_SOURCE);
    }

    public static void invalidateUploads(int program) {
        var state = programStates.get(program);
        if (state != null) state.invalidateUploads();
    }

    static int uniformAliases(int program) {
        return programStates.uniformAliases(program);
    }

    static void onLinkProgram(int program, long linkEpoch, int uniformNames) {
        boolean linked = RENDER_BACKEND.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE;
        CompatProgramUniformState state = null;
        if (linked) {
            boolean lights = (uniformNames & GlslTransformUtils.LIGHT_SOURCE) != 0;
            int[] locs = new int[lights ? LOC_COUNT : LOC_LIGHT_BASE];
            for (int i = 0; i < locs.length; i++) {
                locs[i] = RENDER_BACKEND.getUniformLocation(program, UNIFORM_NAMES[i]);
            }
            state = programStates.storeLinkedProgram(program, linkEpoch, locs, uniformNames & ~GlslTransformUtils.LIGHT_SOURCE);
            if (state != null) {
                GLStateManager.LOGGER.debug("CompatUniformManager: program {} has compat uniforms", program);
            }
        } else {
            GLStateManager.LOGGER.warn("CompatUniformManager: not caching uniforms for unsuccessfully linked program {}", program);
        }

        GLContextState current = GLStateManager.isCachingEnabled() ? GLStateManager.ctx() : null;
        for (GLContextState context : GLStateManager.registeredContexts) {
            if (context.activeProgram != program) continue;
            if (linked && context == current) context.boundCompatUniforms = state;
            context.programRelinked = linked && context != current;
        }
    }

    static void onBindProgram(int program) {
        GLContextState context = GLStateManager.ctx();
        context.boundCompatUniforms = program == 0 ? null : programStates.get(program);
        context.programRelinked = false;
    }

    public static void onUseProgram(int program) {
        if (program == 0 || !GLStateManager.isCachingEnabled()) return;
        GLContextState context = GLStateManager.ctx();
        CompatProgramUniformState state = context.boundCompatUniforms;
        if (state == null || context.activeProgram != program) return;

        int[] locs = state.getLocations();
        final int mvGen = GLStateManager.getMvGeneration();
        final int projGen = GLStateManager.getProjGeneration();
        final int texMatGen = GLStateManager.getTexMatrixGeneration();
        final boolean mvChanged = state.needsModelViewUpload(mvGen);
        final boolean projChanged = state.needsProjectionUpload(projGen);
        final boolean texMatChanged = state.needsTextureMatrixUpload(texMatGen);
        if (mvChanged || projChanged || texMatChanged) {
            uploadMatrices(locs, mvChanged, projChanged, texMatChanged);
            if (mvChanged) state.markModelViewUploaded(mvGen);
            if (projChanged) state.markProjectionUploaded(projGen);
            if (texMatChanged) state.markTextureMatrixUploaded(texMatGen);
        }

        final int fragGen = GLStateManager.getFragmentGeneration();
        final boolean fragmentChanged = state.needsFragmentUpload(fragGen);
        if (fragmentChanged) {
            uploadFragmentUniforms(locs);
            state.markFragmentUploaded(fragGen);
        }

        final int colorGen = GLStateManager.getColorGeneration();
        final boolean colorChanged = state.needsColorUpload(colorGen);
        if (colorChanged) {
            uploadCurrentColor(locs);
            state.markColorUploaded(colorGen);
        }

        final boolean lightsChanged = state.needsLightingUpload(context.lightingGeneration);
        if ((lightsChanged || colorChanged) && state.material && context.colorMaterial.isEnabled()) {
            GLSMLighting.bakeCurrentColorIntoTrackedMaterial(context);
        }
        if (state.needsLightingUpload(context.lightingGeneration)) {
            if (locs[LOC_SCENE_COLOR] != -1) uploadSceneColor(locs);
            if (lightsChanged && state.lightMask != 0) uploadLightSources(locs, state.lightMask);
            if (state.material) uploadMaterial(locs);
            state.markLightingUploaded(context.lightingGeneration);
        }

        final boolean hasClipPlaneUniforms = locs[LOC_CLIP_PLANES] != -1 || locs[LOC_CLIP_PLANES_ENABLED] != -1
            || locs[LOC_CLIP_PLANE_MASK] != -1;
        if (hasClipPlaneUniforms) {
            final int cpGen = GLStateManager.getClipPlaneGeneration();
            final boolean clipPlaneChanged = state.needsClipPlaneUpload(cpGen);
            if (clipPlaneChanged) {
                uploadClipPlanes(locs);
                state.markClipPlaneUploaded(cpGen);
            }
        }

        if (hasUniformLocation(locs, LOC_CURRENT_TEX_COORD_2, 2)) {
            final int texCoordGen = ShaderManager.getTexCoordGeneration();
            if (state.needsTexCoordUpload(texCoordGen)) {
                uploadCurrentTexCoord(locs[LOC_CURRENT_TEX_COORD_2], 2);
                uploadCurrentTexCoord(locs[LOC_CURRENT_TEX_COORD_3], 3);
                state.markTexCoordUploaded(texCoordGen);
            }
        }
    }

    public static void refreshCurrentProgramMatrices() {
        if (!GLStateManager.isCachingEnabled()) {
            // Matrix state belongs to the cache-owning context during the splash screen.
            return;
        }

        CompatProgramUniformState state = GLStateManager.ctx().boundCompatUniforms;
        if (state == null) return;
        uploadMatrices(state.getLocations(), true, true, true);
        state.markModelViewUploaded(GLStateManager.getMvGeneration());
        state.markProjectionUploaded(GLStateManager.getProjGeneration());
        state.markTextureMatrixUploaded(GLStateManager.getTexMatrixGeneration());
    }

    private static void uploadMatrices(int[] locs, boolean mvChanged, boolean projChanged, boolean texMatChanged) {
        final Matrix4f mv = GLStateManager.getModelViewMatrix();
        final Matrix4f proj = GLStateManager.getProjectionMatrix();
        final UploadBuffers buffers = UPLOAD_BUFFERS.get();

        if (mvChanged) {
            if (locs[LOC_MODELVIEW] != -1 || locs[LOC_IRIS_MODELVIEW] != -1) {
                mv.get(buffers.mat4Buf);
                if (locs[LOC_MODELVIEW] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_MODELVIEW], false, buffers.mat4Buf);
                }
                if (locs[LOC_IRIS_MODELVIEW] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_MODELVIEW], false, buffers.mat4Buf);
                }
            }

            uploadInverseMatrix(mv, buffers, locs[LOC_MODELVIEW_INVERSE], locs[LOC_IRIS_MODELVIEW_INVERSE]);

            // A shader may read gl_NormalScale without ever using gl_NormalMatrix.
            final boolean uploadNormalMatrix = locs[LOC_NORMAL] != -1 || locs[LOC_IRIS_NORMAL] != -1;
            if (uploadNormalMatrix || locs[LOC_NORMAL_SCALE] != -1) {
                mv.normal(buffers.normalMatrix);
            }
            if (locs[LOC_NORMAL_SCALE] != -1) {
                RENDER_BACKEND.uniform1f(locs[LOC_NORMAL_SCALE],
                    Uniforms.rescaleFactor(buffers.normalMatrix, buffers.normalColumn));
            }
            if (uploadNormalMatrix) {
                buffers.normalMatrix.get(buffers.mat3Buf);
                if (locs[LOC_NORMAL] != -1) {
                    RENDER_BACKEND.uniformMatrix3(locs[LOC_NORMAL], false, buffers.mat3Buf);
                }
                if (locs[LOC_IRIS_NORMAL] != -1) {
                    // A collapsed axis can leave a visible plane even though the inverse is undefined.
                    if (!buffers.normalMatrix.isFinite()) mv.cofactor3x3(buffers.normalMatrix).get(buffers.mat3Buf);
                    RENDER_BACKEND.uniformMatrix3(locs[LOC_IRIS_NORMAL], false, buffers.mat3Buf);
                }
            }
        }

        if (projChanged) {
            if (locs[LOC_PROJECTION] != -1 || locs[LOC_IRIS_PROJECTION] != -1) {
                proj.get(buffers.mat4Buf);
                if (locs[LOC_PROJECTION] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_PROJECTION], false, buffers.mat4Buf);
                }
                if (locs[LOC_IRIS_PROJECTION] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_PROJECTION], false, buffers.mat4Buf);
                }
            }

            uploadInverseMatrix(proj, buffers, locs[LOC_PROJECTION_INVERSE], locs[LOC_IRIS_PROJECTION_INVERSE]);
        }

        if (texMatChanged) {
            // Iris uses a constant lightmap transform while legacy shaders read texture unit 1.
            if (locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX] != -1) {
                RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX], false, buffers.lightmapMatrixBuf);
            }

            if (locs[LOC_LIGHTMAP_TEXTURE_MATRIX] != -1) {
                GLStateManager.getTextures().getTextureUnitMatrix(1).get(buffers.mat4Buf);
                RENDER_BACKEND.uniformMatrix4(locs[LOC_LIGHTMAP_TEXTURE_MATRIX], false, buffers.mat4Buf);
            }

            if (locs[LOC_IRIS_TEXTURE_MATRIX] != -1) {
                GLStateManager.getTextures().getTextureUnitMatrix(0).get(buffers.mat4Buf);
                RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_TEXTURE_MATRIX], false, buffers.mat4Buf);
            }
        }
    }

    private static void uploadInverseMatrix(Matrix4f matrix, UploadBuffers buffers, int legacyLocation, int irisLocation) {
        if (legacyLocation == -1 && irisLocation == -1) return;
        matrix.invert(buffers.scratchMatrix).get(buffers.mat4Buf);
        if (legacyLocation != -1) RENDER_BACKEND.uniformMatrix4(legacyLocation, false, buffers.mat4Buf);
        if (irisLocation != -1) RENDER_BACKEND.uniformMatrix4(irisLocation, false, buffers.mat4Buf);
    }

    private static void uploadFragmentUniforms(int[] locs) {
        FogStateStack fog = GLStateManager.getFogState();
        FloatBuffer vec4Buf = UPLOAD_BUFFERS.get().vec4Buf;
        if (locs[LOC_FOG_DENSITY] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_DENSITY], Math.max(0.0f, fog.getDensity()));
        }
        if (locs[LOC_FOG_START] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_START], fog.getStart());
        }
        if (locs[LOC_FOG_END] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_END], fog.getEnd());
        }
        if (locs[LOC_FOG_COLOR] != -1) {
            vec4Buf.clear();
            vec4Buf.put((float) fog.getFogColor().x).put((float) fog.getFogColor().y).put((float) fog.getFogColor().z).put(fog.getFogAlpha());
            vec4Buf.flip();
            RENDER_BACKEND.uniform4(locs[LOC_FOG_COLOR], vec4Buf);
        }

        // Return -1.0f for ALWAYS or disabled so `alpha <= ref` never discards.
        if (locs[LOC_ALPHA_TEST_REF] != -1) {
            final float ref;
            if (!GLStateManager.getAlphaTest().isEnabled() || GLStateManager.getAlphaState().getFunction() == GL11.GL_ALWAYS) {
                ref = -1.0f;
            } else {
                ref = GLStateManager.getAlphaState().getReference();
            }
            RENDER_BACKEND.uniform1f(locs[LOC_ALPHA_TEST_REF], ref);
        }

    }

    private static void uploadCurrentTexCoord(int location, int unit) {
        if (location == -1) return;
        final var coord = ShaderManager.getCurrentTexCoord(unit);
        RENDER_BACKEND.uniform4f(location, coord.x, coord.y, coord.z, coord.w);
    }

    private static void uploadCurrentColor(int[] locs) {
        final int location = locs[LOC_IRIS_CURRENT_COLOR];
        if (location == -1) return;
        final FloatBuffer vec4Buf = UPLOAD_BUFFERS.get().vec4Buf;
        vec4Buf.clear();
        GLStateManager.getColor().get(vec4Buf);
        RENDER_BACKEND.uniform4(location, vec4Buf);
    }

    /**
     * Scene color = emission + ambient * lightModel.ambient, alpha = diffuse.a Same computation as {@code Uniforms.uploadLightingPreComputed()}.
     */
    private static void uploadSceneColor(int[] locs) {
        final MaterialState mat = GLStateManager.getFrontMaterial();
        final LightModelState lm = GLStateManager.getLightModel();
        FloatBuffer vec4Buf = UPLOAD_BUFFERS.get().vec4Buf;
        vec4Buf.clear();
        vec4Buf.put(mat.emission.x + mat.ambient.x * lm.ambient.x)
               .put(mat.emission.y + mat.ambient.y * lm.ambient.y)
               .put(mat.emission.z + mat.ambient.z * lm.ambient.z)
               .put(mat.diffuse.w);
        vec4Buf.flip();
        RENDER_BACKEND.uniform4(locs[LOC_SCENE_COLOR], vec4Buf);
    }

    private static void uploadLightSources(int[] locs, int lightMask) {
        final LightStateStack[] lights = GLStateManager.getLightDataStates();
        for (; lightMask != 0; lightMask &= lightMask - 1) {
            final int li = Integer.numberOfTrailingZeros(lightMask);
            final int base = LOC_LIGHT_BASE + li * LIGHT_FIELDS;
            final LightState light = lights[li];

            if (locs[base + LF_AMBIENT] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_AMBIENT], light.ambient.x, light.ambient.y, light.ambient.z, light.ambient.w);
            if (locs[base + LF_DIFFUSE] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_DIFFUSE], light.diffuse.x, light.diffuse.y, light.diffuse.z, light.diffuse.w);
            if (locs[base + LF_SPECULAR] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_SPECULAR], light.specular.x, light.specular.y, light.specular.z, light.specular.w);
            if (locs[base + LF_POSITION] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_POSITION], light.position.x, light.position.y, light.position.z, light.position.w);
            if (locs[base + LF_HALF_VECTOR] != -1) {
                // halfVector = normalize(normalize(position.xyz) + eye), eye=(0,0,1) for infinite viewer
                float hx, hy, hz;
                if (light.position.w == 0.0f) {
                    final float len = (float) Math.sqrt(light.position.x * light.position.x
                            + light.position.y * light.position.y
                            + light.position.z * light.position.z);
                    if (len > 0) {
                        hx = light.position.x / len;
                        hy = light.position.y / len;
                        hz = light.position.z / len + 1.0f;
                    } else {
                        hx = 0; hy = 0; hz = 1;
                    }
                } else {
                    hx = 0; hy = 0; hz = 1;
                }
                final float hlen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
                if (hlen > 0) { hx /= hlen; hy /= hlen; hz /= hlen; }
                RENDER_BACKEND.uniform4f(locs[base + LF_HALF_VECTOR], hx, hy, hz, 0.0f);
            }
            if (locs[base + LF_SPOT_DIRECTION] != -1) RENDER_BACKEND.uniform3f(locs[base + LF_SPOT_DIRECTION], light.spotDirection.x, light.spotDirection.y, light.spotDirection.z);
            if (locs[base + LF_SPOT_EXPONENT] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_EXPONENT], light.spotExponent);
            if (locs[base + LF_SPOT_CUTOFF] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_CUTOFF], light.spotCutoff);
            if (locs[base + LF_SPOT_COS_CUTOFF] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_COS_CUTOFF], light.spotCosCutoff);
            if (locs[base + LF_CONSTANT_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_CONSTANT_ATTEN], light.constantAttenuation);
            if (locs[base + LF_LINEAR_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_LINEAR_ATTEN], light.linearAttenuation);
            if (locs[base + LF_QUADRATIC_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_QUADRATIC_ATTEN], light.quadraticAttenuation);
        }
    }

    private static void uploadMaterial(int[] locs) {
        final MaterialState mat = GLStateManager.getFrontMaterial();
        if (locs[LOC_MAT_BASE + MF_EMISSION] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_EMISSION], mat.emission.x, mat.emission.y, mat.emission.z, mat.emission.w);
        if (locs[LOC_MAT_BASE + MF_AMBIENT] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_AMBIENT], mat.ambient.x, mat.ambient.y, mat.ambient.z, mat.ambient.w);
        if (locs[LOC_MAT_BASE + MF_DIFFUSE] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_DIFFUSE], mat.diffuse.x, mat.diffuse.y, mat.diffuse.z, mat.diffuse.w);
        if (locs[LOC_MAT_BASE + MF_SPECULAR] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_SPECULAR], mat.specular.x, mat.specular.y, mat.specular.z, mat.specular.w);
        if (locs[LOC_MAT_BASE + MF_SHININESS] != -1)
            RENDER_BACKEND.uniform1f(locs[LOC_MAT_BASE + MF_SHININESS], mat.shininess);
    }

    static boolean hasUniformLocation(int[] locations, int offset, int count) {
        for (int index = offset; index < offset + count; index++) {
            if (locations[index] != -1) {
                return true;
            }
        }
        return false;
    }

    private static void uploadClipPlanes(int[] locs) {
        if (locs[LOC_CLIP_PLANE_MASK] != -1) {
            RENDER_BACKEND.uniform1i(locs[LOC_CLIP_PLANE_MASK], GLStateManager.ctx().clipPlaneEnabledMask);
        }
        if (locs[LOC_CLIP_PLANES_ENABLED] != -1) {
            RENDER_BACKEND.uniform1i(locs[LOC_CLIP_PLANES_ENABLED], GLStateManager.anyClipPlaneEnabled() ? 1 : 0);
        }
        if (locs[LOC_CLIP_PLANES] != -1) {
            final ClipPlaneState cps = GLStateManager.getClipPlaneState();
            FloatBuffer clipPlaneBuf = UPLOAD_BUFFERS.get().clipPlaneBuf;
            clipPlaneBuf.clear();
            cps.putEffectivePlanes(GLStateManager.ctx().clipPlaneEnabledMask, clipPlaneBuf);
            clipPlaneBuf.flip();
            RENDER_BACKEND.uniform4(locs[LOC_CLIP_PLANES], clipPlaneBuf);
        }
    }

    public static void onDeleteProgram(int program) {
        programStates.invalidate(program);
    }

    /** Upload scratch buffers local to one GL-owning thread. */
    private static final class UploadBuffers {
        private final FloatBuffer mat4Buf = BufferUtils.createFloatBuffer(16);
        private final FloatBuffer mat3Buf = BufferUtils.createFloatBuffer(9);
        private final FloatBuffer vec4Buf = BufferUtils.createFloatBuffer(4);
        private final FloatBuffer clipPlaneBuf = BufferUtils.createFloatBuffer(32);
        private final FloatBuffer lightmapMatrixBuf = BufferUtils.createFloatBuffer(16);
        private final Matrix3f normalMatrix = new Matrix3f();
        private final Vector3f normalColumn = new Vector3f();
        private final Matrix4f scratchMatrix = new Matrix4f();

        private UploadBuffers() {
            new Matrix4f().scale(LIGHTMAP_SCALE).translate(8.0f, 8.0f, 8.0f).get(lightmapMatrixBuf);
        }
    }
}
