package com.dhj.actinium.test.sky;

import net.minecraft.launchwrapper.Launch;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the applied sky hooks together with Iris redirects in the real host bytecode. */
public final class SkyMixinProbe {
    public static void main(String[] arguments) throws Exception {
        String name = "net.minecraft.client.renderer.RenderGlobal";
        byte[] original = Launch.classLoader.getClassBytes(name);
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        byte[] transformed = transformer.transformClassBytes(name, name, original);
        var target = new ClassNode();
        new ClassReader(transformed).accept(target, 0);
        MethodNode sky = target.methods.stream().filter(method -> method.name.equals("renderSky") && method.desc.equals("(FI)V"))
                .findFirst().orElseThrow();
        List<MethodInsnNode> calls = calls(sky);
        int customSky = index(calls, "actinium$drawPackSky");
        assertEquals("rotate", calls.get(customSky - 1).name);
        assertEquals(4, calls.subList(0, customSky).stream().filter(call -> call.name.equals("rotate")).count());
        assertTrue(customSky < index(calls, "actinium$applySunPathRotation"));
        assertEquals("getStarBrightness", calls.get(index(calls, "actinium$replaceStars") - 1).name);
        for (String object : List.of("Sun", "Moon")) {
            MethodInsnNode wrapper = calls.get(index(calls, "actinium$blend" + object));
            AbstractInsnNode argument = wrapper.getPrevious();
            while (!(argument instanceof InvokeDynamicInsnNode)) argument = argument.getPrevious();
            var operation = (InvokeDynamicInsnNode) argument;
            boolean invokesIris = false;
            for (Object bootstrapArgument : operation.bsmArgs) {
                if (bootstrapArgument instanceof Handle handle && handle.getOwner().equals(target.name)) {
                    invokesIris |= reaches(target, handle.getName(), "actinium$draw" + object, new ArrayList<>());
                }
            }
            assertTrue(invokesIris, "The " + object + " operation must invoke the Iris redirect");
        }
        Files.writeString(Path.of("sky-mixin.ok"), "passed");
    }

    private static boolean reaches(ClassNode target, String name, String expected, List<String> visited) {
        if (name.contains(expected)) return true;
        if (visited.contains(name)) return false;
        visited.add(name);
        for (MethodNode method : target.methods) {
            if (!method.name.equals(name)) continue;
            for (MethodInsnNode call : calls(method)) {
                if (call.owner.equals(target.name) && reaches(target, call.name, expected, visited)) return true;
            }
        }
        return false;
    }

    private static int index(List<MethodInsnNode> calls, String name) {
        for (int i = 0; i < calls.size(); i++) if (calls.get(i).name.contains(name)) return i;
        throw new AssertionError("Missing applied sky hook " + name + " in " + calls.stream().map(call -> call.name).toList());
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) calls.add(call);
        }
        return calls;
    }
}
