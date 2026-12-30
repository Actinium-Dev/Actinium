package net.coderbot.iris.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderpackDirectoryManagerTest {
    @Test
    void scanSkipsIncompleteArchiveUntilTheCopyFinishes(@TempDir Path root) throws IOException {
        var packs = new ShaderpackDirectoryManager(root);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("shaders/"));
        }
        Files.write(root.resolve("ready.zip"), bytes.toByteArray());
        Path copying = root.resolve("copying.zip");
        Files.write(copying, Arrays.copyOf(bytes.toByteArray(), bytes.size() / 2));
        assertEquals(List.of("ready.zip"), packs.enumerate());

        Files.write(copying, bytes.toByteArray());
        assertEquals(List.of("copying.zip", "ready.zip"), packs.enumerate());
    }

    @Test
    void copiesAnArchiveAsOneFile(@TempDir Path temp) throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaderpacks"));
        Path archive = Files.writeString(temp.resolve("example.zip"), "pack contents");
        new ShaderpackDirectoryManager(root).copyPackIntoDirectory("example.zip", archive);
        assertEquals(-1, Files.mismatch(archive, root.resolve("example.zip")));
    }

    @Test
    void importsNestedPacksWithoutOverwritingAnExistingCopy(@TempDir Path temp) throws IOException {
        Path root = Files.createDirectory(temp.resolve("shaderpacks"));
        var packs = new ShaderpackDirectoryManager(root);
        Path folder = temp.resolve("example");
        Path shader = Files.createDirectories(folder.resolve("shaders/world0")).resolve("shadow.fsh");
        Files.writeString(shader, "original");
        packs.copyPackIntoDirectory("example", folder);
        Files.writeString(shader, "updated");
        assertThrows(FileAlreadyExistsException.class, () -> packs.copyPackIntoDirectory("example", folder));
        assertEquals("original", Files.readString(root.resolve("example/shaders/world0/shadow.fsh")));
    }
}
