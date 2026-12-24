package com.dhj.actinium.test;

import com.dhj.actinium.loading.fml.transformers.LwjglContextLifecycleTransformer;
import com.dhj.actinium.loading.fml.transformers.LwjglContextVersionTransformer;
import com.dhj.actinium.loading.fml.transformers.SdlGpuHostTransformer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Applies the loader's display transformers before JUnit loads the Outlands classes. */
public final class OutlandsDisplayClasses {
    private OutlandsDisplayClasses() {}

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args[0]);
        var version = new LwjglContextVersionTransformer();
        var lifecycle = new LwjglContextLifecycleTransformer();
        var host = new SdlGpuHostTransformer();
        for (String name : List.of("ContextAttribs", "ContextGL", "DrawableGL", "Display")) {
            String resource = "org/lwjgl/opengl/" + name + ".class";
            Path target = output.resolve(resource);
            Files.createDirectories(target.getParent());
            try (var stream = OutlandsDisplayClasses.class.getResourceAsStream("/" + resource)) {
                byte[] original = Objects.requireNonNull(stream, resource).readAllBytes();
                Files.write(target, host.transform(lifecycle.transform(version.transform(original))));
            }
        }
    }
}
