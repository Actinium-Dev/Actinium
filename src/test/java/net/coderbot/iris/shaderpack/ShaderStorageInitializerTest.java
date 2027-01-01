package net.coderbot.iris.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ShaderStorageInitializerTest {
    @TempDir Path temp;

    @Test
    void readsTheSameBytesFromDirectoryAndZip() throws IOException {
        byte[] data = {1, (byte) 0xfe, 0, (byte) 0xb7, 5};
        Path root = Files.createDirectory(temp.resolve("shaders"));
        Files.write(root.resolve("seed.bin"), data);
        assertArrayEquals(data, read(root, "seed.bin", data.length));
        assertArrayEquals(data, read(root, "seed.bin", 1L << 32));

        try (var zip = FileSystems.newFileSystem(temp.resolve("pack.zip"), Map.of("create", "true"))) {
            Path zippedRoot = Files.createDirectory(zip.getPath("/shaders"));
            Files.write(zippedRoot.resolve("seed.bin"), data);
            Files.write(zip.getPath("/outside.bin"), data);
            assertArrayEquals(data, read(zippedRoot, "/seed.bin", data.length + 4));
            assertThrows(IOException.class, () -> read(zippedRoot, "../outside.bin", data.length));
        }
    }

    @Test
    void reopensAFileAfterAnEqualLengthEditWithTheSameTimestamp() throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaders"));
        Path file = Files.write(root.resolve("seed.bin"), new byte[]{1, 2});
        var timestamp = Files.getLastModifiedTime(file);
        assertArrayEquals(new byte[]{1, 2}, read(root, "seed.bin", 4));
        Files.write(file, new byte[]{3, 4});
        Files.setLastModifiedTime(file, timestamp);
        assertArrayEquals(new byte[]{3, 4}, read(root, "seed.bin", 4));
    }

    @Test
    void usesTheCurrentZipFileSystemAfterThePreviousOneCloses() throws IOException {
        Path archive = temp.resolve("pack.zip");
        try (var zip = FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            Path root = Files.createDirectory(zip.getPath("/shaders"));
            Files.write(root.resolve("seed.bin"), new byte[]{1, 2});
            assertArrayEquals(new byte[]{1, 2}, read(root, "seed.bin", 4));
        }
        try (var zip = FileSystems.newFileSystem(archive, Map.of())) {
            Path root = zip.getPath("/shaders");
            Files.write(root.resolve("seed.bin"), new byte[]{3, 4});
            assertArrayEquals(new byte[]{3, 4}, read(root, "seed.bin", 4));
        }
    }

    @Test
    void rejectsFilesOutsideTheDeclaredCapacityAndDirectory() throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaders"));
        Files.write(root.resolve("seed.bin"), new byte[5]);
        Files.write(temp.resolve("outside.bin"), new byte[1]);
        assertThrows(IOException.class, () -> read(root, "seed.bin", 4));
        assertThrows(IOException.class, () -> read(root, "missing.bin", 8));
        assertThrows(IOException.class, () -> read(root, "/", 8));
        assertThrows(IOException.class, () -> read(root, "../outside.bin", 8));
        assertThrows(IOException.class, () -> read(root, "//outside.bin", 8));
        assertThrows(IOException.class, () -> read(root, "..\\outside.bin", 8));
        assertThrows(IOException.class, () -> read(root, "C:/outside.bin", 8));
    }

    @Test
    void rejectsAFileLinkedOutsideThePack() throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaders"));
        Path outside = Files.write(temp.resolve("outside.bin"), new byte[]{1});
        try {
            Files.createSymbolicLink(root.resolve("seed.bin"), outside);
        } catch (FileSystemException | UnsupportedOperationException e) {
            assumeTrue(false, () -> "Symbolic links unavailable: " + e.getMessage());
        }
        assertThrows(IOException.class, () -> read(root, "seed.bin", 8));
    }

    private static byte[] read(Path root, String name, long capacity) throws IOException {
        try (var initializer = ShaderStorageInitializer.open(root, name, capacity)) {
            byte[] bytes = new byte[Math.toIntExact(initializer.length())];
            initializer.input().readFully(bytes);
            return bytes;
        }
    }
}
