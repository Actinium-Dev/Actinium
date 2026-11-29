package com.dhj.actinium.resourcepack.gui;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ThreadLocalRandom;

/** Selects a weighted title-screen panorama once when a new resource generation is published. */
public final class ResourcePackPanorama {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/Panorama");
    private static ResourcePackReload.Handle<Panorama> handle;

    private ResourcePackPanorama() {
    }

    public static void register() {
        handle = ResourcePackReload.register(new Module());
    }

    @Nullable
    public static Panorama current() {
        return handle == null ? null : handle.get();
    }

    static Panorama choose(List<Panorama> choices, long ticket) {
        for (Panorama panorama : choices) {
            ticket -= panorama.weight();
            if (ticket < 0) {
                return panorama;
            }
        }
        throw new IllegalArgumentException("Panorama ticket exceeds total weight");
    }

    static final class Module implements ResourcePackReload.Module<List<Panorama>, Panorama> {
        @Override
        public String option() {
            return "extendedTextures";
        }

        @Override
        public List<Panorama> prepare(ResourcePackIndex index) {
            List<String> folders = new ArrayList<>();
            for (int number = 0; number < 100; number++) {
                String folder = "optifine/gui/background" + number;
                if (index.exists(new ResourceLocation(folder + "/panorama_0.png"))) {
                    folders.add(folder);
                }
            }
            if (folders.isEmpty()) {
                return List.of();
            }
            Properties global = properties(index, "optifine/gui/background.properties");
            if (global == null) {
                global = new Properties();
            }
            List<Panorama> choices = new ArrayList<>(folders.size() + 1);
            choices.add(Panorama.parse("textures/gui/title/background", global, LOGGER));
            for (String folder : folders) {
                Properties local = properties(index, folder + "/background.properties");
                choices.add(Panorama.parse(folder, local == null ? global : local, LOGGER));
            }
            return List.copyOf(choices);
        }

        @Override
        @Nullable
        public Panorama finish(List<Panorama> prepared, ResourcePackIndex index, TextureMap atlas) {
            if (prepared.isEmpty()) {
                return null;
            }
            long total = prepared.stream().mapToLong(Panorama::weight).sum();
            if (total == 0) {
                LOGGER.warn("Panorama configuration has no positive weights");
                return null;
            }
            return choose(prepared, ThreadLocalRandom.current().nextLong(total));
        }

        @Nullable
        private static Properties properties(ResourcePackIndex index, String path) {
            var id = new ResourceLocation(path);
            if (!index.exists(id)) {
                return null;
            }
            try {
                return index.readProperties(id);
            } catch (IOException | IllegalArgumentException ex) {
                LOGGER.warn("Failed to read panorama configuration {} in {}", id, index.packName(id), ex);
                return null;
            }
        }
    }
}
