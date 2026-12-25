package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedGlslHelpers;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Measures complete compute/barrier/draw work without changing the production part format. */
class PartDerivedCostGLTest extends GLStateManagerIntegrationFixture {
    private static final int DERIVED_STRIDE = 96;
    private static final int FEEDBACK_STRIDE = 80;
    private static final int INDICES_PER_CUBE = 36;
    private enum PrepMode { STANDALONE, FUSED_SCATTER }
    private static final String[] FEEDBACK = {"resultPosition", "resultNormal", "resultInverse0", "resultInverse1", "resultInverse2"};
    private static final String FRAGMENT = """
        #version 430 core
        in vec4 resultColor;
        layout(location=0) out vec4 color;
        void main() { color = resultColor; }
        """;

    @BeforeEach
    void requireComputeAndVertexStorage() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        assumeTrue(GL11.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) >= 3);
        assumeTrue(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > 8);
    }

    @Test
    void derivedPartNormalsAndInversesMatchProductionHelpersForSignedCubeDimensions() {
        for (PrepMode mode : PrepMode.values()) {
            for (boolean inverse : new boolean[] {false, true}) {
                try (Scenario scenario = new Scenario(17, 4, inverse, mode, false)) {
                    compareOutputs(scenario);
                }
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void zeroScalesAndColumnsRetainTheProductionHelpersActualNormalResults() {
        for (PrepMode mode : PrepMode.values()) {
            try (Scenario scenario = new Scenario(17, 4, false, mode, true)) {
                compareOutputs(scenario);
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static void compareOutputs(Scenario scenario) {
        final ByteBuffer expected = scenario.capture(false);
        final ByteBuffer actual = scenario.capture(true);
        try {
            for (int offset = 0; offset < expected.capacity(); offset += Float.BYTES) {
                final float value = expected.getFloat(offset);
                final float tolerance = offset % FEEDBACK_STRIDE < 32 ? 0.00001f
                    : 0.0002f + Math.abs(value) * 0.00002f;
                assertEquals(value, actual.getFloat(offset), tolerance,
                    "prepMode=" + scenario.mode + " inverse=" + scenario.inverse + " feedbackByte=" + offset);
            }
        } finally {
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
        }
        final ByteBuffer expectedPixels = scenario.pixels(false);
        final ByteBuffer actualPixels = scenario.pixels(true);
        try {
            int colored = 0;
            for (int offset = 0; offset < expectedPixels.capacity(); offset += Float.BYTES) {
                if (offset % 16 == 12 && expectedPixels.getFloat(offset) != 0) colored++;
                assertEquals(expectedPixels.getFloat(offset), actualPixels.getFloat(offset), 0.0002f,
                    "prepMode=" + scenario.mode + " inverse=" + scenario.inverse + " pixelByte=" + offset);
            }
            assertTrue(colored > 0, "The reference draw must produce visible pixels");
        } finally {
            MemoryUtilities.memFree(expectedPixels);
            MemoryUtilities.memFree(actualPixels);
        }
    }

    @Test
    void compareCompleteGpuAndSubmissionCost() {
        assumeTrue(Boolean.getBoolean("actinium.benchmark.partDerived"));
        final int warmup = Integer.getInteger("actinium.benchmark.partDerived.warmup", 8);
        final int samples = Integer.getInteger("actinium.benchmark.partDerived.samples", 21);
        final long warmupMillis = Long.getLong("actinium.benchmark.partDerived.warmupMillis", 1000L);
        assertTrue(warmup >= 0 && samples > 0);
        System.out.printf(Locale.ROOT,
            "part-derived-device renderer=%s version=%s warmup=%d warmupMillis=%d samples=%d framebuffer=%dx%d%n",
            GL11.glGetString(GL11.GL_RENDERER), GL11.glGetString(GL11.GL_VERSION), warmup, warmupMillis, samples,
            WINDOW_WIDTH, WINDOW_HEIGHT);
        for (int parts : BenchmarkOptions.sizes("actinium.benchmark.partDerived.parts", 1, 128, 1274, 4096)) {
            for (int cubes : BenchmarkOptions.sizes("actinium.benchmark.partDerived.cubes", 1, 8, 32)) {
                for (boolean inverse : new boolean[] {false, true}) {
                    if (!BenchmarkOptions.selected("actinium.benchmark.partDerived.inverse", Boolean.toString(inverse))) continue;
                    for (PrepMode mode : PrepMode.values()) {
                        if (!BenchmarkOptions.selected("actinium.benchmark.partDerived.prepModes", mode.name())) continue;
                        try (Scenario scenario = new Scenario(parts, cubes, inverse, mode, false)) {
                            scenario.measure(warmup, warmupMillis, samples);
                        }
                    }
                }
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static String vertexSource(boolean derived, boolean inverse) {
        final StringBuilder source = new StringBuilder("""
            #version 430 core
            layout(location=0) in vec3 a_Position;
            layout(location=4) in vec3 a_Normal;
            layout(location=5) in uvec2 b_CubeRef;
            vec4 b_InstRow0, b_InstRow1, b_InstRow2;
            vec4 b_InstColor, b_InstOverlay, b_InstLightmapScale, b_CubeTex, b_InstEntity;
            out vec4 resultPosition;
            out vec4 resultNormal;
            out vec4 resultInverse0;
            out vec4 resultInverse1;
            out vec4 resultInverse2;
            out vec4 resultColor;
            """);
        for (String declaration : InstancedGlslHelpers.sharedCubeStorageDecls("b_")) source.append(declaration).append('\n');
        if (derived) source.append("""
            layout(std430,binding=8) readonly buffer Derived { vec4 derivedParts[]; };
            vec3 scaledNormal(vec4 cached, vec3 original, float scale) {
                if (scale == 0.0 || cached.w != 0.0) return normalize(original * scale);
                return cached.xyz * sign(scale);
            }
            """);
        source.append("void main() {\n").append(InstancedGlslHelpers.sharedCubeLoad("b_", "\n"));
        source.append("mat4 model = ").append(InstancedGlslHelpers.mat4FromRows("b_InstRow0", "b_InstRow1", "b_InstRow2")).append(";\n");
        if (derived) {
            source.append("uint d = (b_CubeRef.x + uint(actinium_CubePartBase)) * 6u;\n")
                .append("mat3 normals = mat3(scaledNormal(derivedParts[d],vec3(b_r0.x,b_r1.x,b_r2.x),b_s0),")
                .append("scaledNormal(derivedParts[d+1u],vec3(b_r0.y,b_r1.y,b_r2.y),b_s1),")
                .append("scaledNormal(derivedParts[d+2u],vec3(b_r0.z,b_r1.z,b_r2.z),b_s2));\n");
        } else {
            source.append("mat3 normals = ").append(InstancedGlslHelpers.mat3FromRows("b_InstRow0", "b_InstRow1", "b_InstRow2")).append(";\n");
        }
        if (inverse && derived) {
            source.append("""
                vec4 inverse0 = derivedParts[d+3u];
                vec4 inverse1 = derivedParts[d+4u];
                vec4 inverse2 = derivedParts[d+5u];
                inverse0 = vec4(inverse0.xyz, inverse0.w - b_t0) / b_s0;
                inverse1 = vec4(inverse1.xyz, inverse1.w - b_t1) / b_s1;
                inverse2 = vec4(inverse2.xyz, inverse2.w - b_t2) / b_s2;
                """);
        } else if (inverse) {
            source.append("""
                mat4 inverseModel = inverse(model);
                vec4 inverse0 = vec4(inverseModel[0][0],inverseModel[1][0],inverseModel[2][0],inverseModel[3][0]);
                vec4 inverse1 = vec4(inverseModel[0][1],inverseModel[1][1],inverseModel[2][1],inverseModel[3][1]);
                vec4 inverse2 = vec4(inverseModel[0][2],inverseModel[1][2],inverseModel[2][2],inverseModel[3][2]);
                """);
        } else source.append("vec4 inverse0=vec4(0), inverse1=vec4(0), inverse2=vec4(0);\n");
        source.append("""
            resultPosition = model * vec4(a_Position,1);
            resultNormal = vec4(normals * a_Normal, 1);
            resultInverse0 = inverse0;
            resultInverse1 = inverse1;
            resultInverse2 = inverse2;
            vec4 weights = vec4(0.13,-0.17,0.19,1);
            vec3 inverseSample = vec3(dot(inverse0,weights),dot(inverse1,weights),dot(inverse2,weights));
            resultColor = vec4(vec3(0.35) + resultNormal.xyz * 0.125 + sin(inverseSample * 0.01) * 0.1, 1);
            gl_Position = resultPosition;
            }
            """);
        return source.toString();
    }

    private static String computeSource(boolean inverse, PrepMode mode, boolean derived) {
        final boolean scatter = mode == PrepMode.FUSED_SCATTER;
        final StringBuilder source = new StringBuilder("""
            #version 430 core
            layout(local_size_x=64) in;
            """);
        source.append(scatter ? "layout(std430,binding=6) buffer Parts { uint parts[]; };\n"
            : "layout(std430,binding=6) readonly buffer Parts { uint parts[]; };\n");
        if (scatter) source.append("layout(std430,binding=3) readonly buffer Matrices { mat4 matrices[]; };\n");
        if (derived) source.append("layout(std430,binding=8) writeonly buffer Derived { vec4 derivedParts[]; };\n");
        source.append("""
            uniform uint partCount;
            void main() {
                uint p = gl_GlobalInvocationID.x;
                if (p >= partCount) return;
                uint base = p * 20u;
                vec4 r0, r1, r2;
            """);
        if (scatter) source.append("""
                if (parts[base+19u] == 1u) {
                    mat4 pose = matrices[parts[base+18u]];
                    r0 = vec4(pose[0][0],pose[1][0],pose[2][0],pose[3][0]);
                    r1 = vec4(pose[0][1],pose[1][1],pose[2][1],pose[3][1]);
                    r2 = vec4(pose[0][2],pose[1][2],pose[2][2],pose[3][2]);
                    for (uint column = 0u; column < 4u; column++) {
                        parts[base+column] = floatBitsToUint(r0[column]);
                        parts[base+4u+column] = floatBitsToUint(r1[column]);
                        parts[base+8u+column] = floatBitsToUint(r2[column]);
                    }
                } else {
            """);
        if (derived) source.append("""
                    r0 = uintBitsToFloat(uvec4(parts[base],parts[base+1u],parts[base+2u],parts[base+3u]));
                    r1 = uintBitsToFloat(uvec4(parts[base+4u],parts[base+5u],parts[base+6u],parts[base+7u]));
                    r2 = uintBitsToFloat(uvec4(parts[base+8u],parts[base+9u],parts[base+10u],parts[base+11u]));
            """);
        else source.append("return;\n");
        if (scatter) source.append("}\n");
        if (derived) source.append("""
                vec3 x = vec3(r0.x,r1.x,r2.x), y = vec3(r0.y,r1.y,r2.y), z = vec3(r0.z,r1.z,r2.z);
                uint d = p * 6u;
                derivedParts[d] = vec4(normalize(x),float(all(equal(x,vec3(0)))));
                derivedParts[d+1u] = vec4(normalize(y),float(all(equal(y,vec3(0)))));
                derivedParts[d+2u] = vec4(normalize(z),float(all(equal(z,vec3(0)))));
            """);
        if (derived && inverse) source.append("""
                mat3 inversePose = inverse(mat3(x,y,z));
                vec3 translation = -(inversePose * vec3(r0.w,r1.w,r2.w));
                derivedParts[d+3u] = vec4(inversePose[0][0],inversePose[1][0],inversePose[2][0],translation.x);
                derivedParts[d+4u] = vec4(inversePose[0][1],inversePose[1][1],inversePose[2][1],translation.y);
                derivedParts[d+5u] = vec4(inversePose[0][2],inversePose[1][2],inversePose[2][2],translation.z);
                """);
        return source.append("}\n").toString();
    }

    private static int shader(int kind, String source) {
        final int shader = GL20.glCreateShader(kind);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
        return shader;
    }

    private static int graphics(boolean derived, boolean inverse, boolean feedback) {
        final int vertex = shader(GL20.GL_VERTEX_SHADER, vertexSource(derived, inverse));
        final int fragment = shader(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        final int program = GL20.glCreateProgram();
        try {
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            if (feedback) GL30.glTransformFeedbackVaryings(program, FEEDBACK, GL30.GL_INTERLEAVED_ATTRIBS);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            return program;
        } finally {
            GL20.glDeleteShader(vertex);
            GL20.glDeleteShader(fragment);
        }
    }

    private static int compute(boolean inverse, PrepMode mode, boolean derived) {
        final int shader = shader(GL43.GL_COMPUTE_SHADER, computeSource(inverse, mode, derived));
        final int program = GL20.glCreateProgram();
        try {
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            return program;
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    private static int buffer(int target, ByteBuffer data, int usage) {
        final int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(target, buffer);
        GL15.glBufferData(target, data, usage);
        return buffer;
    }

    private static final class Scenario implements AutoCloseable {
        private final int partCount;
        private final int cubesPerPart;
        private final boolean inverse;
        private final PrepMode mode;
        private final int instances;
        private final int vao;
        private final int vertices;
        private final int indices;
        private final int references;
        private final int parts;
        private final int descriptors;
        private final int derived;
        private final int matrices;
        private final int framebuffer;
        private final int texture;
        private final int[] computePrograms = new int[2];
        private final int[] countLocations = new int[2];
        private final int[] draws = new int[2];
        private final int[] feedbackDraws = new int[2];

        Scenario(int partCount, int cubesPerPart, boolean inverse, PrepMode mode, boolean singularNormals) {
            this.partCount = partCount;
            this.cubesPerPart = cubesPerPart;
            this.inverse = inverse;
            this.mode = mode;
            if (singularNormals && inverse) throw new IllegalArgumentException("Singular inverse results are undefined");
            instances = Math.multiplyExact(partCount, cubesPerPart);
            draws[0] = graphics(false, inverse, false);
            draws[1] = graphics(true, inverse, false);
            feedbackDraws[0] = graphics(false, inverse, true);
            feedbackDraws[1] = graphics(true, inverse, true);
            for (int variant = 0; variant < 2; variant++) {
                if (mode == PrepMode.FUSED_SCATTER || variant != 0) {
                    computePrograms[variant] = compute(inverse, mode, variant != 0);
                    countLocations[variant] = GL20.glGetUniformLocation(computePrograms[variant], "partCount");
                }
            }
            vao = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            final ByteBuffer vertexData = MemoryUtilities.memAlloc(UnitCubeMesh.VERTEX_COUNT * UnitCubeMesh.VERTEX_STRIDE);
            final ByteBuffer indexData = MemoryUtilities.memAlloc(INDICES_PER_CUBE * Integer.BYTES);
            final ByteBuffer referenceData = MemoryUtilities.memAlloc(instances * GpuCubeLayout.REFERENCE_STRIDE);
            final ByteBuffer partData = MemoryUtilities.memAlloc(partCount * GpuCubeLayout.PART_STRIDE);
            final ByteBuffer matrixData = mode == PrepMode.FUSED_SCATTER
                ? MemoryUtilities.memAlloc(partCount * GpuModelPoseLayout.MATRIX_STRIDE) : null;
            final GpuCubeDescriptors geometry = new GpuCubeDescriptors();
            try {
                UnitCubeMesh.write(MemoryUtilities.memAddress(vertexData));
                for (int face = 0; face < 6; face++) {
                    for (int corner : new int[] {0, 1, 2, 2, 3, 0}) indexData.putInt(face * 4 + corner);
                }
                indexData.flip();
                final CubeParams[] cubes = new CubeParams[cubesPerPart];
                for (int cube = 0; cube < cubes.length; cube++) {
                    cubes[cube] = new CubeParams(cube * 0.03f, -cube * 0.02f, cube * 0.01f,
                        0.7f + cube * 0.01f, 0.8f + cube * 0.01f, 0.9f + cube * 0.01f,
                        0, 0, 0.125f, 0.25f, 0.125f, 0.125f);
                }
                final int firstCube = geometry.register(cubes, null, 0, 0, 1, 1);
                final ByteBuffer descriptionData = geometry.buffer();
                // Signed raw dimensions additionally exercise the decomposition beyond positive CubeParams spans.
                for (int cube = 0; cube < cubesPerPart; cube++) {
                    final int base = (firstCube + cube) * GpuCubeLayout.DESCRIPTOR_STRIDE;
                    if (cube % 2 != 0) descriptionData.putFloat(base + 16, -descriptionData.getFloat(base + 16));
                    if (cube % 3 == 0) descriptionData.putFloat(base + 20, -descriptionData.getFloat(base + 20));
                    if (cube % 4 == 0) descriptionData.putFloat(base + 24, -descriptionData.getFloat(base + 24));
                    if (singularNormals && cube % 4 == 1) descriptionData.putFloat(base + 16, 0);
                    if (singularNormals && cube % 4 == 2) descriptionData.putFloat(base + 20, -0.0f);
                    if (singularNormals && cube % 4 == 3) descriptionData.putFloat(base + 24, 0);
                }
                final int side = (int) Math.ceil(Math.sqrt(partCount));
                for (int part = 0; part < partCount; part++) {
                    final float x = partCount == 1 ? 0 : -0.9f + (part % side) * 1.8f / side;
                    final float y = partCount == 1 ? 0 : -0.9f + (part / side) * 1.8f / side;
                    final Matrix4f pose = new Matrix4f().translation(x, y, 0)
                        .rotateXYZ(part * 0.013f, -part * 0.007f, part * 0.011f)
                        .scale((part % 3 == 0 ? -1 : 1) * 0.025f, 0.031f, 0.021f);
                    pose.m10(pose.m10() + 0.003f).m21(pose.m21() - 0.002f);
                    if (singularNormals && part % 5 == 1) pose.m00(0).m01(0).m02(0);
                    if (singularNormals && part % 5 == 2) pose.m10(0).m11(0).m12(0);
                    if (singularNormals && part % 5 == 3) pose.m20(0).m21(0).m22(0);
                    final long partAddress = MemoryUtilities.memAddress(partData) + (long) part * GpuCubeLayout.PART_STRIDE;
                    final float scale = singularNormals && part % 5 == 4 ? 0 : part % 2 == 0 ? 0.875f : -1.125f;
                    GpuCubeLayout.writePart(partAddress, pose, 0x00F000D0, -1, 0, 0, scale);
                    if (matrixData != null) {
                        GpuModelPoseLayout.writeRoot(MemoryUtilities.memAddress(matrixData)
                            + (long) part * GpuModelPoseLayout.MATRIX_STRIDE, pose);
                        if (!singularNormals || part % 5 != 0) {
                            GpuCubeLayout.writeLocalPart(partAddress, part, 0x00F000D0, -1, 0, 0, scale);
                            MemoryUtilities.memSet(partAddress, 0, 48);
                        }
                    }
                    for (int cube = 0; cube < cubesPerPart; cube++) referenceData.putInt(part).putInt(firstCube + cube);
                }
                referenceData.flip();
                vertices = buffer(GL15.GL_ARRAY_BUFFER, vertexData, GL15.GL_STATIC_DRAW);
                GL20.glEnableVertexAttribArray(0);
                GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, UnitCubeMesh.VERTEX_STRIDE, UnitCubeMesh.OFFSET_POSITION);
                GL20.glEnableVertexAttribArray(4);
                GL20.glVertexAttribPointer(4, 3, GL11.GL_FLOAT, false, UnitCubeMesh.VERTEX_STRIDE, UnitCubeMesh.OFFSET_NORMAL);
                indices = buffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexData, GL15.GL_STATIC_DRAW);
                references = buffer(GL15.GL_ARRAY_BUFFER, referenceData, GL15.GL_STATIC_DRAW);
                GL20.glEnableVertexAttribArray(5);
                GL30.glVertexAttribIPointer(5, 2, GL11.GL_UNSIGNED_INT, GpuCubeLayout.REFERENCE_STRIDE, 0);
                GL33.glVertexAttribDivisor(5, 1);
                parts = buffer(GL43.GL_SHADER_STORAGE_BUFFER, partData, GL15.GL_STATIC_DRAW);
                descriptors = buffer(GL43.GL_SHADER_STORAGE_BUFFER, descriptionData, GL15.GL_STATIC_DRAW);
                derived = GL15.glGenBuffers();
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, derived);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long) partCount * DERIVED_STRIDE, GL15.GL_DYNAMIC_COPY);
                matrices = matrixData == null ? 0 : buffer(GL43.GL_SHADER_STORAGE_BUFFER, matrixData, GL15.GL_STATIC_DRAW);
            } finally {
                MemoryUtilities.memFree(vertexData);
                MemoryUtilities.memFree(indexData);
                MemoryUtilities.memFree(referenceData);
                MemoryUtilities.memFree(partData);
                MemoryUtilities.memFree(matrixData);
                geometry.destroy();
            }
            texture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, WINDOW_WIDTH, WINDOW_HEIGHT, 0,
                GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            framebuffer = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_BLEND);
        }

        private void bindInputs(boolean prepared) {
            GL30.glBindVertexArray(vao);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, parts);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, descriptors);
            if (prepared) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 8, derived);
            if (mode == PrepMode.FUSED_SCATTER) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, matrices);
        }

        private void prepare(boolean prepared) {
            if (mode == PrepMode.STANDALONE && !prepared) return;
            // A later update must wait for the previous draw's storage reads before reusing this output range.
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            final int variant = prepared ? 1 : 0;
            GL20.glUseProgram(computePrograms[variant]);
            GL30.glUniform1ui(countLocations[variant], partCount);
            GL43.glDispatchCompute((partCount + 63) / 64, 1, 1);
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        }

        private void draw(boolean prepared, boolean feedback) {
            bindInputs(prepared);
            prepare(prepared);
            GL20.glUseProgram((feedback ? feedbackDraws : draws)[prepared ? 1 : 0]);
            GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, INDICES_PER_CUBE, GL11.GL_UNSIGNED_INT, 0, instances);
        }

        ByteBuffer capture(boolean prepared) {
            final int bytes = Math.multiplyExact(instances * INDICES_PER_CUBE, FEEDBACK_STRIDE);
            final int output = GL15.glGenBuffers();
            final ByteBuffer data = MemoryUtilities.memAlloc(bytes);
            try {
                bindInputs(prepared);
                prepare(prepared);
                GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, output);
                GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, bytes, GL15.GL_STREAM_READ);
                GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
                GL20.glUseProgram(feedbackDraws[prepared ? 1 : 0]);
                GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
                GL30.glBeginTransformFeedback(GL11.GL_TRIANGLES);
                GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, INDICES_PER_CUBE, GL11.GL_UNSIGNED_INT, 0, instances);
                GL30.glEndTransformFeedback();
                GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
                GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, output);
                GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, data);
                return data;
            } finally {
                GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
                GL15.glDeleteBuffers(output);
            }
        }

        ByteBuffer pixels(boolean prepared) {
            bindInputs(prepared);
            GL11.glClearColor(0, 0, 0, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            draw(prepared, false);
            final ByteBuffer data = MemoryUtilities.memAlloc(WINDOW_WIDTH * WINDOW_HEIGHT * 4 * Float.BYTES);
            GL11.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_FLOAT, data);
            return data;
        }

        void measure(int warmup, long warmupMillis, int samples) {
            final long deadline = BenchmarkOptions.warmupDeadline(warmupMillis);
            int warmupRounds = 0;
            while (warmupRounds < Math.max(1, warmup) || System.nanoTime() < deadline) {
                draw(false, false);
                draw(true, false);
                GL11.glFinish();
                warmupRounds++;
            }
            final int[][] queries = new int[2][samples];
            final long[][] gpu = new long[2][samples];
            final long[][] cpu = new long[2][samples];
            try {
                for (int sample = 0; sample < samples; sample++) {
                    for (int order = 0; order < 2; order++) {
                        final int variant = (sample + order) & 1;
                        queries[variant][sample] = GL15.glGenQueries();
                        GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, queries[variant][sample]);
                        final long start = System.nanoTime();
                        draw(variant != 0, false);
                        cpu[variant][sample] = System.nanoTime() - start;
                        GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
                    }
                }
                for (int variant = 0; variant < 2; variant++) {
                    for (int sample = 0; sample < samples; sample++) {
                        gpu[variant][sample] = GL33.glGetQueryObjectui64(queries[variant][sample], GL15.GL_QUERY_RESULT);
                    }
                }
                final long baseline = median(gpu[0]);
                final long prepared = median(gpu[1]);
                final boolean scatter = mode == PrepMode.FUSED_SCATTER;
                System.out.printf(Locale.ROOT,
                    "part-derived-cost prepMode=%s parts=%d cubesPerPart=%d instances=%d inverse=%s oldGpuNs=%d newGpuNs=%d ratio=%.4f oldCpuSubmitNs=%d newCpuSubmitNs=%d extraGpuBytes=%d extraCpuUploadBytes=0 commonMatrixStorageBytes=%d commonPreparedInputBytes=%d inputUploadTimed=false timerScope=prep+barrier+draw oldPrepDispatches=%d newPrepDispatches=1 oldBarriers=%d newBarriers=2 oldPrepLogicalReadBytes=%d newPrepLogicalReadBytes=%d oldPrepLogicalWriteBytes=%d newPrepLogicalWriteBytes=%d derivedLogicalReadBytesPerVertexInvocation=%d drawIndices=%d warmupRounds=%d warmupMillis=%d queryReadback=afterAllSubmissions cpuGpuTimesSummed=false%n",
                    mode.name().toLowerCase(Locale.ROOT), partCount, cubesPerPart, instances, inverse,
                    baseline, prepared, (double) prepared / baseline,
                    median(cpu[0]), median(cpu[1]), (long) partCount * DERIVED_STRIDE,
                    scatter ? (long) partCount * GpuModelPoseLayout.MATRIX_STRIDE : 0,
                    (long) partCount * GpuCubeLayout.PART_STRIDE + (long) instances * GpuCubeLayout.REFERENCE_STRIDE
                        + (scatter ? (long) partCount * GpuModelPoseLayout.MATRIX_STRIDE : 0),
                    scatter ? 1 : 0, scatter ? 2 : 0,
                    scatter ? (long) partCount * 56 : 0, (long) partCount * (scatter ? 56 : 48),
                    scatter ? (long) partCount * 48 : 0,
                    (long) partCount * ((scatter ? 48 : 0) + (inverse ? 96 : 48)), inverse ? 96 : 48,
                    (long) instances * INDICES_PER_CUBE, warmupRounds, warmupMillis);
            } finally {
                for (int[] variant : queries) for (int query : variant) if (query != 0) GL15.glDeleteQueries(query);
            }
        }

        @Override
        public void close() {
            GL20.glUseProgram(0);
            GL30.glBindVertexArray(0);
            for (int slot = 6; slot <= 8; slot++) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            for (int buffer : new int[] {vertices, indices, references, parts, descriptors, derived, matrices}) GL15.glDeleteBuffers(buffer);
            for (int program : draws) GL20.glDeleteProgram(program);
            for (int program : feedbackDraws) GL20.glDeleteProgram(program);
            for (int program : computePrograms) if (program != 0) GL20.glDeleteProgram(program);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteFramebuffers(framebuffer);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL11.glDeleteTextures(texture);
        }
    }

    private static long median(long[] samples) {
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }
}
