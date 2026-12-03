package com.dhj.actinium.loading.fml.transformers;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivingRenderEventsTransformerTest {
    private static final String HOOK = "com/dhj/actinium/render/entity/LivingRenderEvents";
    private static final String BUS = "net/minecraftforge/fml/common/eventhandler/EventBus";
    private static final String EVENT = "net/minecraftforge/client/event/RenderLivingEvent$";
    private final LivingRenderEventsTransformer transformer = new LivingRenderEventsTransformer();

    @Test
    void rewritesTheActualRendererWithExecutablePrimitiveSignatures() throws IOException, AnalyzerException {
        final byte[] originalBytes = resource(LivingRenderEventsTransformer.TARGET);
        final ClassNode original = read(originalBytes);
        final ClassNode changed = read(transformer.transform(originalBytes));
        final Map<String, Integer> expected = new HashMap<>();
        for (MethodNode method : original.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESPECIAL
                    && "<init>".equals(call.name) && call.owner.startsWith(EVENT)) {
                    final String methodName = hookName(call.owner);
                    expected.merge(methodName + "(L" + BUS + ";" + call.desc.substring(1, call.desc.length() - 1) + "Z", 1, Integer::sum);
                }
            }
        }
        assertFalse(expected.isEmpty());
        final ClassNode helper = read(resource(HOOK.replace('/', '.')));
        final List<String> callableHooks = new ArrayList<>();
        for (MethodNode method : helper.methods) {
            if ((method.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) == (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) {
                callableHooks.add(method.name + method.desc);
            }
        }
        final Map<String, Integer> actual = new HashMap<>();
        for (MethodNode method : changed.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC && HOOK.equals(call.owner)) {
                    assertTrue(callableHooks.contains(call.name + call.desc), call.name + call.desc);
                    assertEquals(Type.BOOLEAN_TYPE, Type.getReturnType(call.desc));
                    actual.merge(call.name + call.desc, 1, Integer::sum);
                }
                if (instruction instanceof TypeInsnNode allocation && allocation.getOpcode() == Opcodes.NEW) {
                    assertFalse(allocation.desc.startsWith(EVENT), method.name);
                }
            }
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0) {
                new Analyzer<>(new BasicVerifier()).analyze(changed.name, method);
            }
        }
        assertEquals(expected, actual);
        assertEquals(postCalls(original) - expected.values().stream().mapToInt(Integer::intValue).sum(), postCalls(changed));
    }

    @Test
    void supportsBothLoaderEntrypointsWithoutTransformingItsOwnDependencies() throws IOException {
        final byte[] original = resource(LivingRenderEventsTransformer.TARGET);
        final byte[] changed = transformer.transform("obfuscated", LivingRenderEventsTransformer.TARGET, original);
        assertSame(changed, transformer.transform(changed));
        assertSame(original, transformer.transform(HOOK.replace('/', '.'), HOOK.replace('/', '.'), original));
        assertSame(original, transformer.transform(null, null, original));
        assertSame(null, transformer.transform(LivingRenderEventsTransformer.TARGET, LivingRenderEventsTransformer.TARGET, null));
        assertEquals(read(changed).name, read(transformer.transform(original)).name);
    }

    private static String hookName(String owner) {
        return switch (owner.substring(EVENT.length())) {
            case "Pre" -> "pre";
            case "Post" -> "post";
            case "Specials$Pre" -> "specialsPre";
            case "Specials$Post" -> "specialsPost";
            default -> throw new IllegalArgumentException(owner);
        };
    }

    private static int postCalls(ClassNode node) {
        int calls = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && BUS.equals(call.owner) && "post".equals(call.name)) calls++;
            }
        }
        return calls;
    }

    private static ClassNode read(byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = LivingRenderEventsTransformerTest.class.getClassLoader()
            .getResourceAsStream(name.replace('.', '/') + ".class")) {
            assertNotNull(input, name);
            return input.readAllBytes();
        }
    }
}
