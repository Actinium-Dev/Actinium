package net.coderbot.iris.shaderpack;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/** A length-checked stream from the active shader pack. */
public record ShaderStorageInitializer(DataInputStream input, long length) implements AutoCloseable {
    public static ShaderStorageInitializer open(Path root, String name, long capacity) throws IOException {
        final String relativeName = name.startsWith("/") ? name.substring(1) : name;
        if (relativeName.isEmpty() || relativeName.startsWith("/") || relativeName.indexOf('\\') >= 0
            || relativeName.indexOf(':') >= 0) {
            throw new IOException("Expected a file path relative to the shaders directory: " + name);
        }
        final Path relative;
        try {
            relative = root.getFileSystem().getPath(relativeName);
        } catch (InvalidPathException e) {
            throw new IOException("Invalid initializer path: " + name, e);
        }
        for (Path component : relative) {
            if (component.toString().equals("..")) {
                throw new IOException("Parent directory references are forbidden in initializer paths: " + name);
            }
        }

        final Path realRoot = root.toRealPath();
        final Path file = realRoot.resolve(relative).toRealPath();
        if (!file.startsWith(realRoot)) {
            throw new IOException("Initializer resolves outside the shaders directory: " + name);
        }
        final BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
        if (!attrs.isRegularFile()) {
            throw new IOException("Initializer is not a regular file: " + name);
        }
        final long length = attrs.size();
        if (length > capacity) {
            throw new IOException("Initializer has " + length + " bytes for a " + capacity + " byte buffer: " + name);
        }
        return new ShaderStorageInitializer(new DataInputStream(Files.newInputStream(file)), length);
    }

    @Override
    public void close() throws IOException {
        input.close();
    }
}
