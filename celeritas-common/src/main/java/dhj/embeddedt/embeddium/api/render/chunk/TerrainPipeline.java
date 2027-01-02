package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.ChunkUpdateType;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.jetbrains.annotations.Nullable;

/** Optional policies and notifications for one renderer lifetime. Unless noted, callbacks run on its render thread. */
public interface TerrainPipeline extends AutoCloseable {
    /** Require the normal admission and snapshot path even for a newly attached, visually empty section. */
    default boolean deferEmpty(RenderSection section) {
        return false;
    }

    /** The section is attached. Empty is true only for an immediately published empty section. */
    default void sectionAdded(RenderSection section, boolean empty) {
    }

    /** Retire the old owner before its storage and cancellation token are released. */
    default void sectionRemoved(RenderSection section) {
    }

    /**
     * Whether a single-section world update requires a rebuild. Return false only if the notification is redundant.
     * Called before invalidating cached data or cancelling work, with the original importance flag.
     * Explicit rebuilds, retries, full rebuilds and render-only changes bypass this check.
     */
    default boolean needsRebuild(RenderSection section, boolean important) {
        return true;
    }

    /** A world or render-only change requested new geometry. */
    default void dirty(RenderSection section, boolean important, boolean renderOnly) {
    }

    /** Consume client input changes and offer additional pending builds before dispatch. */
    default void beforeUpdate(boolean shadow) {
    }

    /** Absolute System.nanoTime deadline for ordinary deferred captures in this frame, or zero for native pacing. */
    default long captureDeadlineNanos() {
        return 0;
    }

    /** Admit this renderer's first valid ordinary capture under a nonzero deadline. */
    default boolean allowCaptureProgress(boolean overdue) {
        return true;
    }

    /** Account for the admitted capture as it begins, before any model callbacks can enter another view. */
    default void captureProgress(boolean overdue) {
    }

    /** Capture ordering for one selection. CLAIM can run on a worker. Null preserves native ordering. */
    default @Nullable TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
        return null;
    }

    /** Enable optional notifications of actual dispatch candidates. Read on the render thread. */
    default boolean observesRequests() {
        return false;
    }

    /** A selected request has entered a dispatch queue accessible to the render thread. */
    default void requestQueued(RenderSection section, ChunkUpdateType type) {
    }

    /** Acquire optional per-job state before the executor publishes the job to its queue. */
    default @Nullable TerrainJob job(TerrainWork work, TerrainWork.Phase phase) {
        return null;
    }

    /** Return per-request state or an admission decision. Null accepts the native work without client state. */
    default @Nullable TerrainWork admit(RenderSection section, ChunkUpdateType type, int frame,
                                        double cameraX, double cameraY, double cameraZ) {
        return null;
    }

    /** Change this value when client visibility or draw eligibility changes between camera setup and drawing. */
    default long viewEpoch() {
        return 0;
    }

    /** Reports the camera associated with the next derived lists for its pass. */
    default void viewReady(TerrainView view) {
    }

    /** Filter a captured section without changing the original search result. */
    default boolean visible(TerrainView view, RenderSection section) {
        return true;
    }

    /**
     * Opt into reusing the previous section selection for this view. The search, mesh identities and
     * viewEpoch must still match. Draw preparation, camera scopes and final vetoes use the new view.
     */
    default boolean canReuseVisibility(TerrainView previous, TerrainView current) {
        return false;
    }

    /** Bind a view for compute preparation (null pass) or for one draw pass. */
    default @Nullable TerrainScope enterView(TerrainView view, @Nullable TerrainRenderPass pass, CameraTransform camera) {
        return null;
    }

    /** Request temporary camera-specific indices for a secondary view's resortable geometry. */
    default boolean sortForView(TerrainView view, TerrainRenderPass pass, CameraTransform camera) {
        return false;
    }

    /**
     * Opt into accepting the selected geometry of this primary, unsorted pass as a batch.
     * A true result replaces per-member allowDraw calls. The selection must have checked
     * every relevant policy condition and viewEpoch must invalidate it on any change.
     * Physical range, slot, and buffer checks still run, including after beginDraw.
     */
    default boolean acceptsVisibleGeometry(TerrainView view, TerrainRenderPass pass) {
        return false;
    }

    /** A final veto for an actual batch member. Rejecting a member suppresses the entire shared batch. */
    default boolean allowDraw(TerrainView view, RenderSection section, TerrainRenderPass pass, TerrainRange range) {
        return true;
    }

    /**
     * Observe an accepted batch immediately before submission. The scope closes on return or failure.
     * Return a {@link TerrainDrawObserver} for member boundaries or command access. All other scopes
     * keep the native batch intact. Keep the renderer, draw bindings and visibility unchanged.
     */
    default @Nullable TerrainScope beginDraw(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
        return null;
    }

    /**
     * Called once after a successful submission and after the draw scope closes. The default notifies each member.
     * Override this overload to inspect compute slots and the global command base without retaining the batch.
     */
    default void submitted(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
        for (int i = 0; i < batch.memberCount(); i++) {
            var member = batch.member(i);
            submitted(view, member.section(), pass, member.range(), member.firstCommand(), member.commandCount());
        }
    }

    /** Reports a member's batch-relative command interval. GPU visibility and sample counts are separate facts. */
    default void submitted(TerrainView view, RenderSection section, TerrainRenderPass pass, TerrainRange range,
                           int firstCommand, int commandCount) {
    }

    /** Release renderer-local data after all work has reached a terminal state. */
    @Override
    default void close() {
    }
}
