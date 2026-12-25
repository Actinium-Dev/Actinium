package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.mixinterface.features.iris.ModelBoxAccess;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.resourcepack.cem.CemBox;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumHand;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;

/** Captures depth-writing geometry from the main view for paired, per-vertex reprojection. */
public final class DynamicMotion implements AutoCloseable {
    private static DynamicMotion active;

    private MotionFrame current = new MotionFrame();
    private MotionFrame previous = new MotionFrame();
    private final ArrayList<Scope> scopes = new ArrayList<>();
    private MotionRasterizer rasterizer;
    private Thread renderThread;
    private boolean nativeHands;
    private int depth;

    void begin(boolean invalidate) {
        if (active != null || renderThread != null) throw new IllegalStateException("A motion capture is already open");
        if (invalidate) previous.clear();
        renderThread = Thread.currentThread();
        nativeHands = false;
        active = this;
    }

    void beginNativeHands(boolean invalidate) {
        begin(invalidate);
        nativeHands = true;
    }

    /** Detaches hooks while the candidate waits for the real window swap. */
    void finishCapture() {
        if (active != this || renderThread != Thread.currentThread() || depth != 0) {
            throw new IllegalStateException("Motion capture is incomplete");
        }
        active = null;
    }

    private void requireFinished() {
        if (active == this || renderThread != Thread.currentThread()) {
            throw new IllegalStateException("Motion capture has not finished");
        }
    }

    /** Passing a null owner also suspends capture of an enclosing model for outlines and effects. */
    public static int beginObject(Object owner) {
        return enter(owner, null);
    }

    static int beginHand(EnumHand hand, TemporalProjection projection) {
        return enter(hand, projection);
    }

    static int beginNativeHand(EnumHand hand) {
        DynamicMotion capture = active;
        if (capture == null || !capture.nativeHands || capture.renderThread != Thread.currentThread()) return 0;
        return enter(hand, nativeProjection());
    }

    private static TemporalProjection nativeProjection() {
        var projection = TemporalProjection.read(GL11.GL_PROJECTION_MATRIX);
        return new TemporalProjection(projection, projection);
    }

    private static int enter(Object owner, TemporalProjection hand) {
        DynamicMotion capture = active;
        if (capture == null || capture.renderThread != Thread.currentThread()) return 0;
        if (capture.depth == capture.scopes.size()) capture.scopes.add(new Scope());
        Scope scope = capture.scopes.get(capture.depth);
        boolean shadow = InternalShadowRenderingState.areShadowsCurrentlyBeingRendered();
        if (RenderWorldRecursionGuard.isNested() || DepthEcho.replaying() || shadow && !EntityShadowReplay.isRecording()) {
            owner = null;
        }
        if (capture.depth > 0 && owner != null && hand == null) {
            Scope parent = capture.scopes.get(capture.depth - 1);
            if (parent.owner == null || parent.hand != null) {
                owner = parent.owner;
                hand = parent.hand;
            }
        }
        if (capture.nativeHands && owner != null && hand == null) hand = nativeProjection();
        scope.owner = owner;
        scope.hand = hand;
        scope.shadow = shadow;
        return ++capture.depth;
    }

    /** Releases the scope and restores any enclosing entity or first-person hand. */
    public static void endObject(int token) {
        if (token == 0) return;
        DynamicMotion capture = active;
        if (capture == null || token != capture.depth) throw new IllegalStateException("Mismatched motion capture scope");
        capture.scopes.get(--capture.depth).clear();
    }

    /** Uses the same shadow-to-view transform that the replayed batch applies to its model vertices. */
    public static void replay(Object owner, Matrix4fc mainFromShadow) {
        DynamicMotion capture = active;
        if (capture != null && capture.renderThread == Thread.currentThread() && !RenderWorldRecursionGuard.isNested()) {
            capture.current.replay(owner, mainFromShadow);
        }
    }

    /** Allows the GPU pose path to avoid resolving a node on the CPU when capture is inactive. */
    public static boolean tracking() {
        if (!trackingOwner()) return false;
        var state = GLSMDepthStencilAlpha.getDepthState();
        return GLSMDepthStencilAlpha.getDepthTest().isEnabled() && state.isEffectiveMaskEnabled()
            && state.getFunc() != GL11.GL_EQUAL && state.getFunc() != GL11.GL_NEVER;
    }

    private static boolean trackingOwner() {
        DynamicMotion capture = active;
        if (capture == null || capture.renderThread != Thread.currentThread() || capture.depth == 0) return false;
        Scope scope = capture.scopes.get(capture.depth - 1);
        if (scope.owner == null || scope.shadow && !EntityShadowReplay.recordsGeometry()) return false;
        return !RenderWorldRecursionGuard.isNested()
            && !DisplayListManager.isRecording() && !DepthEcho.replaying()
            && !TessellatorManager.shouldInterceptBufferBuilderDraw();
    }

    private static MotionFrame.Surface surface(Object part, Matrix4fc modelView, int corners) {
        Scope scope = active.scopes.get(active.depth - 1);
        var sample = active.current.append(scope.owner, part, modelView, scope.hand, scope.shadow, corners);
        var viewport = GLSMRasterizer.getViewportState();
        sample.near = viewport.depthRangeNear;
        sample.far = viewport.depthRangeFar;
        return sample;
    }

    /** Copies the actual box faces, including any dilation, mirroring or per-part scale. */
    public static void model(ModelRenderer part, float scale, Matrix4fc pose) {
        if (!tracking() || part.cubeList.isEmpty()) return;
        var sample = surface(part, pose, 4);
        for (int i = 0; i < part.cubeList.size(); i++) {
            var box = part.cubeList.get(i);
            var sprite = box instanceof CemBox cem ? cem.spriteQuads(scale) : null;
            var quads = sprite == null ? ((ModelBoxAccess) box).actinium$getQuadList() : sprite;
            float factor = sprite == null ? scale : 1;
            sample.reserve(sample.count / 3 + quads.length * 4);
            for (var quad : quads) {
                for (int v = 0; v < 4; v++) {
                    var p = quad.vertexPositions[v].vector3D;
                    sample.vertex((float) (p.x * factor), (float) (p.y * factor), (float) (p.z * factor));
                }
            }
        }
    }

    /** Samples an immutable item model before RenderItem applies its half-block translation. */
    public static boolean item(IBakedModel model) {
        if (!tracking() || model == null || !FastLitItemDisplayListCache.isStableModel(model) || model.isBuiltInRenderer()) {
            return false;
        }
        var geometry = DroppedItemInstancer.modelGeometry(model);
        if (!geometry.itemFormat() || geometry.quads().isEmpty()) return false;
        var sample = surface(model, GLStateManager.ctx().modelViewMatrix, 4);
        sample.pose.translate(-0.5f, -0.5f, -0.5f);
        var quads = geometry.quads();
        sample.reserve(quads.size() * 4);
        for (int i = 0; i < quads.size(); i++) {
            var quad = quads.get(i);
            int stride = quad.getFormat().getIntegerSize();
            int[] data = quad.getVertexData();
            for (int v = 0; v < 4; v++) {
                int offset = v * stride;
                sample.vertex(Float.intBitsToFloat(data[offset]), Float.intBitsToFloat(data[offset + 1]),
                    Float.intBitsToFloat(data[offset + 2]));
            }
        }
        return true;
    }

    /** Retains the shared template's immutable source positions without duplicating them per tile. */
    public static void template(TemplateBuffer template, TesrMaterial material) {
        if (!trackingOwner() || material.isNoDepthWrite() || material.isDepthEqual()) return;
        int corners = corners(template.drawMode);
        if (corners == 0 || template.vertexCount == 0 || template.vertexCount % corners != 0) return;
        var sample = surface(template, GLStateManager.ctx().modelViewMatrix, corners);
        sample.packed = template.data;
        sample.count = template.vertexCount * 3;
    }

    private static int corners(int mode) {
        return switch (mode) {
            case GL11.GL_QUADS -> 4;
            case GL11.GL_TRIANGLES -> 3;
            default -> 0;
        };
    }

    /** Captures only the caller's portion of a shared Forge batch, before the translucent sort. */
    public static void vertices(BufferBuilder buffer, int firstVertex) {
        if (!tracking()) return;
        int count = buffer.getVertexCount() - firstVertex;
        int corners = corners(buffer.getDrawMode());
        if (corners == 0 || count <= 0 || count % corners != 0) return;
        var format = buffer.getVertexFormat();
        // Dynamic item models only expose their final geometry through this buffer.
        if (format == DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL
            || format == DefaultVertexFormats.ITEM && DroppedItemInstancer.capturedItemMotion()) return;
        for (int i = 0; i < format.getElementCount(); i++) {
            var element = format.getElement(i);
            if (!element.isPositionElement()) continue;
            if (element.getType() != VertexFormatElement.EnumType.FLOAT || element.getElementCount() != 3) return;
            var sample = surface(format, GLStateManager.ctx().modelViewMatrix, corners);
            sample.reserve(count);
            var vertices = buffer.getByteBuffer();
            int stride = format.getSize();
            int offset = firstVertex * stride + format.getOffset(i);
            for (int v = 0; v < count; v++, offset += stride) {
                sample.vertex(vertices.getFloat(offset), vertices.getFloat(offset + 4), vertices.getFloat(offset + 8));
            }
            return;
        }
    }

    MotionVectorFrame overlay(MotionVectorFrame base, int sceneDepth, CameraMatrices camera, ProjectionJitter extraJitter) {
        requireFinished();
        if (camera.previous() == null || !current.match(previous)) return base;
        if (rasterizer == null) rasterizer = new MotionRasterizer();
        rasterizer.render(current, base, sceneDepth, camera, extraJitter);
        return new MotionVectorFrame(base.texture(), base.size(), Coverage.CAMERA_AND_DYNAMIC_OBJECTS);
    }

    void drawNativeHands(MotionVectorFrame target, int handDepth) {
        requireFinished();
        if (!nativeHands) throw new IllegalStateException("A native hand capture is required");
        if (!current.match(previous)) return;
        if (rasterizer == null) rasterizer = new MotionRasterizer();
        rasterizer.renderHands(current, target, handDepth);
    }

    void commit() {
        requireFinished();
        renderThread = null;
        MotionFrame old = previous;
        previous = current;
        current = old;
        current.clear();
    }

    void reset() {
        if (active == this) active = null;
        renderThread = null;
        while (depth > 0) scopes.get(--depth).clear();
        previous.clear();
        current.clear();
    }

    void abandon() {
        reset();
        if (rasterizer != null) rasterizer.abandon();
        rasterizer = null;
    }

    @Override
    public void close() {
        reset();
        if (rasterizer != null) rasterizer.close();
        rasterizer = null;
    }

    private static final class Scope {
        Object owner;
        TemporalProjection hand;
        boolean shadow;

        void clear() {
            owner = null;
            hand = null;
        }
    }
}
