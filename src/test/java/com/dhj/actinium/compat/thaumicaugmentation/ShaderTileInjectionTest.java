package com.dhj.actinium.compat.thaumicaugmentation;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.selectors.ElementNode;
import org.spongepowered.asm.mixin.injection.selectors.TargetSelector;
import org.spongepowered.asm.util.Annotations;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertSame;

class ShaderTileInjectionTest {
    @Test
    void selectsOnlyTheQueueWhenShaderTypeMovesToTheApi() throws IOException {
        var mixin = new ClassNode();
        try (var bytes = getClass().getResourceAsStream(
            "/com/dhj/actinium/mixin/mod/thaumicaugmentation/MixinRenderEventHandler.class")) {
            new ClassReader(bytes).accept(mixin, ClassReader.SKIP_CODE);
        }
        var injection = mixin.methods.stream()
            .map(method -> Annotations.getVisible(method, Inject.class))
            .filter(Objects::nonNull).findFirst().orElseThrow();
        List<String> methods = Annotations.getValue(injection, "method");
        var selectors = TargetSelector.parse(methods, null);

        // TA 2.1.13 and 2.1.14 use common.util. Upstream c878f8c moved just the first argument.
        for (String location : List.of("common", "api")) {
            var handler = new ClassNode();
            handler.name = "thecodex6824/thaumicaugmentation/client/event/RenderEventHandler";
            var queue = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onRenderShaderTile",
                "(Lthecodex6824/thaumicaugmentation/" + location + "/util/ShaderType;"
                    + "Lthecodex6824/thaumicaugmentation/common/util/IShaderRenderingCallback;)V", null, null);
            handler.methods.add(new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onRenderEntities", "(I)V", null, null));
            handler.methods.add(queue);
            var result = TargetSelector.run(selectors, ElementNode.methodList(handler));
            assertSame(queue, result.getSingleResult(true), location);
        }
    }
}
