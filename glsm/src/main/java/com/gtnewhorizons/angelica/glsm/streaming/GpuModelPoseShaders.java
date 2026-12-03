package com.gtnewhorizons.angelica.glsm.streaming;

/** Shares model-pose math between OpenGL programs and native SDL compute pipelines. */
public final class GpuModelPoseShaders {
    /** Threads per workgroup for both pose evaluation and row scattering. */
    public static final int LOCAL_SIZE = 64;

    private GpuModelPoseShaders() {}

    /** Returns a depth-group evaluator; SDL uses sets 0/1/2 for reads/writes/uniforms. */
    public static String poseSource(boolean sdl) {
        final String header = sdl ? """
            #version 450
            layout(std140, set=2, binding=0) uniform Dispatch { uvec4 actinium_Dispatch; };
            #define actinium_First actinium_Dispatch.x
            #define actinium_Count actinium_Dispatch.y
            #define ROOT_LAYOUT set=0,binding=0
            #define NODE_LAYOUT set=0,binding=1
            #define ORDER_LAYOUT set=0,binding=2
            #define MATRIX_LAYOUT set=1,binding=0
            """ : """
            #version 430
            uniform uint actinium_First;
            uniform uint actinium_Count;
            #define ROOT_LAYOUT binding=0
            #define NODE_LAYOUT binding=1
            #define ORDER_LAYOUT binding=2
            #define MATRIX_LAYOUT binding=3
            """;
        return header + """
            layout(local_size_x=64) in;
            struct PoseNode { vec4 offset; vec4 pivot; vec4 angles; ivec4 links; };
            layout(std430, ROOT_LAYOUT) readonly buffer Roots { mat4 roots[]; };
            layout(std430, NODE_LAYOUT) readonly buffer Nodes { PoseNode nodes[]; };
            layout(std430, ORDER_LAYOUT) readonly buffer DepthOrder { uint depthOrder[]; };
            layout(std430, MATRIX_LAYOUT) buffer Matrices { mat4 matrices[]; };

            mat4 rotateX(mat4 pose, float angle) {
                float s = sin(angle), c = cos(angle);
                vec4 y = pose[1], z = pose[2];
                pose[1] = y * c + z * s;
                pose[2] = z * c - y * s;
                return pose;
            }
            mat4 rotateY(mat4 pose, float angle) {
                float s = sin(angle), c = cos(angle);
                vec4 x = pose[0], z = pose[2];
                pose[0] = x * c - z * s;
                pose[2] = x * s + z * c;
                return pose;
            }
            mat4 rotateZ(mat4 pose, float angle) {
                float s = sin(angle), c = cos(angle);
                vec4 x = pose[0], y = pose[1];
                pose[0] = x * c + y * s;
                pose[1] = y * c - x * s;
                return pose;
            }
            void main() {
                uint invocation = gl_GlobalInvocationID.x;
                if (invocation >= actinium_Count) return;
                uint index = depthOrder[actinium_First + invocation];
                PoseNode node = nodes[index];
                mat4 pose = node.links.x < 0 ? roots[node.links.y] : matrices[node.links.x];
                bool single = (node.links.z & 1) != 0;
                if (!single) pose[3] += pose[0] * node.offset.x + pose[1] * node.offset.y + pose[2] * node.offset.z;
                pose[3] += pose[0] * node.pivot.x + pose[1] * node.pivot.y + pose[2] * node.pivot.z;
                if (single) {
                    if (node.angles.y != 0.0) pose = rotateY(pose, node.angles.y);
                    if (node.angles.x != 0.0) pose = rotateX(pose, node.angles.x);
                    if (node.angles.z != 0.0) pose = rotateZ(pose, node.angles.z);
                } else {
                    if (node.angles.z != 0.0) pose = rotateZ(pose, node.angles.z);
                    if (node.angles.y != 0.0) pose = rotateY(pose, node.angles.y);
                    if (node.angles.x != 0.0) pose = rotateX(pose, node.angles.x);
                }
                matrices[index] = pose;
            }
            """;
    }

    /** Returns a part-row writer; unmarked records retain their CPU-supplied affine rows. */
    public static String scatterSource(boolean sdl) {
        final String header = sdl ? """
            #version 450
            layout(std140, set=2, binding=0) uniform Dispatch { uvec4 actinium_Dispatch; };
            #define actinium_PartWordOffset actinium_Dispatch.x
            #define actinium_Count actinium_Dispatch.y
            #define MATRIX_LAYOUT set=0,binding=0
            #define PART_LAYOUT set=1,binding=0
            """ : """
            #version 430
            uniform uint actinium_PartWordOffset;
            uniform uint actinium_Count;
            #define MATRIX_LAYOUT binding=3
            #define PART_LAYOUT binding=4
            """;
        return header + """
            layout(local_size_x=64) in;
            layout(std430, MATRIX_LAYOUT) readonly buffer Matrices { mat4 matrices[]; };
            layout(std430, PART_LAYOUT) buffer Parts { uint parts[]; };
            void main() {
                uint invocation = gl_GlobalInvocationID.x;
                if (invocation >= actinium_Count) return;
                uint first = actinium_PartWordOffset + invocation * 20u;
                if (parts[first + 19u] != 1u) return;
                mat4 pose = matrices[parts[first + 18u]];
                for (uint row = 0u; row < 3u; row++) {
                    for (uint column = 0u; column < 4u; column++) {
                        parts[first + row * 4u + column] = floatBitsToUint(pose[column][row]);
                    }
                }
            }
            """;
    }
}
