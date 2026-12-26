package com.gtnewhorizons.angelica.glsm.backend;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

public final class NativeExtract {

    private NativeExtract() {}

    public static void extractIfChanged(Class<?> owner, String resource, File target) throws IOException {
        final byte[] bytes;
        try (InputStream in = owner.getResourceAsStream(resource)) {
            if (in == null) throw new FileNotFoundException(resource + " missing from the jar");
            bytes = in.readAllBytes();
        }
        if (target.isFile() && target.length() == bytes.length && Arrays.equals(Files.readAllBytes(target.toPath()), bytes)) return;

        final Path dir = Files.createDirectories(target.toPath().getParent());
        final Path tmp = Files.createTempFile(dir, target.getName(), ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
