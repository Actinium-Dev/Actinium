package dhj.embeddedt.embeddium.impl.render.viewport;

import dhj.embeddedt.embeddium.impl.render.viewport.frustum.Frustum;
import dhj.embeddedt.embeddium.impl.util.PositionUtil;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.RoundingMode;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.joml.Vector3ic;

public final class Viewport {
    private static final Frustum UNBOUNDED_FRUSTUM = new Frustum() {
        @Override
        public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            return true;
        }

        @Override
        public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            return FULLY_INSIDE;
        }
    };

    private final Frustum frustum;
    private final boolean bypassesTerrainFrustumCulling;
    private final CameraTransform transform;

    private final Vector3i chunkCoords;
    private final Vector3i blockCoords;

    private final @Nullable Matrix4fc vpMatrix;

    public Viewport(Frustum frustum, Vector3d position) {
        this(frustum, position, null);
    }

    public Viewport(Frustum frustum, Vector3d position, @Nullable Matrix4fc vpMatrix) {
        this.frustum = frustum;
        this.bypassesTerrainFrustumCulling = false;
        this.transform = new CameraTransform(position.x, position.y, position.z);

        this.vpMatrix = vpMatrix == null ? null : new Matrix4f(vpMatrix);

        this.chunkCoords = new Vector3i(
                PositionUtil.posToSectionCoord(position.x),
                PositionUtil.posToSectionCoord(position.y),
                PositionUtil.posToSectionCoord(position.z)
        );

        this.blockCoords = new Vector3i(position.x, position.y, position.z, RoundingMode.FLOOR);
    }

    private Viewport(Viewport source, Frustum frustum, @Nullable Matrix4fc vpMatrix, boolean bypassesTerrainFrustumCulling) {
        this.frustum = frustum;
        this.vpMatrix = vpMatrix;
        this.bypassesTerrainFrustumCulling = bypassesTerrainFrustumCulling;
        this.transform = source.transform;
        this.chunkCoords = source.chunkCoords;
        this.blockCoords = source.blockCoords;
    }

    /** Keeps the original view available for shadow receivers, particles, and other camera consumers. */
    public Viewport withTerrainFrustumCullingDisabled() {
        return new Viewport(this, this.frustum, this.vpMatrix, true);
    }

    public boolean bypassesTerrainFrustumCulling() {
        return this.bypassesTerrainFrustumCulling;
    }

    /** Supplies the main terrain search with the camera position and no screen-space rejection. */
    public Viewport terrainSearchViewport() {
        // The raster occluder rejects geometry outside the original projection.
        return this.bypassesTerrainFrustumCulling ? new Viewport(this, UNBOUNDED_FRUSTUM, null, false) : this;
    }

    public boolean isBoxVisible(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return this.frustum.testAab(
                (float)(minX - this.transform.intX) - this.transform.fracX,
                (float)(minY - this.transform.intY) - this.transform.fracY,
                (float)(minZ - this.transform.intZ) - this.transform.fracZ,
                (float)(maxX - this.transform.intX) - this.transform.fracX,
                (float)(maxY - this.transform.intY) - this.transform.fracY,
                (float)(maxZ - this.transform.intZ) - this.transform.fracZ
        );
    }

    public boolean isBoxVisible(int intOriginX, int intOriginY, int intOriginZ, float floatSize) {
        return isBoxVisible(intOriginX, intOriginY, intOriginZ, floatSize, floatSize, floatSize);
    }

    public boolean isBoxVisible(int intOriginX, int intOriginY, int intOriginZ, float floatSizeX, float floatSizeY, float floatSizeZ) {
        float floatOriginX = (intOriginX - this.transform.intX) - this.transform.fracX;
        float floatOriginY = (intOriginY - this.transform.intY) - this.transform.fracY;
        float floatOriginZ = (intOriginZ - this.transform.intZ) - this.transform.fracZ;

        return this.frustum.testAab(
                floatOriginX - floatSizeX,
                floatOriginY - floatSizeY,
                floatOriginZ - floatSizeZ,

                floatOriginX + floatSizeX,
                floatOriginY + floatSizeY,
                floatOriginZ + floatSizeZ
        );
    }

    /** Classifies a camera-relative box while preserving the fractional camera transform. */
    public int intersectCameraRelativeBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return this.frustum.intersectAab(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public @Nullable Matrix4fc getVpMatrix() {
        return this.vpMatrix;
    }

    public Frustum getFrustum() {
        return this.frustum;
    }

    /** Classifies an integer camera-relative box without changing the float-based local API. */
    public int intersectCameraRelativeBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return this.intersectCameraRelativeBox((float) minX, (float) minY, (float) minZ,
                (float) maxX, (float) maxY, (float) maxZ);
    }

    public CameraTransform getTransform() {
        return this.transform;
    }

    public Vector3ic getChunkCoord() {
        return this.chunkCoords;
    }

    public Vector3ic getBlockCoord() {
        return this.blockCoords;
    }
}
