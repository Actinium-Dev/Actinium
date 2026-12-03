package com.dhj.actinium.render.entity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityRendererSelectionTest {
    private static final String MANAGER = "net.minecraft.client.renderer.entity.RenderManager";
    private static final String CALLS = "com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls";

    @Test
    void executesOriginalManagerMethodsWithSelectedRenderersAndPrimitiveWrappers(@TempDir Path directory)
        throws Exception {
        for (String name : List.of(EntityRendererSelection.class.getName(), EntityRendererSelectionImpl.class.getName(),
            EntityRendererList.class.getName(), EntityRendererListImpl.class.getName(),
            "com.dhj.actinium.mixinterface.features.iris.RenderManagerRendererAccess")) {
            writeClass(directory, name, resource(name));
        }
        final ClassNode calls = readClass(CALLS);
        calls.methods.removeIf(method -> !Set.of("<init>", "renderStatic",
            "renderManagerMultipass").contains(method.name));
        calls.innerClasses.clear();
        calls.nestMembers = null;
        writeClass(directory, CALLS, bytecode(calls));

        final List<Path> sources = new ArrayList<>();
        sources.add(source(directory, "net.minecraft.entity.Entity", ENTITY));
        sources.add(source(directory, "net.minecraft.client.renderer.entity.Render", RENDERER));
        sources.add(source(directory, MANAGER, MANAGER_FIXTURE));
        sources.add(source(directory, "fixture.OriginalRenderManager", """
            package fixture;
            import net.minecraft.client.renderer.entity.RenderManager;
            public class OriginalRenderManager extends RenderManager {}
            """));
        sources.add(source(directory, "net.minecraft.client.entity.AbstractClientPlayer", """
            package net.minecraft.client.entity;
            import net.minecraft.entity.Entity;
            public class AbstractClientPlayer extends Entity {
                public String skin = "default";
                public int skinQueries;
                public String getSkinType() { skinQueries++; return skin; }
            }
            """));
        sources.add(source(directory, "net.minecraft.client.renderer.entity.RenderPlayer", """
            package net.minecraft.client.renderer.entity;
            import net.minecraft.entity.Entity;
            public class RenderPlayer extends Render<Entity> {
                public RenderPlayer(String name) { super(name); }
            }
            """));
        sources.add(source(directory, "net.minecraft.client.renderer.culling.ICamera", """
            package net.minecraft.client.renderer.culling;
            public interface ICamera {}
            """));
        sources.add(source(directory, "net.minecraft.client.renderer.texture.TextureManager", """
            package net.minecraft.client.renderer.texture;
            public class TextureManager {}
            """));
        sources.add(source(directory, "net.minecraft.client.renderer.GlStateManager", """
            package net.minecraft.client.renderer;
            public final class GlStateManager {
                public static int colorCalls;
                public static void color(float r, float g, float b, float a) {
                    if (r != 1 || g != 1 || b != 1 || a != 1) throw new AssertionError("white color");
                    colorCalls++;
                }
            }
            """));
        sources.add(source(directory, "net.minecraft.client.renderer.OpenGlHelper", """
            package net.minecraft.client.renderer;
            public final class OpenGlHelper {
                public static int lightmapTexUnit = 3;
                public static int calls;
                public static float low, high;
                public static void setLightmapTextureCoords(int unit, float x, float y) {
                    if (unit != lightmapTexUnit) throw new AssertionError("lightmap unit");
                    calls++; low = x; high = y;
                }
            }
            """));
        sources.add(source(directory, "net.minecraft.client.Minecraft", """
            package net.minecraft.client;
            public final class Minecraft {
                private static final Minecraft INSTANCE = new Minecraft();
                public static Minecraft getMinecraft() { return INSTANCE; }
                public boolean isReducedDebug() { return false; }
            }
            """));
        sources.add(source(directory, "net.minecraft.crash.CrashReport", """
            package net.minecraft.crash;
            import java.util.HashMap;
            import java.util.Map;
            public class CrashReport {
                public final Throwable cause;
                public final String message;
                public final Map<String, Object> details = new HashMap<>();
                private CrashReport(Throwable cause, String message) { this.cause = cause; this.message = message; }
                public static CrashReport makeCrashReport(Throwable cause, String message) {
                    return new CrashReport(cause, message);
                }
                public CrashReportCategory makeCategory(String name) { return new CrashReportCategory(details); }
            }
            """));
        sources.add(source(directory, "net.minecraft.crash.CrashReportCategory", """
            package net.minecraft.crash;
            import java.util.Map;
            public class CrashReportCategory {
                private final Map<String, Object> details;
                public CrashReportCategory(Map<String, Object> details) { this.details = details; }
                public void addCrashSection(String name, Object value) { details.put(name, value); }
                public static String getCoordinateInfo(double x, double y, double z) { return x + "," + y + "," + z; }
            }
            """));
        sources.add(source(directory, "net.minecraft.util.ReportedException", """
            package net.minecraft.util;
            import net.minecraft.crash.CrashReport;
            public class ReportedException extends RuntimeException {
                public final CrashReport report;
                public ReportedException(CrashReport report) { super(report.message, report.cause); this.report = report; }
            }
            """));
        sources.add(source(directory, EntityLighting.class.getName(), """
            package com.dhj.actinium.render.entity;
            import net.minecraft.entity.Entity;
            public interface EntityLighting {
                EntityLighting INSTANCE = new Scope();
                static EntityLighting current() { return INSTANCE; }
                int begin(Entity entity);
                void end(int scope);
                int depth();
                final class Scope implements EntityLighting {
                    private int depth;
                    public int begin(Entity entity) { return depth++; }
                    public void end(int scope) {
                        if (scope != depth - 1) throw new AssertionError("light nesting");
                        depth = scope;
                    }
                    public int depth() { return depth; }
                }
            }
            """));
        sources.add(source(directory, "fixture.EntityRendererProbe", PROBE));
        final var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            assertTrue(compiler.getTask(null, files, null,
                List.of("-cp", directory.toString(), "-d", directory.toString()), null,
                files.getJavaFileObjectsFromPaths(sources)).call());
        }
        final Path managerPath = directory.resolve(MANAGER.replace('.', '/') + ".class");
        final ClassNode manager = new ClassNode();
        new ClassReader(Files.readAllBytes(managerPath)).accept(manager, 0);
        final ClassNode original = readClass(MANAGER);
        final Set<String> methods = Set.of("shouldRender", "isRenderMultipass", "renderEntityStatic", "renderEntity",
            "renderMultipass", "setRenderPosition", "getEntityClassRenderObject", "getEntityRenderObject");
        manager.methods.removeIf(method -> method.name.equals("lookup")
            || methods.contains(method.name) && !method.name.equals("getEntityRenderObject"));
        final Path baselinePath = directory.resolve("fixture/OriginalRenderManager.class");
        final ClassNode baseline = new ClassNode();
        new ClassReader(Files.readAllBytes(baselinePath)).accept(baseline, 0);
        for (MethodNode method : readClass(MANAGER).methods) {
            if (!Set.of("shouldRender", "isRenderMultipass", "renderEntityStatic", "renderEntity", "renderMultipass")
                .contains(method.name)) continue;
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FrameNode frame && frame.local != null) {
                    for (int i = 0; i < frame.local.size(); i++) {
                        if (manager.name.equals(frame.local.get(i))) frame.local.set(i, baseline.name);
                    }
                }
            }
            baseline.methods.add(method);
        }
        Files.write(baselinePath, bytecode(baseline));
        for (MethodNode method : original.methods) {
            if (!methods.contains(method.name)) continue;
            if (method.name.equals("getEntityRenderObject")) method.name = "lookup";
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.name.equals("getEntityRenderObject")
                    && call.owner.equals(manager.name)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.name = "actinium$useSelectedRenderer";
                    call.desc = "(L" + manager.name + ";Lnet/minecraft/entity/Entity;)Lnet/minecraft/client/renderer/entity/Render;";
                }
            }
            manager.methods.add(method);
        }
        final ClassNode mixin = readClass("com.dhj.actinium.mixin.features.iris.RenderManagerIrisMixin");
        final MethodNode redirect = mixin.methods.stream()
            .filter(method -> method.name.equals("actinium$useSelectedRenderer")).findFirst().orElseThrow();
        redirect.access = Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
        for (AbstractInsnNode instruction : redirect.instructions) {
            if (instruction instanceof FieldInsnNode field && field.owner.equals(mixin.name)) field.owner = manager.name;
            if (instruction instanceof VarInsnNode local && local.var > 0) local.var--;
        }
        manager.methods.add(redirect);
        Files.write(managerPath, bytecode(manager));

        final Path output = directory.resolve("renderer-selection.log");
        final Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
            "-cp", directory.toString(), "fixture.EntityRendererProbe").directory(directory.toFile())
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            final boolean finished = process.waitFor(30, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            final String diagnostics = Files.readString(output, StandardCharsets.UTF_8);
            assertTrue(finished, diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
            System.out.print(diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    private static ClassNode readClass(String name) throws IOException {
        final ClassNode node = new ClassNode();
        new ClassReader(resource(name)).accept(node, 0);
        return node;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = EntityRendererSelectionTest.class.getClassLoader()
            .getResourceAsStream(name.replace('.', '/') + ".class")) {
            assertNotNull(input, name);
            return input.readAllBytes();
        }
    }

    private static byte[] bytecode(ClassNode node) {
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void writeClass(Path directory, String name, byte[] bytes) throws IOException {
        final Path path = directory.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static Path source(Path directory, String name, String body) throws IOException {
        final Path path = directory.resolve(name.replace('.', '/') + ".java");
        Files.createDirectories(path.getParent());
        Files.writeString(path, body, StandardCharsets.UTF_8);
        return path;
    }

    private static final String ENTITY = """
        package net.minecraft.entity;
        import net.minecraft.crash.CrashReportCategory;
        public class Entity {
            public int ticksExisted;
            public double lastTickPosX, lastTickPosY, lastTickPosZ, posX = 8, posY = 12, posZ = 16;
            public float prevRotationYaw = 20, rotationYaw = 60;
            public boolean burning, invisible;
            public int lights, flags;
            public Runnable onLight;
            public int getBrightnessForRender() { lights++; if (onLight != null) onLight.run(); return 0xA00090; }
            public boolean isBurning() { flags++; return burning; }
            public boolean isInvisible() { return invisible; }
            public void addEntityCrashInfo(CrashReportCategory category) { category.addCrashSection("Entity", this); }
        }
        """;

    private static final String RENDERER = """
        package net.minecraft.client.renderer.entity;
        import java.util.ArrayList;
        import java.util.List;
        import net.minecraft.client.renderer.culling.ICamera;
        import net.minecraft.entity.Entity;
        public class Render<T extends Entity> {
            public final String name;
            public final List<String> trace = new ArrayList<>();
            public boolean recording = true;
            public long calls;
            public boolean visible = true, multipass = true, outlines;
            public boolean failModel, failEffects, failVisibility, failMultipass;
            public Runnable model;
            public Render(String name) { this.name = name; }
            public boolean shouldRender(T entity, ICamera camera, double x, double y, double z) {
                calls++;
                if (recording) trace.add("visible:" + x + ":" + y + ":" + z);
                if (failVisibility) throw new IllegalArgumentException("visibility");
                return visible;
            }
            public boolean isMultipass() { calls++; if (recording) trace.add("isMultipass"); return multipass; }
            public void setRenderOutlines(boolean value) { outlines = value; if (recording) trace.add("outlines:" + value); }
            public void doRender(T entity, double x, double y, double z, float yaw, float partialTicks) {
                calls++;
                if (recording) trace.add("model:" + x + ":" + y + ":" + z + ":" + yaw + ":" + partialTicks);
                if (model != null) model.run();
                if (failModel) throw new IllegalArgumentException("model");
            }
            public void doRenderShadowAndFire(T entity, double x, double y, double z, float yaw, float partialTicks) {
                calls++;
                if (recording) trace.add("effects");
                if (failEffects) throw new IllegalArgumentException("effects");
            }
            public void renderMultipass(T entity, double x, double y, double z, float yaw, float partialTicks) {
                calls++;
                if (recording) trace.add("multipass:" + x + ":" + y + ":" + z + ":" + yaw + ":" + partialTicks);
                if (failMultipass) throw new IllegalArgumentException("multipass");
            }
        }
        """;

    private static final String MANAGER_FIXTURE = """
        package net.minecraft.client.renderer.entity;
        import java.util.HashMap;
        import java.util.Map;
        import com.dhj.actinium.mixinterface.features.iris.RenderManagerRendererAccess;
        import com.dhj.actinium.render.entity.EntityRendererSelection;
        import net.minecraft.client.renderer.culling.ICamera;
        import net.minecraft.client.renderer.texture.TextureManager;
        import net.minecraft.entity.Entity;
        public class RenderManager implements RenderManagerRendererAccess {
            public final Map<Class<? extends Entity>, Render<? extends Entity>> entityRenderMap = new HashMap<>();
            public final Map<String, RenderPlayer> skinMap = new HashMap<>();
            public final RenderPlayer playerRenderer = new RenderPlayer("default");
            public final EntityRendererSelection actinium$rendererSelection = EntityRendererSelection.create();
            public TextureManager renderEngine = new TextureManager();
            public boolean renderOutlines, debugBoundingBox;
            public double renderPosX, renderPosY, renderPosZ;
            public int lookups, bounds;
            public RenderManager() { skinMap.put("default", playerRenderer); skinMap.put("slim", new RenderPlayer("slim")); }
            public EntityRendererSelection actinium$rendererSelection() { return actinium$rendererSelection; }
            public boolean actinium$isRenderingOutlines() { return renderOutlines; }
            public <T extends Entity> Render<T> getEntityRenderObject(Entity entity) { lookups++; return lookup(entity); }
            private <T extends Entity> Render<T> lookup(Entity entity) { throw new AssertionError("original lookup"); }
            public boolean shouldRender(Entity entity, ICamera camera, double x, double y, double z) { return false; }
            public boolean isRenderMultipass(Entity entity) { return false; }
            public void renderEntityStatic(Entity entity, float partialTicks, boolean fancy) {}
            public void renderMultipass(Entity entity, float partialTicks) {}
            public void renderEntity(Entity entity, double x, double y, double z, float yaw, float partialTicks, boolean fancy) {}
            public void renderDebugBoundingBox(Entity entity, double x, double y, double z, float yaw, float partialTicks) { bounds++; }
            public void setRenderPosition(double x, double y, double z) {}
        }
        """;

    private static final String PROBE = """
        package fixture;
        import com.sun.management.ThreadMXBean;
        import java.lang.management.ManagementFactory;
        import java.util.ArrayList;
        import java.util.List;
        import com.dhj.actinium.render.entity.EntityLighting;
        import com.dhj.actinium.render.entity.EntityRendererList;
        import com.dhj.actinium.render.entity.EntityRendererSelection;
        import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
        import net.minecraft.client.entity.AbstractClientPlayer;
        import net.minecraft.client.renderer.OpenGlHelper;
        import net.minecraft.client.renderer.entity.Render;
        import net.minecraft.client.renderer.entity.RenderManager;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.ReportedException;
        public final class EntityRendererProbe {
            private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
            private static RenderManager manager(Render<Entity> renderer) {
                return manager(renderer, true);
            }
            private static RenderManager manager(Render<Entity> renderer, boolean selected) {
                RenderManager result = selected ? new RenderManager() : new OriginalRenderManager();
                result.entityRenderMap.put(Entity.class, renderer);
                result.setRenderPosition(1, 2, 3);
                return result;
            }
            private static List<String> visit(boolean selected, Entity entity) {
                Render<Entity> renderer = new Render<>("entity");
                RenderManager manager = manager(renderer, selected);
                manager.debugBoundingBox = true;
                if (selected) {
                    Render<Entity> resolved = manager.getEntityRenderObject(entity);
                    int scope = manager.actinium$rendererSelection.begin(entity, resolved);
                    try {
                        check(manager.shouldRender(entity, null, 1, 2, 3), "selected visibility");
                        EntityRenderCalls.renderStatic(manager, entity, 0.25F, false);
                        check(manager.isRenderMultipass(entity), "selected multipass predicate");
                    } finally { manager.actinium$rendererSelection.end(scope); }
                    EntityRenderCalls.renderManagerMultipass(manager, resolved, entity, 0.25F);
                    manager.renderOutlines = true;
                    EntityRenderCalls.renderStatic(manager, resolved, entity, 0.25F, false);
                    check(manager.lookups == 1, "one lookup for the complete entity visit");
                } else {
                    check(manager.shouldRender(entity, null, 1, 2, 3), "original visibility");
                    manager.renderEntityStatic(entity, 0.25F, false);
                    check(manager.isRenderMultipass(entity), "original multipass predicate");
                    manager.renderMultipass(entity, 0.25F);
                    manager.renderOutlines = true;
                    manager.renderEntityStatic(entity, 0.25F, false);
                    check(manager.lookups == 5, "original manager lookup count");
                }
                check(manager.bounds == 2, "main and outline hitboxes");
                check(entity.lights == 3 && entity.flags == 3, "unchanged brightness and burning queries");
                check(EntityLighting.current().depth() == 0, "balanced light scopes");
                return renderer.trace;
            }
            private static void originalBehavior() {
                for (int age : new int[]{0, 10}) {
                    for (boolean burning : new boolean[]{false, true}) {
                        Entity original = new Entity(), selected = new Entity();
                        original.ticksExisted = selected.ticksExisted = age;
                        original.burning = selected.burning = burning;
                        original.lastTickPosX = selected.lastTickPosX = 4;
                        check(visit(false, original).equals(visit(true, selected)), "original draw order and arguments");
                        check(original.lastTickPosX == selected.lastTickPosX, "new entity interpolation initialization");
                        check(OpenGlHelper.low == (burning ? 240 : 144), "burning or ordinary packed light low");
                        check(OpenGlHelper.high == (burning ? 240 : 160), "burning or ordinary packed light high");
                    }
                }
            }
            private static void nestingAndFailures() {
                Entity parent = new Entity(), child = new Entity();
                Render<Entity> outer = new Render<>("outer"), nested = new Render<>("nested"), replacement = new Render<>("replacement");
                RenderManager manager = manager(outer);
                Render<Entity> selected = manager.getEntityRenderObject(parent);
                parent.onLight = () -> {
                    manager.entityRenderMap.put(Entity.class, nested);
                    manager.renderEntity(child, 1, 2, 3, 4, 0.5F, false);
                    EntityRenderCalls.renderStatic(manager, nested, child, 0.5F, false);
                    manager.entityRenderMap.put(Entity.class, replacement);
                };
                EntityRenderCalls.renderStatic(manager, selected, parent, 0.25F, false);
                check(outer.trace.contains("effects") && nested.trace.size() == 6, "nested direct and typed renderer selection");
                check(replacement.trace.isEmpty(), "parent renderer survives nested preparation");
                check(manager.getEntityRenderObject(parent) == replacement, "dynamic registration on the next visit");
                parent.onLight = null;
                outer.model = () -> {
                    nested.failModel = true;
                    try { EntityRenderCalls.renderStatic(manager, nested, child, 0.5F, false); throw new AssertionError("expected nested failure"); }
                    catch (ReportedException expected) { check(expected.report.details.get("Assigned renderer") == nested, "nested assigned renderer"); }
                    check(manager.actinium$rendererSelection.resolve(manager, parent) == outer, "failed child restores parent selection");
                };
                EntityRenderCalls.renderStatic(manager, outer, parent, 0.25F, false);
                outer.model = null;
                for (String failure : List.of("visibility", "model", "effects", "multipass")) {
                    outer.failVisibility = failure.equals("visibility");
                    outer.failModel = failure.equals("model");
                    outer.failEffects = failure.equals("effects");
                    outer.failMultipass = failure.equals("multipass");
                    try {
                        if (failure.equals("visibility")) {
                            int scope = manager.actinium$rendererSelection.begin(parent, outer);
                            try { manager.shouldRender(parent, null, 0, 0, 0); }
                            finally { manager.actinium$rendererSelection.end(scope); }
                        }
                        else if (failure.equals("multipass")) EntityRenderCalls.renderManagerMultipass(manager, outer, parent, 0.5F);
                        else EntityRenderCalls.renderStatic(manager, outer, parent, 0.5F, false);
                        throw new AssertionError("expected " + failure);
                    } catch (IllegalArgumentException expected) {
                        check(expected.getMessage().equals(failure), "direct visibility or multipass failure");
                    } catch (ReportedException expected) {
                        check(expected.report.details.get("Assigned renderer") == outer, "original crash details retain renderer");
                        check(expected.report.details.get("Entity") == parent, "original crash details retain entity");
                    }
                    check(manager.actinium$rendererSelection.resolve(manager, parent) == replacement, "failure releases selection");
                    check(EntityLighting.current().depth() == 0, "failure releases lighting");
                }
                int scope = manager.actinium$rendererSelection.begin(parent, null);
                try { check(!manager.shouldRender(parent, null, 0, 0, 0), "original null renderer visibility"); }
                finally { manager.actinium$rendererSelection.end(scope); }
            }
            private static void playersAndLists() {
                AbstractClientPlayer player = new AbstractClientPlayer();
                RenderManager manager = new RenderManager();
                Render<Entity> normal = manager.getEntityRenderObject(player);
                int scope = manager.actinium$rendererSelection.begin(player, normal);
                try {
                    manager.shouldRender(player, null, 0, 0, 0);
                    EntityRenderCalls.renderStatic(manager, player, 0.5F, false);
                    manager.isRenderMultipass(player);
                } finally { manager.actinium$rendererSelection.end(scope); }
                check(player.skinQueries == 1 && manager.lookups == 1, "player skin selected once");
                player.skin = "slim";
                check(manager.getEntityRenderObject(player) == manager.skinMap.get("slim"), "skin changes on the next visit");
                player.skin = "unregistered";
                check(manager.getEntityRenderObject(player) == manager.playerRenderer, "original default player renderer");
                EntityRendererList renderers = EntityRendererList.create();
                List<Entity> entities = new ArrayList<>();
                renderers.begin(entities);
                for (int i = 0; i < 40; i++) {
                    entities.add(new Entity());
                    renderers.add(new Render<>("renderer" + i));
                }
                entities.add(player);
                for (int i = 0; i < 40; i++) check(renderers.next(entities.get(i)).name.equals("renderer" + i), "parallel list order");
                check(renderers.next(player) == null, "externally added list entries use ordinary selection");
                renderers.clear();
                entities.clear();
                renderers.begin(entities);
                entities.add(player); renderers.add(normal);
                check(renderers.next(player) == normal, "reuse list storage after clear");
                EntityRendererSelection selection = EntityRendererSelection.create();
                int[] scopes = new int[12];
                for (int i = 0; i < scopes.length; i++) scopes[i] = selection.begin(player, normal);
                for (int i = scopes.length - 1; i >= 0; i--) selection.end(scopes[i]);
                check(selection.resolve(manager, player) == manager.playerRenderer, "grown scope stack releases selection");
            }
            private static void threeStages(RenderManager manager, Entity entity, boolean selected) {
                if (selected) {
                    Render<Entity> renderer = manager.getEntityRenderObject(entity);
                    int scope = manager.actinium$rendererSelection.begin(entity, renderer);
                    try {
                        if (manager.shouldRender(entity, null, 0, 0, 0)) {
                            EntityRenderCalls.renderStatic(manager, entity, 0.5F, false);
                            manager.isRenderMultipass(entity);
                        }
                    } finally { manager.actinium$rendererSelection.end(scope); }
                } else if (manager.shouldRender(entity, null, 0, 0, 0)) {
                    EntityRenderCalls.renderStatic(manager, entity, 0.5F, false);
                    manager.isRenderMultipass(entity);
                }
            }
            private static void completeVisitCosts() {
                ThreadMXBean allocations = (ThreadMXBean) ManagementFactory.getThreadMXBean();
                allocations.setThreadAllocatedMemoryEnabled(true);
                for (int round = 0; round < 4; round++) {
                    for (boolean selected : new boolean[]{(round & 1) != 0, (round & 1) == 0}) {
                        Render<Entity> renderer = new Render<>("cost");
                        renderer.recording = false;
                        RenderManager manager = manager(renderer, selected);
                        Entity entity = new Entity(); entity.ticksExisted = 10;
                        int warmupVisits = 20000;
                        for (int i = 0; i < warmupVisits; i++) threeStages(manager, entity, selected);
                        int lookups = manager.lookups;
                        long beforeBytes = allocations.getThreadAllocatedBytes(Thread.currentThread().threadId());
                        long start = System.nanoTime();
                        int visits = 100000;
                        for (int i = 0; i < visits; i++) threeStages(manager, entity, selected);
                        long nanos = System.nanoTime() - start;
                        long bytes = allocations.getThreadAllocatedBytes(Thread.currentThread().threadId()) - beforeBytes;
                        check(manager.lookups - lookups == visits * (selected ? 1 : 3), "measured actual lookup counts");
                        check(renderer.calls == (warmupVisits + visits) * 4L,
                            "all measured visibility, model, effects and multipass stages execute");
                        System.out.println("renderer_visit round=" + round + " selected=" + selected
                            + " ns/visit=" + (double) nanos / visits + " bytes/visit=" + (double) bytes / visits);
                    }
                }
            }
            public static void main(String[] arguments) {
                originalBehavior(); nestingAndFailures(); playersAndLists(); completeVisitCosts();
            }
        }
        """;
}
