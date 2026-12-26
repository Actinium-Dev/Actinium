package com.dhj.actinium.loading.fml.transformers;

import com.google.common.collect.Maps;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.entity.Entity;
import net.minecraft.network.datasync.DataParameter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityDataEntriesTransformerTest {
    private static final String FACTORY = "com.dhj.actinium.render.entity.EntityDataEntries";
    private static final String CLIENT_THREAD = "com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread";
    private final EntityDataEntriesTransformer transformer = new EntityDataEntriesTransformer();

    @Test
    void preservesStaticAllocationAndIsSafeForLoaderReentry() throws IOException {
        final byte[] original = resource(EntityDataEntriesTransformer.TARGET);
        final byte[] changed = transformer.transform(original);
        assertEquals(calls(original, "<clinit>", "com/google/common/collect/Maps"),
            calls(changed, "<clinit>", "com/google/common/collect/Maps"));
        assertTrue(calls(changed, "<clinit>", "com/google/common/collect/Maps") > 0);
        assertEquals(0, calls(changed, "<init>", "com/google/common/collect/Maps"));
        assertEquals(1, calls(changed, "<init>", FACTORY.replace('.', '/')));
        assertSame(changed, transformer.transform(changed));
        assertSame(original, transformer.transform(FACTORY, FACTORY, original));
        assertSame(original, transformer.transform(null, null, original));
        assertTrue(transformer.transform("obfuscated", EntityDataEntriesTransformer.TARGET, original).length > 0);
    }

    @Test
    void preservesFoamFixStorageAndLockedReads() throws IOException {
        final ClassNode node = new ClassNode();
        new ClassReader(resource(EntityDataEntriesTransformer.TARGET)).accept(node, 0);
        final String patch = "pl/asie/foamfix/coremod/patches/EntityDataManagerPatch";
        for (MethodNode method : node.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && "com/google/common/collect/Maps".equals(call.owner)
                    && "newHashMap".equals(call.name)) {
                    call.owner = patch;
                    call.name = "newArrayBackedMap";
                    call.desc = "()Ljava/util/Map;";
                }
            }
        }
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        final byte[] patched = writer.toByteArray();
        assertEquals(1, calls(patched, "<init>", patch));
        assertSame(patched, transformer.transform(patched));
    }

    @Test
    void preservesAnIndexedLookupAndItsLockCleanupAcrossLoaderPasses() throws IOException {
        final byte[] indexed = resource(IndexedLookup.class.getName());
        assertSame(indexed, transformer.transform(indexed));
        assertSame(indexed, transformer.transform(EntityDataEntriesTransformer.TARGET, null, indexed));
    }

    /** Mirrors a Core overwrite with both an indexed read and a boxed fallback inside the same lock. */
    private static final class IndexedLookup {
        private record DataEntry(Object value) {}
        private final Map<Integer, DataEntry> entries = Maps.newHashMap();
        private final ReadWriteLock lock = new ReentrantReadWriteLock();
        private final DataEntry[] byId = new DataEntry[0];
        private final Entity entity;

        IndexedLookup(Entity entity) {
            this.entity = entity;
        }

        DataEntry getEntry(DataParameter<?> key) {
            lock.readLock().lock();
            try {
                int id = key.getId();
                return id >= 0 && id < byId.length ? byId[id] : entries.get(id);
            } catch (Throwable failure) {
                throw new IllegalStateException("Metadata read failed for " + entity, failure);
            } finally {
                lock.readLock().unlock();
            }
        }
    }

    @Test
    void rejectsAnEntryLookupWithoutItsCrashReportHandler() throws IOException {
        final ClassNode node = new ClassNode();
        new ClassReader(resource(EntityDataEntriesTransformer.TARGET)).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (method.desc.endsWith(";)Lnet/minecraft/network/datasync/EntityDataManager$DataEntry;")) {
                method.tryCatchBlocks.clear();
            }
        }
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        assertThrows(IllegalStateException.class, () -> transformer.transform(writer.toByteArray()));
    }

    private static final String PROBE = """
        package fixture;
        import java.util.ArrayList;
        import java.util.Collection;
        import java.util.Iterator;
        import java.util.List;
        import java.util.Map;
        import java.util.concurrent.atomic.AtomicReference;
        import com.dhj.actinium.render.entity.EntityDataEntries;
        import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
        import net.minecraft.entity.Entity;
        import net.minecraft.network.PacketBuffer;
        import net.minecraft.network.datasync.DataParameter;
        import net.minecraft.network.datasync.DataSerializer;
        import net.minecraft.network.datasync.DataSerializers;
        import net.minecraft.network.datasync.EntityDataManager;
        import net.minecraft.network.datasync.EntityDataManager.DataEntry;
        import net.minecraft.util.ReportedException;
        import net.minecraft.world.World;
        public class EntityEntriesProbe {
            private static final DataSerializer<List<Integer>> SERIALIZER = new DataSerializer<>() {
                public void write(PacketBuffer buffer, List<Integer> value) {
                    buffer.writeVarInt(value.size());
                    for (int entry : value) buffer.writeVarInt(entry);
                }
                public List<Integer> read(PacketBuffer buffer) {
                    List<Integer> values = new ArrayList<>();
                    for (int count = buffer.readVarInt(); count != 0; count--) values.add(buffer.readVarInt());
                    return values;
                }
                public DataParameter<List<Integer>> createKey(int id) { return new DataParameter<>(id, this); }
                public List<Integer> copyValue(List<Integer> value) { return new ArrayList<>(value); }
            };
            private static void check(boolean value) { if (!value) throw new AssertionError(); }
            private static DataEntry<?> entry(List<DataEntry<?>> entries, int id) {
                return entries.stream().filter(e -> e.getKey().getId() == id).findFirst().orElseThrow();
            }
            public static void main(String[] arguments) throws Exception {
                DataSerializers.register(SERIALIZER);
                verifyDirectAndLockedReads();
                ClientRenderThread.bind(Thread.currentThread());
                Entity owner = new Entity();
                EntityDataManager data = new EntityDataManager(owner);
                DataParameter<List<Integer>> first = SERIALIZER.createKey(5);
                DataParameter<List<Integer>> second = SERIALIZER.createKey(130);
                Map<Integer, DataEntry<?>> entries = EntityDataEntries.create();
                Collection<DataEntry<?>> view = entries.values();
                DataEntry<List<Integer>> firstEntry = new DataEntry<>(first, new ArrayList<>(List.of(17, 19)));
                DataEntry<List<Integer>> replacement = new DataEntry<>(first, new ArrayList<>(List.of(29)));
                DataEntry<List<Integer>> secondEntry = new DataEntry<>(second, new ArrayList<>(List.of(23)));
                check(entries.put(5, firstEntry) == null);
                check(entries.put(5, replacement) == firstEntry);
                check(entries.size() == 1 && entries.get(5) == replacement);
                entries.put(130, secondEntry);
                check(view.size() == 2);
                Iterator<DataEntry<?>> values = view.iterator();
                DataEntry<?> removed = values.next();
                values.remove();
                check(entries.size() == 1 && !entries.containsKey(removed.getKey().getId()));
                check(entries.remove(values.next().getKey().getId()) != null);
                check(entries.isEmpty() && view.isEmpty());
                entries.put(254, replacement);
                entries.put(65536, secondEntry);
                entries.put(Integer.MAX_VALUE, firstEntry);
                check(entries.get(65536) == secondEntry && entries.get(Integer.MAX_VALUE) == firstEntry);
                check(view.size() == 3);
                view.clear();
                check(entries.isEmpty());
                check(data.isEmpty());
                data.register(first, new ArrayList<>(List.of(17, 19)));
                data.register(second, new ArrayList<>(List.of(23)));
                check(!data.isEmpty());
                check(data.get(first).equals(List.of(17, 19)));
                check(data.get(second).equals(List.of(23)));
                boolean duplicateRejected = false;
                try { data.register(first, List.of(37)); }
                catch (IllegalArgumentException expected) { duplicateRejected = true; }
                check(duplicateRejected);
                data.setClean();
                check(!data.isDirty());
                check(data.getDirty() == null);
                data.set(first, new ArrayList<>(List.of(17, 19)));
                check(owner.notifications == 0 && !data.isDirty());
                owner.notification = () -> check(data.get(first).equals(List.of(29)));
                data.set(first, new ArrayList<>(List.of(29)));
                owner.notification = null;
                check(owner.notifications == 1 && data.isDirty());
                List<DataEntry<?>> dirty = data.getDirty();
                check(dirty.size() == 1 && entry(dirty, 5).getValue().equals(List.of(29)));
                check(!data.isDirty() && data.getDirty() == null);
                ((List<?>) dirty.get(0).getValue()).clear();
                check(data.get(first).equals(List.of(29)));
                List<DataEntry<?>> all = data.getAll();
                ((List<?>) entry(all, 5).getValue()).clear();
                check(data.get(first).equals(List.of(29)));
                data.setDirty(second);
                check(data.getDirty().size() == 1);
                check(data.getDirty() == null);

                PacketBuffer serialized = new PacketBuffer();
                data.writeEntries(serialized);
                List<DataEntry<?>> decoded = EntityDataManager.readEntries(new PacketBuffer(serialized.bytes()));
                check(decoded.size() == 2);
                check(entry(decoded, 5).getValue().equals(List.of(29)));
                check(entry(decoded, 130).getValue().equals(List.of(23)));
                Entity destinationOwner = new Entity();
                EntityDataManager destination = new EntityDataManager(destinationOwner);
                destination.register(first, new ArrayList<>());
                destination.register(second, new ArrayList<>());
                destinationOwner.notification = () -> {
                    for (int index = 0; index < decoded.size(); index++) {
                        DataEntry<?> update = decoded.get(index);
                        Object expected = index < destinationOwner.notifications ? update.getValue() : List.of();
                        check(destination.get(update.getKey()).equals(expected));
                    }
                };
                destination.setEntryValues(decoded);
                check(destination.get(first).equals(List.of(29)));
                check(destination.get(second).equals(List.of(23)));
                check(destinationOwner.notifications == 2 && destination.isDirty());
                check(data.get(first).equals(List.of(29)));
            }

            @SuppressWarnings("unchecked")
            private static void verifyDirectAndLockedReads() throws Exception {
                Entity owner = new Entity();
                EntityDataManager data = new EntityDataManager(owner);
                DataParameter<List<Integer>> key = SERIALIZER.createKey(130);
                data.register(key, new ArrayList<>(List.of(17)));
                ClientRenderThread.bind(null);
                EntryReadProbe.reset();
                check(data.get(key).equals(List.of(17)));
                check(EntryReadProbe.locks == 1 && EntryReadProbe.unlocks == 1 && EntryReadProbe.mapReads == 1);
                Map<Integer, DataEntry<?>> shared = (Map<Integer, DataEntry<?>>) EntryReadProbe.entries;

                ClientRenderThread.bind(Thread.currentThread());
                EntryReadProbe.reset();
                for (int count = 0; count < 1000; count++) check(data.get(key).equals(List.of(17)));
                check(EntryReadProbe.locks == 0 && EntryReadProbe.unlocks == 0 && EntryReadProbe.mapReads == 0);
                List<Integer> replacement = new ArrayList<>(List.of(19));
                shared.entrySet().iterator().next().setValue(new DataEntry<>(key, replacement));
                check(data.get(key) == replacement);
                DataParameter<List<Integer>> late = SERIALIZER.createKey(254);
                data.register(late, new ArrayList<>(List.of(23)));
                check(data.get(late).equals(List.of(23)) && shared.size() == 2);
                shared.remove(130);
                shared.put(130, new DataEntry<>(key, replacement));
                check(data.get(key) == replacement);

                List<List<Integer>> observed = new ArrayList<>();
                owner.notification = () -> observed.add(data.get(key));
                observed.add(data.get(key));
                data.setEntryValues(List.of(new DataEntry<>(key, new ArrayList<>(List.of(29)))));
                observed.add(data.get(key));
                Runnable nestedRender = () -> {
                    data.set(key, new ArrayList<>(List.of(31)));
                    observed.add(data.get(key));
                };
                nestedRender.run();
                observed.add(data.get(key));
                check(observed.equals(List.of(List.of(19), List.of(29), List.of(29),
                    List.of(31), List.of(31), List.of(31))));

                EntryReadProbe.reset();
                check(data.get(key).equals(List.of(31)));
                check(EntryReadProbe.locks == 0 && EntryReadProbe.unlocks == 0 && EntryReadProbe.mapReads == 0);
                owner.world = new World(false);
                EntryReadProbe.reset();
                check(data.get(key).equals(List.of(31)));
                check(EntryReadProbe.locks == 1 && EntryReadProbe.unlocks == 1 && EntryReadProbe.mapReads == 1);
                owner.world = null;
                EntryReadProbe.reset();
                check(data.get(key).equals(List.of(31)));
                check(EntryReadProbe.locks == 1 && EntryReadProbe.unlocks == 1 && EntryReadProbe.mapReads == 1);

                owner.world = new World(true);
                EntryReadProbe.reset();
                AtomicReference<Throwable> failed = new AtomicReference<>();
                Thread worker = new Thread(() -> {
                    try { check(data.get(key).equals(List.of(31))); }
                    catch (Throwable failure) { failed.set(failure); }
                });
                worker.start();
                worker.join();
                if (failed.get() != null) throw new AssertionError(failed.get());
                check(EntryReadProbe.locks == 1 && EntryReadProbe.unlocks == 1 && EntryReadProbe.mapReads == 1);

                EntryReadProbe.reset();
                boolean reported = false;
                try { data.get(null); }
                catch (ReportedException expected) {
                    reported = expected.getCause() instanceof NullPointerException
                        && expected.report.message.equals("Getting synched entity data");
                }
                check(reported && EntryReadProbe.locks == 0 && EntryReadProbe.unlocks == 0);

                EntityDataManager detached = new EntityDataManager(null);
                detached.register(key, new ArrayList<>(List.of(37)));
                EntryReadProbe.reset();
                check(detached.get(key).equals(List.of(37)));
                check(EntryReadProbe.locks == 1 && EntryReadProbe.unlocks == 1 && EntryReadProbe.mapReads == 1);
            }
        }
        """;

    private static byte[] countEntryReads(byte[] bytes) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        int mapReads = 0;
        int lockAllocations = 0;
        for (MethodNode method : node.methods) {
            for (var instruction : method.instructions) {
                if ("<init>".equals(method.name)) {
                    if (instruction instanceof TypeInsnNode allocation
                        && "java/util/concurrent/locks/ReentrantReadWriteLock".equals(allocation.desc)) {
                        allocation.desc = "fixture/EntryReadProbe";
                        lockAllocations++;
                    } else if (instruction instanceof MethodInsnNode constructor
                        && "java/util/concurrent/locks/ReentrantReadWriteLock".equals(constructor.owner)
                        && "<init>".equals(constructor.name)) {
                        constructor.owner = "fixture/EntryReadProbe";
                    }
                } else if (method.desc.endsWith(";)Lnet/minecraft/network/datasync/EntityDataManager$DataEntry;")
                    && instruction instanceof MethodInsnNode call && "java/util/Map".equals(call.owner)
                    && "get".equals(call.name)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = "fixture/EntryReadProbe";
                    call.desc = "(Ljava/util/Map;Ljava/lang/Object;)Ljava/lang/Object;";
                    call.itf = false;
                    mapReads++;
                }
            }
        }
        assertEquals(1, lockAllocations);
        assertEquals(1, mapReads);
        final ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static int calls(byte[] bytes, String methodName, String owner) {
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        int count = 0;
        for (MethodNode method : node.methods) {
            if (!methodName.equals(method.name)) continue;
            for (var instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode call && owner.equals(call.owner)) count++;
            }
        }
        return count;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input = EntityDataEntriesTransformerTest.class.getClassLoader()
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

    private static final String PACKET_BUFFER = """
        package net.minecraft.network;
        import io.netty.buffer.ByteBuf;
        import java.io.ByteArrayOutputStream;
        public class PacketBuffer extends ByteBuf {
            private final ByteArrayOutputStream output = new ByteArrayOutputStream();
            private byte[] input;
            private int position;
            public PacketBuffer() {}
            public PacketBuffer(byte[] input) { this.input = input; }
            public byte[] bytes() { return output.toByteArray(); }
            public ByteBuf writeByte(int value) { output.write(value); return this; }
            public PacketBuffer writeVarInt(int value) {
                do {
                    int next = value & 127;
                    value >>>= 7;
                    writeByte(value == 0 ? next : next | 128);
                } while (value != 0);
                return this;
            }
            public short readUnsignedByte() { return (short) (input[position++] & 255); }
            public int readVarInt() {
                int value = 0, shift = 0, next;
                do {
                    next = readUnsignedByte();
                    value |= (next & 127) << shift;
                    shift += 7;
                } while ((next & 128) != 0);
                return value;
            }
        }
        """;

    private static final String READ_PROBE = """
        package fixture;
        import java.util.Map;
        import java.util.concurrent.locks.ReentrantReadWriteLock;
        public final class EntryReadProbe extends ReentrantReadWriteLock {
            public static int locks;
            public static int unlocks;
            public static int mapReads;
            public static Map<?, ?> entries;
            private final ReadLock counted = new ReadLock(this) {
                public void lock() { locks++; super.lock(); }
                public void unlock() { unlocks++; super.unlock(); }
            };
            public ReadLock readLock() { return counted; }
            public static Object get(Map<?, ?> map, Object key) {
                mapReads++;
                entries = map;
                return map.get(key);
            }
            public static void reset() { locks = unlocks = mapReads = 0; }
        }
        """;

    @Test
    void executesActualManagerRegistrationDirtyCopiesAndIncomingUpdates(@TempDir Path directory) throws Exception {
        writeClass(directory, EntityDataEntriesTransformer.TARGET,
            countEntryReads(transformer.transform(resource(EntityDataEntriesTransformer.TARGET))));
        for (String name : List.of(EntityDataEntriesTransformer.TARGET + "$DataEntry",
            "net.minecraft.network.datasync.DataParameter", "net.minecraft.network.datasync.DataSerializer", FACTORY,
            CLIENT_THREAD)) {
            writeClass(directory, name, resource(name));
        }
        final List<Path> sources = new ArrayList<>();
        sources.add(source(directory, "com.google.common.collect.Maps", """
            package com.google.common.collect;
            import java.util.HashMap;
            public final class Maps {
                public static <K,V> HashMap<K,V> newHashMap() { return new HashMap<>(); }
            }
            """));
        sources.add(source(directory, "com.google.common.collect.Lists", """
            package com.google.common.collect;
            import java.util.ArrayList;
            public final class Lists {
                public static <V> ArrayList<V> newArrayList() { return new ArrayList<>(); }
            }
            """));
        sources.add(source(directory, "org.apache.logging.log4j.Logger", """
            package org.apache.logging.log4j;
            public interface Logger {
                default boolean isDebugEnabled() { return false; }
                default void warn(String message, Object first, Object second) {}
                default void warn(String message, Object first, Object second, Object third) {}
            }
            """));
        sources.add(source(directory, "org.apache.logging.log4j.LogManager", """
            package org.apache.logging.log4j;
            public final class LogManager {
                public static Logger getLogger() { return new Logger() {}; }
            }
            """));
        sources.add(source(directory, "org.apache.commons.lang3.ObjectUtils", """
            package org.apache.commons.lang3;
            import java.util.Objects;
            public final class ObjectUtils {
                public static boolean notEqual(Object first, Object second) { return !Objects.equals(first, second); }
            }
            """));
        sources.add(source(directory, "net.minecraft.entity.Entity", """
            package net.minecraft.entity;
            import net.minecraft.network.datasync.DataParameter;
            import net.minecraft.world.World;
            public class Entity {
                public static final DataParameter<Float> ROLL = new DataParameter<>(254, null);
                public World world = new World(true);
                public int notifications;
                public float roll;
                public Runnable notification;
                public void notifyDataManagerChange(DataParameter<?> key) {
                    notifications++;
                    if (notification != null) notification.run();
                }
                public void onRollSynced(float value) { roll = value; }
            }
            """));
        sources.add(source(directory, "net.minecraft.world.World", """
            package net.minecraft.world;
            public class World {
                public final boolean isRemote;
                public World(boolean remote) { isRemote = remote; }
            }
            """));
        sources.add(source(directory, "net.minecraft.network.datasync.DataSerializers", """
            package net.minecraft.network.datasync;
            import java.util.ArrayList;
            import java.util.List;
            public final class DataSerializers {
                private static final List<DataSerializer<?>> VALUES = new ArrayList<>();
                public static void register(DataSerializer<?> value) { VALUES.add(value); }
                public static int getSerializerId(DataSerializer<?> value) { return VALUES.indexOf(value); }
                public static DataSerializer<?> getSerializer(int id) { return VALUES.get(id); }
            }
            """));
        sources.add(source(directory, "net.minecraft.crash.CrashReport", """
            package net.minecraft.crash;
            public class CrashReport {
                public Throwable error;
                public String message;
                public static CrashReport makeCrashReport(Throwable error, String message) {
                    CrashReport report = new CrashReport();
                    report.error = error;
                    report.message = message;
                    return report;
                }
                public CrashReportCategory makeCategory(String name) { return new CrashReportCategory(); }
            }
            """));
        sources.add(source(directory, "net.minecraft.crash.CrashReportCategory", """
            package net.minecraft.crash;
            public class CrashReportCategory {
                public void addCrashSection(String name, Object value) {}
            }
            """));
        sources.add(source(directory, "net.minecraft.util.ReportedException", """
            package net.minecraft.util;
            import net.minecraft.crash.CrashReport;
            public class ReportedException extends RuntimeException {
                public final CrashReport report;
                public ReportedException(CrashReport report) { super(report.error); this.report = report; }
            }
            """));
        sources.add(source(directory, "net.minecraftforge.fml.relauncher.Side", """
            package net.minecraftforge.fml.relauncher;
            public enum Side { CLIENT, SERVER }
            """));
        sources.add(source(directory, "net.minecraftforge.fml.relauncher.SideOnly", """
            package net.minecraftforge.fml.relauncher;
            public @interface SideOnly { Side value(); }
            """));
        for (String exception : List.of("DecoderException", "EncoderException")) {
            sources.add(source(directory, "io.netty.handler.codec." + exception,
                "package io.netty.handler.codec; public class " + exception + " extends RuntimeException { public "
                    + exception + "(String message) { super(message); } }"));
        }
        sources.add(source(directory, "io.netty.buffer.ByteBuf", """
            package io.netty.buffer;
            public class ByteBuf {}
            """));
        sources.add(source(directory, "net.minecraft.network.PacketBuffer", PACKET_BUFFER));
        sources.add(source(directory, "fixture.EntryReadProbe", READ_PROBE));
        sources.add(source(directory, "fixture.EntityEntriesProbe", PROBE));
        final Path fastutil = Path.of(Int2ObjectMap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        final String classpath = directory + File.pathSeparator + fastutil;
        final var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            assertTrue(compiler.getTask(null, files, null, List.of("-cp", classpath, "-d", directory.toString()),
                null, files.getJavaFileObjectsFromPaths(sources)).call());
        }
        final Path output = directory.resolve("probe.log");
        final Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
            "-cp", classpath, "fixture.EntityEntriesProbe").directory(directory.toFile())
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
}
