package net.coderbot.iris.shaderpack.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderpackDirectoryManagerTest {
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
