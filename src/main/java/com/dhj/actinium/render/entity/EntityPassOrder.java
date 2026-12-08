package com.dhj.actinium.render.entity;

/**
 * Tracks whether Forge pass 1 entities already rendered before the deferred stage for the active
 * outer world view so the late Forge pass 1 call does not draw them twice.
 */
public interface EntityPassOrder {
    /** Creates reusable per-renderer pass tracking state. */
    static EntityPassOrder create() {
        return new EntityPassOrderImpl();
    }

    /**
     * Claims the early pass 1 entity draw for the given outer view id.
     *
     * @param outerViewId active outer view id, or {@code 0} for untracked views
     * @return {@code true} only when the view is tracked and has not yet claimed an early pass 1 draw
     */
    boolean claimEarlyPassOne(long outerViewId);

    /**
     * Returns whether the late Forge pass 1 call should render entities for the given outer view id.
     * Untracked views ({@code 0}, such as shadow or nested views) always draw late.
     *
     * @param outerViewId active outer view id, or {@code 0} for untracked views
     * @return {@code true} when entities were not already rendered early for this view
     */
    boolean shouldRenderLatePassOne(long outerViewId);
}
