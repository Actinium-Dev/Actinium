package com.dhj.actinium.architecture;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Collects main-module bytecode references for mixin package isolation checks.
 */
final class ArchScan {
    static List<ScannedClass> mainClasses() {
        return CLASSES;
    }

    private static final List<ScannedClass> CLASSES = scan();

    private ArchScan() {
    }

    private static List<ScannedClass> scan() {
        final String projectRoot = System.getProperty("actinium.projectRoot");
        if (projectRoot == null) {
            throw new IllegalStateException("Missing system property actinium.projectRoot; run the architecture tests through the root test task");
        }
        final Path root = Path.of(projectRoot, "build/classes/java/main");
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException(root + " is not a directory; the main module was not compiled");
        }
        final List<ScannedClass> classes = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (final Iterator<Path> it = files.iterator(); it.hasNext(); ) {
                final Path file = it.next();
                if (file.toString().endsWith(".class")) classes.add(read(Files.readAllBytes(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (classes.isEmpty()) throw new IllegalStateException(root + " yielded no classes");
        return List.copyOf(classes);
    }

    private static ScannedClass read(byte[] bytes) {
        final Set<String> references = new HashSet<>();
        final ClassNode node = new ClassNode();
        final Remapper recorder = new Remapper() {
            @Override
            public String map(String internalName) {
                references.add(Type.getObjectType(internalName).getClassName());
                return internalName;
            }
        };
        new ClassReader(bytes).accept(new ClassRemapper(node, recorder), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        final String name = Type.getObjectType(node.name).getClassName();
        references.remove(name);
        return new ScannedClass(name, Set.copyOf(references));
    }

    record ScannedClass(String name, Set<String> references) {
    }
}
