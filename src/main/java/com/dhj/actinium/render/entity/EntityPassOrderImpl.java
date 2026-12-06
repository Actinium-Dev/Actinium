package com.dhj.actinium.render.entity;

/** Default {@link EntityPassOrder} keyed by the outermost world pass id. */
final class EntityPassOrderImpl implements EntityPassOrder {
    private long drawnEarlyView;

    @Override
    public boolean claimEarlyPassOne(long outerViewId) {
        if (outerViewId == 0L || drawnEarlyView == outerViewId) {
            return false;
        }
        drawnEarlyView = outerViewId;
        return true;
    }

    @Override
    public boolean shouldRenderLatePassOne(long outerViewId) {
        return outerViewId == 0L || drawnEarlyView != outerViewId;
    }
}
