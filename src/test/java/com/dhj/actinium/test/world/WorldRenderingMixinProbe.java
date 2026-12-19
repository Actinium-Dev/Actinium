package com.dhj.actinium.test.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.launchwrapper.Launch;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Applies production mixins to the Forge host bytes without initializing the renderers. */
public final class WorldRenderingMixinProbe {
    public static void main(String[] arguments) throws IOException {
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        assertNotNull(transformer, "Mixin transformer is not active");

        checkEntityRenderer(transform(transformer, "net.minecraft.client.renderer.EntityRenderer"));
        checkItemRenderer(transform(transformer, "net.minecraft.client.renderer.ItemRenderer"));
        checkFramebuffer(transform(transformer, "net.minecraft.client.shader.Framebuffer"));

        ClassNode clipping = transform(transformer, "net.minecraft.client.renderer.culling.ClippingHelperImpl");
        assertCallOrder(wrappedBody(clipping, method(clipping, "init", "()V"), "actinium$captureStableFrustum"),
            "updateJoml");

        ClassNode renderInfo = transform(transformer, "net.minecraft.client.renderer.ActiveRenderInfo");
        assertCallOrder(method(renderInfo, "updateRenderInfo", "(Lnet/minecraft/entity/Entity;Z)V"),
            "actinium$captureRenderMatrices");

        Files.writeString(Path.of("world-rendering-mixin.ok"), "passed");
    }

    private static void checkEntityRenderer(ClassNode target) {
        MethodNode entry = method(target, "renderWorldPass", "(IFJ)V");
        MethodNode iris = wrappedBody(target, entry, "actinium$projectionScope");
        MethodNode worldPass = wrappedBody(target, iris, "actinium$renderWorldPass");
        assertCallOrder(worldPass, "actinium$bindWorldTargetBeforeClear", "updateRenderInfo", "actinium$captureCamera",
            "gluPerspective", "actinium$jitterBackground", "gluPerspective", "actinium$restoreWorldProjection",
            "actinium$finalizeIrisWorld", "actinium$renderLastWithStableProjection", "actinium$checkAfterRenderLast");
        assertCallOrder(operationBridge(target, worldPass, "actinium$renderLastWithStableProjection"), "dispatchRenderLast");

        assertCallOrder(method(target, "renderCloudsCheck", "(Lnet/minecraft/client/renderer/RenderGlobal;FIDDD)V"),
            "actinium$useWorldDepthForLayeredClouds", "gluPerspective", "actinium$jitterBackground", "gluPerspective",
            "actinium$restoreWorldProjection");
    }

    private static void checkItemRenderer(ClassNode target) {
        assertCallOrder(method(target, "renderItemInFirstPerson", "(F)V"), "actinium$skipWrongHandPass",
            "renderSpecificFirstPersonHand", "actinium$renderTrackedHand",
            "renderSpecificFirstPersonHand", "actinium$renderTrackedHand");
        assertCallOrder(method(target, "renderArm", "(Lnet/minecraft/util/EnumHandSide;)V"),
            "actinium$captureRightArm", "actinium$captureLeftArm");
        assertCallOrder(method(target, "renderArmFirstPerson", "(FFLnet/minecraft/util/EnumHandSide;)V"),
            "actinium$captureRightArm", "actinium$captureLeftArm");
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

    private static MethodNode operationBridge(ClassNode target, MethodNode method, String wrapper) {
        MethodInsnNode call = calls(method).stream().filter(candidate -> candidate.owner.equals(target.name)
                && matches(candidate, wrapper)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing wrapper " + wrapper + " in " + method.name + method.desc));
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
        throw new AssertionError("Missing Operation bridge for " + wrapper);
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
