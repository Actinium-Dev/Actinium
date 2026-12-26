package dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;

import java.util.Map;

public class ChunkBuilderSortTask extends ChunkBuilderTask<ChunkSortOutput> {
    private final RenderSection render;
    private final double cameraX, cameraY, cameraZ;
    private final int frame;
    private final Map<TerrainRenderPass, SortState.Resortable> translucentMeshes;
    private final RenderPassConfiguration<?> renderPassConfiguration;

    public ChunkBuilderSortTask(RenderSection render, double cameraX, double cameraY, double cameraZ, int frame, Map<TerrainRenderPass, SortState.Resortable> translucentMeshes, RenderPassConfiguration<?> renderPassConfiguration) {
        this.render = render;
        this.cameraX = cameraX;
        this.cameraY = cameraY;
        this.cameraZ = cameraZ;
        this.frame = frame;
        this.translucentMeshes = translucentMeshes;
        this.renderPassConfiguration = renderPassConfiguration;
    }

    @Override
    public RenderSection captureSection() { return render; }

    @Override
    public TerrainWork.Phase terrainPhase() { return TerrainWork.Phase.SORT; }

    @Override
    public ChunkSortOutput execute(ChunkBuildContext context, CancellationToken cancellationSource) {
        var meshes = new Reference2ReferenceOpenHashMap<TerrainRenderPass, ChunkSortOutput.SortedMesh>();
        var admission = terrainTask();
        boolean transferred = false;
        try {
            for (var entry : translucentMeshes.entrySet()) {
                if (admission != null && (cancellationSource.isCancelled() || !admission.valid())) return null;
                var sortInfo = entry.getValue();
                var primitiveType = this.renderPassConfiguration.getPrimitiveTypeForPass(entry.getKey());
                var indices = new NativeBuffer(primitiveType.getIndexBufferSize(sortInfo.quadCount()));
                meshes.put(entry.getKey(), new ChunkSortOutput.SortedMesh(indices));
                primitiveType.generateSortedIndexBuffer(indices.getDirectBuffer(), sortInfo.quadCount(), sortInfo,
                    (float) (cameraX - render.getOriginX()), (float) (cameraY - render.getOriginY()),
                    (float) (cameraZ - render.getOriginZ()));
            }
            var output = new ChunkSortOutput(render, this.frame, meshes);
            transferred = true;
            return output;
        } finally {
            if (!transferred) {
                for (var mesh : meshes.values()) mesh.indexData().free();
            }
        }
    }
}
