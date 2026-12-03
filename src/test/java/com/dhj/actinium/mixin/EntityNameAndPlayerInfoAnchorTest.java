package com.dhj.actinium.mixin;

import com.dhj.actinium.mixin.features.iris.RenderLivingBaseIrisMixin;
import com.dhj.actinium.mixin.vintage.core.MixinClientPlayerInfo;
import com.dhj.actinium.mixin.vintage.core.MixinEntityNameLanguage;
import com.dhj.actinium.mixin.vintage.core.MixinPlayerInfoRevision;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.util.text.translation.LanguageMap;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityNameAndPlayerInfoAnchorTest {
    @Test
    void rotationRedirectTargetsTheRealFormattingCallAndLeavesTheVirtualNameCall() throws Exception {
        assertRedirectsMatch(RenderLivingBaseIrisMixin.class, RenderLivingBase.class, "actinium$compareRotationName");
        final MethodNode rotations = method(read(RenderLivingBase.class),
            "applyRotations(Lnet/minecraft/entity/EntityLivingBase;FFF)V");
        assertTrue(calls(rotations, "getName", "()Ljava/lang/String;") > 0);
        assertTrue(calls(rotations, "isWearing", "(Lnet/minecraft/entity/player/EnumPlayerModelParts;)Z") > 0);
    }

    @Test
    void playerInfoHooksMatchTheActualLookupAndMutationInstructions() throws Exception {
        assertRedirectsMatch(MixinClientPlayerInfo.class, AbstractClientPlayer.class, "actinium$reuseGameModePlayerInfo");
        assertRedirectsMatch(MixinPlayerInfoRevision.class, NetHandlerPlayClient.class, "actinium$trackPlayerInfoReplacement");
        assertRedirectsMatch(MixinPlayerInfoRevision.class, NetHandlerPlayClient.class, "actinium$trackPlayerInfoRemoval");
        method(read(AbstractClientPlayer.class), "getPlayerInfo()Lnet/minecraft/client/network/NetworkPlayerInfo;");
        method(read(NetHandlerPlayClient.class), "cleanup()V");
    }

    @Test
    void translationInvalidationMatchesBothLanguageMutationEntrypoints() throws Exception {
        final ClassNode language = read(LanguageMap.class);
        method(language, "replaceWith(Ljava/util/Map;)V");
        method(language, "inject(Lnet/minecraft/util/text/translation/LanguageMap;Ljava/io/InputStream;)V");
        final ClassNode mixin = read(MixinEntityNameLanguage.class);
        final AnnotationNode replace = annotation(handler(mixin, "actinium$invalidateReplacedNames"), "Inject");
        final AnnotationNode inject = annotation(handler(mixin, "actinium$invalidateInjectedNames"), "Inject");
        assertEquals(List.of("replaceWith"), value(replace, "method"));
        assertEquals(List.of("inject(Lnet/minecraft/util/text/translation/LanguageMap;Ljava/io/InputStream;)V"), value(inject, "method"));
    }

    private static void assertRedirectsMatch(Class<?> mixinType, Class<?> targetType, String handlerName) throws Exception {
        final AnnotationNode redirect = annotation(handler(read(mixinType), handlerName), "Redirect");
        final AnnotationNode at = (AnnotationNode) value(redirect, "at");
        final String target = (String) value(at, "target");
        final ClassNode targetClass = read(targetType);
        for (Object selector : (List<?>) value(redirect, "method")) {
            final MethodNode selected = method(targetClass, (String) selector);
            long matching = 0;
            for (var instruction : selected.instructions) {
                if (instruction instanceof MethodInsnNode call
                    && target.equals("L" + call.owner + ";" + call.name + call.desc)) matching++;
            }
            assertEquals(1, matching, targetType.getSimpleName() + "." + selector + " must contain the redirected call once");
        }
    }

    private static long calls(MethodNode method, String name, String descriptor) {
        long count = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.name.equals(name) && call.desc.equals(descriptor)) count++;
        }
        return count;
    }

    private static MethodNode handler(ClassNode node, String name) {
        return method(node, name);
    }

    private static MethodNode method(ClassNode node, String selector) {
        for (MethodNode method : node.methods) {
            if (selector.equals(method.name) || selector.equals(method.name + method.desc)) return method;
        }
        throw new AssertionError(node.name + " has no method " + selector);
    }

    private static AnnotationNode annotation(MethodNode method, String simpleName) {
        for (List<AnnotationNode> annotations : List.of(
            method.visibleAnnotations == null ? List.<AnnotationNode>of() : method.visibleAnnotations,
            method.invisibleAnnotations == null ? List.<AnnotationNode>of() : method.invisibleAnnotations)) {
            for (AnnotationNode annotation : annotations) {
                if (annotation.desc.equals("Lorg/spongepowered/asm/mixin/injection/" + simpleName + ";")) return annotation;
            }
        }
        throw new AssertionError(method.name + " has no " + simpleName);
    }

    private static Object value(AnnotationNode annotation, String key) {
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) return annotation.values.get(i + 1);
        }
        throw new AssertionError(annotation.desc + " has no " + key);
    }

    private static ClassNode read(Class<?> type) throws Exception {
        final String resource = type.getName().replace('.', '/') + ".class";
        try (InputStream stream = type.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(stream, resource);
            final ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
