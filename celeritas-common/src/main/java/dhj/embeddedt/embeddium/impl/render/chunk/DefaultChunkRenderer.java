package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProvider;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProviderHolder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands.Kind;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawObserver;
import dhj.embeddedt.embeddium.impl.gl.array.GlVertexArray;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeBinding;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.IndirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlVertexArrayTessellation;
import dhj.embeddedt.embeddium.impl.gl.tessellation.TessellationBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.IndividualDrawEmitter;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.TerrainVertexBufferBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.culling.MultiDrawModeResolver;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulledMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.List;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;

public abstract class DefaultChunkRenderer extends ShaderChunkRenderer {
    private static final Logger LOGGER = LogManager.getLogger("EmbeddiumChunkRenderer");
    private static MultiDrawMode lastLoggedMultiDrawMode;

    /**
     * Resolved multidraw mode; selects the storage format of assembled batches and how they are executed.
     */
    protected final MultiDrawMode multiDrawMode;

    /**
     * Scratch batch used only when a chunk animation provider is active: animated sections are diverted
     * per frame, so their region batch is rebuilt instead of served from the per-storage batch cache.
     * Always uses the direct layout so that animated sections can be replayed from it individually.
     */
    private final DirectMultiDrawBatch batch = new DirectMultiDrawBatch(MultiDrawBatch.MAX_COMMAND_COUNT);

    /**
     * Dedicated emitter for sections which are currently animating. Animated sections are drawn
     * one-by-one after the region batch with their own model offset, since a single region
     * transform cannot express per-section translations.
     */
    private final IndividualDrawEmitter individualEmitter = new IndividualDrawEmitter();

    private final Reference2ReferenceMap<ChunkPrimitiveType, SharedQuadIndexBuffer> sharedIndexBuffers;

    /**
     * Resolves the tessellation a region batch draws through.
     */
    private final BatchAssembler.TessellationProvider tessellationProvider = this::prepareTessellation;

    private TerrainRenderPass currentRenderPass;
    private GlVertexFormat currentVertexFormat;

    public DefaultChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration, FogService fogService) {
        super(device, renderPassConfiguration, fogService);

        this.multiDrawMode = selectMultiDrawMode(device);
        this.sharedIndexBuffers = new Reference2ReferenceOpenHashMap<>();
    }

    private static MultiDrawMode selectMultiDrawMode(RenderDevice device) {
        MultiDrawMode mode = MultiDrawModeResolver.resolve();

        if (mode != lastLoggedMultiDrawMode) {
            lastLoggedMultiDrawMode = mode;
            LOGGER.info(
                "Chunk multidraw mode: selected={}, directFunction={}, indirectSupported={}",
                mode.id(),
                device.getDeviceFunctions().multidrawFunctions(),
                MultiDrawModeResolver.supportsMultiDrawIndirect()
            );
        }

        return mode;
    }

    protected boolean useBlockFaceCulling() {
        return true;
    }

    /**
     * {@return the cache key of the batch slot this pass draws from} Overrides bind additional views to their own
     * slot so that each view keeps its own assembled batch.
     */
    protected SectionRenderDataStorage.BatchCacheParams batchCacheParams(boolean useBlockFaceCulling) {
        return SectionRenderDataStorage.BatchCacheParams.of(useBlockFaceCulling, 0);
    }

    protected final SharedQuadIndexBuffer getSharedIndexBuffer(ChunkPrimitiveType type, CommandList commandList) {
        var buffer = this.sharedIndexBuffers.get(type);
        if (buffer == null) {
            buffer = new SharedQuadIndexBuffer(commandList, type);
            this.sharedIndexBuffers.put(type, buffer);
        }
        return buffer;
    }

    protected abstract void configureShaderInterface(ChunkShaderInterface shader);

    @Override
    public void render(ChunkRenderMatrices matrices,
                       CommandList commandList,
                       ChunkRenderListIterable renderLists,
                       TerrainRenderPass renderPass,
                       CameraTransform occlusionCamera,
                       CameraTransform camera) {
        if (!renderLists.hasPass(renderPass)) {
            return;
        }

        long timestamp = System.nanoTime();
        ChunkAnimationProvider animationProvider = prepareTerrainPass(matrices, renderLists, renderPass, occlusionCamera, camera, timestamp);
        this.begin(renderPass);
        try (var vertexBinding = this.activeProgram != null && renderPass.vertexFetchMode().isPulled()
                ? this.bindTerrainVertexBuffer(renderPass) : null) {
            this.drawPass(matrices, commandList, renderLists, renderPass, occlusionCamera, camera, vertexBinding, timestamp, animationProvider);
        } finally {
            this.end(renderPass);
        }
    }

    /** A pre-draw pass can sample section animations once and share them with the draw. */
    protected @Nullable ChunkAnimationProvider prepareTerrainPass(ChunkRenderMatrices matrices, ChunkRenderListIterable lists,
                                                                 TerrainRenderPass pass, CameraTransform occlusionCamera,
                                                                 CameraTransform camera, long timestamp) {
        return ChunkAnimationProviderHolder.getProvider();
    }

    private TerrainVertexBufferBinding bindTerrainVertexBuffer(TerrainRenderPass pass) {
        var mode = pass.vertexFetchMode();
        int samplerUnit = mode == VertexFetchMode.PULLED ? this.activeProgram.getInterface().getVertexDataTextureUnit() : -1;
        return new TerrainVertexBufferBinding(mode, this.device, samplerUnit);
    }

    private void drawPass(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                          TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera,
                          TerrainVertexBufferBinding vertexBinding, long timestamp, @Nullable ChunkAnimationProvider animationProvider) {
        if (this.activeProgram == null) return;
        var oldPass = this.currentRenderPass;
        var oldFormat = this.currentVertexFormat;
        GLDebug.pushGroup(renderPass.name() + " terrain pass");
        try {
            boolean checkDrawErrors = RenderDebugHooksHolder.shouldCaptureGlState();
            long totalStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
            long fillNanos = 0L;
            long tessellationNanos = 0L;
            long uniformsNanos = 0L;
            long drawNanos = 0L;
            int regions = 0;
            int batches = 0;
            int commands = 0;
            boolean useBlockFaceCulling = this.useBlockFaceCulling();

            ChunkShaderInterface shader = this.activeProgram.getInterface();
            shader.setProjectionMatrix(matrices.projection());
            shader.setModelViewMatrix(matrices.modelView());

            var primitiveType = shader.getPrimitiveType();

            Iterator<ChunkRenderList> iterator = renderLists.iterator(renderPass.isReverseOrder());

            this.currentRenderPass = renderPass;
            this.currentVertexFormat = this.renderPassConfiguration.getVertexTypeForPass(this.currentRenderPass).getVertexFormat();

            this.configureShaderInterface(shader);

            float[] animationOffsetBuffer = animationProvider != null ? new float[3] : null;

            useBlockFaceCulling = useBlockFaceCulling && renderPass.allowsBlockFaceCulling() && !renderPass.isSorted();
            var cacheParams = this.batchCacheParams(useBlockFaceCulling);

            while (iterator.hasNext()) {
                ChunkRenderList renderList = iterator.next();

                var region = renderList.getRegion();
                var storage = region.getStorage(renderPass);

                if (storage == null) {
                    continue;
                }

                regions++;
                long fillStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();

                MultiDrawBatch batch = null;
                GlTessellation tessellation = null;
                List<CachedBatch.PageBatch> pageBatches = List.of();
                IndirectMultiDrawBatch ephemeralBatch = null;
                ObjectArrayList<AnimatedSectionDraw> animatedSections = null;

                try {
                    if (animationProvider != null && region.hasMultipleGeometryPages()) {
                        animatedSections = collectSectionDraws(region, storage, renderList, occlusionCamera, renderPass,
                                useBlockFaceCulling, animationProvider, animationOffsetBuffer);
                    } else if (animationProvider != null) {
                        ObjectArrayList<AnimatedSectionDraw> diverted = new ObjectArrayList<>();
                        animatedSections = diverted;
                        if (this.multiDrawMode == MultiDrawMode.INDIRECT) {
                            batch = ephemeralBatch = new IndirectMultiDrawBatch(MultiDrawBatch.MAX_COMMAND_COUNT);
                        } else {
                            batch = this.batch;
                        }
                        BatchAssembler.fillRegion(batch, region, storage, renderList, occlusionCamera, renderPass,
                                useBlockFaceCulling, animationProvider, animationOffsetBuffer,
                                (animatedStorage, sectionIndex, slices, offsetX, offsetY, offsetZ) ->
                                        diverted.add(new AnimatedSectionDraw(animatedStorage, sectionIndex, slices,
                                                offsetX, offsetY, offsetZ)));
                        if (ephemeralBatch != null) {
                            batch.upload(commandList);
                        }
                    } else {
                        var cached = this.getRegionBatch(commandList, region, storage, renderList, occlusionCamera,
                                renderPass, cacheParams);
                        batch = cached.getBatch();
                        tessellation = cached.getTessellation();
                        pageBatches = cached.getPageBatches();
                    }

                    if (fillStartNanos != 0L) {
                        fillNanos += System.nanoTime() - fillStartNanos;
                    }

                    MultiDrawBatch singleBatch = batch;
                    GlTessellation singleTessellation = tessellation;
                    if (singleBatch != null && !singleBatch.isEmpty() || !pageBatches.isEmpty()
                            || animatedSections != null && !animatedSections.isEmpty()) {
                        long uniformsStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                        setModelMatrixUniforms(shader, region, camera);
                        shader.setSectionFadeProgress(timestamp, region.getSectionLoadTimes(), region.getNewestSectionLoadTime());
                        if (uniformsStartNanos != 0L) {
                            uniformsNanos += System.nanoTime() - uniformsStartNanos;
                        }
                    }

                    int drawCount = pageBatches.isEmpty() ? (singleBatch != null && !singleBatch.isEmpty() ? 1 : 0)
                            : pageBatches.size();
                    for (int drawIndex = 0; drawIndex < drawCount; drawIndex++) {
                        var pageDraw = pageBatches.isEmpty() ? null : pageBatches.get(drawIndex);
                        batch = pageDraw == null ? singleBatch : pageDraw.batch();
                        tessellation = pageDraw == null ? singleTessellation : pageDraw.tessellation();
                        if (vertexBinding != null) {
                            vertexBinding.bind(pageDraw == null ? region.getResources().getGeometryPage(0) : pageDraw.page());
                        }
                        if (!renderPass.isSorted()) {
                            getSharedIndexBuffer(renderPassConfiguration.getPrimitiveTypeForPass(renderPass), commandList)
                                .ensureCapacity(commandList, batch.getIndexBufferSize());
                        }

                        if (tessellation == null) {
                            long tessellationStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                            tessellation = this.prepareTessellation(commandList, region, renderPass);
                            if (tessellationStartNanos != 0L) {
                                tessellationNanos += System.nanoTime() - tessellationStartNanos;
                            }
                        }

                        var membership = batch.terrainCommands();
                        if (storage.tracksTerrain() && !(batch instanceof GpuCulledMultiDrawBatch)) {
                            var page = pageDraw == null ? region.getResources().getGeometryPage(0) : pageDraw.page();
                            if (membership == null || !(renderLists instanceof SortedRenderLists lists)
                                || !membership.allow(lists, renderList, renderPass, page, tessellation, batch.size())) continue;
                        }
                        batches++;
                        commands += batch.size();
                        long drawStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                        try (CaptureScope ignored = TerrainCapture.batch(batch, region, storage, renderPass.name(), multiDrawMode.id(), 0, 0, 0)) {
                            if (membership == null) {
                                this.executeBatch(commandList, batch, tessellation, primitiveType);
                            } else {
                                this.drawWithObserver(commandList, batch, tessellation, primitiveType,
                                    (SortedRenderLists) renderLists, renderPass, false);
                            }
                        }
                        if (checkDrawErrors) {
                            RenderDebugHooksHolder.checkDrawError("chunk-region:after-draw", renderPass.name(), primitiveType.getId(),
                                0, 0, batch.size(), null, -1, -1);
                        }
                        if (drawStartNanos != 0L) {
                            drawNanos += System.nanoTime() - drawStartNanos;
                        }
                    }
                } finally {
                    if (ephemeralBatch != null) {
                        if (region.terrainRetirement() != null) {
                            var buffer = ephemeralBatch.detachBuffer();
                            if (buffer != null) region.terrainRetirement().retire(buffer);
                        }
                        ephemeralBatch.delete(commandList);
                    }
                }

                if (animatedSections != null && !animatedSections.isEmpty()) {
                    long animatedStartNanos = RenderDebugHooksHolder.beginRenderGlobalStageTiming();
                    drawAnimatedSections(animatedSections, shader, region, camera, commandList,
                            primitiveType, renderPass, checkDrawErrors, vertexBinding, renderLists, renderList);
                    if (animatedStartNanos != 0L) {
                        drawNanos += System.nanoTime() - animatedStartNanos;
                    }
                }
            }

            if (totalStartNanos != 0L) {
                RenderDebugHooksHolder.recordTerrainRendererTiming(
                    renderPass.name(),
                    System.nanoTime() - totalStartNanos,
                    fillNanos,
                    tessellationNanos,
                    uniformsNanos,
                    drawNanos,
                    regions,
                    batches,
                    commands
                );
            }
        } finally {
            this.currentVertexFormat = oldFormat;
            this.currentRenderPass = oldPass;
            GLDebug.popGroup();
        }
    }

    private static ObjectArrayList<AnimatedSectionDraw> collectSectionDraws(RenderRegion region,
                                                                           SectionRenderDataStorage storage,
                                                                           ChunkRenderList list,
                                                                           CameraTransform camera,
                                                                           TerrainRenderPass pass,
                                                                           boolean cullFaces,
                                                                           ChunkAnimationProvider provider,
                                                                           float[] offsets) {
        var draws = new ObjectArrayList<AnimatedSectionDraw>();
        int count = list.getSectionsWithGeometryCount();
        int cursor = pass.isReverseOrder() ? count - 1 : 0;
        int step = pass.isReverseOrder() ? -1 : 1;
        for (int i = 0; i < count; i++, cursor += step) {
            int index = list.geometrySectionIndex(cursor);
            int slices = BatchAssembler.facingMask(region, camera, index, cullFaces) & storage.getSliceMask(index);
            if (slices == 0) continue;
            var section = region.getSection(index);
            boolean animated = section != null && provider.getSectionOffset(section, offsets);
            draws.add(new AnimatedSectionDraw(storage, index, slices,
                    animated ? offsets[0] : 0, animated ? offsets[1] : 0, animated ? offsets[2] : 0));
        }
        return draws;
    }

    /**
     * {@return the batch of one region for {@code cacheParams}, rebuilt and re-stored when the cached batch no
     * longer matches the render list or the camera} The rebuilt batch takes over the buffer of the retired one, so
     * the rebuild does not have to create a buffer name. The batch is assembled with
     * {@link SectionRenderDataStorage.BatchCacheParams#useBlockFaceCulling() the culling mode of its key}, so the
     * culling mode a batch was built with and the key it is stored under cannot disagree.
     */
    protected CachedBatch getRegionBatch(CommandList commandList,
                                         RenderRegion region,
                                         SectionRenderDataStorage storage,
                                         ChunkRenderList renderList,
                                         CameraTransform occlusionCamera,
                                         TerrainRenderPass renderPass,
                                         SectionRenderDataStorage.BatchCacheParams cacheParams) {
        CachedBatch cached = storage.getCachedMultiDrawBatch(commandList, cacheParams);

        if (cached != null && cached.isValidFor(renderList,
                occlusionCamera.intX, occlusionCamera.intY, occlusionCamera.intZ)) {
            return cached;
        }

        if (cached != null) {
            storage.retireCachedMultiDrawBatch(commandList, cacheParams);
        }

        cached = BatchAssembler.createCachedBatch(region, storage, renderList, occlusionCamera, renderPass,
                cacheParams.useBlockFaceCulling(), commandList, this.multiDrawMode, this.tessellationProvider);

        storage.storeCachedMultiDrawBatch(commandList, cacheParams, cached);

        return cached;
    }

    /**
     * Draws one assembled region batch. INDIVIDUAL mode issues one draw call per command through the individual
     * emitter, the other modes hand the batch to its own execute. Subclasses with a different command shape override
     * this.
     */
    protected void executeBatch(CommandList commandList, MultiDrawBatch batch, GlTessellation tessellation,
                                GlPrimitiveType primitiveType) {
        if (this.multiDrawMode == MultiDrawMode.INDIVIDUAL) {
            // INDIVIDUAL batches use the direct storage layout.
            this.individualEmitter.executeBatch(commandList, tessellation, primitiveType, (DirectMultiDrawBatch) batch);
            return;
        }

        batch.execute(commandList, tessellation, primitiveType);
    }

    private void drawWithObserver(CommandList commands, MultiDrawBatch batch, GlTessellation tessellation,
                                  GlPrimitiveType primitive, SortedRenderLists lists, TerrainRenderPass pass,
                                  boolean animated) {
        var membership = batch.terrainCommands();
        if (membership == null) return;
        try (var draw = membership.beginDraw(lists, pass)) {
            if (draw == null) return;
            try (var observer = draw.openObserver()) {
                if (observer instanceof TerrainDrawObserver members) {
                    Kind kind = animated ? Kind.ANIMATED : this.multiDrawMode == MultiDrawMode.INDIVIDUAL
                        ? Kind.INDIVIDUAL : batch instanceof IndirectMultiDrawBatch ? Kind.INDIRECT : Kind.DIRECT;
                    draw.observe(members, kind);
                }
                if (!draw.readyToSubmit()) return;
                if (animated) {
                    this.individualEmitter.executeBatch(commands, tessellation, primitive, (DirectMultiDrawBatch) batch);
                } else {
                    this.executeBatch(commands, batch, tessellation, primitive);
                }
                draw.complete();
            }
        }
    }

    /**
     * Draws sections that are currently animating, one at a time, with the per-section offset
     * added to the region model offset. The region offset is restored afterwards.
     */
    private void drawAnimatedSections(ObjectArrayList<AnimatedSectionDraw> animatedSections,
                                      ChunkShaderInterface shader,
                                      RenderRegion region,
                                      CameraTransform camera,
                                      CommandList commandList,
                                      GlPrimitiveType primitiveType,
                                      TerrainRenderPass pass,
                                      boolean checkDrawErrors,
                                      TerrainVertexBufferBinding vertexBinding,
                                      ChunkRenderListIterable renderLists,
                                      ChunkRenderList list) {
        float baseX = getCameraTranslation(region.getOriginX(), camera.intX, camera.fracX);
        float baseY = getCameraTranslation(region.getOriginY(), camera.intY, camera.fracY);
        float baseZ = getCameraTranslation(region.getOriginZ(), camera.intZ, camera.fracZ);

        final var drawCount = animatedSections.size();
        final Object[] drawArray = animatedSections.elements();
        var resources = region.getResources();
        RenderRegion.GeometryPage boundPage = null;
        GlTessellation tessellation = null;
        try {
            for (int i = 0; i < drawCount; i++) {
                AnimatedSectionDraw draw = (AnimatedSectionDraw) drawArray[i];
                if (draw.storage().tracksTerrain() && list.terrainSection(draw.sectionIndex()) == null) continue;
                var page = resources.getGeometryPage(draw.storage().getGeometryArena(draw.sectionIndex()));
                if (page != boundPage) {
                    if (vertexBinding != null) vertexBinding.bind(page);
                    tessellation = this.prepareTessellation(commandList, region, pass, page);
                    boundPage = page;
                }
                shader.setRegionOffset(baseX + draw.offsetX(), baseY + draw.offsetY(), baseZ + draw.offsetZ());
                this.batch.clear();
                BatchAssembler.fillSection(this.batch, draw.storage(), draw.sectionIndex(), draw.slices());
                var membership = this.batch.terrainCommands();
                if (draw.storage().tracksTerrain() && (membership == null || !(renderLists instanceof SortedRenderLists lists)
                    || !membership.allow(lists, list, pass, page, tessellation, this.batch.size()))) continue;
                if (!pass.isSorted() && !this.batch.isEmpty()) {
                    this.getSharedIndexBuffer(this.renderPassConfiguration.getPrimitiveTypeForPass(pass), commandList)
                            .ensureCapacity(commandList, this.batch.getIndexBufferSize());
                }
                try (CaptureScope ignored = TerrainCapture.batch(this.batch, region, draw.storage(), pass.name(), "animated_individual",
                        draw.offsetX(), draw.offsetY(), draw.offsetZ())) {
                    if (membership == null) {
                        this.individualEmitter.executeBatch(commandList, tessellation, primitiveType, this.batch);
                    } else {
                        this.drawWithObserver(commandList, this.batch, tessellation, primitiveType,
                            (SortedRenderLists) renderLists, pass, true);
                    }
                }
                if (checkDrawErrors) {
                    RenderDebugHooksHolder.checkDrawError("chunk-animated:after-draw", pass.name(), primitiveType.getId(),
                        0, 0, this.batch.size(), null, -1, -1);
                }
            }
        } finally {
            shader.setRegionOffset(baseX, baseY, baseZ);
        }
    }

    private record AnimatedSectionDraw(SectionRenderDataStorage storage, int sectionIndex, int slices,
                                       float offsetX, float offsetY, float offsetZ) {
    }

    private static void setModelMatrixUniforms(ChunkShaderInterface shader, RenderRegion region, CameraTransform camera) {
        float x = getCameraTranslation(region.getOriginX(), camera.intX, camera.fracX);
        float y = getCameraTranslation(region.getOriginY(), camera.intY, camera.fracY);
        float z = getCameraTranslation(region.getOriginZ(), camera.intZ, camera.fracZ);

        shader.setRegionOffset(x, y, z);
    }

    private static float getCameraTranslation(int chunkBlockPos, int cameraBlockPos, float cameraPos) {
        return (chunkBlockPos - cameraBlockPos) - cameraPos;
    }

    /**
     * {@return the tessellation this region draws {@code pass} through}
     */
    protected GlTessellation prepareTessellation(CommandList commandList, RenderRegion region, TerrainRenderPass pass) {
        var resources = region.getResources();
        var key = pass.tessellationKey();

        var tessellation = resources.getTessellation(key);

        if (tessellation == null) {
            tessellation = this.createRegionTessellation(commandList, resources);
            resources.updateTessellation(commandList, key, tessellation);
        }

        return tessellation;
    }

    private GlTessellation prepareTessellation(CommandList commands, RenderRegion region, TerrainRenderPass pass,
                                               RenderRegion.GeometryPage page) {
        var resources = region.getResources();
        if (page == null || page == resources.getGeometryPage(0)) {
            return this.prepareTessellation(commands, region, pass);
        }
        var key = pass.tessellationKey();
        var tessellation = page.getTessellation(key);
        if (tessellation == null) {
            tessellation = this.createTessellation(commands, this.makeTessellationBindings(commands, resources, page));
            page.updateTessellation(commands, key, tessellation);
        }
        return tessellation;
    }

    private GlVertexAttributeBinding[] generateVertexAttributeBindings() {
        var attributes = this.currentVertexFormat.getAttributes();
        var bindings = new GlVertexAttributeBinding[attributes.size()];
        int i = 0;
        for (var attr : attributes) {
            bindings[i] = new GlVertexAttributeBinding(i, attr);
            i++;
        }
        return bindings;
    }

    protected TessellationBinding[] makeTessellationBindingArray(CommandList commandList, RenderRegion.DeviceResources resources) {
        return this.makeTessellationBindings(commandList, resources, resources.getGeometryPage(0));
    }

    private TessellationBinding[] makeTessellationBindings(CommandList commandList, RenderRegion.DeviceResources resources,
                                                            RenderRegion.GeometryPage page) {
        var indexBuffer = this.currentRenderPass.isSorted() ? resources.getIndexBuffer()
                : this.getSharedIndexBuffer(this.currentRenderPass.primitiveType(), commandList).getBufferObject();
        var elements = TessellationBinding.forElementBuffer(indexBuffer);
        if (this.currentRenderPass.vertexFetchMode().isPulled()) {
            return new TessellationBinding[] { elements };
        }
        return new TessellationBinding[] {
                TessellationBinding.forVertexBuffer(page.getVertexBuffer(), this.generateVertexAttributeBindings()),
                elements
        };
    }

    protected GlTessellation createRegionTessellation(CommandList commandList, RenderRegion.DeviceResources resources) {
        return this.createTessellation(commandList, this.makeTessellationBindingArray(commandList, resources));
    }

    private GlTessellation createTessellation(CommandList commandList, TessellationBinding[] bindings) {
        GlVertexArrayTessellation tessellation = new GlVertexArrayTessellation(new GlVertexArray(), bindings);
        try {
            tessellation.init(commandList);
            return tessellation;
        } catch (RuntimeException | Error failure) {
            try {
                try {
                    tessellation.unbind(commandList);
                } finally {
                    tessellation.delete(commandList);
                }
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * Legacy Celeritas command-buffer fill API — HBM-CE compatibility seam.
     *
     * <p>HBM-CE's {@code MixinDefaultChunkRenderer} (from {@code hbm.mod.mixin.json})
     * applies {@code @Redirect} injections on this class that replace direct reads of
     * the camera transform's integer coordinates with unsafe accessors (see HBM's
     * {@code CeleritasCameraTransformAccess}). One group of those redirects targets
     * {@link #setModelMatrixUniforms} (which this renderer retains); the other group
     * targets a {@code fillCommandBuffer} method that existed in the upstream Celeritas
     * {@code DefaultChunkRenderer} but no longer exists in Actinium's rewritten pipeline
     * (command buffers are now filled by {@code BatchAssembler}). Without this method the
     * whole mixin application aborts with a Critical injection error, which poisons this
     * class and breaks world loading (a subsequent {@code NoClassDefFoundError} on
     * {@code VintageRenderSectionManager$ChunkRenderer} surfaces during
     * {@code Minecraft.loadWorld}).
     *
     * <p>This method is never invoked by Actinium's render path; it exists purely so the
     * third-party mixin finds its injection targets and applies cleanly. The reads below
     * are kept so the redirects have a {@code CameraTransform.intX/intY/intZ} getfield to
     * rewrite, matching the same unsafe camera access they apply to
     * {@code setModelMatrixUniforms}.</p>
     */
    @SuppressWarnings("unused")
    void fillCommandBuffer(CameraTransform camera) {
        int originX = camera.intX;
        int originY = camera.intY;
        int originZ = camera.intZ;
        // Intentionally unused: the values are consumed by HBM-CE's redirected accessors.
    }

    @Override
    public void delete(CommandList commandList) {
        super.delete(commandList);

        this.sharedIndexBuffers.values().forEach(buffer -> buffer.delete(commandList));
        this.batch.delete();
    }
}
