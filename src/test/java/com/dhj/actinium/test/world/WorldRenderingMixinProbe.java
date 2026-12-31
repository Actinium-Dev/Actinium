package com.dhj.actinium.test.world;

import com.dhj.actinium.render.world.WorldRenderFrames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.model.ModelShield;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.EnumHand;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Applies production mixins to the Forge host bytes without initializing the renderers. */
public final class WorldRenderingMixinProbe {
    public static void main(String[] arguments) throws IOException {
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        assertNotNull(transformer, "Mixin transformer is not active");

        checkMinecraft(transform(transformer, "net.minecraft.client.Minecraft"));
        checkEntityRenderer(transform(transformer, "net.minecraft.client.renderer.EntityRenderer"));
        checkItemRenderer(transform(transformer, "net.minecraft.client.renderer.ItemRenderer"));
        checkShield(transformer);
        checkFramebuffer(transform(transformer, "net.minecraft.client.shader.Framebuffer"));

        ClassNode clipping = transform(transformer, "net.minecraft.client.renderer.culling.ClippingHelperImpl");
        assertCallOrder(wrappedBody(clipping, method(clipping, "init", "()V"), "actinium$captureStableFrustum"),
            "updateJoml");

        ClassNode renderInfo = transform(transformer, "net.minecraft.client.renderer.ActiveRenderInfo");
        assertCallOrder(method(renderInfo, "updateRenderInfo", "(Lnet/minecraft/entity/Entity;Z)V"),
            "actinium$captureRenderMatrices");

        Files.writeString(Path.of("world-rendering-mixin.ok"), "passed");
    }

    private static void checkMinecraft(ClassNode target) {
        MethodNode loop = wrappedBody(target, method(target, "runGameLoop", "()V"), "actinium$recordRenderFrame");
        assertCallOrder(loop, "beginRenderFrame", "actinium$identifyDisplayTarget", "updateCameraAndRender",
            "drawToast", "onRenderTickEnd", "displayDebugInfo", "unbindFramebuffer", "actinium$presentGeneratedFrames",
            "framebufferRender", "endStreamingFrame", "actinium$profilePresentation", "actinium$finishDisplaySwap",
            "actinium$paceFrame");
        assertFrameCallback(target, loop, "beginRenderFrame", "beginDisplayFrame");
        assertFrameCallback(target, loop, "actinium$presentGeneratedFrames", "presentGenerated");
        assertFrameCallback(target, loop, "actinium$profilePresentation", "armDisplaySwap");
        assertFrameCallback(target, loop, "actinium$finishDisplaySwap", "displayed");
        assertCallOrder(operationBridge(target, loop, "actinium$profilePresentation"), "updateDisplay");
        assertCallOrder(method(target, "updateDisplay", "()V"), "actinium$endBackendFrame", "update",
            "checkWindowResize", "actinium$beginBackendFrame");
    }

    private static void checkEntityRenderer(ClassNode target) {
        MethodNode entry = method(target, "renderWorldPass", "(IFJ)V");
        MethodNode iris = wrappedBody(target, entry, "actinium$projectionScope");
        MethodNode worldPass = wrappedBody(target, iris, "actinium$renderWorldPass");
        assertCallOrder(worldPass, "actinium$bindWorldTargetBeforeClear", "updateRenderInfo", "actinium$captureCamera",
            "gluPerspective", "actinium$jitterBackground", "gluPerspective", "actinium$restoreWorldProjection",
            "actinium$renderBlockDamage", "actinium$checkAfterBlockDamage", "actinium$renderLayeredLitParticles",
            "actinium$renderLayeredUnlitParticles", "actinium$finalizeIrisWorld", "actinium$renderLastWithStableProjection",
            "actinium$checkAfterRenderLast", "renderHand");
        assertCallOrder(operationBridge(target, worldPass, "actinium$renderLastWithStableProjection"), "dispatchRenderLast");
        assertFrameCallback(target, worldPass, "actinium$checkAfterBlockDamage", "captureOpaque");

        MethodNode hand = method(target, "renderHand", "(FI)V");
        assertFrameCallback(target, hand, "actinium$beginNativeHand", "beginNativeHand");
        assertFrameCallback(target, hand, "actinium$endNativeHand", "endNativeHand");
        assertCallOrder(hand, "actinium$beginNativeHand", "renderFirstPersonHand", "actinium$disableVanillaShaderHand",
            "actinium$endNativeHand", "renderOverlays");

        MethodNode view = method(target, "updateCameraAndRender", "(FJ)V");
        assertCallOrder(view, "renderWorld", "renderEntityOutlineFramebuffer",
            "actinium$checkAfterShaderGroup", "actinium$checkAfterRenderWorld", "renderItemActivation", "renderGameOverlay");
        assertFrameCallback(target, view, "actinium$checkAfterRenderWorld", "captureHudless");

        assertCallOrder(method(target, "renderCloudsCheck", "(Lnet/minecraft/client/renderer/RenderGlobal;FIDDD)V"),
            "actinium$useWorldDepthForLayeredClouds", "gluPerspective", "actinium$jitterBackground", "gluPerspective",
            "actinium$restoreWorldProjection");
    }

    private static void checkItemRenderer(ClassNode target) {
        MethodNode hands = method(target, "renderItemInFirstPerson", "(F)V");
        List<MethodInsnNode> events = calls(hands).stream().filter(call -> matches(call, "actinium$renderSpecificHand")).toList();
        List<MethodInsnNode> draws = calls(hands).stream().filter(call -> matches(call, "actinium$renderTrackedHand")).toList();
        assertEquals(List.of("MAIN_HAND", "OFF_HAND"), events.stream().map(WorldRenderingMixinProbe::hand).toList());
        assertEquals(List.of("MAIN_HAND", "OFF_HAND"), draws.stream().map(WorldRenderingMixinProbe::hand).toList());
        for (int i = 0; i < events.size(); i++) {
            MethodInsnNode event = events.get(i);
            MethodInsnNode draw = draws.get(i);
            assertCallOrder(operationBridge(target, event), "renderSpecificFirstPersonHand");
            assertCallOrder(operationBridge(target, draw), "renderItemInFirstPerson");
            // A cancelled Forge event must skip only its own vanilla draw.
            AbstractInsnNode next = event.getNext();
            while (next.getOpcode() < 0) next = next.getNext();
            JumpInsnNode cancelled = assertInstanceOf(JumpInsnNode.class, next);
            assertEquals(Opcodes.IFNE, cancelled.getOpcode());
            int skip = hands.instructions.indexOf(cancelled.label);
            int render = hands.instructions.indexOf(draw);
            assertTrue(hands.instructions.indexOf(event) < render && render < skip);
            if (i + 1 < events.size()) assertTrue(skip < hands.instructions.indexOf(events.get(i + 1)));
        }
        assertCallOrder(method(target, "renderArm", "(Lnet/minecraft/util/EnumHandSide;)V"),
            "actinium$captureRightArm", "actinium$captureLeftArm");
        assertCallOrder(method(target, "renderArmFirstPerson", "(FFLnet/minecraft/util/EnumHandSide;)V"),
            "actinium$captureRightArm", "actinium$captureLeftArm");
    }

    private static void checkShield(IMixinTransformer transformer) throws IOException {
        String name = "net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer";
        String descriptor = "(Lnet/minecraft/item/ItemStack;F)V";
        var target = new ClassNode();
        new ClassReader(Launch.classLoader.getClassBytes(name)).accept(target, 0);
        MethodNode entry = method(target, "renderByItem", descriptor);
        MethodInsnNode draw = calls(entry).stream()
            .filter(call -> call.owner.equals(Type.getInternalName(ModelShield.class)) && call.name.equals("render"))
            .findFirst().orElseThrow();
        entry.instructions.set(draw, new MethodInsnNode(Opcodes.INVOKESTATIC, Type.getInternalName(WorldRenderingMixinProbe.class),
            "customShield", "(Lnet/minecraft/client/model/ModelShield;)V", false));
        transformer.transformClass(MixinEnvironment.getCurrentEnvironment(), name, target);
        MethodNode gui = wrappedBody(target, method(target, "renderByItem", descriptor), "actinium$shieldGlint");
        MethodNode body = wrappedBody(target, gui, "actinium$supersampleGuiBlock");
        assertCallOrder(body, "actinium$refreshModels", "customShield");
    }

    public static void customShield(ModelShield model) {
        model.render();
    }

    private static String hand(MethodInsnNode call) {
        for (AbstractInsnNode node = call.getPrevious(); node != null; node = node.getPrevious()) {
            if (node instanceof FieldInsnNode field && node.getOpcode() == Opcodes.GETSTATIC
                && field.owner.equals(Type.getInternalName(EnumHand.class))) return field.name;
        }
        throw new AssertionError("Missing hand argument for " + call.name);
    }

    private static void checkFramebuffer(ClassNode target) {
        MethodNode create = method(target, "createFramebuffer", "(II)V");
        assertCallOrder(create, "framebufferClear", "actinium$createDepthTexture", "actinium$clearNewAttachments");
        assertCallOrder(operationBridge(target, create, "actinium$clearNewAttachments"), "framebufferClear");
        assertCallOrder(method(target, "bindFramebuffer", "(Z)V"),
            "actinium$bindWorldDrawTarget", "glBindFramebuffer", "actinium$restoreMinecraftFramebufferBuffers");
    }

    private static ClassNode transform(IMixinTransformer transformer, String name) throws IOException {
        byte[] original = Launch.classLoader.getClassBytes(name);
        assertNotNull(original, "Missing Forge host class " + name);
        var target = new ClassNode();
        new ClassReader(transformer.transformClassBytes(name, name, original)).accept(target, 0);
        return target;
    }

    private static MethodNode method(ClassNode target, String name, String descriptor) {
        return target.methods.stream().filter(method -> method.name.equals(name) && method.desc.equals(descriptor))
            .findFirst().orElseThrow(() -> new AssertionError("Missing method " + target.name + "." + name + descriptor));
    }

    private static MethodNode wrappedBody(ClassNode target, MethodNode method, String wrapper) {
        MethodInsnNode body = calls(operationBridge(target, method, wrapper)).stream()
            .filter(call -> call.owner.equals(target.name)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing target body for " + wrapper));
        return method(target, body.name, body.desc);
    }

    private static MethodInsnNode injection(ClassNode target, MethodNode method, String handler) {
        return calls(method).stream().filter(call -> call.owner.equals(target.name) && matches(call, handler))
            .findFirst().orElseThrow(() -> new AssertionError("Missing handler " + handler + " in " + method.name + method.desc));
    }

    private static void assertFrameCallback(ClassNode target, MethodNode caller, String handler, String callback) {
        MethodInsnNode call = injection(target, caller, handler);
        MethodNode injected = method(target, call.name, call.desc);
        String owner = Type.getInternalName(WorldRenderFrames.class);
        assertTrue(calls(injected).stream().anyMatch(action -> action.owner.equals(owner) && action.name.equals(callback)),
            () -> "Expected " + handler + " to invoke WorldRenderFrames." + callback);
    }

    private static MethodNode operationBridge(ClassNode target, MethodNode method, String wrapper) {
        return operationBridge(target, injection(target, method, wrapper));
    }

    private static MethodNode operationBridge(ClassNode target, MethodInsnNode call) {
        for (AbstractInsnNode instruction = call.getPrevious(); instruction != null; instruction = instruction.getPrevious()) {
            if (instruction instanceof InvokeDynamicInsnNode lambda && Type.getReturnType(lambda.desc).equals(Type.getType(Operation.class))) {
                for (Object argument : lambda.bsmArgs) {
                    if (argument instanceof Handle handle && handle.getOwner().equals(target.name)) {
                        return method(target, handle.getName(), handle.getDesc());
                    }
                }
                break;
            }
        }
        throw new AssertionError("Missing Operation bridge for " + call.name);
    }

    private static void assertCallOrder(MethodNode method, String... expectedNames) {
        List<String> actual = new ArrayList<>();
        for (MethodInsnNode call : calls(method)) {
            for (String expected : expectedNames) {
                if (matches(call, expected)) {
                    actual.add(expected);
                    break;
                }
            }
        }
        assertEquals(List.of(expectedNames), actual, () -> method.name + method.desc);
    }

    private static boolean matches(MethodInsnNode call, String name) {
        return call.name.equals(name) || call.name.endsWith("$" + name);
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) calls.add(call);
        }
        return calls;
    }
}
