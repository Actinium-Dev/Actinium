package net.coderbot.iris.debug.flight;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

final class GlFlightRecorderFactory {

    private GlFlightRecorderFactory() {
    }

    static GlFlightRecorder open(Path path, GlFlightRecorderMode mode, int slotCount) throws IOException {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(mode, "mode");
        if (mode == GlFlightRecorderMode.OFF) {
            return DisabledGlFlightRecorder.INSTANCE;
        }

        Path absolutePath = path.toAbsolutePath();
        Path parent = absolutePath.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("Recorder path has no parent: " + path);
        }
        Files.createDirectories(parent);
        return new MappedGlFlightRecorder(absolutePath, mode, slotCount);
    }
}
