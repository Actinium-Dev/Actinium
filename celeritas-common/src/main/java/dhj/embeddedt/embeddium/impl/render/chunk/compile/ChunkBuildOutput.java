package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;

/**
 * The result of a chunk rebuild task which contains any and all data that needs to be processed or uploaded on
 * the main thread. If a task is cancelled after finishing its work and not before the result is processed, the result
 * will instead be discarded.
 */
public class ChunkBuildOutput extends ChunkTaskOutput {
    public final BuiltRenderSectionData info;
    public final Reference2ReferenceMap<TerrainRenderPass, BuiltSectionMeshParts> meshes;

    public ChunkBuildOutput(RenderSection render, BuiltRenderSectionData info, Reference2ReferenceMap<TerrainRenderPass, BuiltSectionMeshParts> meshes, int buildTime) {
        super(render, buildTime);
        this.info = info;
        this.meshes = meshes;

        if (this.info != null) {
            this.info.bake();
        }
    }

    @Override
    public long uploadBytes() {
        long bytes = 0;
        for (BuiltSectionMeshParts mesh : this.meshes.values()) {
            bytes += mesh.vertexBuffer().getLength();
            if (mesh.indexBuffer() != null) bytes += mesh.indexBuffer().getLength();
        }
        return bytes;
    }

    @Override
    public void delete() {
        try {
            for (BuiltSectionMeshParts data : this.meshes.values()) data.free();
        } finally {
            super.delete();
        }
    }
}
