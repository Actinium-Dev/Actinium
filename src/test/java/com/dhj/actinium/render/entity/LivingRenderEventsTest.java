package com.dhj.actinium.render.entity;

import com.dhj.actinium.loading.fml.transformers.LivingRenderEventsTransformer;
import com.dhj.actinium.mixinterface.features.events.EventBusAccess;
import com.google.common.base.Preconditions;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivingRenderEventsTest {
    @Test
    void preservesForgeDispatchAndTransformedRendererBehavior(@TempDir Path directory) throws Exception {
        writeClass(directory, EventBus.class.getName(), accessibleBus(resource(EventBus.class.getName())));
        for (String name : List.of(LivingRenderEvents.class.getName(), EventBusAccess.class.getName())) {
            writeClass(directory, name, resource(name));
        }
        final List<Path> sources = new ArrayList<>();
        sources.add(source(directory, "net.minecraft.entity.EntityLivingBase", """
            package net.minecraft.entity;
            public class EntityLivingBase {}
            """));
        sources.add(source(directory, LivingRenderEventsTransformer.TARGET, RENDERER));
        sources.add(source(directory, "fixture.LivingRenderEventsProbe", PROBE));
        final LinkedHashSet<String> entries = new LinkedHashSet<>();
        entries.add(directory.toString());
        for (Class<?> dependency : List.of(EventBus.class, Preconditions.class, LogManager.class)) {
            entries.add(Path.of(dependency.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        }
        final String classpath = String.join(File.pathSeparator, entries);
        final var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            assertTrue(compiler.getTask(null, files, null, List.of("-cp", classpath, "-d", directory.toString()),
                null, files.getJavaFileObjectsFromPaths(sources)).call());
        }
        final Path renderer = directory.resolve(LivingRenderEventsTransformer.TARGET.replace('.', '/') + ".class");
        Files.write(renderer, new LivingRenderEventsTransformer().transform(Files.readAllBytes(renderer)));
        for (String scenario : List.of("dispatch", "shutdown")) {
            final Path output = directory.resolve(scenario + ".log");
            final Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                "-cp", classpath, "fixture.LivingRenderEventsProbe", scenario).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            try {
                final boolean finished = process.waitFor(30, TimeUnit.SECONDS);
                if (!finished) process.destroyForcibly().waitFor();
                final String diagnostics = Files.readString(output, StandardCharsets.UTF_8);
                assertTrue(finished, scenario + ": " + diagnostics);
                assertEquals(0, process.exitValue(), scenario + ": " + diagnostics);
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
        }
    }

    private static byte[] accessibleBus(byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        node.interfaces.add(EventBusAccess.class.getName().replace('.', '/'));
        for (String field : List.of("busID", "shutdown")) {
            final String descriptor = field.equals("busID") ? "I" : "Z";
            final String name = field.equals("busID") ? "actinium$getBusId" : "actinium$isShutdown";
            final MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, name, "()" + descriptor, null, null);
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, field, descriptor));
            method.instructions.add(new InsnNode(Opcodes.IRETURN));
            node.methods.add(method);
        }
        final ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = LivingRenderEventsTest.class.getClassLoader()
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

    private static void writeClass(Path directory, String name, byte[] bytes) throws IOException {
        final Path path = directory.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static final String RENDERER = """
        package net.minecraft.client.renderer.entity;
        import java.util.ArrayList;
        import java.util.List;
        import net.minecraft.entity.EntityLivingBase;
        import net.minecraftforge.client.event.RenderLivingEvent;
        import net.minecraftforge.fml.common.eventhandler.EventBus;
        public class RenderLivingBase<T extends EntityLivingBase> {
            private final EventBus bus;
            public final List<String> trace = new ArrayList<>();
            public int renders;
            public int names;
            public RenderLivingBase(EventBus bus) { this.bus = bus; }
            public void doRender(T entity, double x, double y, double z, float yaw, float partialTicks) {
                if (bus.post(new RenderLivingEvent.Pre<>(entity, this, partialTicks, x, y, z))) return;
                renders++;
                trace.add("render");
                renderName(entity, x, y, z);
                bus.post(new RenderLivingEvent.Post<>(entity, this, partialTicks, x, y, z));
            }
            public void renderName(T entity, double x, double y, double z) {
                if (bus.post(new RenderLivingEvent.Specials.Pre<>(entity, this, x, y, z))) return;
                names++;
                trace.add("name");
                bus.post(new RenderLivingEvent.Specials.Post<>(entity, this, x, y, z));
            }
        }
        """;

    private static final String PROBE = """
        package fixture;
        import java.util.ArrayList;
        import java.util.List;
        import com.dhj.actinium.mixinterface.features.events.EventBusAccess;
        import com.dhj.actinium.render.entity.LivingRenderEvents;
        import net.minecraft.client.renderer.entity.RenderLivingBase;
        import net.minecraft.entity.EntityLivingBase;
        import net.minecraftforge.client.event.RenderLivingEvent;
        import net.minecraftforge.fml.common.eventhandler.Event;
        import net.minecraftforge.fml.common.eventhandler.EventBus;
        import net.minecraftforge.fml.common.eventhandler.EventCompatProbe;
        import net.minecraftforge.fml.common.eventhandler.EventPriority;
        import net.minecraftforge.fml.common.eventhandler.IEventExceptionHandler;
        import net.minecraftforge.fml.common.eventhandler.IEventListener;
        import net.minecraftforge.fml.common.eventhandler.ListenerList;
        public final class LivingRenderEventsProbe {
            private static int renderBoundaries;
            private record Frame(EntityLivingBase entity, RenderLivingBase<EntityLivingBase> renderer,
                                 float partialTicks, double x, double y, double z) {}
            private enum Kind {
                PRE, POST, SPECIALS_PRE, SPECIALS_POST;
                RenderLivingEvent<EntityLivingBase> event(Frame frame, boolean legacy) {
                    return switch (this) {
                        case PRE -> legacy
                            ? new RenderLivingEvent.Pre<>(frame.entity, frame.renderer, frame.x, frame.y, frame.z)
                            : new RenderLivingEvent.Pre<>(frame.entity, frame.renderer, frame.partialTicks, frame.x, frame.y, frame.z);
                        case POST -> legacy
                            ? new RenderLivingEvent.Post<>(frame.entity, frame.renderer, frame.x, frame.y, frame.z)
                            : new RenderLivingEvent.Post<>(frame.entity, frame.renderer, frame.partialTicks, frame.x, frame.y, frame.z);
                        case SPECIALS_PRE -> new RenderLivingEvent.Specials.Pre<>(frame.entity, frame.renderer, frame.x, frame.y, frame.z);
                        case SPECIALS_POST -> new RenderLivingEvent.Specials.Post<>(frame.entity, frame.renderer, frame.x, frame.y, frame.z);
                    };
                }
                boolean send(EventBus bus, Frame frame, boolean legacy) {
                    return switch (this) {
                        case PRE -> legacy
                            ? LivingRenderEvents.pre(bus, frame.entity, frame.renderer, frame.x, frame.y, frame.z)
                            : LivingRenderEvents.pre(bus, frame.entity, frame.renderer, frame.partialTicks, frame.x, frame.y, frame.z);
                        case POST -> legacy
                            ? LivingRenderEvents.post(bus, frame.entity, frame.renderer, frame.x, frame.y, frame.z)
                            : LivingRenderEvents.post(bus, frame.entity, frame.renderer, frame.partialTicks, frame.x, frame.y, frame.z);
                        case SPECIALS_PRE -> LivingRenderEvents.specialsPre(bus, frame.entity, frame.renderer, frame.x, frame.y, frame.z);
                        case SPECIALS_POST -> LivingRenderEvents.specialsPost(bus, frame.entity, frame.renderer, frame.x, frame.y, frame.z);
                    };
                }
            }
            private static final class SpyBus extends EventBus {
                final List<Event> posted = new ArrayList<>();
                SpyBus() {}
                SpyBus(IEventExceptionHandler handler) { super(handler); }
                @Override public boolean post(Event event) {
                    posted.add(event);
                    return super.post(event);
                }
            }
            private static void check(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            private static int id(EventBus bus) { return ((EventBusAccess) bus).actinium$getBusId(); }
            private static Frame frame(float partialTicks, double x, double y, double z) {
                return new Frame(new EntityLivingBase(), new RenderLivingBase<>(null), partialTicks, x, y, z);
            }
            private static void fields(Event actual, RenderLivingEvent<?> expected) {
                check(actual.getClass() == expected.getClass(), "event subtype");
                RenderLivingEvent<?> event = (RenderLivingEvent<?>) actual;
                check(event.getEntity() == expected.getEntity(), "entity identity");
                check(event.getRenderer() == expected.getRenderer(), "renderer identity");
                check(Float.compare(event.getPartialRenderTick(), expected.getPartialRenderTick()) == 0, "partial ticks");
                check(Double.compare(event.getX(), expected.getX()) == 0, "x coordinate");
                check(Double.compare(event.getY(), expected.getY()) == 0, "y coordinate");
                check(Double.compare(event.getZ(), expected.getZ()) == 0, "z coordinate");
            }
            private static void emptyAndDynamicListeners(Frame first, Frame second) {
                EventBus earlier = new EventBus();
                SpyBus bus = new SpyBus();
                check(id(earlier) != id(bus), "bus identities must come from actual constructors");
                for (Kind kind : Kind.values()) {
                    int posts = bus.posted.size();
                    int boundaries = renderBoundaries;
                    check(!kind.send(bus, first, false), "first empty post returns false");
                    check(renderBoundaries == boundaries, "empty events do not consume renderer state");
                    check(bus.posted.size() == posts + 1, "first empty call posts to establish its listener list");
                    fields(bus.posted.get(posts), kind.event(first, false));
                    check(!kind.send(bus, second, false), "warm empty call returns false");
                    check(bus.posted.size() == posts + 1, "warm empty call skips EventBus.post");
                    check(!kind.send(bus, second, true), "warm empty legacy call returns false");
                    check(bus.posted.size() == posts + 1, "legacy overload shares the empty path");
                    ListenerList list = kind.event(first, false).getListenerList();
                    List<Event> observed = new ArrayList<>();
                    IEventListener listener = event -> {
                        check(renderBoundaries == boundaries + observed.size() + 1, "renderer state is ready before listener dispatch");
                        check(!event.isCanceled(), "each event starts uncanceled");
                        check(event.getResult() == Event.Result.DEFAULT, "each event starts with the default result");
                        check(event.getPhase() == EventPriority.NORMAL, "dispatch preserves the Forge phase");
                        observed.add(event);
                        event.setResult(Event.Result.ALLOW);
                    };
                    list.register(id(bus), EventPriority.NORMAL, listener);
                    check(!kind.send(bus, first, false), "dynamic registration dispatches");
                    check(observed.size() == 1, "registered listener called");
                    Event retained = observed.get(0);
                    fields(retained, kind.event(first, false));
                    check(!kind.send(bus, second, false), "second subscribed dispatch");
                    check(observed.size() == 2 && observed.get(1) != retained, "dispatch allocates an independent event");
                    fields(observed.get(1), kind.event(second, false));
                    fields(retained, kind.event(first, false));
                    check(!kind.send(bus, second, true), "legacy subscribed dispatch");
                    check(observed.size() == 3 && observed.get(2) != observed.get(1), "legacy event is independent");
                    fields(observed.get(2), kind.event(second, true));
                    list.unregister(id(bus), listener);
                    int afterUnregister = bus.posted.size();
                    check(!kind.send(bus, first, false), "unregister returns to the empty path");
                    check(bus.posted.size() == afterUnregister && observed.size() == 3, "unregister is observed immediately");
                    list.register(id(bus), EventPriority.NORMAL, listener);
                    kind.send(bus, second, false);
                    check(observed.size() == 4, "registration after an empty array is observed");
                    list.unregister(id(bus), listener);
                }
            }
            private static void inheritedListenersAndBusIsolation(Frame frame) {
                SpyBus first = new SpyBus();
                SpyBus second = new SpyBus();
                ListenerList parent = EventCompatProbe.listenerList(RenderLivingEvent.class);
                List<Event> observed = new ArrayList<>();
                IEventListener listener = observed::add;
                parent.register(id(first), EventPriority.NORMAL, listener);
                for (Kind kind : Kind.values()) {
                    kind.send(first, frame, false);
                    fields(observed.get(observed.size() - 1), kind.event(frame, false));
                    int secondPosts = second.posted.size();
                    kind.send(second, frame, false);
                    check(second.posted.size() == secondPosts, "other bus remains empty");
                }
                check(observed.size() == Kind.values().length, "base event receives each subtype");
                parent.unregister(id(first), listener);
                parent.register(id(second), EventPriority.NORMAL, listener);
                int firstPosts = first.posted.size();
                for (Kind kind : Kind.values()) {
                    kind.send(first, frame, false);
                    kind.send(second, frame, false);
                }
                check(first.posted.size() == firstPosts, "unregister on the first bus leaves its empty path");
                check(observed.size() == Kind.values().length * 2, "second bus sees its own registration");
                parent.unregister(id(second), listener);
                for (SpyBus bus : List.of(first, second)) {
                    int posts = bus.posted.size();
                    for (Kind kind : Kind.values()) kind.send(bus, frame, false);
                    check(bus.posted.size() == posts, "parent unregister invalidates all subtype arrays");
                }
            }
            private static void cancellationMatchesDirectPosting(Frame frame) {
                SpyBus bus = new SpyBus();
                for (Kind kind : Kind.values()) {
                    RenderLivingEvent<?> oracle = kind.event(frame, false);
                    ListenerList list = oracle.getListenerList();
                    IEventListener listener = event -> {
                        if (event.isCancelable()) {
                            check(!event.isCanceled(), "cancellation must not carry into the next post");
                            event.setCanceled(true);
                        } else {
                            boolean rejected = false;
                            try { event.setCanceled(true); }
                            catch (UnsupportedOperationException expected) { rejected = true; }
                            check(rejected, "post event rejects cancellation");
                        }
                    };
                    list.register(id(bus), EventPriority.NORMAL, listener);
                    boolean direct = bus.post(oracle);
                    check(direct == oracle.isCancelable(), "Forge cancellation result");
                    check(kind.send(bus, frame, false) == direct, "helper cancellation result matches EventBus.post");
                    check(kind.send(bus, frame, false) == direct, "next event resets cancellation state");
                    list.unregister(id(bus), listener);
                }
            }
            private static void exceptionsAndPriorityMatchDirectPosting(Frame frame) {
                for (Kind kind : Kind.values()) {
                    List<String> trace = new ArrayList<>();
                    RuntimeException failure = new RuntimeException("listener failure");
                    IEventListener[] throwing = new IEventListener[1];
                    SpyBus bus = new SpyBus((source, event, listeners, index, error) -> {
                        check(error == failure, "handler receives the original failure");
                        check(listeners[index] == throwing[0], "handler index identifies the failing listener");
                        check(event.getPhase() == EventPriority.NORMAL, "failure preserves event phase");
                        trace.add("handler");
                    });
                    IEventListener high = event -> trace.add("high");
                    throwing[0] = event -> { trace.add("throw"); throw failure; };
                    IEventListener low = event -> trace.add("low");
                    ListenerList list = kind.event(frame, false).getListenerList();
                    list.register(id(bus), EventPriority.HIGH, high);
                    list.register(id(bus), EventPriority.NORMAL, throwing[0]);
                    list.register(id(bus), EventPriority.LOW, low);
                    for (boolean direct : List.of(true, false)) {
                        trace.clear();
                        RuntimeException caught = null;
                        try {
                            if (direct) bus.post(kind.event(frame, false));
                            else kind.send(bus, frame, false);
                        } catch (RuntimeException error) { caught = error; }
                        check(caught == failure, "original exception propagates");
                        check(trace.equals(List.of("high", "throw", "handler")), "priority and handler order");
                    }
                    list.unregister(id(bus), high);
                    list.unregister(id(bus), throwing[0]);
                    list.unregister(id(bus), low);
                }
            }
            private static void transformedRenderer(Frame frame) {
                SpyBus bus = new SpyBus();
                RenderLivingBase<EntityLivingBase> renderer = new RenderLivingBase<>(bus);
                List<Kind> cancel = new ArrayList<>();
                ListenerList parent = EventCompatProbe.listenerList(RenderLivingEvent.class);
                IEventListener listener = event -> {
                    Kind kind = event instanceof RenderLivingEvent.Specials.Pre ? Kind.SPECIALS_PRE
                        : event instanceof RenderLivingEvent.Specials.Post ? Kind.SPECIALS_POST
                        : event instanceof RenderLivingEvent.Pre ? Kind.PRE : Kind.POST;
                    renderer.trace.add(kind.name());
                    if (cancel.contains(kind)) event.setCanceled(true);
                };
                parent.register(id(bus), EventPriority.NORMAL, listener);
                renderer.doRender(frame.entity, frame.x, frame.y, frame.z, 0, frame.partialTicks);
                check(renderer.trace.equals(List.of("PRE", "render", "SPECIALS_PRE", "name", "SPECIALS_POST", "POST")),
                    "transformed render preserves all event and render stages");
                int renders = renderer.renders;
                int names = renderer.names;
                renderer.trace.clear();
                cancel.add(Kind.PRE);
                renderer.doRender(frame.entity, frame.x, frame.y, frame.z, 0, frame.partialTicks);
                check(renderer.trace.equals(List.of("PRE")), "main cancellation skips rendering and later events");
                check(renderer.renders == renders && renderer.names == names, "main cancellation skips both draws");
                renderer.trace.clear();
                cancel.clear();
                cancel.add(Kind.SPECIALS_PRE);
                renderer.doRender(frame.entity, frame.x, frame.y, frame.z, 0, frame.partialTicks);
                check(renderer.trace.equals(List.of("PRE", "render", "SPECIALS_PRE", "POST")),
                    "name cancellation preserves main post event");
                check(renderer.renders == renders + 1 && renderer.names == names, "name cancellation only skips the name draw");
                parent.unregister(id(bus), listener);
                renderer.trace.clear();
                int posts = bus.posted.size();
                renderer.doRender(frame.entity, frame.x, frame.y, frame.z, 0, frame.partialTicks);
                check(renderer.trace.equals(List.of("render", "name")), "empty transformed renderer still draws");
                check(bus.posted.size() == posts, "empty transformed renderer skips all EventBus.post calls");
            }
            private static void shutdown(Frame frame) {
                SpyBus cold = new SpyBus();
                cold.shutdown();
                for (Kind kind : Kind.values()) {
                    check(!kind.send(cold, frame, false), "shutdown before initialization returns false");
                    check(!kind.send(cold, frame, true), "shutdown legacy call returns false");
                }
                check(cold.posted.isEmpty(), "shutdown skips EventBus.post before listener initialization");
                SpyBus warm = new SpyBus();
                List<Event> observed = new ArrayList<>();
                ListenerList parent = EventCompatProbe.listenerList(RenderLivingEvent.class);
                IEventListener listener = observed::add;
                parent.register(id(warm), EventPriority.NORMAL, listener);
                for (Kind kind : Kind.values()) kind.send(warm, frame, false);
                check(observed.size() == Kind.values().length, "warm bus receives events before shutdown");
                warm.shutdown();
                int posts = warm.posted.size();
                for (Kind kind : Kind.values()) {
                    check(!kind.send(warm, frame, false), "warm shutdown returns false");
                    check(!kind.send(warm, frame, true), "warm shutdown legacy call returns false");
                }
                check(warm.posted.size() == posts && observed.size() == Kind.values().length,
                    "shutdown bypasses released listener arrays and event dispatch");
            }
            public static void main(String[] arguments) {
                LivingRenderEvents.setBeforeDispatch(() -> renderBoundaries++);
                Frame first = frame(0.375f, 4.5, -2.25, 19.75);
                if (arguments[0].equals("shutdown")) {
                    shutdown(first);
                    return;
                }
                Frame second = frame(0.875f, -13.5, 7.25, 1.125);
                emptyAndDynamicListeners(first, second);
                inheritedListenersAndBusIsolation(first);
                cancellationMatchesDirectPosting(first);
                exceptionsAndPriorityMatchDirectPosting(first);
                transformedRenderer(first);
            }
        }
        """;
}
