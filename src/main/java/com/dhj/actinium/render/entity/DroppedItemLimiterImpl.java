package com.dhj.actinium.render.entity;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import java.util.Arrays;

/** Uses squared distances so a frame needs neither sorting nor per-item square roots. */
final class DroppedItemLimiterImpl implements DroppedItemLimiter {
    // A vanilla drop can be visible up to 40 blocks away at the maximum entity distance weight.
    private static final int LAST_BUCKET = 40 * 40 / 4;
    private final int[] counts = new int[LAST_BUCKET + 1];
    private final IntOpenHashSet seen = new IntOpenHashSet();
    private long currentView;
    private int cutoff = LAST_BUCKET;
    private boolean unlimited;

    @Override
    public void beginView(long viewId, int limit) {
        if (viewId == currentView) return;
        currentView = viewId;
        unlimited = limit >= UNLIMITED;
        cutoff = LAST_BUCKET;
        if (seen.size() > limit && !unlimited) {
            int total = 0;
            for (int bucket = 0; bucket <= LAST_BUCKET; bucket++) {
                total += counts[bucket];
                if (total > limit) {
                    // Keep the entire boundary band, including nearby drops at the player's feet.
                    cutoff = Math.max(1, bucket);
                    break;
                }
            }
        }
        clearCounts();
    }

    @Override
    public boolean shouldRender(int entityId, double distanceSquared) {
        if (unlimited) return true;
        int bucket = Math.min((int) (distanceSquared / 4.0), LAST_BUCKET);
        if (seen.add(entityId)) counts[bucket]++;
        return bucket <= cutoff;
    }

    @Override
    public void reset() {
        currentView = 0;
        cutoff = LAST_BUCKET;
        clearCounts();
    }

    private void clearCounts() {
        if (seen.isEmpty()) return;
        seen.clear();
        Arrays.fill(counts, 0);
    }
}
