package com.dhj.actinium.render.entity;

/** Adapts the dropped item draw distance to the previous outer view's visible item density. */
public interface DroppedItemLimiter {
    /** The last slider position disables distance limiting. */
    int UNLIMITED = 2048;

    /** Creates independent distance statistics for one world renderer. */
    static DroppedItemLimiter create() {
        return new DroppedItemLimiterImpl();
    }

    /** Both Forge passes of a view share the same cutoff and item counts. */
    void beginView(long viewId, int limit);

    /** Records a visible item once, including items beyond the current cutoff. */
    boolean shouldRender(int entityId, double distanceSquared);

    /** Discards the old world's distance distribution. */
    void reset();
}
