package com.gtnewhorizons.angelica.api.world;

import net.minecraftforge.client.MinecraftForgeClient;

import java.util.Arrays;

/**
 * Runs mod geometry in the block entity shader phase before composite, including renderer reloads.
 * Registration is thread-safe. Each pass uses a snapshot in registration order.
 */
public final class WorldDrawStage {

    /** Draws camera-relative geometry on the render thread. */
    @FunctionalInterface
    public interface Drawer {

        /**
         * Draw once in each selected Forge pass and restore any changed GL state.
         * Regular passes follow all block entity batches. Early pass 1 follows chunk block
         * entities before translucent terrain. Vanilla may skip TESRs during a reload.
         */
        void draw(int pass, float partialTicks);

        /** Selects passes at registration time. The selection must remain stable while registered. */
        default boolean drawsInPass(int pass) {
            return true;
        }
    }

    private static final Drawer[] NO_DRAWERS = new Drawer[0];
    private static volatile Drawer[][] drawersByPass = { NO_DRAWERS, NO_DRAWERS };

    private WorldDrawStage() {}

    /** Registers a drawer once per selected pass, comparing instances by identity. */
    public static synchronized void register(Drawer drawer) {
        boolean solid = drawer.drawsInPass(0);
        boolean translucent = drawer.drawsInPass(1);
        final Drawer[][] next = drawersByPass.clone();
        if (solid) next[0] = with(next[0], drawer);
        if (translucent) next[1] = with(next[1], drawer);
        drawersByPass = next;
    }

    /** Removes the instance from future passes. A pass already in progress keeps its snapshot. */
    public static synchronized void unregister(Drawer drawer) {
        final Drawer[][] next = drawersByPass.clone();
        for (int pass = 0; pass < next.length; pass++) next[pass] = without(next[pass], drawer);
        drawersByPass = next;
    }

    private static Drawer[] with(Drawer[] old, Drawer drawer) {
        for (Drawer existing : old) {
            if (existing == drawer) return old;
        }
        final Drawer[] next = Arrays.copyOf(old, old.length + 1);
        next[next.length - 1] = drawer;
        return next;
    }

    private static Drawer[] without(Drawer[] old, Drawer drawer) {
        for (int i = 0; i < old.length; i++) {
            if (old[i] != drawer) continue;
            if (old.length == 1) return NO_DRAWERS;
            final Drawer[] next = new Drawer[old.length - 1];
            System.arraycopy(old, 0, next, 0, i);
            System.arraycopy(old, i + 1, next, i, old.length - i - 1);
            return next;
        }
        return old;
    }

    /** Returns whether either pass has work. */
    public static boolean hasDrawers() {
        final Drawer[][] byPass = drawersByPass;
        return byPass[0].length > 0 || byPass[1].length > 0;
    }

    /** Returns whether the given Forge pass has work. */
    public static boolean hasDrawers(int pass) {
        return pass >= 0 && pass < 2 && drawersByPass[pass].length > 0;
    }

    /** Called by the world renderer while the Forge pass and block entity program are active. */
    public static void run(float partialTicks) {
        run(MinecraftForgeClient.getRenderPass(), partialTicks);
    }

    static void run(int pass, float partialTicks) {
        if (pass < 0 || pass >= 2) return;
        for (Drawer drawer : drawersByPass[pass]) drawer.draw(pass, partialTicks);
    }
}
