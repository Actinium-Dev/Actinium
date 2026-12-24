package com.dhj.actinium.loading.fml.transformers;

import com.dhj.actinium.render.model.VanillaModelAnimationTargets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelAnimationReuseTransformerTest {
    private static final String MODEL_PACKAGE = "net.minecraft.client.model.";
    private static final String HOOK_PACKAGE = "com.dhj.actinium.render.model.";
    private static final String HOOK = "com/dhj/actinium/render/model/PreparedModelAnimation";
    private final ModelAnimationReuseTransformer transformer = new ModelAnimationReuseTransformer(() -> false);

    @Test
    void executesTransformedModelsWithPreparedNestedAndExceptionalDraws(@TempDir Path directory) throws Exception {
        for (String helper : List.of("PreparedModelAnimation", "PreparedModelAnimation$Eligibility",
            "PreparedModelAnimation$Scope", "VanillaModelAnimationTargets")) {
            writeClass(directory, HOOK_PACKAGE + helper, resource(HOOK_PACKAGE + helper));
        }
        final List<Path> sources = new ArrayList<>();
        sources.add(source(directory, "net.minecraft.entity.Entity", """
            package net.minecraft.entity;
            public class Entity {}
            """));
        sources.add(source(directory, MODEL_PACKAGE + "ModelBase", """
            package net.minecraft.client.model;
            import net.minecraft.entity.Entity;
            public class ModelBase {
                public int calls;
                public void setRotationAngles(float a,float b,float c,float d,float e,float f,Entity entity) { calls++; }
                public void render(Entity entity,float a,float b,float c,float d,float e,float f) {}
            }
            """));
        for (String name : List.of("ModelCreeper", "ModelQuadruped")) {
            sources.add(source(directory, MODEL_PACKAGE + name, """
                package net.minecraft.client.model;
                import net.minecraft.entity.Entity;
                public class %s extends ModelBase {
                    @Override public void render(Entity entity,float a,float b,float c,float d,float e,float f) {
                        this.setRotationAngles(a,b,c,d,e,f,entity);
                    }
                }
                """.formatted(name)));
        }
        sources.add(source(directory, MODEL_PACKAGE + "ModelCow", """
            package net.minecraft.client.model;
            import net.minecraft.entity.Entity;
            public class ModelCow extends ModelQuadruped {
                @Override public void setRotationAngles(float a,float b,float c,float d,float e,float f,Entity entity) {
                    calls += 2;
                }
            }
            """));
        sources.add(source(directory, "fixture.CustomModel", """
            package fixture;
            import net.minecraft.client.model.ModelCreeper;
            public class CustomModel extends ModelCreeper {}
            """));
        sources.add(source(directory, "fixture.AnimationProbe", PROBE));
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            assertTrue(compiler.getTask(null, files, null,
                List.of("--release", "21", "-classpath", directory.toString(), "-d", directory.toString()),
                null, files.getJavaFileObjectsFromPaths(sources)).call());
        }
        for (String name : List.of("ModelCreeper", "ModelQuadruped")) {
            final String className = MODEL_PACKAGE + name;
            final byte[] original = Files.readAllBytes(classFile(directory, className));
            final byte[] explicit = transformer.transform(original);
            assertArrayEquals(explicit, transformer.transform(className, className, original));
            assertSame(explicit, transformer.transform(explicit));
            writeClass(directory, className, explicit);
        }

        final Path output = directory.resolve("output.log");
        final Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
            "-cp", directory.toString(), "fixture.AnimationProbe").directory(directory.toFile())
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            final boolean finished = process.waitFor(30, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            final String diagnostics = Files.readString(output, StandardCharsets.UTF_8);
            assertTrue(finished, diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    @Test
    void transformsActualVanillaRenderCallsWithMcpAndSrgNames() throws IOException {
        for (String name : List.of("ModelCreeper", "ModelBiped", "ModelQuadruped", "ModelWither")) {
            final byte[] original = resource(MODEL_PACKAGE + name);
            final int initialCalls = angleCalls(original, false);
            assertTrue(initialCalls > 0, name);
            final byte[] transformed = transformer.transform(original);
            assertEquals(0, angleCalls(transformed, false), name);
            assertEquals(initialCalls, angleCalls(transformed, true), name);

            final ClassNode srg = read(original);
            for (MethodNode method : srg.methods) {
                if (method.name.equals("render")) method.name = "func_78088_a";
                for (var instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call && call.name.equals("setRotationAngles")) {
                        call.name = "func_78087_a";
                    }
                }
            }
            final ClassWriter writer = new ClassWriter(0);
            srg.accept(writer);
            final byte[] transformedSrg = transformer.transform(writer.toByteArray());
            assertEquals(0, angleCalls(transformedSrg, false), name);
            assertEquals(initialCalls, angleCalls(transformedSrg, true), name);
        }
    }

    @Test
    void preservesAquaAcrobaticsRedirectTargetInBothTransformerEntrypoints() throws IOException {
        final ModelAnimationReuseTransformer compatibleTransformer = new ModelAnimationReuseTransformer(() -> true);
        final String modelBiped = MODEL_PACKAGE + "ModelBiped";
        final byte[] original = resource(modelBiped);
        assertArrayEquals(original, compatibleTransformer.transform(original));
        assertArrayEquals(original, compatibleTransformer.transform("ModelBiped", modelBiped, original));

        final byte[] creeper = resource(MODEL_PACKAGE + "ModelCreeper");
        assertEquals(angleCalls(creeper, false), angleCalls(compatibleTransformer.transform(creeper), true));
    }

    @Test
    void ignoresAddonClassNamesAndModelsWithoutRepeatedCalls() throws IOException {
        final byte[] original = resource(MODEL_PACKAGE + "ModelCreeper");
        assertSame(original, transformer.transform("example.ModelCustom", "example.ModelCustom", original));
        final byte[] horse = resource(MODEL_PACKAGE + "ModelHorse");
        assertSame(horse, transformer.transform(horse));
        assertTrue(VanillaModelAnimationTargets.contains(MODEL_PACKAGE + "ModelZombie"));
        assertFalse(VanillaModelAnimationTargets.contains("example.CustomModel"));
    }

    private static int angleCalls(byte[] bytes, boolean transformed) {
        int count = 0;
        for (MethodNode method : read(bytes).methods) {
            if (!method.name.equals("render") && !method.name.equals("func_78088_a")) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && (transformed
                    ? HOOK.equals(call.owner) && call.name.equals("apply")
                    : call.name.equals("setRotationAngles") || call.name.equals("func_78087_a"))) count++;
            }
        }
        return count;
    }

    private static ClassNode read(byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = ModelAnimationReuseTransformerTest.class.getClassLoader()
            .getResourceAsStream(name.replace('.', '/') + ".class")) {
            assertNotNull(input, name);
            return input.readAllBytes();
        }
    }

    private static Path source(Path directory, String name, String content) throws IOException {
        final Path path = directory.resolve(name.replace('.', '/') + ".java");
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
        return path;
    }

    private static Path classFile(Path directory, String name) {
        return directory.resolve(name.replace('.', '/') + ".class");
    }

    private static void writeClass(Path directory, String name, byte[] bytes) throws IOException {
        final Path path = classFile(directory, name);
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static final String PROBE = """
        package fixture;
        import com.dhj.actinium.render.model.PreparedModelAnimation;
        import net.minecraft.client.model.ModelBase;
        import net.minecraft.client.model.ModelCow;
        import net.minecraft.client.model.ModelCreeper;
        import net.minecraft.entity.Entity;
        public class AnimationProbe {
            private static final Entity ENTITY = new Entity();
            private static void equal(int expected, int actual) {
                if (expected != actual) throw new AssertionError(expected + " != " + actual);
            }
            private static void prepare(ModelBase model) {
                PreparedModelAnimation.prepare(model,1,2,3,4,5,6,ENTITY);
            }
            private static void render(ModelBase model) { model.render(ENTITY,1,2,3,4,5,6); }
            public static void main(String[] args) {
                ModelCreeper model = new ModelCreeper();
                render(model);
                equal(1, model.calls);
                prepare(model);
                PreparedModelAnimation.begin(model,ENTITY);
                try { render(model); equal(2,model.calls); render(model); equal(3,model.calls); }
                finally { PreparedModelAnimation.end(); }
                render(model);
                equal(4,model.calls);

                ModelCow cow = new ModelCow();
                prepare(cow);
                PreparedModelAnimation.begin(cow,ENTITY);
                try { render(cow); equal(2,cow.calls); }
                finally { PreparedModelAnimation.end(); }
                CustomModel custom = new CustomModel();
                prepare(custom);
                PreparedModelAnimation.begin(custom,ENTITY);
                try { render(custom); equal(2,custom.calls); }
                finally { PreparedModelAnimation.end(); }

                for (int changed = 0; changed < 7; changed++) {
                    model = new ModelCreeper();
                    prepare(model);
                    PreparedModelAnimation.begin(model,ENTITY);
                    try {
                        float[] values = {1,2,3,4,5,6};
                        if (changed < 6) values[changed] += 1;
                        model.render(changed == 6 ? new Entity() : ENTITY,
                            values[0],values[1],values[2],values[3],values[4],values[5]);
                        equal(2,model.calls);
                        render(model);
                        equal(3,model.calls);
                    } finally { PreparedModelAnimation.end(); }
                }

                model = new ModelCreeper();
                prepare(model);
                PreparedModelAnimation.begin(model,ENTITY);
                try {
                    cow = new ModelCow();
                    prepare(cow);
                    PreparedModelAnimation.begin(cow,ENTITY);
                    try { render(cow); equal(2,cow.calls); }
                    finally { PreparedModelAnimation.end(); }
                    render(model);
                    equal(1,model.calls);
                } finally { PreparedModelAnimation.end(); }

                model = new ModelCreeper();
                prepare(model);
                PreparedModelAnimation.begin(model,ENTITY);
                try {
                    prepare(model);
                    PreparedModelAnimation.begin(model,ENTITY);
                    try { render(model); equal(2,model.calls); }
                    finally { PreparedModelAnimation.end(); }
                    render(model);
                    equal(3,model.calls);
                } finally { PreparedModelAnimation.end(); }

                model = new ModelCreeper();
                prepare(model);
                PreparedModelAnimation.begin(model,ENTITY);
                boolean caught = false;
                try { throw new IllegalArgumentException(); }
                catch (IllegalArgumentException expected) { caught = true; }
                finally { PreparedModelAnimation.end(); }
                if (!caught) throw new AssertionError("Expected render failure");
                render(model);
                equal(2,model.calls);

                prepare(model);
                PreparedModelAnimation.clearPrepared();
                PreparedModelAnimation.begin(model,ENTITY);
                try { render(model); equal(4,model.calls); }
                finally { PreparedModelAnimation.end(); }

                prepare(model);
                cow = new ModelCow();
                PreparedModelAnimation.begin(cow,ENTITY);
                try { render(cow); equal(2,cow.calls); }
                finally { PreparedModelAnimation.end(); }
                PreparedModelAnimation.begin(model,ENTITY);
                try { render(model); equal(6,model.calls); }
                finally { PreparedModelAnimation.end(); }

                ModelCreeper[] nested = new ModelCreeper[20];
                try {
                    for (int i=0; i<nested.length; i++) {
                        nested[i] = new ModelCreeper();
                        prepare(nested[i]);
                        PreparedModelAnimation.begin(nested[i],ENTITY);
                    }
                    for (int i=nested.length-1; i>=0; i--) {
                        render(nested[i]);
                        equal(1,nested[i].calls);
                        PreparedModelAnimation.end();
                    }
                } finally { PreparedModelAnimation.clearPrepared(); }
            }
        }
        """;
}
