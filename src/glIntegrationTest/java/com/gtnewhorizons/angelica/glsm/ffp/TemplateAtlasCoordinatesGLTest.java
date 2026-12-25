package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TemplateAtlasCoordinatesGLTest extends GLStateManagerIntegrationFixture {
    private int previousGlslVersion;
    private int vao;
    private int instances;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("TemplateAtlasCoordinatesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        previousGlslVersion = RenderSystem.getMaxGlslVersion();
        RenderSystem.initializeGlslCapabilityForTesting(330);
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        vao = GLSMVertexInput.glGenVertexArrays();
        instances = GLSMBuffers.glGenBuffers();
        GLSMVertexInput.glBindVertexArray(vao);
        for (int location = 0; location < 16; location++) GLSMVertexInput.glDisableVertexAttribArray(location);
        GL20.glVertexAttrib4f(0, 0, 0, 0, 1);
        GL20.glVertexAttrib4f(1, 1, 1, 1, 1);
        GL20.glVertexAttrib4f(2, .2F, .6F, 0, 1);
        GL20.glVertexAttrib4f(4, 0, 0, 1, 0);
        GL20.glVertexAttrib4f(12, .5F, .25F, 0, 1);
        GL20.glVertexAttrib4f(13, .8F, .6F, 0, -1);
        final ByteBuffer records = MemoryUtilities.memAlloc(2 * TemplateAtlasInstancedAttribs.STRIDE);
        try {
            final float[] matrix = new Matrix4f().get(new float[16]);
            for (int index = 0; index < 2; index++) {
                final long address = MemoryUtilities.memAddress(records) + (long) index * TemplateAtlasInstancedAttribs.STRIDE;
                InstancedAttribs.writeHead(address, matrix, 0, index == 0 ? 0x80402010 : -1,
                    index == 0 ? 0x80000000 : 0, InstancedAttribs.DEFAULT_ENTITY_IDS);
                InstancedAttribs.writeLightmap(address + InstancedAttribs.OFFSET_LIGHTMAP, 0x00F000D0);
                if (index == 0) TemplateAtlasInstancedAttribs.writeRect(address, .125F, .25F, .5F, .25F);
                else TemplateAtlasInstancedAttribs.writeRect(address, 0, 0, 1, 1);
            }
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, instances);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, records, GL15.GL_STATIC_DRAW);
            TemplateAtlasInstancedAttribs.pointInstanceAttribs(0);
            TemplateAtlasInstancedAttribs.enableInstanceArrays();
        } finally {
            MemoryUtilities.memFree(records);
        }
    }

    @AfterEach
    void releaseResources() {
        GL20.glUseProgram(0);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMVertexInput.glDeleteVertexArrays(vao);
        GLSMBuffers.glDeleteBuffers(instances);
        RenderSystem.initializeGlslCapabilityForTesting(previousGlslVersion);
    }

    @Test
    void fixedFunctionMapsUnitZeroAndItsAliasesFromTheSameInstanceRectangle() {
        GLSMPrograms.setFfpInstancing(Instancing.TEMPLATE_ATLAS);
        GLStateManager.ctx().unit23TexCoordSetDuringDraw = true;
        final VertexKey key = VertexKey.fromState(true, true, true, false, 0b1101);
        final int program = compile(VertexShaderGenerator.generate(key), null,
            "v_TexCoord0", "v_TexCoord2", "v_TexCoord3", "v_Color", "v_Overlay");
        try {
            final FloatBuffer values = feedback(program, 20);
            for (int instance = 0; instance < 2; instance++) {
                final int start = instance * 20;
                for (int coordinate = 0; coordinate < 3; coordinate++) {
                    assertVec(values, start + coordinate * 4, instance == 0 ? .225F : .2F,
                        instance == 0 ? .4F : .6F, 0, 1);
                }
                final int color = instance == 0 ? 0x80402010 : -1;
                assertVec(values, start + 12, (color & 255) / 255F, (color >>> 8 & 255) / 255F,
                    (color >>> 16 & 255) / 255F, (color >>> 24) / 255F);
                assertVec(values, start + 16, 0, 0, 0, instance == 0 ? 128 / 255F : 0);
            }
        } finally {
            GL20.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @CsvSource({"120,vec2", "330,vec4", "120,alias"})
    void shaderPacksMapUvAndMidpointWhileKeepingTangentAndHeadAttributes(int version, String midpointType) {
        final String midpointDeclaration = midpointType.equals("alias") ? "" : "attribute " + midpointType + " mc_midTexCoord;";
        final String midpoint = midpointType.equals("alias") ? "gl_MultiTexCoord3" : "mc_midTexCoord";
        final String vertex = "#version " + version + "\n" + midpointDeclaration + "\n" + """
            attribute vec4 at_tangent;
            varying vec4 observedUv;
            varying vec4 observedMid;
            varying vec4 observedTangent;
            varying vec4 observedNormal;
            varying vec4 observedColor;
            varying vec4 observedLight;
            void main() {
                observedUv = gl_MultiTexCoord0;
                observedMid = vec4(MIDPOINT.xy, 0.0, 1.0);
                observedTangent = at_tangent;
                observedNormal = vec4(gl_NormalMatrix * gl_Normal, 1.0);
                observedColor = gl_Color;
                observedLight = gl_MultiTexCoord1;
                gl_Position = ftransform();
            }
            """.replace("MIDPOINT", midpoint);
        final String fragment = "#version " + version + "\n" + """
            varying vec4 observedUv;
            varying vec4 observedMid;
            varying vec4 observedTangent;
            varying vec4 observedNormal;
            varying vec4 observedColor;
            varying vec4 observedLight;
            void main() {
                gl_FragData[0] = observedUv + observedMid + observedTangent + observedNormal + observedColor + observedLight;
            }
            """;
        final var patched = TransformPatcher.patchAttributesInstanced(vertex, null, null, null,
            fragment, InputAvailability.of(true, true), Instancing.TEMPLATE_ATLAS);
        final int program = compile(patched.get(PatchShaderType.VERTEX), patched.get(PatchShaderType.FRAGMENT),
            "observedUv", "observedMid", "observedTangent", "observedNormal", "observedColor", "observedLight");
        try {
            GL20.glUseProgram(program);
            GL20.glUniform4f(GL20.glGetUniformLocation(program, "iris_ColorModulator"), 1, 1, 1, 1);
            final FloatBuffer values = feedback(program, 24);
            for (int instance = 0; instance < 2; instance++) {
                final int start = instance * 24;
                assertVec(values, start, instance == 0 ? .225F : .2F, instance == 0 ? .4F : .6F, 0, 1);
                assertVec(values, start + 4, instance == 0 ? .375F : .5F, instance == 0 ? .3125F : .25F, 0, 1);
                assertVec(values, start + 8, .8F, .6F, 0, -1);
                assertVec(values, start + 12, 0, 0, 1, 1);
                final int color = instance == 0 ? 0x80402010 : -1;
                assertVec(values, start + 16, (color & 255) / 255F, (color >>> 8 & 255) / 255F,
                    (color >>> 16 & 255) / 255F, (color >>> 24) / 255F);
                assertVec(values, start + 20, 208, 240, 0, 1);
            }
        } finally {
            GL20.glDeleteProgram(program);
        }
    }

    @Test
    void shaderPackRasterizationSamplesEachRectangleAndPreservesTangentPixels() {
        final String vertex = """
            #version 120
            attribute vec4 mc_midTexCoord;
            attribute vec4 at_tangent;
            varying vec2 observedUv;
            varying vec2 observedMid;
            varying vec4 observedTangent;
            void main() {
                vec2 position = gl_VertexID == 0 ? vec2(-1.0, -1.0)
                    : gl_VertexID == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0);
                gl_Position = vec4(position, 0.0, 1.0);
                observedUv = gl_MultiTexCoord0.xy;
                observedMid = mc_midTexCoord.xy;
                observedTangent = at_tangent;
            }
            """;
        final String fragment = """
            #version 120
            uniform int inspectTangent;
            varying vec2 observedUv;
            varying vec2 observedMid;
            varying vec4 observedTangent;
            void main() {
                gl_FragData[0] = inspectTangent == 0 ? vec4(observedUv, observedMid)
                    : observedTangent * 0.5 + 0.5;
            }
            """;
        final var patched = TransformPatcher.patchAttributesInstanced(vertex, null, null, null,
            fragment, InputAvailability.of(true, true), Instancing.TEMPLATE_ATLAS);
        final int program = compile(patched.get(PatchShaderType.VERTEX), patched.get(PatchShaderType.FRAGMENT));
        final boolean discard = GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
        try {
            GL20.glUseProgram(program);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "iris_currentAlphaTest"), -1.0F);
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glViewport(0, 0, 64, 64);
            GL11.glClearColor(0, 0, 0, 0);
            final int inspect = GL20.glGetUniformLocation(program, "inspectTangent");
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            for (int instance = 0; instance < 2; instance++) {
                TemplateAtlasInstancedAttribs.pointInstanceAttribs((long) instance * TemplateAtlasInstancedAttribs.STRIDE);
                GL20.glUniform1i(inspect, 0);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 1);
                GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertPixel(pixel, instance == 0 ? .225F : .2F, instance == 0 ? .4F : .6F,
                    instance == 0 ? .375F : .5F, instance == 0 ? .3125F : .25F);
                GL20.glUniform1i(inspect, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 1);
                GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertPixel(pixel, .9F, .8F, .5F, 0);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (discard) GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL20.glDeleteProgram(program);
        }
    }

    private static void assertPixel(ByteBuffer actual, float red, float green, float blue, float alpha) {
        final float[] expected = {red, green, blue, alpha};
        for (int channel = 0; channel < expected.length; channel++) {
            assertEquals(Math.round(expected[channel] * 255), actual.get(channel) & 255, 1);
        }
    }

    private static int compile(String vertex, String fragment, String... outputs) {
        final int program = GL20.glCreateProgram();
        int vertexShader = 0;
        int fragmentShader = 0;
        try {
            vertexShader = shader(GL20.GL_VERTEX_SHADER, vertex);
            if (fragment != null) fragmentShader = shader(GL20.GL_FRAGMENT_SHADER, fragment);
            GL20.glAttachShader(program, vertexShader);
            if (fragmentShader != 0) GL20.glAttachShader(program, fragmentShader);
            GL20.glBindAttribLocation(program, 13, "at_tangent");
            if (outputs.length != 0) GL30.glTransformFeedbackVaryings(program, outputs, GL30.GL_INTERLEAVED_ATTRIBS);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            return program;
        } catch (RuntimeException | Error failure) {
            GL20.glDeleteProgram(program);
            throw failure;
        } finally {
            if (vertexShader != 0) GL20.glDeleteShader(vertexShader);
            if (fragmentShader != 0) GL20.glDeleteShader(fragmentShader);
        }
    }

    private static int shader(int type, String source) {
        final int shader = GL20.glCreateShader(type);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            return shader;
        } catch (RuntimeException | Error failure) {
            GL20.glDeleteShader(shader);
            throw failure;
        }
    }

    private static FloatBuffer feedback(int program, int stride) {
        final int output = GL15.glGenBuffers();
        final boolean discard = GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
        try {
            GL20.glUseProgram(program);
            GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, output);
            GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 2L * stride * Float.BYTES, GL15.GL_STREAM_READ);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBeginTransformFeedback(GL11.GL_POINTS);
            GL31.glDrawArraysInstanced(GL11.GL_POINTS, 0, 1, 2);
            GL30.glEndTransformFeedback();
            final FloatBuffer result = BufferUtils.createFloatBuffer(2 * stride);
            GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, result);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            return result;
        } finally {
            if (!discard) GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
            GL15.glDeleteBuffers(output);
        }
    }

    private static void assertVec(FloatBuffer actual, int start, float x, float y, float z, float w) {
        final float[] expected = {x, y, z, w};
        for (int component = 0; component < 4; component++) {
            assertEquals(expected[component], actual.get(start + component), .00001F);
        }
    }
}
