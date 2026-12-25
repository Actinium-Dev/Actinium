package com.dhj.actinium.test.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationApi;
import com.dhj.actinium.api.render.framegeneration.FrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.GeneratedFrame;
import com.dhj.actinium.api.render.framegeneration.PresentationFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import net.minecraftforge.client.event.GuiScreenEvent.KeyboardInputEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent.KeyInputEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Opt-in client fixture. One key press captures the first frame with usable motion history. */
@Mod(modid = "actinium_world_probe", name = "Actinium World Rendering Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:actinium", acceptableRemoteVersions = "*")
public final class WorldRenderingClientProbe {
    private static final Logger LOG = LogManager.getLogger("Actinium/WorldProbe");
    private static final String ID = "actinium_test:world_capture";
    private Registration request;

    @Mod.EventHandler
    public void initialize(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onKey(KeyInputEvent event) {
        captureOnShortcut();
    }

    /** Open screens consume keyboard events before Minecraft's world input loop sees them. */
    @SubscribeEvent
    public void onScreenKey(KeyboardInputEvent.Pre event) {
        captureOnShortcut();
    }

    private void captureOnShortcut() {
        if (!Keyboard.getEventKeyState() || Keyboard.isRepeatEvent() || Keyboard.getEventKey() != Keyboard.KEY_F7
            || !Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || !Keyboard.isKeyDown(Keyboard.KEY_LMENU)) return;
        if (request != null) request.close();
        request = FrameGenerationApi.register(ID, () -> new Snapshot(Path.of("screenshots", "actinium-world"), request));
        FrameGenerationApi.activate(ID);
        LOG.info("Waiting for two consecutive world frames");
    }

    /** Copies only while each image is borrowed. The frame report marks a completed real swap. */
    static final class Snapshot implements FrameGenerationSession {
        private final Path root;
        private final Registration registration;
        private Path directory;
        private FrameTiming pending;
        private String report;

        Snapshot(Path root, Registration registration) {
            this.root = root;
            this.registration = registration;
        }

        @Override
        public void prepare(WorldRenderFrame frame, FrameTiming timing, Set<HistoryResetReason> reasons) {
            if (pending != null) {
                LOG.warn("No real swap for {}, waiting for fresh history", directory);
                pending = null;
            }
            if (!reasons.isEmpty()) return;
            var input = frame.source().size();
            var output = frame.output().size();
            var data = frame.temporalInputs();
            pending = timing;
            try {
                Files.createDirectories(root);
                directory = Files.createTempDirectory(root, "frame-" + timing.frameIndex() + "-");
                try (var images = new WorldProbeImages(directory)) {
                    images.motion("motion", data.motionVectors().texture(), input);
                    if (data.reactiveMaskTexture() != null) images.mask("reactive", data.reactiveMaskTexture(), input);
                    if (data.transparencyMaskTexture() != null) {
                        images.mask("transparency", data.transparencyMaskTexture(), input);
                    }
                }
                report = "frame=" + timing.frameIndex() + "\ndeltaNanos=" + timing.deltaNanos()
                    + "\ninput=" + input.width() + "x" + input.height()
                    + "\noutput=" + output.width() + "x" + output.height()
                    + "\njitter=" + frame.appliedJitter().x() + "," + frame.appliedJitter().y()
                    + "\ncolorSpace=" + data.colorSpace() + "\ncoverage=" + data.motionVectors().coverage()
                    + "\nexposureAvailable=" + (data.exposureTexture() != null) + "\n";
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not save world inputs", failure);
            }
        }

        @Override
        public List<GeneratedFrame> generate(PresentationFrame frame) {
            if (pending == null) return List.of();
            if (!pending.equals(frame.timing())) throw new IllegalStateException("World and HUD timing mismatch");
            var size = frame.size();
            try (var images = new WorldProbeImages(directory)) {
                images.color("hudless", frame.hudlessTexture(), size, false);
                images.color("complete", frame.completeTexture(), size, false);
                if (frame.transparentUiTexture() != null) images.color("ui", frame.transparentUiTexture(), size, true);
                var hand = frame.nativeHand();
                if (hand != null) {
                    images.motion("hand-motion", hand.motionVectors().texture(), size);
                    images.mask("hand-coverage", hand.motionVectors().coverageMaskTexture(), size);
                    images.mask("hand-depth", hand.depthTexture(), size);
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not save presentation images", failure);
            }
            return List.of();
        }

        @Override
        public void displayed(FrameTiming timing) {
            if (pending == null) return;
            if (!pending.equals(timing)) throw new IllegalStateException("Unexpected real frame swap");
            try {
                Files.writeString(directory.resolve("frame.txt"), report);
                LOG.info("Saved world and presentation images to {}", directory.toAbsolutePath());
                pending = null;
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not write the world frame report", failure);
            } finally {
                registration.close();
            }
        }

        @Override
        public void close(CloseReason reason) {
            if (pending != null) LOG.warn("World capture interrupted at {} ({})", directory, reason);
            registration.close();
        }
    }
}
