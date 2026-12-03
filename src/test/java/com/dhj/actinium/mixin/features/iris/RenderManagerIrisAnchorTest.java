package com.dhj.actinium.mixin.features.iris;

import net.minecraft.client.renderer.entity.RenderManager;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks typed render call anchors before and after LagGoggles moves the method body. */
class RenderManagerIrisAnchorTest {

    private static final String ENTRY_NAME = "renderEntity";
    private static final String ENTRY_DESC = "(Lnet/minecraft/entity/Entity;DDDFFZ)V";
    private static final String MOVED_BODY_NAME = "laggoggles_trueRender";
    private static final String RENDER_MANAGER = "net/minecraft/client/renderer/entity/RenderManager";
    private static final String RENDER = "net/minecraft/client/renderer/entity/Render";
    private static final String ADAPTER = "com/github/terminatornl/laggoggles/tickcentral/RenderManagerAdapter";
    private static final String CALL_SITE_REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";

    @Test
    void entryPointAnchorSurvivesLagGogglesBodyHoist() throws Exception {
        ClassNode renderManager = readClass(RenderManager.class, "RenderManager.class");
        MethodNode vanillaEntry = findMethod(renderManager, ENTRY_NAME, ENTRY_DESC);
        assertNotNull(vanillaEntry, "The vanilla entry method the hook targets must exist");
        assertTrue(
            hasDoRenderCall(vanillaEntry),
            "Precondition: the vanilla body must contain the Render#doRender call site a redirect would anchor on"
        );

        applyLagGogglesRewrite(renderManager);

        MethodNode entryAfterRewrite = findMethod(renderManager, ENTRY_NAME, ENTRY_DESC);
        assertNotNull(
            entryAfterRewrite,
            "The entry method must survive the rewrite, otherwise the render entity hook cannot be applied at all"
        );
        assertFalse(
            hasDoRenderCall(entryAfterRewrite),
            "A call site redirect inside the entry method would find no target after the rewrite, which is the"
                + " InjectionError that aborted the RenderManager class transform in issue #166"
        );

        MethodNode movedBody = findMethod(renderManager, MOVED_BODY_NAME, ENTRY_DESC);
        assertNotNull(movedBody, "The rewrite must move the original body into the LagGoggles method");
        assertTrue(hasDoRenderCall(movedBody), "The moved body must keep the entity render call");
        assertTrue(
            callsMethod(
                entryAfterRewrite,
                ADAPTER,
                "redirectRenderEntity",
                "(L" + RENDER_MANAGER + ";" + ENTRY_DESC.substring(1)
            ),
            "The entry method must forward the render to the hoisted body, so wrapping the entry point still"
                + " surrounds the entity render"
        );
    }

    @Test
    void typedDrawAnchorsMatchTheOriginalBody() throws Exception {
        assertTypedDrawAnchors(readClass(RenderManager.class, "RenderManager.class"));
    }

    @Test
    void typedDrawAnchorsMatchTheHoistedBody() throws Exception {
        final ClassNode renderManager = readClass(RenderManager.class, "RenderManager.class");
        applyLagGogglesRewrite(renderManager);
        assertTypedDrawAnchors(renderManager);
    }

    private static void assertTypedDrawAnchors(ClassNode renderManager) throws Exception {
        final ClassNode mixin = readClass(RenderManagerIrisMixin.class, "RenderManagerIrisMixin.class");
        boolean inspected = false;
        for (MethodNode handler : mixin.methods) {
            for (AnnotationNode annotation : annotationsOf(handler)) {
                if (!CALL_SITE_REDIRECT.equals(annotation.desc)) continue;
                final AnnotationNode at = (AnnotationNode) annotationValue(annotation, "at");
                final String target = (String) annotationValue(at, "target");
                final Object selected = annotationValue(annotation, "method");
                final List<?> selectors = selected instanceof List<?> list ? list : List.of(selected);
                int inspectedSelectors = 0;
                for (Object selector : selectors) {
                    boolean found = false;
                    for (MethodNode method : renderManager.methods) {
                        if (!selector.equals(method.name) && !selector.equals(method.name + method.desc)) continue;
                        found = true;
                        int matches = 0;
                        for (var instruction : method.instructions) {
                            if (!(instruction instanceof MethodInsnNode call)
                                || !target.equals("L" + call.owner + ";" + call.name + call.desc)) continue;
                            final List<Type> expected = new ArrayList<>();
                            if (call.getOpcode() != Opcodes.INVOKESTATIC) expected.add(Type.getObjectType(call.owner));
                            expected.addAll(List.of(Type.getArgumentTypes(call.desc)));
                            assertEquals(expected, List.of(Type.getArgumentTypes(handler.desc)), handler.name);
                            assertEquals(Type.getReturnType(call.desc), Type.getReturnType(handler.desc), handler.name);
                            matches++;
                        }
                        if (matches == 0 && ENTRY_NAME.equals(method.name)
                            && findMethod(renderManager, MOVED_BODY_NAME, ENTRY_DESC) != null
                            && selectors.contains(MOVED_BODY_NAME)) {
                            assertTrue(callsMethod(method, ADAPTER, "redirectRenderEntity",
                                "(L" + RENDER_MANAGER + ";" + ENTRY_DESC.substring(1)),
                                handler.name + " must follow the LagGoggles forwarder");
                            continue;
                        }
                        assertEquals(1, matches, handler.name + " must resolve one call in " + selector);
                        inspectedSelectors++;
                    }
                    assertTrue(found || MOVED_BODY_NAME.equals(selector),
                        handler.name + " selects a missing method: " + selector);
                }
                assertTrue(inspectedSelectors > 0, handler.name + " must inspect an actual target method");
                inspected = true;
            }
        }
        assertTrue(inspected);
    }

    private static Object annotationValue(AnnotationNode annotation, String key) {
        for (int index = 0; index + 1 < annotation.values.size(); index += 2) {
            if (key.equals(annotation.values.get(index))) return annotation.values.get(index + 1);
        }
        throw new AssertionError("Missing annotation member " + key);
    }

    private static void applyLagGogglesRewrite(ClassNode renderManager) {
        MethodNode body = null;
        for (MethodNode method : renderManager.methods) {
            if (method.desc.endsWith(";DDDFFZ)V")) {
                body = method;
                break;
            }
        }
        assertNotNull(body, "The LagGoggles transformer must find the render method by its descriptor");

        MethodNode forwarder = new MethodNode(
            Opcodes.ASM9,
            body.access,
            body.name,
            body.desc,
            body.signature,
            body.exceptions.toArray(new String[0])
        );
        forwarder.instructions = new InsnList();
        forwarder.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        forwarder.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        forwarder.instructions.add(new VarInsnNode(Opcodes.DLOAD, 2));
        forwarder.instructions.add(new VarInsnNode(Opcodes.DLOAD, 4));
        forwarder.instructions.add(new VarInsnNode(Opcodes.DLOAD, 6));
        forwarder.instructions.add(new VarInsnNode(Opcodes.FLOAD, 8));
        forwarder.instructions.add(new VarInsnNode(Opcodes.FLOAD, 9));
        forwarder.instructions.add(new VarInsnNode(Opcodes.ILOAD, 10));
        forwarder.instructions.add(new MethodInsnNode(
            Opcodes.INVOKESTATIC,
            ADAPTER,
            "redirectRenderEntity",
            "(L" + RENDER_MANAGER + ";" + body.desc.substring(1),
            false
        ));
        forwarder.instructions.add(new InsnNode(Opcodes.RETURN));
        renderManager.methods.add(forwarder);

        body.name = MOVED_BODY_NAME;
    }

    private static boolean hasDoRenderCall(MethodNode method) {
        return callsMethod(method, RENDER, "doRender", "(Lnet/minecraft/entity/Entity;DDDFF)V");
    }

    private static boolean callsMethod(MethodNode method, String owner, String name, String desc) {
        for (int index = 0; index < method.instructions.size(); index++) {
            if (method.instructions.get(index) instanceof MethodInsnNode call
                && call.owner.equals(owner)
                && call.name.equals(name)
                && call.desc.equals(desc)) {
                return true;
            }
        }
        return false;
    }

    private static MethodNode findMethod(ClassNode owner, String name, String desc) {
        for (MethodNode method : owner.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) {
                return method;
            }
        }
        return null;
    }

    private static List<AnnotationNode> annotationsOf(MethodNode method) {
        if (method.visibleAnnotations == null) {
            return List.of();
        }
        return method.visibleAnnotations;
    }

    private static ClassNode readClass(Class<?> owner, String resourceName) throws Exception {
        ClassNode node = new ClassNode();
        try (InputStream stream = owner.getResourceAsStream(resourceName)) {
            if (stream == null) {
                throw new AssertionError(resourceName + " is not on the test classpath");
            }
            new ClassReader(stream).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return node;
    }
}
