package com.dhj.actinium.resourcepack.hd;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.minecraft.client.renderer.texture.TextureMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.function.IntPredicate;

/** Applies MCPatcher's authoring controls to generated atlas frames. */
final class HdDialEditor {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");
    private static final int[] KEYS = {Keyboard.KEY_NUMPAD2, Keyboard.KEY_NUMPAD8, Keyboard.KEY_NUMPAD4,
            Keyboard.KEY_NUMPAD6, Keyboard.KEY_DOWN, Keyboard.KEY_UP, Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT,
            Keyboard.KEY_MULTIPLY};
    private final String name;
    private final HdDial original;
    private final boolean debug;
    private final BitSet held = new BitSet();
    private boolean exportPending;
    private float scaleX;
    private float scaleY;
    private float offsetX;
    private float offsetY;
    private HdDial current;

    HdDialEditor(String name, HdDial dial) {
        this.name = name;
        original = current = dial;
        debug = dial.layers().stream().anyMatch(HdDial.Layer::debug);
        exportPending = dial.outputFrames() > 0;
    }

    boolean active() {
        return debug || exportPending;
    }

    HdDial current() {
        return current;
    }

    boolean update(IntPredicate keyDown) {
        if (!debug) return false;
        int pressed = -1;
        for (int key : KEYS) {
            boolean down = keyDown.test(key);
            if (down && !held.get(key)) {
                held.set(key);
                pressed = key;
                break;
            }
            held.set(key, down);
        }
        switch (pressed) {
            case Keyboard.KEY_NUMPAD2 -> scaleY -= 0.01F;
            case Keyboard.KEY_NUMPAD8 -> scaleY += 0.01F;
            case Keyboard.KEY_NUMPAD4 -> scaleX -= 0.01F;
            case Keyboard.KEY_NUMPAD6 -> scaleX += 0.01F;
            case Keyboard.KEY_DOWN -> offsetY += 0.01F;
            case Keyboard.KEY_UP -> offsetY -= 0.01F;
            case Keyboard.KEY_LEFT -> offsetX -= 0.01F;
            case Keyboard.KEY_RIGHT -> offsetX += 0.01F;
            case Keyboard.KEY_MULTIPLY -> scaleX = scaleY = offsetX = offsetY = 0;
            default -> { return false; }
        }
        current = original.adjusted(scaleX, scaleY, offsetX, offsetY);
        LOGGER.info("{} dial adjustments: scaleX={}, scaleY={}, offsetX={}, offsetY={}", name, scaleX, scaleY, offsetX, offsetY);
        return true;
    }

    void tick(TextureMap atlas, Path directory, IntPredicate keyDown) {
        if (!active()) return;
        boolean changed = update(keyDown);
        if (!changed && !exportPending) return;
        int count = name.equals("clock") ? 64 : 32;
        for (int frame = 0; frame < count; frame++) {
            String id = "minecraft:items/" + name + "_" + (frame < 10 ? "0" : "") + frame;
            if (!(atlas.getAtlasSprite(id) instanceof DialSprite sprite) || !sprite.uses(original)) continue;
            if (exportPending) {
                exportPending = false;
                try {
                    current.exportFrames(directory.resolve("custom_" + name + ".png"), sprite.getIconWidth(), sprite.getIconHeight());
                } catch (IOException | ArithmeticException | IllegalArgumentException exception) {
                    LOGGER.warn("Cannot export {} dial frames", name, exception);
                }
            }
            if (changed) {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, atlas.getGlTextureId());
                sprite.redraw(current);
            }
        }
    }
}
