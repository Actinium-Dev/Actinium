package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.List;
import java.util.Map;

/** Tracks renderer draws that can bypass the batch's ordering barriers. */
public final class BatchEligibility {

    public static final byte UNKNOWN = 0;
    public static final byte SAFE = 1;
    public static final byte DENIED = 2;

    private static int depth;
    private static boolean allowed;
    private static long drawsAtStart;
    private static long expectedDraws;
    private static long foreignDraws;
    private static long bracketDrawsAtStart;
    private static long bracketExpectedAtStart;
    private static int bracketDepth;
    private static int parts;
    private static long immediateParts;

    /**
     * Counts actual model-part draws, including eligibility rejections before submission.
     */
    public static long immediateParts() {
        return immediateParts;
    }
    private static boolean uncapturedState;
    private static long orderedDrawAt = -1;
    private static long orderedThrough;
    private static ModelPartBatcher.BailReason allowedBail;

    private static final List<SavedScope> isolatedScopes = new ObjectArrayList<>();
    private static int isolatedDepth;

    private static final class SavedScope {
        int depth, bracketDepth, parts;
        boolean allowed, uncapturedState;
        long orderedDrawAt, orderedThrough;
        ModelPartBatcher.BailReason allowedBail;
        long drawsAtStart, expectedDraws, foreignDraws, bracketDrawsAtStart, bracketExpectedAtStart, isolatedDrawsAtStart;

        void save(long drawCount) {
            depth = BatchEligibility.depth;
            allowed = BatchEligibility.allowed;
            uncapturedState = BatchEligibility.uncapturedState;
            orderedDrawAt = BatchEligibility.orderedDrawAt;
            orderedThrough = BatchEligibility.orderedThrough;
            allowedBail = BatchEligibility.allowedBail;
            drawsAtStart = BatchEligibility.drawsAtStart;
            expectedDraws = BatchEligibility.expectedDraws;
            foreignDraws = BatchEligibility.foreignDraws;
            bracketDrawsAtStart = BatchEligibility.bracketDrawsAtStart;
            bracketExpectedAtStart = BatchEligibility.bracketExpectedAtStart;
            bracketDepth = BatchEligibility.bracketDepth;
            parts = BatchEligibility.parts;
            isolatedDrawsAtStart = drawCount;
        }

        void restore(long drawCount) {
            ModelPartBatcher.INSTANCE.invalidateModelSubmission();
            BatchEligibility.depth = depth;
            BatchEligibility.allowed = allowed;
            BatchEligibility.uncapturedState = uncapturedState;
            BatchEligibility.orderedDrawAt = orderedDrawAt;
            BatchEligibility.orderedThrough = orderedThrough;
            BatchEligibility.allowedBail = allowedBail;
            BatchEligibility.drawsAtStart = drawsAtStart;
            BatchEligibility.expectedDraws = expectedDraws + drawCount - isolatedDrawsAtStart;
            BatchEligibility.foreignDraws = foreignDraws;
            BatchEligibility.bracketDrawsAtStart = bracketDrawsAtStart;
            BatchEligibility.bracketExpectedAtStart = bracketExpectedAtStart;
            BatchEligibility.bracketDepth = bracketDepth;
            BatchEligibility.parts = parts;
        }
    }

    private BatchEligibility() {}

    public static void beginIsolated(byte state, long drawCount) {
        if (isolatedDepth == isolatedScopes.size()) isolatedScopes.add(new SavedScope());
        isolatedScopes.get(isolatedDepth++).save(drawCount);
        depth = 0;
        bracketDepth = 0;
        begin(state, drawCount);
    }

    public static byte endIsolated(byte state, long drawCount) {
        try {
            return end(state, drawCount);
        } finally {
            isolatedScopes.get(--isolatedDepth).restore(drawCount);
        }
    }

    /** A layer can prove a model-less renderer eligible without exporting its own fallback state. */
    static void endEntityLayer(byte state, long drawCount) {
        final boolean drewParts = parts != 0;
        final byte observed = endIsolated(state, drawCount);
        if (drewParts && observed == SAFE) parts++;
    }

    public static boolean begin(byte state, long drawCount) {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        if (depth++ > 0) return allowed;
        drawsAtStart = drawCount;
        expectedDraws = 0L;
        foreignDraws = 0L;
        parts = 0;
        uncapturedState = false;
        orderedDrawAt = -1;
        orderedThrough = drawCount;
        allowedBail = null;
        bracketDepth = 0;
        allowed = state == SAFE;
        return allowed;
    }

    public static byte end(byte state, long drawCount) {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        if (--depth > 0) return state;
        allowed = false;
        GLSMHooks.resolvePendingProgram();
        if (parts == 0) return state;
        final long foreign = (drawCount - drawsAtStart) - expectedDraws;
        if (foreign > 0L) {
            foreignDraws = foreign;
            return DENIED;
        }
        if (state == DENIED) return DENIED;
        if (uncapturedState) return UNKNOWN;
        return SAFE;
    }

    /** Clears eligibility scopes after an interrupted frame. */
    public static void reset() {
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        depth = 0;
        allowed = false;
        drawsAtStart = 0L;
        expectedDraws = 0L;
        foreignDraws = 0L;
        bracketDrawsAtStart = 0L;
        bracketExpectedAtStart = 0L;
        bracketDepth = 0;
        parts = 0;
        uncapturedState = false;
        orderedDrawAt = -1;
        orderedThrough = 0;
        allowedBail = null;
        isolatedScopes.clear();
        isolatedDepth = 0;
    }

    public static boolean batchingAllowed() {
        return allowed;
    }

    static boolean insideRenderer() { return depth != 0; }

    /** The entity draw guard drains earlier geometry before this draw reaches the driver. */
    static void onOrderedImmediateDraw(long drawCount) {
        EntityShadowReplay.rejectForeignDraw();
        orderedDrawAt = drawCount;
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
    }

    /** Preparation can run more than once. Only the matching physical submission gets credit. */
    static void onDrawSubmitted(long drawsBefore, int count) {
        if (depth == 0 || orderedDrawAt != drawsBefore) return;
        orderedDrawAt = -1;
        orderedThrough = drawsBefore + count;
        expectedDraws += count;
    }

    /** Tessellator-only renderers also need a successful observation to leave UNKNOWN. */
    static void observeEntityGeometry() {
        parts++;
    }

    static void onUncapturedState() {
        EntityShadowReplay.rejectUncapturedState();
        if (depth == 0) return;
        if (!uncapturedState || allowed) ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        uncapturedState = true;
        allowed = false;
    }

    static void onBatchFlushed(long draws) {
        if (depth != 0) expectedDraws += draws;
    }

    static void onBail(ModelPartBatcher.BailReason reason) {
        EntityShadowReplay.rejectBatcherBail();
        if (depth == 0 || !allowed) return;
        if (reason == ModelPartBatcher.BailReason.INACTIVE) {
            ModelPartBatcher.INSTANCE.invalidateModelSubmission();
            allowed = false;
            return;
        }
        if (allowedBail == null) allowedBail = reason;
    }

    public static void onPartQueued() {
        parts++;
    }

    /** Marks the expected submissions before an item renderer can recurse or flush a batch. */
    public static long expectedDraws() {
        return expectedDraws;
    }

    public static void onPartFallback(long drawsBefore, long drawsNow) {
        onPartFallback(Math.max(drawsBefore, orderedThrough), drawsNow, expectedDraws);
    }

    /** Nested callbacks can already have reported part of this same draw interval. */
    public static void onPartFallback(long drawsBefore, long drawsNow, long expectedBefore) {
        immediateParts++;
        ModelPartBatcher.INSTANCE.invalidateModelSubmission();
        EntityShadowReplay.rejectPartFallback();
        parts++;
        if (!allowed) expectedDraws = expectedBefore + (drawsNow - drawsBefore);
    }

    public static void beginExpectedDraws(long drawCount) {
        if (bracketDepth++ > 0) return;
        bracketDrawsAtStart = drawCount;
        bracketExpectedAtStart = expectedDraws;
    }

    public static void endExpectedDraws(long drawCount) {
        if (--bracketDepth > 0) return;
        final long alreadyExpected = expectedDraws - bracketExpectedAtStart;
        expectedDraws += (drawCount - bracketDrawsAtStart) - alreadyExpected;
    }

    /** Records eligibility changes within the selected renderer operation. */
    public static void onStateChange(Object renderer, byte state) {
        if (state != DENIED && !(state == UNKNOWN && uncapturedState)) return;
        RenderCaptures.event(CaptureEvidence.STATE, "batch_eligibility", () -> Map.of(
            "renderer", renderer.getClass().getName(),
            "reason", state == UNKNOWN ? "scope_state_change" : "mixed_renderer",
            "foreignDraws", foreignDraws,
            "expectedDraws", expectedDraws,
            "parts", parts,
            "firstAllowedBail", allowedBail == null ? "none" : allowedBail.name()), CaptureStackSite.DETECTION);
    }

}
