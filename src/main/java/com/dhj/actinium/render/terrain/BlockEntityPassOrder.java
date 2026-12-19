package com.dhj.actinium.render.terrain;

import com.gtnewhorizons.angelica.api.world.WorldDrawStage;

/** Tracks chunk TESRs and world drawers independently during renderer reloads. */
final class BlockEntityPassOrder {
    private final long[] worldDrawViews = new long[2];
    private long preparedView;
    private long drawnEarlyView;

    void prepare(long view) {
        preparedView = view;
    }

    boolean claimWorldDraw(long view, int pass) {
        if (view == 0 || pass < 0 || pass >= worldDrawViews.length || worldDrawViews[pass] == view) {
            return false;
        }
        // A pass 1-only drawer still needs the pass 0 boundary when vanilla skips TESR setup.
        worldDrawViews[pass] = view;
        return WorldDrawStage.hasDrawers(pass);
    }

    boolean shouldDrawEarly(long view, boolean layered, boolean beforeTerrain) {
        return view != 0 && (layered || beforeTerrain)
                && (preparedView == view || (worldDrawViews[0] == view && worldDrawViews[1] != view));
    }

    boolean claimEarlyDraw(long view) {
        if (view == 0 || preparedView != view || drawnEarlyView == view) {
            return false;
        }
        preparedView = 0;
        drawnEarlyView = view;
        return true;
    }

    boolean shouldDrawLate(long view) {
        if (view == 0) {
            return true;
        }
        if (preparedView == view) {
            preparedView = 0;
        }
        return drawnEarlyView != view;
    }
}
