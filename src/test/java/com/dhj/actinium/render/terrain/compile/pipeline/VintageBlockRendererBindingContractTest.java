package com.dhj.actinium.render.terrain.compile.pipeline;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Preserves the fields, signatures and call sites used by third-party renderer Mixins.
 */
class VintageBlockRendererBindingContractTest {
    private static ClassNode renderer;
    private static final String CLASS_NAME =
            "com/dhj/actinium/render/terrain/compile/pipeline/VintageBlockRenderer";
    private static final String BLOCK_STATE_DESCRIPTOR = "Lnet/minecraft/block/state/IBlockState;";
    private static final String BLOCK_ACCESS_DESCRIPTOR =
            "Lcom/dhj/actinium/world/cloned/ActiniumBlockAccess;";
    private static final String SHOULD_SIDE_BE_RENDERED_DESCRIPTOR =
            "(Lnet/minecraft/world/IBlockAccess;"
            + "Lnet/minecraft/util/math/BlockPos;"
            + "Lnet/minecraft/util/EnumFacing;)Z";
    private static final String RENDER_QUAD_LIST_DESCRIPTOR =
            "(Ldhj/embeddedt/embeddium/impl/render/chunk/compile/buffers/ChunkModelBuilder;"
            + "Ldhj/embeddedt/embeddium/impl/render/chunk/compile/ChunkBuildBuffers;"
            + "Ldhj/embeddedt/embeddium/impl/render/chunk/terrain/material/Material;"
            + "Lnet/minecraft/util/math/BlockPos;"
            + "Lnet/minecraft/util/EnumFacing;"
            + "Ldhj/embeddedt/embeddium/impl/model/light/LightPipeline;"
            + "Lnet/minecraft/client/renderer/color/IBlockColor;"
            + "Lnet/minecraft/util/math/Vec3d;"
            + "Ljava/util/List;)V";
    private static final String RENDER_MODEL_WITH_FLAG_DESCRIPTOR =
            "(Lnet/minecraft/client/renderer/block/model/IBakedModel;"
            + BLOCK_STATE_DESCRIPTOR
            + "Lnet/minecraft/util/math/BlockPos;"
            + BLOCK_ACCESS_DESCRIPTOR
            + "Lnet/minecraft/util/BlockRenderLayer;Z)Z";
    private static final String RENDER_BLOCK_WITH_FLAG_DESCRIPTOR =
            "(" + BLOCK_STATE_DESCRIPTOR
            + "Lnet/minecraft/util/math/BlockPos;"
            + BLOCK_ACCESS_DESCRIPTOR
            + "Lnet/minecraft/util/BlockRenderLayer;Z)V";

    @BeforeAll
    static void readRendererClass() throws IOException {
        ClassNode node = new ClassNode();
        String resourceName = CLASS_NAME + ".class";
        try (InputStream stream = Objects.requireNonNull(
                VintageBlockRendererBindingContractTest.class.getClassLoader().getResourceAsStream(resourceName),
                "Missing " + resourceName)) {
            new ClassReader(stream).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        renderer = node;
    }

    @Test
    void retainsShadowedPrivateFields() throws IOException {
        ClassNode node = renderer;

        FieldNode currentState = findField(node, "currentState");
        assertTrue((currentState.access & Opcodes.ACC_PRIVATE) != 0, "currentState must stay private");
        assertEquals(BLOCK_STATE_DESCRIPTOR, currentState.desc, "currentState descriptor");

        FieldNode currentBlockAccess = findField(node, "currentBlockAccess");
        assertTrue((currentBlockAccess.access & Opcodes.ACC_PRIVATE) != 0,
                "currentBlockAccess must stay private");
        assertEquals(BLOCK_ACCESS_DESCRIPTOR, currentBlockAccess.desc, "currentBlockAccess descriptor");
    }

    @Test
    void retainsRenderQuadListSignature() throws IOException {
        ClassNode node = renderer;
        MethodNode renderQuadList = node.methods.stream()
                .filter(method -> method.name.equals("renderQuadList"))
                .findFirst()
                .orElse(null);

        assertNotNull(renderQuadList, "renderQuadList must exist for addon @Shadow/@Redirect binding");
        assertTrue((renderQuadList.access & Opcodes.ACC_PRIVATE) != 0, "renderQuadList must stay private");
        assertEquals(RENDER_QUAD_LIST_DESCRIPTOR, renderQuadList.desc,
                "renderQuadList descriptor is part of the addon binding contract");
    }

    @Test
    void renderBlockKeepsRenderQuadListCallSites() throws IOException {
        ClassNode node = renderer;
        int callSites = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderBlock")) {
                continue;
            }
            for (var instruction = method.instructions.getFirst(); instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.equals(CLASS_NAME)
                        && call.name.equals("renderQuadList")
                        && call.desc.equals(RENDER_QUAD_LIST_DESCRIPTOR)) {
                    callSites++;
                }
            }
        }

        assertTrue(callSites >= 2,
                "renderBlock must keep the per-face and no-face renderQuadList call sites addons "
                        + "@Redirect (found " + callSites + ")");
    }

    @Test
    void renderBlockKeepsTheFaceCullingCallSite() throws IOException {
        ClassNode node = renderer;
        int callSites = 0;

        for (MethodNode method : node.methods) {
            if (!method.name.equals("renderBlock")) {
                continue;
            }
            for (var instruction = method.instructions.getFirst(); instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.equals("net/minecraft/block/state/IBlockState")
                        && call.name.equals("shouldSideBeRendered")
                        && call.desc.equals(SHOULD_SIDE_BE_RENDERED_DESCRIPTOR)) {
                    callSites++;
                }
            }
        }

        assertEquals(1, callSites,
                "renderBlock must keep its IBlockState.shouldSideBeRendered call at the call site: "
                        + "addon mixins @Redirect instructions inside renderBlock, so moving the "
                        + "predicate into a helper method would silently drop their injection "
                        + "(found " + callSites + ")");
    }

    @Test
    void renderModelWithFlagForwardsTheFlagToRenderBlock() throws IOException {
        ClassNode node = renderer;
        MethodNode renderModel = node.methods.stream()
                .filter(method -> method.name.equals("renderModel"))
                .filter(method -> method.desc.equals(RENDER_MODEL_WITH_FLAG_DESCRIPTOR))
                .findFirst()
                .orElse(null);

        assertNotNull(renderModel, "renderModel(..., boolean) must exist: the dispatcher hands it the "
                + "render pass optimization flag of the buffer that requested the render, and without "
                + "the overload the shader layer override loses its allowRenderPassOptimization=false");

        MethodInsnNode renderBlockCall = null;
        for (var instruction = renderModel.instructions.getFirst(); instruction != null;
             instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode call
                    && call.owner.equals(CLASS_NAME)
                    && call.name.equals("renderBlock")
                    && call.desc.equals(RENDER_BLOCK_WITH_FLAG_DESCRIPTOR)) {
                renderBlockCall = call;
                break;
            }
        }

        assertNotNull(renderBlockCall,
                "renderModel(..., boolean) must render through the five argument renderBlock overload");

        var flagArgument = renderBlockCall.getPrevious();
        assertTrue(flagArgument instanceof VarInsnNode,
                "renderModel(..., boolean) must forward its flag parameter to renderBlock instead of "
                        + "pushing a constant, otherwise every render would silently re-enable render "
                        + "pass optimization");
        assertEquals(Opcodes.ILOAD, flagArgument.getOpcode(), "the forwarded flag must be an int load");
        assertEquals(6, ((VarInsnNode) flagArgument).var,
                "the forwarded flag must come from the sixth parameter (this occupies slot 0)");
    }

    private static FieldNode findField(ClassNode node, String name) {
        return node.fields.stream()
                .filter(field -> field.name.equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " is part of the addon binding contract"));
    }
}
