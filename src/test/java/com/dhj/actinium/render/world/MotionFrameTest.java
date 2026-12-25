package com.dhj.actinium.render.world;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotionFrameTest {
    @Test
    void matchesRepeatedPartsWithinEachObjectEvenIfVisitOrderChanges() {
        var before = new MotionFrame();
        var now = new MotionFrame();
        var left = new Model("zombie");
        var right = new Model("zombie");
        var limb = new Model("leg");
        var otherLimb = new Model("leg");
        var pose = new Matrix4f().rotateX(0.7f);
        var original = new Matrix4f(pose);
        var first = triangle(before, left, limb, pose, false);
        var other = triangle(before, right, limb, pose.rotationX(-0.2f), false);
        var second = triangle(before, left, limb, pose.translation(0.4f, 0, 0), false);
        var samePart = triangle(now, right, limb, pose, false);
        var firstVisit = triangle(now, left, limb, pose, false);
        var newPart = triangle(now, left, otherLimb, pose, false);
        var secondVisit = triangle(now, left, limb, pose, false);
        var extra = triangle(now, left, limb, pose, false);

        assertTrue(now.match(before));
        assertSame(other, samePart.previous);
        assertSame(first, firstVisit.previous);
        assertSame(second, secondVisit.previous);
        assertNull(newPart.previous);
        assertNull(extra.previous);
        assertTrue(original.equals(firstVisit.previous.pose, 0));
    }

    @Test
    void matchesReorderedDrawsSharingOneVertexFormatWithoutConsumingOtherPrimitives() {
        MotionFrame previous = new MotionFrame();
        MotionFrame current = new MotionFrame();
        Object entity = new Object();
        Object format = new Object();
        var pose = new Matrix4f();
        var oldTriangle = triangle(previous, entity, format, pose, false);
        var oldQuad = quad(previous, entity, format, pose);
        var newQuad = quad(current, entity, format, pose);
        var newTriangle = triangle(current, entity, format, pose, false);
        var added = quad(current, entity, format, pose);
        assertTrue(current.match(previous));
        assertSame(oldTriangle, newTriangle.previous);
        assertSame(oldQuad, newQuad.previous);
        assertNull(added.previous);
    }

    @Test
    void anUnmatchedBatchDoesNotReappearTwiceOnASecondLookup() {
        var first = new MotionFrame();
        var second = new MotionFrame();
        var candidate = new MotionFrame();
        Object owner = new Object();
        Object format = new Object();
        var pose = new Matrix4f();
        var original = triangle(first, owner, format, pose, false);
        quad(second, owner, format, pose);
        assertFalse(second.match(first));
        var matched = triangle(candidate, owner, format, pose, false);
        var additional = triangle(candidate, owner, format, pose, false);
        assertTrue(candidate.match(first));
        assertSame(original, matched.previous);
        assertNull(additional.previous);
    }

    @Test
    void remapsOnlyReplayedShadowObjectsUsingTheRendererTransformOnce() {
        var previous = new MotionFrame();
        var next = new MotionFrame();
        Object visible = new Object();
        Object hidden = new Object();
        Object part = new Object();
        var shadow = new Matrix4f().rotationY(0.65f).translate(1, -3, 5);
        var view = new Matrix4f().rotationX(-0.5f).translate(3, -4, -7);
        var local = new Matrix4f().translation(0.5f, 1, -2).rotateZ(0.8f);
        var transform = view.mul(shadow.invert(new Matrix4f()), new Matrix4f());
        var submitted = shadow.mul(local, new Matrix4f());
        var expected = view.mul(local, new Matrix4f());
        triangle(previous, visible, part, submitted, true);
        triangle(previous, hidden, part, submitted, true);
        previous.replay(visible, transform);
        previous.replay(visible, transform);

        var draw = triangle(next, visible, part, expected, false);
        var reveal = triangle(next, hidden, part, expected, false);
        assertTrue(next.match(previous));
        assertTrue(expected.equals(draw.previous.pose, 1.0e-5f));
        assertNull(reveal.previous);
    }

    @Test
    void skipsUnreplayedCandidatesAndRejectsChangedTopologyAndGaps() {
        var previous = new MotionFrame();
        var next = new MotionFrame();
        var object = new Object();
        var part = new Object();
        var pose = new Matrix4f();
        var submitted = triangle(previous, object, part, pose, false);
        var rejected = triangle(next, object, part, pose, true);
        var live = triangle(next, object, part, pose, false);
        assertTrue(next.match(previous));
        assertNull(rejected.previous);
        assertSame(submitted, live.previous);

        previous.clear();
        var quad = quad(previous, object, part, pose);
        assertFalse(previous.match(next));
        assertNull(quad.previous);

        next.clear();
        previous.clear();
        var visibleAgain = triangle(previous, object, part, pose, false);
        assertFalse(previous.match(next));
        assertNull(visibleAgain.previous);
    }

    private static MotionFrame.Surface quad(MotionFrame frame, Object owner, Object part, Matrix4f pose) {
        var draw = frame.append(owner, part, pose, null, false, 4);
        draw.reserve(4);
        draw.vertex(-1, -1, 0);
        draw.vertex(1, -1, 0);
        draw.vertex(1, 1, 0);
        draw.vertex(-1, 1, 0);
        return draw;
    }

    private static MotionFrame.Surface triangle(MotionFrame frame, Object owner, Object part, Matrix4f pose, boolean shadow) {
        var draw = frame.append(owner, part, pose, null, shadow, 3);
        draw.reserve(3);
        draw.vertex(-1, 0, 0);
        draw.vertex(0, 1, 0);
        draw.vertex(1, 0, 0);
        return draw;
    }

    private record Model(String type) {}
}
