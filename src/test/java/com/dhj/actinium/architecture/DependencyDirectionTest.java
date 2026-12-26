package com.dhj.actinium.architecture;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks references against the module that actually compiled each type.
 */
class DependencyDirectionTest {

    private static final String ROOT = "root";
    private static final List<String> MODULES = List.of(
        ROOT, "shader", "glsm", "GTNHLib", "celeritas-common", "spirv-shader", "sdl-gpu", "lwjgl2-backend", "debugger"
    );

    private static CompiledType read(String module, byte[] bytes) {
        final Set<String> references = new HashSet<>();
        final Remapper recorder = new Remapper() {
            @Override
            public String map(String internalName) {
                references.add(internalName);
                return internalName;
            }
        };
        final ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(new ClassRemapper(node, recorder), 0);
        references.remove(node.name);
        return new CompiledType(module, node.name, references);
    }

    @Test
    void compiledModulesRespectDependencyDirection() throws IOException {
        final String projectRoot = System.getProperty("actinium.projectRoot");
        assertNotNull(projectRoot, "Run architecture tests through the root Gradle test task");
        final Map<String, String> owners = new HashMap<>();
        final List<CompiledType> types = new ArrayList<>();
        for (String module : MODULES) {
            final Path directory = Path.of(projectRoot, module.equals(ROOT) ? "" : module,
                "build", "classes", "java", "main");
            assertTrue(Files.isDirectory(directory), "Missing compiled module: " + module);
            try (Stream<Path> paths = Files.walk(directory)) {
                final List<Path> classFiles = paths.filter(path -> path.toString().endsWith(".class")).toList();
                assertFalse(classFiles.isEmpty(), "Module has no compiled types: " + module);
                for (Path path : classFiles) {
                    final CompiledType type = read(module, Files.readAllBytes(path));
                    assertNull(owners.putIfAbsent(type.name(), module),
                        "Type is compiled by multiple modules: " + type.name());
                    types.add(type);
                }
            }
        }

        final List<String> violations = new ArrayList<>();
        for (CompiledType type : types) {
            for (String reference : type.references()) {
                final String owner = owners.get(reference);
                final boolean reverseRootReference = !type.module().equals(ROOT)
                    && (ROOT.equals(owner) || (reference.startsWith("com/dhj/actinium/") && owner == null));
                boolean reverseDebuggerReference = "debugger".equals(owner) && !"debugger".equals(type.module());
                boolean debuggerHostDependency = "debugger".equals(type.module())
                    && Set.of("shader", "celeritas-common", "spirv-shader", "sdl-gpu", "lwjgl2-backend").contains(owner == null ? "" : owner);
                boolean spirvBackendDependency = "spirv-shader".equals(type.module())
                    && owner != null && !Set.of("spirv-shader", "glsm", "GTNHLib").contains(owner);
                boolean legacySpirvDependency = "lwjgl2-backend".equals(type.module()) && "spirv-shader".equals(owner);
                if (reverseRootReference || reverseDebuggerReference || debuggerHostDependency
                    || spirvBackendDependency || legacySpirvDependency) {
                    violations.add(type.module() + ": " + type.name() + " -> " + reference
                        + " (owner=" + owner + ")");
                }
            }
        }
        assertTrue(violations.isEmpty(), () -> "Invalid module dependencies:\n" + String.join("\n", violations));
    }

    private record CompiledType(String module, String name, Set<String> references) {
    }
}
