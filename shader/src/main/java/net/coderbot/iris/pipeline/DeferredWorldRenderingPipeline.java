package net.coderbot.iris.pipeline;

import com.google.common.collect.ImmutableList;
import com.google.common.primitives.Ints;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import com.gtnewhorizons.angelica.glsm.hooks.PendingProgramSelection;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFadeUniform;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import dhj.embeddedt.embeddium.impl.model.light.debug.AODebug;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.StartupShaderProgress;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.celeritas.TerrainMatrices;
import net.coderbot.iris.celeritas.vertices.ChunkVoxelizationLayout;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.ProgramTable;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.gbuffer_overrides.matching.TranslucentBlendMatcher;
import net.coderbot.iris.gbuffer_overrides.state.RenderTargetStateListener;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.gl.buffer.ShaderStorageInfo;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.LinkedUniforms;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramImages;
import net.coderbot.iris.gl.program.ProgramRequests;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.RenderLayer;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters.LineMode;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.CenterDepthSampler;
import net.coderbot.iris.postprocess.ColorSpaceConverter;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.postprocess.FinalPassRenderer;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.postprocess.ProgramBuildContext;
import net.coderbot.iris.rendertarget.NativeImageBackedSingleColorTexture;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.samplers.EntityOverlayTexture;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.samplers.PbrSamplers;
import net.coderbot.iris.shaderpack.CloudSetting;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.OptionalBoolean;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ParticleRenderingSettings;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.loading.ProgramGroup;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.shadows.ShadowCompositeRenderer;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.texture.format.TextureFormatLoader;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.texture.pbr.PBRType;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.GlintUniforms;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.WorldTimeUniforms;
import net.coderbot.iris.uniforms.builtin.BuiltinReplacementUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.init.Blocks;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.taumc.glsl.Transformer;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Encapsulates the compiled shader program objects for the currently loaded shaderpack.
 */
public class DeferredWorldRenderingPipeline implements WorldRenderingPipeline, RenderTargetStateListener, TesrInstancingPipeline, PendingProgramSelection  {
    private static final int COMPILER_THREADS = 10;
	private static final ProfilePoint VARIANT_PREWARM = new ProfilePoint("iris.variant-prewarm");
	private static final ProfilePoint VARIANT_LINK = new ProfilePoint("iris.variant-link");

	private final RenderTargets renderTargets;

	@Nullable
	private ShadowRenderTargets shadowRenderTargets;
	@Nullable
	private ComputeProgram[] shadowComputes;
    private final EnumMap<IrisTerrainPass, TerrainReplay> terrainReplays = new EnumMap<>(IrisTerrainPass.class);
	private final VertexWriteReplays vertexWriteReplays = new VertexWriteReplays();
	private final Supplier<ShadowRenderTargets> shadowTargetsSupplier;

	private final ProgramTable<Pass> table;

	private ImmutableList<ClearPass> clearPassesFull = ImmutableList.of();
	private ImmutableList<ClearPass> clearPasses = ImmutableList.of();
	private int clearTargetCount;

	private final ComputeProgram[] setup;
	private final CompositeRenderer beginRenderer;
	private final CompositeRenderer prepareRenderer;

	@Nullable
	private final ShadowRenderer shadowRenderer;
	@Nullable
	private final ShadowCompositeRenderer shadowCompositeRenderer;

    private final CustomUniforms customUniforms;

	private final int shadowMapResolution;
	private final CompositeRenderer deferredRenderer;
	private final CompositeRenderer compositeRenderer;
	private final FinalPassRenderer finalPassRenderer;
	private final ColorSpaceConverter colorSpaceConverter;
	private boolean displayImageReady;
	private final CustomTextureManager customTextureManager;
	private final AbstractTexture whitePixel;
	private final FrameUpdateNotifier updateNotifier;
	private final CenterDepthSampler centerDepthSampler;

    private static final ProgramId[] INSTANCED_PROGRAM_IDS = {
        ProgramId.Block, ProgramId.BlockTrans, ProgramId.Entities, ProgramId.EntitiesTrans,
        ProgramId.Shadow, ProgramId.ShadowWater, ProgramId.ShadowEntities, ProgramId.ShadowBlock,
        ProgramId.ArmorGlint, ProgramId.SpiderEyes
    };
    private static final InputAvailability LINE_INPUTS = InputAvailability.of(false, false);
    private static final InputAvailability SHADOW_INPUTS = InputAvailability.of(true, true);
    private static final List<InputAvailability> SHADOW_INPUTS_ONLY = List.of(SHADOW_INPUTS);
    private static final ProgramId[] PARTICLE_PROGRAM_IDS = {
        ProgramId.Particles, ProgramId.ParticlesTrans
    };

	private final CeleritasTerrainPipeline celeritasTerrainPipeline;
	private final DHCompat dhCompat;

	// Custom images and SSBOs
	private final Set<GlImage> customImages;
	private final GlImage[] imagesToClear;
	@Nullable
	private final ShaderStorageBufferHolder ssboHolder;
	private final AdaptiveShadowBoundsStats adaptiveShadowBoundsStats;

	private final Map<Pair<String, InputAvailability>, Map<PatchShaderType, String>> attributeTransforms;
	/** Transformed sources per instance layout, keyed the same way as {@link #attributeTransforms}. */
	private final EnumMap<Instancing, Map<Pair<String, InputAvailability>, Map<PatchShaderType, String>>> instancedAttributeTransforms = new EnumMap<>(Instancing.class);

	private final HorizonRenderer horizonRenderer = new HorizonRenderer();

	private final float sunPathRotation;
	private final CloudSetting cloudSetting;
	private final boolean shouldRenderUnderwaterOverlay;
	private final boolean shouldRenderVignette;
	private final boolean shouldRenderSun;
	private final boolean shouldRenderMoon;
	private final boolean shouldRenderStars;
	private final boolean shouldRenderSkyDisc;
	private final boolean shouldRenderWeather;
	private final boolean shouldRenderWeatherParticles;
	private final boolean shouldWriteRainAndSnowToDepthBuffer;
	private final boolean shouldRenderParticlesBeforeDeferred;
	private final boolean shouldRenderPassOneEntitiesBeforeDeferred;
	private final boolean shouldRenderPrepareBeforeShadow;
	private final boolean oldLighting;
	private final boolean allowConcurrentCompute;
	private final OptionalInt forcedShadowRenderDistanceChunks;
	private final CloudSetting dhCloudSetting;

	private Pass current = null;
	private WorldRenderingPhase overridePhase = null;
	private WorldRenderingPhase phase = WorldRenderingPhase.NONE;
	private boolean isBeforeTranslucent;
	private boolean isRenderingShadow = false;
	private final Consumer<Pass> bindPass = this::beginPassNow;
	private InputAvailability inputs = new InputAvailability(false, false);
	private final PassConditions conditions = new PassConditions();
	private final DeferredProgramMatch programMatch = DeferredProgramMatch.forDisplayLists(
		this,
		DeferredWorldRenderingPipeline::selectionOwnedElsewhere,
		this::matchPassNow);
	private boolean refreshingPass;
	private boolean modProgramOverrode;
    private Pass overriddenPass;
	private int programBeforeModOverride = -1;
	private boolean matchingBlend;
	private boolean drivingProgram;
    @Nullable private final Pass linePass;
    private final LineMode lineMode;
    @Nullable private LineDrawState lineDrawState;
	private boolean linkingVariant;
	private boolean switchingClipProgram;

	private boolean shouldBindPBR;
	private final PbrSamplers pbrSamplers = new PbrSamplers();
    private final EntityOverlayTexture entityOverlay = new EntityOverlayTexture();
	private PackDirectives packDirectives;
	private final Set<FeatureFlags> activeFeatures;
	private final ProgramFallbackResolver resolver;
    private final IntSet flippedBeforeShadow;
    private final IntSet flippedAfterPrepare;
    private final IntSet flippedAfterTranslucent;
    private boolean hasRenderedPreparePass = false;

    private final BlockRenderingSettings.Materials materials;
    private final float ambientOcclusionLevel;

    /** Eager variants use the same link path as variants compiled on demand after loading. */
    @Nullable private PipelineConstruction construction;
    @Nullable private ProgramRequests pendingLinks;

    public DeferredWorldRenderingPipeline(ProgramSet programs) {
        Objects.requireNonNull(programs);
        construction = new PipelineConstruction();
        int read = GLSMFramebuffer.getReadFramebuffer();
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int activeTexture = GL13.GL_TEXTURE0 + GLSMTextures.getActiveTextureUnitForServerState();
        int previousProgram = GLSMPrograms.getActiveProgram();
        var previousStats = AdaptiveShadowBoundsStats.current();
        construction.onFailure(() -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read));
        construction.onFailure(() -> GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw));
        construction.onFailure(() -> GLSMTextures.glActiveTexture(activeTexture));
        construction.onFailure(() -> GLSMPrograms.glUseProgram(previousProgram));
        construction.onFailure(() -> AdaptiveShadowBoundsStats.activate(previousStats));
        construction.onFailure(horizonRenderer::destroy);
        construction.onFailure(pbrSamplers::destroy);
        construction.onFailure(entityOverlay::close);
        try (var requests = new ProgramRequests()) {
            this.adaptiveShadowBoundsStats = AdaptiveShadowBoundsStats.create(programs.getPack().getBufferObjects());
            construction.onFailure(adaptiveShadowBoundsStats::destroy);
            AdaptiveShadowBoundsStats.activate(this.adaptiveShadowBoundsStats);

            final Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> prepareTransformFutures =
                submitCompositeTransforms(programs.getPrepare(), TextureStage.PREPARE, programs.getPackDirectives().getTextureMap());
            final Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> deferredTransformFutures =
                submitCompositeTransforms(programs.getDeferred(), TextureStage.DEFERRED, programs.getPackDirectives().getTextureMap());
            final Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> compositeTransformFutures =
                submitCompositeTransforms(programs.getComposite(), TextureStage.COMPOSITE_AND_FINAL, programs.getPackDirectives().getTextureMap());

            final CompletableFuture<Map<PatchShaderType, String>> finalTransformFuture =
                programs.getCompositeFinal()
                        .filter(ProgramSource::isValid)
                        .map(source -> submitCompositeTransform(source, TextureStage.COMPOSITE_AND_FINAL, programs.getPackDirectives().getTextureMap()))
                        .orElse(null);

            resolver = new ProgramFallbackResolver(programs);
            final Map<String, Boolean> mvBuiltinsMemo = new ConcurrentHashMap<>();
            final Object2ObjectMap<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>> attributeTransformFutures = submitAttributeTransforms(resolver, attributeProgramIds(Instancing.NONE), Instancing.NONE, mvBuiltinsMemo);
            final EnumMap<Instancing, Object2ObjectMap<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>>> instancedTransformFutures = new EnumMap<>(Instancing.class);
            for (Instancing kind : Instancing.VALUES) {
                if (kind == Instancing.TEMPLATE_ATLAS && !InstancingSupportProvider.templateAtlasInstancingEnabled()) continue;
                if (kind == Instancing.SHARED_CUBE && (!GpuModelDrawState.supportsSharedCubes()
                    || !InstancingSupportProvider.sharedCubeInstancingEnabled())) continue;
                if (kind == Instancing.PROJECTED_SHADOW && (!GpuModelDrawState.supportsProjectedShadows()
                    || !InstancingSupportProvider.sharedCubeInstancingEnabled())) continue;
                if (kind != Instancing.NONE && attributeProgramIds(kind).length > 0) {
                    instancedTransformFutures.put(kind, submitAttributeTransforms(resolver, attributeProgramIds(kind), kind, mvBuiltinsMemo));
                }
            }

            final var terrainTransforms = new LinkedHashMap<ProgramSource, CompletableFuture<Map<PatchShaderType, String>>>();
            for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                ProgramSource source = resolver.resolveNullable(pass.program());
                if (source == null) continue;
                terrainTransforms.computeIfAbsent(source, s -> Iris.ShaderTransformExecutor.submitTracked(
                    () -> TransformPatcher.patchCeleritasTerrain(s, !pass.isShadow())));
            }

            final ProgramSource lineSource = resolver.resolveNullable(ProgramId.Line);
            lineMode = programs.get(ProgramId.Line).isPresent() ? LineMode.PACK : LineMode.WIDE;
            final var lines = submitLineTransform(lineSource, LINE_INPUTS, lineMode);
            final boolean mayUseShadows = programs.getPackDirectives().getShadowDirectives().isShadowEnabled().orElse(true);
            final var shadowLines = mayUseShadows
                ? submitLineTransform(resolver.resolveNullable(ProgramId.Shadow), SHADOW_INPUTS, LineMode.WIDE) : null;
            if (StartupShaderProgress.isOpen()) {
                int count = countScreenPrograms(programs);
                for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                    if ((!pass.isShadow() || mayUseShadows) && resolver.resolveNullable(pass.program()) != null) count++;
                }
                count += worldPrograms(false, attributeTransformFutures, instancedTransformFutures).size();
                if (mayUseShadows) count += worldPrograms(true, attributeTransformFutures, instancedTransformFutures).size();
                StartupShaderProgress.start(count + (lines == null ? 0 : 1) + (shadowLines == null ? 0 : 1));
            }

            this.cloudSetting = programs.getPackDirectives().getCloudSetting();
            this.shouldRenderUnderwaterOverlay = programs.getPackDirectives().underwaterOverlay();
            this.shouldRenderVignette = programs.getPackDirectives().vignette();
            this.shouldRenderSun = programs.getPackDirectives().shouldRenderSun();
            this.shouldRenderMoon = programs.getPackDirectives().shouldRenderMoon();
            this.shouldRenderStars = programs.getPackDirectives().shouldRenderStars();
            this.shouldRenderSkyDisc = programs.getPackDirectives().shouldRenderSkyDisc();
            this.shouldRenderWeather = programs.getPackDirectives().shouldRenderWeather();
            this.shouldRenderWeatherParticles = programs.getPackDirectives().shouldRenderWeatherParticles();
            this.shouldWriteRainAndSnowToDepthBuffer = programs.getPackDirectives().rainDepth();
            this.dhCloudSetting = programs.getPackDirectives().getDHCloudSetting();
            this.shouldRenderParticlesBeforeDeferred = programs.getPackDirectives().getParticleRenderingSettings()
                                                               .map(s -> s == ParticleRenderingSettings.BEFORE || s == ParticleRenderingSettings.MIXED)
                                                               .orElse(false);
            this.allowConcurrentCompute = programs.getPackDirectives().getConcurrentCompute();
            this.shouldRenderPrepareBeforeShadow = programs.getPackDirectives().isPrepareBeforeShadow();
            this.oldLighting = programs.getPackDirectives().isOldLighting();
            this.updateNotifier = new FrameUpdateNotifier();

            this.packDirectives = programs.getPackDirectives();
            this.colorSpaceConverter = new ColorSpaceConverter(packDirectives.isSupportsColorCorrection());
            construction.onFailure(colorSpaceConverter::close);
            this.activeFeatures = programs.getPack().getActiveFeatures();

            final Framebuffer main = WorldViewBridge.framebuffer();

            this.renderTargets = new RenderTargets(main, packDirectives);
            construction.onFailure(renderTargets::destroy);

            this.sunPathRotation = programs.getPackDirectives().getSunPathRotation();

            PackShadowDirectives shadowDirectives = programs.getPackDirectives().getShadowDirectives();

            if (shadowDirectives.isDistanceRenderMulExplicit()) {
                if (shadowDirectives.getDistanceRenderMul() >= 0.0) {
                    forcedShadowRenderDistanceChunks = OptionalInt.of(((int) (shadowDirectives.getDistance() * shadowDirectives.getDistanceRenderMul()) + 15) / 16);
                } else {
                    forcedShadowRenderDistanceChunks = OptionalInt.of(-1);
                }
            } else {
                forcedShadowRenderDistanceChunks = OptionalInt.empty();
            }

            final var realtimeSettings = programs.getPack().getShaderPackOptions().getRealtimeSettings();
            this.materials = BlockRenderingSettings.INSTANCE.materialsFor(programs.getPack().getIdMap());
            this.customUniforms = programs.getPack().customUniforms.build(
                holder -> CommonUniforms.addNonDynamicUniforms(holder, materials.ids(), programs.getPackDirectives(),
                    updateNotifier, () -> construction == null ? null : materials),
                realtimeSettings::registerUniforms);

            this.ambientOcclusionLevel = resolveAmbientOcclusionLevel(programs);

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);

            customTextureManager = new CustomTextureManager(programs.getPackDirectives(), programs.getPack().getCustomTextureDataMap(), programs.getPack().getIrisCustomTextureDataMap(), programs.getPack().getCustomNoiseTexture());
            construction.onFailure(customTextureManager::destroy);

            whitePixel = new NativeImageBackedSingleColorTexture(255, 255, 255, 255);
            construction.onFailure(whitePixel::deleteGlTexture);

            this.customImages = new ObjectOpenHashSet<>();
            final var customImageInfos = programs.getPack().getCustomImages();
            final List<GlImage> clearList = new ObjectArrayList<>();
            for (var iterator = FastutilIterators.fastIterator(customImageInfos); iterator.hasNext(); ) {
                var entry = iterator.next();
                final ImageInformation info = entry.getValue();
                final GlImage image;
                if (info.isRelative()) {
                    image = new GlImage.Relative(info.name(), info.samplerName(), info.format(), info.internalTextureFormat(),
                        info.type(), info.clear(), info.relativeWidth(), info.relativeHeight(),
                        main.framebufferWidth, main.framebufferHeight);
                } else {
                    image = new GlImage(info.name(), info.samplerName(), info.target(), info.format(), info.internalTextureFormat(),
                        info.type(), info.clear(), info.width(), info.height(), info.depth());
                }
                construction.onFailure(image::destroy);
                customImages.add(image);
                if (image.shouldClear()) {
                    clearList.add(image);
                }
            }
            this.imagesToClear = clearList.toArray(new GlImage[0]);

            final var bufferObjectInfos = programs.getPack().getBufferObjects();
            if (!bufferObjectInfos.isEmpty() && RenderSystem.supportsSSBO()) {
                Int2ObjectArrayMap<ShaderStorageInfo> ssboOverrides = new Int2ObjectArrayMap<>();
                ssboOverrides.putAll(bufferObjectInfos);
                this.ssboHolder = new ShaderStorageBufferHolder(ssboOverrides, programs.getPack().getShaderStorageDirectory(),
                    main.framebufferWidth, main.framebufferHeight);
                construction.onFailure(ssboHolder::destroyBuffers);
            } else {
                this.ssboHolder = null;
            }

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);

            BufferFlipper flipper = new BufferFlipper();

            this.centerDepthSampler = new CenterDepthSampler(() -> getRenderTargets().getDepthTexture(), programs.getPackDirectives().getCenterDepthHalfLife());
            construction.onFailure(centerDepthSampler::releaseResources);

            this.shadowMapResolution = programs.getPackDirectives().getShadowDirectives().getResolution();

            this.shadowTargetsSupplier = () -> {
                if (shadowRenderTargets == null) {
                    this.shadowRenderTargets = new ShadowRenderTargets(this, shadowMapResolution, shadowDirectives);
                }

                return shadowRenderTargets;
            };
            construction.onFailure(() -> {
                if (shadowRenderTargets != null) shadowRenderTargets.destroy();
            });
            if (shadowDirectives.isShadowEnabled() == OptionalBoolean.TRUE) shadowTargetsSupplier.get();

            PatchedShaderPrinter.resetPrintState();

            final ProgramBuildContext beginBuildContext = programBuildContext(TextureStage.BEGIN);
            final ProgramBuildContext prepareBuildContext = programBuildContext(TextureStage.PREPARE);
            final ProgramBuildContext deferredBuildContext = programBuildContext(TextureStage.DEFERRED);
            final ProgramBuildContext compositeBuildContext = programBuildContext(TextureStage.COMPOSITE_AND_FINAL);

            this.setup = Arrays.stream(createSetupComputes(programs.getSetup()))
                .filter(Objects::nonNull).toArray(ComputeProgram[]::new);

            this.beginRenderer = new CompositeRenderer(programs.getBegin(), programs.getBeginCompute(), flipper, beginBuildContext, programs.getPackDirectives().getExplicitFlips("begin_pre"), null, "begin", TextureStage.BEGIN);
            construction.onFailure(beginRenderer::discard);

            this.flippedBeforeShadow = flipper.snapshot();

            this.prepareRenderer = new CompositeRenderer(programs.getPrepare(), programs.getPrepareCompute(), flipper, prepareBuildContext, programs.getPackDirectives().getExplicitFlips("prepare_pre"), prepareTransformFutures, "prepare", TextureStage.PREPARE);
            construction.onFailure(prepareRenderer::discard);

            flippedAfterPrepare = flipper.snapshot();

            this.deferredRenderer = new CompositeRenderer(programs.getDeferred(), programs.getDeferredCompute(), flipper, deferredBuildContext, programs.getPackDirectives().getExplicitFlips("deferred_pre"), deferredTransformFutures, "deferred", TextureStage.DEFERRED);
            construction.onFailure(deferredRenderer::discard);
            this.shouldRenderPassOneEntitiesBeforeDeferred = shouldRenderPassOneEntitiesBeforeDeferred(
                this.deferredRenderer.hasPasses(),
                programs.getGbuffersEntitiesTrans().isPresent(),
                packDirectives.shouldUseSeparateEntityDraws()
            );

            flippedAfterTranslucent = flipper.snapshot();

            this.compositeRenderer = new CompositeRenderer(programs.getComposite(), programs.getCompositeCompute(), flipper, compositeBuildContext, programs.getPackDirectives().getExplicitFlips("composite_pre"), compositeTransformFutures, "composite", TextureStage.COMPOSITE_AND_FINAL);
            construction.onFailure(compositeRenderer::discard);
            this.finalPassRenderer = new FinalPassRenderer(programs, compositeBuildContext, flipper.snapshot(), this.compositeRenderer.getFlippedAtLeastOnceFinal(), finalTransformFuture, "final");
            construction.onFailure(finalPassRenderer::releaseResources);

            // [(textured=false,lightmap=false), (textured=true,lightmap=false), (textured=true,lightmap=true)]
            final ProgramId[] ids = PROGRAM_IDS;

            if (ids.length != RenderCondition.VALUES.length * 3) {
                throw new IllegalStateException("Program ID table length mismatch");
            }

            this.attributeTransforms = new Object2ObjectOpenHashMap<>();
            for (var iterator = FastutilIterators.fastIterator(attributeTransformFutures); iterator.hasNext(); ) {
                final Object2ObjectMap.Entry<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>> entry = iterator.next();
                try {
                    this.attributeTransforms.put(entry.getKey(), entry.getValue().join());
                } catch (Exception e) {
                    Iris.logger.error("Failed to transform shader: {}", entry.getKey().getLeft(), e);
                    throw new RuntimeException("Shader transformation failed for " + entry.getKey().getLeft(), e);
                }
            }

            for (Map.Entry<Instancing, Object2ObjectMap<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>>> kindEntry : instancedTransformFutures.entrySet()) {
                final Instancing kind = kindEntry.getKey();
                final Map<Pair<String, InputAvailability>, Map<PatchShaderType, String>> joined = new Object2ObjectOpenHashMap<>();
                this.instancedAttributeTransforms.put(kind, joined);
                for (var iterator = FastutilIterators.fastIterator(kindEntry.getValue()); iterator.hasNext(); ) {
                    final Object2ObjectMap.Entry<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>> entry = iterator.next();
                    try {
                        final Map<PatchShaderType, String> transformed = entry.getValue().join();
                        if (transformed == null) continue;
                        joined.put(entry.getKey(), transformed);
                    } catch (Exception e) {
                        Iris.logger.warn("{} instanced transform failed for {}; disabling it", kind, entry.getKey().getLeft(), e);
                        supportsInstancing[kind.ordinal()] = false;
                        joined.clear();
                        break;
                    }
                }
            }

            final Map<Pair<ProgramId, InputAvailability>, Pass> cachedPasses = new Object2ObjectOpenHashMap<>();

            this.shadowComputes = createShadowComputes(programs.getShadowCompute());

            final Map<SharedProgramKey, BuiltProgram> builtPrograms = new Object2ObjectOpenHashMap<>();

            BiFunction<RenderCondition, InputAvailability, Pass> buildPass = (condition, requested) -> {
                final InputAvailability availability = inputsFor(condition, requested);
                final ProgramId finalId = gbufferProgramId(ids, condition, availability);

                return cachedPasses.computeIfAbsent(Pair.of(finalId, availability), p -> {
                    final ProgramSource source = resolver.resolveNullable(p.getLeft());

                    if (condition.isShadow() && source == null) {
                        GlFramebuffer shadowFb = shadowTargetsSupplier.get().createShadowFramebuffer(shadowRenderTargets.snapshot(), new int[]{0});
                        return new Pass(null, shadowFb, shadowFb, null,
                            BlendModeOverride.OFF, Collections.emptyList(), true);
                    }

                    if (source == null) {
                        return createDefaultPass();
                    }

                    try {
                        return createPass(source, availability, condition.isShadow(), finalId, builtPrograms);
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to create pass for " + source.getName() + " for rendering condition "
                            + condition + " specialized to input availability " + availability, e);
                    }
                });
            };
            if (GLSMPrograms.useCompilerThreads(COMPILER_THREADS)) {
                pendingLinks = requests;
                requestWorldPrograms(false, lines);
            }
            this.table = ProgramTable.gbuffers(buildPass);
            if (lineSource == null) {
                linePass = null;
            } else {
                linePass = createPassInner(null, lineSource.getDirectives(), false, ProgramId.Line);
                linePass.setVariantSource(lineSource, LINE_INPUTS, LINE_INPUTS, false);
                final long prewarmToken = RenderProfiling.beginCpu(VARIANT_PREWARM);
                try {
                    linePass.lineProgram(lineMode, false, lines);
                } finally {
                    RenderProfiling.endCpu(prewarmToken);
                }
            }

            Supplier<IntSet> flipped = () -> isBeforeTranslucent ? flippedAfterPrepare : flippedAfterTranslucent;

            Function<LinkedUniforms, ProgramSamplers> createTerrainSamplers = linked -> {
                ProgramSamplers.Builder builder = ProgramSamplers.terrainBuilder(linked, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
                ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureManager.getCustomTextureIdMap(TextureStage.GBUFFERS_AND_SHADOW));

                IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, flipped, renderTargets, false, this);
                addLevelSamplers(customTextureSamplerInterceptor, InputAvailability.of(true, true), whitePixel::getGlTextureId);
                IrisSamplers.addWorldDepthSamplers(customTextureSamplerInterceptor, renderTargets);
                IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());

                IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
                IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());

                IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
                    hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));

                return builder.build();
            };

            Function<LinkedUniforms, ProgramSamplers> createShadowTerrainSamplers = linked -> {
                ProgramSamplers.Builder builder = ProgramSamplers.terrainBuilder(linked, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
                ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureManager.getCustomTextureIdMap(TextureStage.GBUFFERS_AND_SHADOW));

                IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, this::getFlippedDuringShadow, renderTargets, false, this);
                addLevelSamplers(customTextureSamplerInterceptor, InputAvailability.of(true, true), whitePixel::getGlTextureId);
                IrisSamplers.addWorldDepthSamplers(customTextureSamplerInterceptor, renderTargets);
                IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());

                IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
                IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());

                IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
                    hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));

                return builder.build();
            };
            this.celeritasTerrainPipeline = new CeleritasTerrainPipeline(createTerrainSamplers, createShadowTerrainSamplers,
                linked -> terrainImages(linked, flipped), this::shadowTerrainImages,
                this.customUniforms, resolver, terrainTransforms, this::terrainFramebuffer);
            createTerrainReplays(false, flipped);
            if (shadowRenderTargets == null && shadowDirectives.isShadowEnabled() == OptionalBoolean.DEFAULT) {
                celeritasTerrainPipeline.prepareGbuffers();
                construction.onFailure(celeritasTerrainPipeline::discardPreparedGbuffers);
            }

            this.dhCompat = new DHCompat(this, shadowDirectives.isDhShadowEnabled().orElse(false));
            construction.onFailure(dhCompat::clearPipeline);
            if (shadowDirectives.isShadowEnabled().orElse(shadowRenderTargets != null)) {
                if (pendingLinks != null) requestWorldPrograms(true, shadowLines);
                table.populateShadows(buildPass);
                celeritasTerrainPipeline.attachShadowFramebuffers(this::terrainFramebuffer);
            }

            if (shadowRenderTargets != null) {
                this.shadowCompositeRenderer = new ShadowCompositeRenderer(this, programs.getPackDirectives(),
                    programs.getShadowComposite(), programs.getShadowCompCompute(), this.shadowRenderTargets,
                    renderTargets, this::getFlippedDuringShadow,
                    ssboHolder,
                    customTextureManager.getNoiseTexture(), updateNotifier,
                    customTextureManager.getCustomTextureIdMap(TextureStage.SHADOWCOMP),
                    customImages, programs.getPackDirectives().getExplicitFlips("shadowcomp_pre"),
                    customTextureManager.getIrisCustomTextures(), customUniforms);
                construction.onFailure(shadowCompositeRenderer::discard);

                if (shadowDirectives.isShadowEnabled().orElse(true)) {
                    this.shadowRenderer = new ShadowRenderer(resolver.resolveNullable(ProgramId.ShadowSolid),
                        programs.getPackDirectives(), shadowRenderTargets, shadowCompositeRenderer);
                    boolean usesImages = false;
                    for (RenderCondition condition : RenderCondition.VALUES) {
                        if (!condition.isShadow()) continue;
                        Pass pass = table.match(condition, SHADOW_INPUTS);
                        Program program = pass == null ? null : pass.getProgram();
                        if (program != null && (program.getActiveImages() > 0 || vertexWriteReplays.hasReplay(program)
                            || pass.variantSource.getGeometrySource().isPresent())) {
                            usesImages = true;
                            break;
                        }
                    }
                    shadowRenderer.setUsesImages(usesImages);
                } else {
                    shadowRenderer = null;
                }
            } else {
                this.shadowCompositeRenderer = null;
                this.shadowRenderer = null;
            }
            if (shadowRenderer != null) {
                shadowRenderer.setUsesImages(createTerrainReplays(true, this::getFlippedDuringShadow));
            }
            if (IrisGlDebug.isEnabled() || ShaderRegressionDebug.isEnabled()) {
                logTerrainPrograms(terrainTransforms.size());
            }

            compileVariants(shadowLines);
            if (setup.length != 0) {
                rebuildClearPasses();
                if (customUniforms.initializeSetupInputs(Arrays.asList(setup), realtimeSettings, CommonUniforms::setupNeedsFrame)) {
                    clearRenderTargets(renderTargets, clearPassesFull, clearPasses, new Vector4f(1.0F), this::runSetupPrograms);
                }
            }
            customUniforms.optimise(realtimeSettings);
        } catch (RuntimeException | Error failure) {
            vertexWriteReplays.release(failure);
            construction.abort(failure);
            throw failure;
        } finally {
            pendingLinks = null;
            construction = null;
        }
    }

    private ProgramImages terrainImages(LinkedUniforms linked, Supplier<IntSet> flipped) {
        ProgramImages.Builder builder = ProgramImages.builder(linked);
        IrisImages.addRenderTargetImages(builder, flipped, renderTargets);
        IrisImages.addCustomImages(builder, customImages);
        if (IrisImages.hasShadowImages(builder)) {
            IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
        }
        return builder.build();
    }

    private ProgramImages shadowTerrainImages(LinkedUniforms linked) {
        ProgramImages images = terrainImages(linked, this::getFlippedDuringShadow);
        // The world variant can fold away image stores guarded by a nonzero chunkOffset.
        shadowRenderer.setUsesImages(images.getActiveImages() > 0);
        return images;
    }

    // Shadow terrain needs the original attachments before shadowcomp flips its outputs.
    @Nullable
    private GlFramebuffer terrainFramebuffer(IrisTerrainPass pass) {
        Pass selected = table.match(pass.condition(), SHADOW_INPUTS);
        if (selected == null) return null;
        return pass == IrisTerrainPass.GBUFFER_TRANSLUCENT
            ? selected.framebufferAfterTranslucents : selected.framebufferBeforeTranslucents;
    }

    private void logTerrainPrograms(int transforms) {
        Map<String, String> routes = new LinkedHashMap<>();
        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            ProgramSource source = resolver.resolveNullable(pass.program());
            if (source == null) continue;
            GlFramebuffer framebuffer = celeritasTerrainPipeline.getPassInfo(pass).framebuffer();
            routes.put(pass.getName(), source.getName() + " targets=" + Arrays.toString(source.getDirectives().getDrawBuffers())
                + " worldFbo=" + (framebuffer == null ? "disabled" : framebuffer.getId()));
        }
        Iris.logger.info("Celeritas terrain passes={} transforms={} reusedTransforms={} routes={}",
            routes.size(), transforms, routes.size() - transforms, routes);
    }

    /** A cached pipeline must restore the layout used by its already linked terrain programs. */
    void applyBlockRenderingSettings() {
        var settings = BlockRenderingSettings.INSTANCE;
        settings.setMaterials(materials);
        settings.setAmbientOcclusionLevel(ambientOcclusionLevel);
        settings.setDisableDirectionalShading(shouldDisableDirectionalShading());
        settings.setUseSeparateAo(packDirectives.shouldUseSeparateAo());
        settings.setUseExtendedVertexFormat(true);
        settings.setWriteStainedGlassDepth(celeritasTerrainPipeline.shouldWriteStainedGlassDepth());
        if (ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider) {
            provider.setVertexFormatRequirements(celeritasTerrainPipeline.getVertexFormatRequirements());
        }
        AODebug.logSettings("deferred", ambientOcclusionLevel, packDirectives.shouldUseSeparateAo());
        logBlockMappingSummary();
    }

    private static float resolveAmbientOcclusionLevel(ProgramSet programs) {
        float directiveLevel = programs.getPackDirectives().getAmbientOcclusionLevel();
        AODebug.logSettings("directive", directiveLevel, programs.getPackDirectives().shouldUseSeparateAo());
        OptionValues optionValues = programs.getPack().getShaderPackOptions().getOptionValues();
        Optional<String> optionLevel = optionValues.getStringValue("ambientOcclusionLevel");

        if (optionLevel.isEmpty()) {
            return directiveLevel;
        }

        try {
            float optionLevelValue = Math.max(0.0F, Math.min(1.0F, Float.parseFloat(optionLevel.get())));
            AODebug.logSettings("option", optionLevelValue, programs.getPackDirectives().shouldUseSeparateAo());
            return optionLevelValue;
        } catch (NumberFormatException e) {
            Iris.logger.error("Failed to parse ambientOcclusionLevel shader option value '{}', using directive value {}",
                optionLevel.get(), directiveLevel);
            return directiveLevel;
        }
    }

    static InputAvailability inputsFor(RenderCondition condition, InputAvailability liveInputs) {
        if (condition == RenderCondition.LIGHTNING) return INPUT_NONE;
        return condition.isShadow() ? SHADOW_INPUTS : liveInputs;
    }

    static boolean[] initialInstancingSupport() {
        final boolean[] out = new boolean[Instancing.VALUES.length];
        out[Instancing.TEMPLATE.ordinal()] = true;
        out[Instancing.TEMPLATE_ATLAS.ordinal()] = InstancingSupportProvider.templateAtlasInstancingEnabled();
        out[Instancing.CUBE.ordinal()] = InstancingSupportProvider.cubeInstancingEnabled();
        out[Instancing.SHARED_CUBE.ordinal()] = InstancingSupportProvider.sharedCubeInstancingEnabled()
            && GpuModelDrawState.supportsSharedCubes();
        out[Instancing.PROJECTED_SHADOW.ordinal()] = InstancingSupportProvider.sharedCubeInstancingEnabled()
            && GpuModelDrawState.supportsProjectedShadows();
        // Particle quad instancing only needs the fixed particle layout, so it is always attempted;
        // a pack whose particle program cannot be transformed or linked clears this again.
        out[Instancing.PARTICLE.ordinal()] = true;
        out[Instancing.WEATHER.ordinal()] = true;
        out[Instancing.SHADOW.ordinal()] = true;
        return out;
    }

    /**
     * Visits every pass in {@code table} once per layout that can produce a variant. The table holds
     * one entry per render condition and availability, so this covers every condition the batches can
     * ask for rather than a hand-picked list, and passes that several rows share are visited once.
     */
    static <P> void forEachInstancingTarget(ProgramTable<P> table, BiConsumer<P, Instancing> visitor) {
        final Set<P> visited = new ObjectOpenHashSet<>();
        table.forEach(pass -> {
            if (pass == null || !visited.add(pass)) return;
            for (Instancing kind : Instancing.VALUES) {
                if (kind != Instancing.NONE) {
                    visitor.accept(pass, kind);
                }
            }
        });
    }

    private static InputAvailability getTransformInputAvailability(ProgramId id, InputAvailability availability) {
        if (id == ProgramId.SkyTextured && availability.texture && !availability.lightmap) {
            return INPUT_TEXTURE_NO_COLOR;
        }
        return availability;
    }

    private static Map<ProgramId, Set<InputAvailability>> collectProgramInputs() {
        var inputs = new EnumMap<ProgramId, Set<InputAvailability>>(ProgramId.class);
        for (RenderCondition condition : RenderCondition.VALUES) {
            for (InputAvailability live : INPUT_AVAILABILITIES) {
                var selected = inputsFor(condition, live);
                var id = gbufferProgramId(PROGRAM_IDS, condition, selected);
                inputs.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(getTransformInputAvailability(id, selected));
            }
        }
        return inputs;
    }

    static Iterable<InputAvailability> transformInputs(ProgramId id, Instancing kind) {
        if (kind == Instancing.NONE) return PROGRAM_INPUTS.getOrDefault(id, Collections.emptySet());
        // Model layouts are keyed by the live inputs, even when a shared source is used for sky rendering.
        return id.getGroup() == ProgramGroup.Shadow ? SHADOW_INPUTS_ONLY : INPUT_AVAILABILITIES;
    }

    private static Object2ObjectMap<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>>
    submitAttributeTransforms(ProgramFallbackResolver resolver, ProgramId[] ids, Instancing instancing, Map<String, Boolean> mvBuiltinsMemo) {
        final boolean matrixInstanced = instancing.hasInstanceHead();
        final Object2ObjectMap<Pair<String, InputAvailability>, CompletableFuture<Map<PatchShaderType, String>>> futures = new Object2ObjectOpenHashMap<>();
        int requests = 0;
        for (ProgramId id : ids) {
            if (instancing == Instancing.NONE && !PROGRAM_INPUTS.containsKey(id)) continue;
            ProgramSource source = resolver.resolveNullable(id);
            if (source == null) continue;

            if (instancing == Instancing.PROJECTED_SHADOW && (source.getGeometrySource().isPresent()
                || source.getTessControlSource().isPresent() || source.getTessEvalSource().isPresent())) {
                Iris.logger.info("Projected shadow variant: {} uses geometry or tessellation stages", source.getName());
                continue;
            }
            int before = futures.size();
            for (InputAvailability avail : transformInputs(id, instancing)) {
                requests++;
                Pair<String, InputAvailability> key = Pair.of(source.getName(), avail);
                // Several program IDs can fall back to the same source with different vertex inputs.
                if (futures.containsKey(key)) continue;
                futures.put(key, Iris.ShaderTransformExecutor.submitTracked(() -> {
                    // A stage outside the vertex one that reads the model-view builtins would see the
                    // per-draw matrix instead of the instance one, so that program keeps the CPU path.
                    if (matrixInstanced && mvBuiltinsMemo.computeIfAbsent(source.getName(), name -> {
                        final boolean references = referencesMvBuiltinsOutsideVertex(source);
                        if (references) {
                            Iris.logger.info("TESR instancing: {} references MV builtins outside the vertex stage, keeping CPU path", name);
                        }
                        return references;
                    })) {
                        return null;
                    }
                    return TransformPatcher.patchAttributes(source, avail, instancing, false);
                }));
            }
            if (id == ProgramId.Lightning && GLSMPerfDebug.isEnabled()) {
                Iris.logger.info("[IrisLightning] source={} transforms={} inputVariants={}",
                    source.getName(), futures.size() - before, INPUT_AVAILABILITIES.size());
            }
        }
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisAttributeTransforms] layout={} requests={} submitted={} reused={}",
                instancing, requests, futures.size(), requests - futures.size());
        }
        return futures;
    }

    private static void destroyPasses(ProgramTable<Pass> table) {
        Set<Pass> destroyed = new ObjectOpenHashSet<>();

        table.forEach(pass -> {
            if (pass == null) {
                return;
            }

            if (destroyed.contains(pass)) {
                return;
            }

            pass.destroy();
            destroyed.add(pass);
        });
    }

    /**
     * The programs a layout can produce a variant for. The entity batch draws entities, block
     * entities, glint and shadows, the particle batch draws the two particle programs, and the weather
     * batch draws the weather program.
     */
    static ProgramId[] attributeProgramIds(Instancing kind) {
        return switch (kind) {
            case NONE -> ProgramId.VALUES;
            case TEMPLATE, TEMPLATE_ATLAS, CUBE, SHADOW, SHARED_CUBE, PROJECTED_SHADOW -> INSTANCED_PROGRAM_IDS;
            case PARTICLE -> PARTICLE_PROGRAM_IDS;
            case WEATHER -> new ProgramId[]{ProgramId.Weather};
        };
    }


    private static Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> submitCompositeTransforms(ProgramSource[] sources,
                                                                                                            TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        // Count valid sources for initial capacity
        int count = 0;
        for (ProgramSource source : sources) {
            if (source != null && source.isValid()) count++;
        }
        final Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> futures = new Int2ObjectOpenHashMap<>(count);
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] != null && sources[i].isValid()) {
                futures.put(i, submitCompositeTransform(sources[i], stage, textureMap));
            }
        }
        return futures;
    }

    private static CompletableFuture<Map<PatchShaderType, String>> submitCompositeTransform(ProgramSource source, TextureStage stage,
                                                                                            Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return Iris.ShaderTransformExecutor.submitTracked(() -> TransformPatcher.patchComposite(source, stage, textureMap));
    }

    private RenderTargets getRenderTargets() {
        return renderTargets;
    }

    private void checkWorld() {
        if (Minecraft.getMinecraft().world == null) {
            if (isRenderingWorld) {
                ModelDrawInputs.invalidateCurrent();
            }
            isRenderingWorld = false;
            if (current != null) {
                ModelDrawInputs.invalidateCurrent();
            }
            current = null;
        }
    }

    @Override
    public boolean shouldDisableVanillaEntityShadows() {
        // OptiFine seems to disable vanilla shadows when the shaderpack uses shadow mapping?
        return shadowRenderer != null;
    }

    @Override
    public boolean shouldDisableFrustumCulling() {
        return !this.packDirectives.shouldUseFrustumCulling();
    }

    @Override
    public boolean shouldDisableDirectionalShading() {
        return !oldLighting;
    }

    @Override
    public CloudSetting getCloudSetting() {
        return cloudSetting;
    }

    @Override
    public boolean shouldRenderUnderwaterOverlay() {
        return shouldRenderUnderwaterOverlay;
    }

    @Override
    public boolean shouldRenderVignette() {
        return shouldRenderVignette;
    }

    @Override
    public boolean shouldRenderSun() {
        return shouldRenderSun;
    }

    @Override
    public boolean shouldRenderMoon() {
        return shouldRenderMoon;
    }

    @Override
    public boolean shouldRenderStars() {
        return shouldRenderStars;
    }

    @Override
    public boolean shouldRenderSkyDisc() {
        return shouldRenderSkyDisc;
    }

    @Override
    public boolean shouldRenderWeather() {
        return shouldRenderWeather;
    }

    @Override
    public boolean shouldRenderWeatherParticles() {
        return shouldRenderWeatherParticles;
    }

	private void beginPassNow(Pass pass) {
        WorldRenderingPhase activePhase = getPhase();
        int previousProgram = getActivePassProgramId();
		int nextProgram = expectedProgramId(pass);

		if (current == pass) {
			int currentProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
			if (currentProgram != nextProgram) {
				drivingProgram = true;
				try {
					if (pass != null) {
						pass.use();
					} else {
						Program.unbind();
					}
				} finally {
					drivingProgram = false;
				}
				if (activePhase == WorldRenderingPhase.ENTITIES || activePhase == WorldRenderingPhase.BLOCK_ENTITIES || isRenderingShadow) {
					IrisGlDebug.logPassBind("begin-pass-rebind", activePhase.name(), currentProgram, nextProgram);
				}
				return;
			}
            if (activePhase == WorldRenderingPhase.ENTITIES || activePhase == WorldRenderingPhase.BLOCK_ENTITIES || isRenderingShadow) {
                IrisGlDebug.logPassBind("begin-pass-reuse", activePhase.name(), previousProgram, nextProgram);
            }
			return;
		}

		drivingProgram = true;
		try {
			if (current != null) {
				current.stopUsing();
			}

			if (current != pass) {
				ModelDrawInputs.invalidateCurrent();
			}
			current = pass;

			if (pass != null) {
				pass.use();
			} else {
				Program.unbind();
			}
		} finally {
			drivingProgram = false;
		}

        if (activePhase == WorldRenderingPhase.ENTITIES || activePhase == WorldRenderingPhase.BLOCK_ENTITIES || isRenderingShadow) {
            IrisGlDebug.logPassBind("begin-pass", activePhase.name(), previousProgram, nextProgram);
        }
	}

	@Override
	public void restoreActivePass() {
		customUniforms.invalidateProgramUploads();
		drivingProgram = true;
		try {
			if (programMatch.isPending()) {
				programMatch.resolve();
			}
			if (current != null) {
				current.use();
			} else {
				matchPass();
			}
		} finally {
			drivingProgram = false;
		}
	}

	private Instancing activeInstancing = Instancing.NONE;

	/**
	 * Which instance layouts can produce a variant for this pack. It starts from the host options and
	 * a kind is cleared when its transform or a variant link fails.
	 */
	private final boolean[] supportsInstancing = initialInstancingSupport();

	/**
	 * A pass change has to wait while a foreign renderer owns the GL program, and while a batch is
	 * being built: both replace the program the rest of the batch expects to stay bound.
	 */
	private static boolean selectionOwnedElsewhere() {
		return GLStateManager.isForeignDraw() || BatchStateGuard.isBatching();
	}

	@Override
	public void resolvePendingProgram() {
		if (drivingProgram || isBindingProgramVariant()) return;
		programMatch.resolve();
		final Pass pass = current;
		final boolean canRebind = pass != null && pass.liveProgram != null
			&& isRenderingWorld && !isRenderingFullScreenPass && !isPostChain && (isMainBound || isRenderingShadow);
		// ForeignDraw defers pass matching, but the renderer can draw using the current Iris pass.
		programMatch.resolveProgramRebind(canRebind ? pass.liveProgram.getProgramId() : 0, () -> {
			switchingClipProgram = true;
			try {
				final Program selected = pass.selectProgram(activeInstancing);
				if (selected != pass.liveProgram) pass.bind(selected);
			} finally {
				switchingClipProgram = false;
			}
		});
	}

	public void onClipPlanesInUseChanged() {
		if (current == null) return;
		programMatch.requestProgramRebind();
	}

	@Override
	public void rebindCurrentPass() {
		if (activeInstancing != Instancing.NONE) {
			ModelDrawInputs.invalidateCurrent();
		}
		activeInstancing = Instancing.NONE;
		GLSMHooks.resolvePendingProgram();
		final Pass pass = this.current;
		if (pass == null) {
			if (GLSMPrograms.getActiveProgram() == 0) {
				matchPass();
			}
			return;
		}
		final Program program = pass.selectProgram(Instancing.NONE);
		final GlFramebuffer expected = isBeforeTranslucent ? pass.framebufferBeforeTranslucents : pass.framebufferAfterTranslucents;
		if (program != null && GLSMPrograms.getActiveProgram() == program.getProgramId() && GLSMFramebuffer.getDrawFramebuffer() == expected.getId()) {
			return;
		}
		pass.use();
	}

	@Override
	public void onEntityRenderBoundary() {
		GLSMHooks.resolvePendingProgram();

		if (!shouldOverrideShaders()) {
			return;
		}

		// The pass is re-matched rather than compared against a cached condition so a pack whose
		// inputs change per entity gets the program its availability now selects.
		matchPass();
	}

	@Override
	public boolean skipAllRendering() {
		return packDirectives.skipAllRendering();
	}

	/** Whether the pack requires one pass match per entity instead of a single match for the whole loop. */
	public boolean shouldSeparateEntityDraws() {
		return packDirectives.shouldUseSeparateEntityDraws();
	}

	/** {@return whether the pipeline is drawing world geometry rather than a full-screen or post pass} */
	public boolean isRenderingLevelGeometry() {
		return isRenderingWorld && !isRenderingFullScreenPass && !isPostChain;
	}

    @Override
    public boolean shouldWriteRainAndSnowToDepthBuffer() {
        return shouldWriteRainAndSnowToDepthBuffer;
    }

    @Override
    public boolean shouldDisableOcclusionCulling() {
        return !packDirectives.shouldUseOcclusionCulling();
    }

    @Override
    public boolean shouldRenderParticlesBeforeDeferred() {
        return shouldRenderParticlesBeforeDeferred;
    }

    @Override
    public boolean shouldRenderPassOneEntitiesBeforeDeferred() {
        return shouldRenderPassOneEntitiesBeforeDeferred;
    }

    static boolean shouldRenderPassOneEntitiesBeforeDeferred(
        boolean hasDeferredPasses,
        boolean hasEntitiesTranslucentProgram,
        boolean separateEntityDraws
    ) {
        return hasDeferredPasses && !hasEntitiesTranslucentProgram && !separateEntityDraws;
    }

    @Override
    public boolean allowConcurrentCompute() {
        return allowConcurrentCompute;
    }

    @Override
    public float getSunPathRotation() {
        return sunPathRotation;
    }

	public boolean hasInstancedVariant(RenderCondition condition, InputAvailability availability, Instancing kind) {
		final Pass pass = table.match(condition, availability);
		return pass != null && pass.instancedVariant(kind) != null;
	}

	@Override
	public void bindInstancedVariant(Instancing kind) {
		if (current == null || current.instancedVariant(kind) == null) {
			throw new IllegalStateException("No " + kind + " variant is available for the active pass");
		}
		if (activeInstancing != kind) {
			ModelDrawInputs.invalidateCurrent();
		}
		activeInstancing = kind;
		current.bind(current.selectProgram(kind));
	}

	private int expectedProgramId(@Nullable Pass pass) {
		final Program selected = pass != null ? pass.selectProgram(activeInstancing) : null;
		return selected != null ? selected.getProgramId() : 0;
	}

	private Pass createDefaultPass() {
		final GlFramebuffer framebufferBeforeTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterPrepare, new int[] {0});
		final GlFramebuffer framebufferAfterTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterTranslucent, new int[] {0});


		return new Pass(null, framebufferBeforeTranslucents, framebufferAfterTranslucents, null,
			null, Collections.emptyList(), false);
	}

	/**
	 * The program each render condition selects, three columns per condition:
	 * {@code (texture=false, lightmap=false)}, {@code (texture=true, lightmap=false)} and
	 * {@code (texture=true, lightmap=true)}. A null entry falls back to the first column.
	 */
	static final ProgramId[] PROGRAM_IDS = {
		ProgramId.Basic, ProgramId.Textured, ProgramId.TexturedLit,
		ProgramId.SkyBasic, ProgramId.SkyTextured, ProgramId.SkyTextured,
		null, null, ProgramId.TerrainSolid,
		null, null, ProgramId.TerrainCutout,
		null, null, ProgramId.Water,
		null, ProgramId.Clouds, ProgramId.Clouds,
		null, ProgramId.DamagedBlock, ProgramId.DamagedBlock,
		ProgramId.Block, ProgramId.Block, ProgramId.Block,
		ProgramId.BlockTrans, ProgramId.BlockTrans, ProgramId.BlockTrans,
		ProgramId.BeaconBeam, ProgramId.BeaconBeam, ProgramId.BeaconBeam,
		ProgramId.Entities, ProgramId.Entities, ProgramId.Entities,
		ProgramId.EntitiesTrans, ProgramId.EntitiesTrans, ProgramId.EntitiesTrans,
        ProgramId.Lightning, ProgramId.Lightning, ProgramId.Lightning,
		ProgramId.Particles, ProgramId.Particles, ProgramId.Particles,
		ProgramId.ParticlesTrans, ProgramId.ParticlesTrans, ProgramId.ParticlesTrans,
		null, ProgramId.ArmorGlint, ProgramId.ArmorGlint,
		null, ProgramId.SpiderEyes, ProgramId.SpiderEyes,
		ProgramId.Hand, ProgramId.Hand, ProgramId.Hand,
		ProgramId.HandWater, ProgramId.HandWater, ProgramId.HandWater,
		null, null, ProgramId.Weather,
		// world border uses textured_lit even though it has no lightmap :/
		null, ProgramId.TexturedLit, ProgramId.TexturedLit,
		ProgramId.ShadowEntities, ProgramId.ShadowEntities, ProgramId.ShadowEntities,
		ProgramId.ShadowLightning, ProgramId.ShadowLightning, ProgramId.ShadowLightning,
		ProgramId.ShadowBlock, ProgramId.ShadowBlock, ProgramId.ShadowBlock,
		ProgramId.ShadowSolid, ProgramId.ShadowSolid, ProgramId.ShadowSolid,
		ProgramId.ShadowCutout, ProgramId.ShadowCutout, ProgramId.ShadowCutout,
		ProgramId.ShadowWater, ProgramId.ShadowWater, ProgramId.ShadowWater,
		ProgramId.Shadow, ProgramId.Shadow, ProgramId.Shadow
	};

	static ProgramId gbufferProgramId(ProgramId[] ids, RenderCondition condition, InputAvailability availability) {
		final int idx;

		if (availability.texture && availability.lightmap) {
			idx = 2;
		} else if (availability.texture) {
			idx = 1;
		} else {
			idx = 0;
		}

		final ProgramId id = ids[condition.ordinal() * 3 + idx];
		return id != null ? id : ids[idx];
	}

    private static boolean unsafeWideLine(ProgramSource source, LineMode mode) {
        String vertex = source.getVertexSource().orElse("");
        return mode == LineMode.WIDE && (vertex.contains("imageStore(") || vertex.contains("atomic") || vertex.contains("buffer "));
    }

    @Nullable
    private static CompletableFuture<Map<PatchShaderType, String>> submitLineTransform(
            @Nullable ProgramSource source, InputAvailability inputs, LineMode mode) {
        if (source == null || unsafeWideLine(source, mode)) return null;
        return Iris.ShaderTransformExecutor.submitTracked(() -> TransformPatcher.patchLine(source, inputs, false, mode));
    }

    private static int countScreenPrograms(ProgramSet programs) {
        long passes = Stream.of(programs.getBegin(), programs.getPrepare(), programs.getDeferred(),
                programs.getComposite(), programs.getShadowComposite())
            .flatMap(Arrays::stream).filter(source -> source != null && source.isValid()).count();
        long computes = Stream.concat(Stream.of(programs.getSetup(), programs.getShadowCompute(), programs.getFinalCompute()),
                Stream.of(programs.getBeginCompute(), programs.getPrepareCompute(), programs.getDeferredCompute(),
                    programs.getCompositeCompute(), programs.getShadowCompCompute()).flatMap(Arrays::stream))
            .filter(Objects::nonNull).flatMap(Arrays::stream).filter(source -> source != null && source.isValid()).count();
        int finalPass = programs.getCompositeFinal().filter(ProgramSource::isValid).isPresent() ? 1 : 0;
        return (int) (passes + computes) + finalPass + 1; // Center depth sampler
    }

    /** The sky pass specializes vertex color, but instanced variants use the live inputs. */
    private <T> List<Pair<String, T>> worldPrograms(boolean shadow, Map<Pair<String, InputAvailability>, T> base,
            Map<Instancing, ? extends Map<Pair<String, InputAvailability>, T>> instanced) {
        Set<Pair<String, InputAvailability>> baseKeys = new LinkedHashSet<>();
        Set<Pair<String, InputAvailability>> instanceKeys = new LinkedHashSet<>();
        for (RenderCondition condition : RenderCondition.VALUES) {
            if (condition.isShadow() != shadow) continue;
            for (var live : INPUT_AVAILABILITIES) {
                var inputs = inputsFor(condition, live);
                var id = gbufferProgramId(PROGRAM_IDS, condition, inputs);
                var source = resolver.resolveNullable(id);
                if (source == null) continue;
                baseKeys.add(Pair.of(source.getName(), getTransformInputAvailability(id, inputs)));
                instanceKeys.add(Pair.of(source.getName(), inputs));
            }
        }
        List<Pair<String, T>> result = new ObjectArrayList<>();
        for (var key : baseKeys) {
            T stages = base.get(key);
            if (stages != null) result.add(Pair.of(key.getLeft(), stages));
        }
        instanced.forEach((kind, variants) -> {
            if (!supportsInstancing[kind.ordinal()]) return;
            for (var key : instanceKeys) {
                T stages = variants.get(key);
                if (stages != null) result.add(Pair.of(key.getLeft() + kind.variantSuffix, stages));
            }
        });
        return result;
    }

    private void requestWorldPrograms(boolean shadow, @Nullable CompletableFuture<Map<PatchShaderType, String>> lines) {
        try {
            for (var entry : worldPrograms(shadow, attributeTransforms, instancedAttributeTransforms)) {
                requestProgram(entry.getLeft(), entry.getRight());
            }
            if (lines != null && lines.isDone() && !lines.isCompletedExceptionally()) {
                String name = resolver.resolveNullable(shadow ? ProgramId.Shadow : ProgramId.Line).getName();
                requestProgram(name + "_line_quads", lines.join());
            }
        } catch (ShaderCompileException failure) {
            // Let the owning pass decide whether a failing variant is optional.
            Iris.logger.warn("Failed to prelink shader, retrying when the pass is built", failure);
        }
    }

    private void requestProgram(String name, Map<PatchShaderType, String> stages) {
        if (stages.get(PatchShaderType.COMPUTE) != null) return;
        pendingLinks.request(name, stages.get(PatchShaderType.VERTEX), stages.get(PatchShaderType.GEOMETRY),
            stages.get(PatchShaderType.TESS_CONTROL), stages.get(PatchShaderType.TESS_EVAL), stages.get(PatchShaderType.FRAGMENT));
    }

    private record SharedProgramKey(String sourceName, InputAvailability availability, boolean shadow) {}

	private record BuiltProgram(Program program, Pass firstPass) {}

	private Pass createPass(ProgramSource source, InputAvailability availability, boolean shadow, ProgramId id,
							Map<SharedProgramKey, BuiltProgram> builtPrograms) {
		// Use pre-computed transform if available, otherwise transform synchronously
		InputAvailability transformAvailability = getTransformInputAvailability(id, availability);
		Pair<String, InputAvailability> key = Pair.of(source.getName(), transformAvailability);
		Map<PatchShaderType, String> transformed = attributeTransforms.get(key);

		// The synchronous fallback below depends on the program id, so only precomputed programs are shared
		final SharedProgramKey shareKey = transformed != null ? new SharedProgramKey(source.getName(), transformAvailability, shadow) : null;
		final BuiltProgram shared = shareKey != null ? builtPrograms.get(shareKey) : null;
		if (shared != null) {
			final Pass pass = createPassInner(shared.program(), source.getDirectives(), shadow, id);
			this.customUniforms.mapPassLike(shared.firstPass(), pass);
			pass.setVariantSource(source, availability, transformAvailability, shadow);
			return pass;
		}

		if (transformed == null) {
			transformed = TransformPatcher.patchAttributes(source, transformAvailability, Instancing.NONE, false);
		}

		String vertex = transformed.get(PatchShaderType.VERTEX);
		String geometry = transformed.get(PatchShaderType.GEOMETRY);
		String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
		String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
		String fragment = transformed.get(PatchShaderType.FRAGMENT);

		PatchedShaderPrinter.debugPatchedShaders(source.getName(), vertex, geometry, tessControl, tessEval, fragment);

        try (var replay = prepareVertexReplay(source.getName(), transformed, availability, shadow);
             var builder = ProgramBuilder.begin(source.getName(), vertex, geometry, tessControl, tessEval, fragment,
                 IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS, replay == null ? null : replay.link, pendingLinks)) {
            wireGbufferProgram(builder, availability, shadow);
            final Program program = construction.own(builder.build());
            IrisGlDebug.logProgramSamplerState("create-pass", program.getProgramId(), availability.toString(), getPhase().name());

            final Pass pass = createPassInner(program, source.getDirectives(), shadow, id);
            this.customUniforms.mapholderToPass(builder, pass);
            pass.setVariantSource(source, availability, transformAvailability, shadow);
            if (shareKey != null) {
                builtPrograms.put(shareKey, new BuiltProgram(program, pass));
            }
            if (replay != null) replay.attach(program);
            return pass;
        }
    }

    @Nullable
    private VertexWriteReplays.Pending prepareVertexReplay(String name, Map<PatchShaderType, String> transformed,
                                                           InputAvailability availability, boolean shadow) {
        final String source = transformed.get(PatchShaderType.COMPUTE);
        if (source == null) return null;
        return vertexWriteReplays.prepare(name, source,
            (samplers, images) -> wireGbufferResources(samplers, images, availability, shadow));
    }

	private void wireGbufferProgram(ProgramBuilder builder, InputAvailability availability, boolean shadow) {
		CommonUniforms.addDynamicUniforms(builder, FogMode.PER_VERTEX);
		GlintUniforms.addTransform(builder, shadow);
		this.customUniforms.assignTo(builder);

        wireGbufferResources(builder, builder, availability, shadow);
    }

    @Override
    public boolean hasFeature(FeatureFlags flag) {
        return activeFeatures.contains(flag);
    }

    @Override
    public Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> getTextureMap() {
        return packDirectives.getTextureMap();
    }

    static RenderCondition shadowCondition(WorldRenderingPhase phase, SpecialCondition special) {
        if (special == SpecialCondition.BEACON_BEAM) return RenderCondition.SHADOW_ENTITIES;
        if (special == SpecialCondition.LIGHTNING) return RenderCondition.SHADOW_LIGHTNING;
        return switch (phase) {
            case ENTITIES -> RenderCondition.SHADOW_ENTITIES;
            case BLOCK_ENTITIES -> RenderCondition.SHADOW_BLOCK;
            case TERRAIN_SOLID -> RenderCondition.SHADOW_SOLID;
            case TERRAIN_CUTOUT, TERRAIN_CUTOUT_MIPPED -> RenderCondition.SHADOW_CUTOUT;
            case TERRAIN_TRANSLUCENT, TRIPWIRE -> RenderCondition.SHADOW_TRANSLUCENT;
            default -> RenderCondition.SHADOW;
        };
    }

    public void drawLayer(RenderLayer layer, Runnable geometry) {
        conditions.drawLayer(layer, isRenderingShadow, whitePixel.getGlTextureId(), programMatch::request, geometry);
    }

    static final class PassConditions {
        private SpecialCondition special;
        private Boolean declaredTranslucent;
        private int textureBeforeShadowLightning;
        private RenderLayer activeLayer;

        void drawLayer(RenderLayer layer, boolean shadow, int whiteTexture, Runnable match, Runnable geometry) {
            if (layer.binding(shadow) == null) {
                geometry.run();
                return;
            }
            BatchStateGuard.beforeChange();
            RenderLayer previous = activeLayer;
            try {
                setLayer(layer, shadow, whiteTexture);
                match.run();
                try {
                    geometry.run();
                } finally {
                    BatchStateGuard.beforeChange();
                }
            } finally {
                setLayer(previous, shadow, whiteTexture);
                match.run();
            }
        }

        private void setLayer(RenderLayer layer, boolean shadow, int whiteTexture) {
            boolean wasLightning = shadow && shadowLightning();
            activeLayer = layer;
            if (shadow) updateLightningTexture(wasLightning, whiteTexture);
            ModelDrawInputs.invalidateCurrent();
        }

        private boolean shadowLightning() {
            var binding = activeLayer == null ? null : activeLayer.binding(true);
            return binding == null ? special == SpecialCondition.LIGHTNING
                : binding.condition() == RenderCondition.SHADOW_LIGHTNING;
        }

        private void updateLightningTexture(boolean wasLightning, int whiteTexture) {
            boolean lightning = shadowLightning();
            // A batch can temporarily replay another condition while the bolt owns the albedo binding.
            if (!BatchStateGuard.isSuspended() && lightning != wasLightning) {
                if (lightning) textureBeforeShadowLightning = GLSMTextures.getBoundTextureForServerState(IrisSamplers.ALBEDO_TEXTURE_UNIT);
                RenderSystem.bindTextureToUnit(IrisSamplers.ALBEDO_TEXTURE_UNIT, lightning ? whiteTexture : textureBeforeShadowLightning);
            }
        }

        void setSpecialCondition(SpecialCondition condition, boolean shadow, int whiteTexture) {
            boolean wasLightning = shadow && shadowLightning();
            if (special != condition) ModelDrawInputs.invalidateCurrent();
            special = condition;
            if (shadow) updateLightningTexture(wasLightning, whiteTexture);
        }

        void setDeclaredTranslucency(Boolean translucent) {
            if (!Objects.equals(declaredTranslucent, translucent)) ModelDrawInputs.invalidateCurrent();
            declaredTranslucent = translucent;
        }

        void clear() {
            special = null;
            declaredTranslucent = null;
            activeLayer = null;
        }

        RenderCondition select(WorldRenderingPhase phase, boolean shadow) {
            if (activeLayer != null) {
                var binding = activeLayer.binding(shadow);
                if (binding != null) return binding.condition();
            }
            return getCondition(phase, shadow, special, declaredTranslucent);
        }

        boolean hasOverlay(WorldRenderingPhase phase, boolean shadow) {
            if (activeLayer == null && special == SpecialCondition.BEACON_BEAM) return false;
            return switch (select(phase, shadow)) {
                case ENTITIES, ENTITIES_TRANSLUCENT, ENTITY_EYES, BLOCK_ENTITIES, BLOCK_ENTITIES_TRANSLUCENT,
                    HAND_OPAQUE, HAND_TRANSLUCENT, SHADOW_ENTITIES, SHADOW_BLOCK -> true;
                default -> false;
            };
        }

        InputAvailability inputs(RenderCondition condition, InputAvailability liveInputs) {
            if (activeLayer != null) {
                var binding = activeLayer.binding(condition.isShadow());
                if (binding != null) return binding.inputs();
            }
            return inputsFor(condition, liveInputs);
        }
    }

    private static RenderCondition getCondition(WorldRenderingPhase phase, boolean shadow,
                                                SpecialCondition special, Boolean declaredTranslucent) {
        if (shadow) {
            return shadowCondition(phase, special);
        }

        if (special != null) {
            if (special == SpecialCondition.LIGHTNING) return RenderCondition.LIGHTNING;
            if (special == SpecialCondition.BEACON_BEAM) {
                return RenderCondition.BEACON_BEAM;
            } else if (special == SpecialCondition.ENTITY_EYES) {
                return RenderCondition.ENTITY_EYES;
            } else if (special == SpecialCondition.GLINT) {
                return RenderCondition.GLINT;
            }
        }

        switch (phase) {
            case NONE, OUTLINE, DEBUG:
                return RenderCondition.DEFAULT;
            case PARTICLES:
                // The run declares its translucency, so gbuffers_particles_translucent is selected by
                // the sprite the run is drawing rather than by the live blend state.
                return TranslucentBlendMatcher.resolveTranslucency(declaredTranslucent) ? RenderCondition.PARTICLES_TRANSLUCENT : RenderCondition.PARTICLES;
            case SKY, SUNSET, CUSTOM_SKY, SUN, MOON, STARS, VOID:
                return RenderCondition.SKY;
            case TERRAIN_SOLID:
                return RenderCondition.TERRAIN_SOLID;
            case TERRAIN_CUTOUT, TERRAIN_CUTOUT_MIPPED:
                return RenderCondition.TERRAIN_CUTOUT;
            case ENTITIES:
                return TranslucentBlendMatcher.resolveTranslucency(declaredTranslucent)
                    ? RenderCondition.ENTITIES_TRANSLUCENT : RenderCondition.ENTITIES;
            case BLOCK_ENTITIES:
                return TranslucentBlendMatcher.resolveTranslucency(declaredTranslucent)
                    ? RenderCondition.BLOCK_ENTITIES_TRANSLUCENT : RenderCondition.BLOCK_ENTITIES;
            case DESTROY:
                return RenderCondition.DESTROY;
            case HAND_SOLID:
                return RenderCondition.HAND_OPAQUE;
            case TERRAIN_TRANSLUCENT, TRIPWIRE:
                return RenderCondition.TERRAIN_TRANSLUCENT;
            case CLOUDS:
                return RenderCondition.CLOUDS;
            case RAIN_SNOW:
                return RenderCondition.RAIN_SNOW;
            case HAND_TRANSLUCENT:
                return RenderCondition.HAND_TRANSLUCENT;
            case WORLD_BORDER:
                return RenderCondition.WORLD_BORDER;
            default:
                throw new IllegalStateException("Unknown render phase " + phase);
        }
    }

    public boolean shouldOverrideShaders() {
        return isRenderingWorld && !isRenderingFullScreenPass && !isPostChain && isMainBound;
    }

	private boolean isPostChain;
	private boolean isMainBound = true;

	@Override
	public void beginPostChain() {
		if (!isPostChain) {
			ModelDrawInputs.invalidateCurrent();
		}
		isPostChain = true;

		beginPass(null);
	}

	@Override
	public void endPostChain() {
		if (isPostChain) {
			ModelDrawInputs.invalidateCurrent();
		}
		isPostChain = false;
	}

	@Override
	public void setIsMainBound(boolean bound) {
		if (isMainBound != bound) {
			ModelDrawInputs.invalidateCurrent();
		}
		isMainBound = bound;

		if (!isRenderingWorld || isRenderingFullScreenPass || isPostChain) {
			return;
		}

		if (bound) {
			// force refresh
			if (current != null) {
				ModelDrawInputs.invalidateCurrent();
			}
			current = null;
		} else {
			beginPass(null);
		}
	}

	public CloudSetting getDHCloudSetting() {
		return dhCloudSetting;
	}

	public Optional<ProgramSource> getDHTerrainShader() {
		return resolver.resolve(ProgramId.DhTerrain);
	}

	public Optional<ProgramSource> getDHGenericShader() {
		return resolver.resolve(ProgramId.DhGeneric);
	}

	public Optional<ProgramSource> getDHWaterShader() {
		return resolver.resolve(ProgramId.DhWater);
	}

	public Optional<ProgramSource> getDHShadowShader() {
		return resolver.resolve(ProgramId.DhShadow);
	}

	public CustomUniforms getCustomUniforms() {
		return customUniforms;
	}

    /**
     * Identifies the program binds internal to a variant build or a clip-only switch.
     */
    public boolean isBindingProgramVariant() {
        return linkingVariant || switchingClipProgram || lineDrawState != null;
    }

    public int getActivePassProgramId() {
        if (current == null) return -1;
        final Program p = current.boundBaseProgram;
        return p != null ? p.getProgramId() : -1;
    }

    @Override
    public int getShadowDrawFramebuffer(int depthTarget) {
        final Pass pass = current != null ? current : overriddenPass;
        return pass != null && pass.shadowViewport ? pass.framebufferBeforeTranslucents.getId() : depthTarget;
    }

    /** A mod may redirect the draw target while retaining the current pass program. */
    public boolean isActivePassFramebufferBound() {
        final Pass pass = current;
        if (pass == null) return false;
        final GlFramebuffer target = isBeforeTranslucent ? pass.framebufferBeforeTranslucents : pass.framebufferAfterTranslucents;
        return GLSMFramebuffer.getDrawFramebuffer() == target.getId();
    }

    /**
     * Called when a mod overrides the GL program away from the active Iris pass
     */
    public void onModProgramOverride() {
        if (linkingVariant) return;
        customUniforms.invalidateProgramUploads();
        if (current != null) {
            modProgramOverrode = true;
            overriddenPass = current;
            programBeforeModOverride = current.liveProgram != null ? current.liveProgram.getProgramId() : getActivePassProgramId();
        }
        if (IrisGlDebug.shouldCaptureGlState()) {
            IrisGlDebug.logModProgramOverride(
                "on-mod-program-override",
                getPhase().name(),
                inputs.toString(),
                isRenderingShadow,
                isMainBound,
                isRenderingWorld,
                isRenderingFullScreenPass,
                isPostChain,
                GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
                getActivePassProgramId()
            );
        }
        if (current != null) {
            ModelDrawInputs.invalidateCurrent();
        }
        current = null;
        programMatch.clear();
    }

    /** Draws a mod's single color output over the material and depth already supplied by the pack. */
    public boolean drawColorOverlay(int program, boolean coplanar, Runnable geometry) {
        if (isRenderingShadow) return true;
        Pass pass = current != null ? current : overriddenPass;
        if (pass == null) return false;
        GlFramebuffer target = isBeforeTranslucent ? pass.framebufferBeforeTranslucents : pass.framebufferAfterTranslucents;
        int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
        if (previousDraw != target.getId()) return false;
        int previousRead = GLSMFramebuffer.getReadFramebuffer();
        int previousProgram = GLSMPrograms.getActiveProgram();
        GLStateManager.beginForeignDraw();
        try {
            pass.stopUsing();
            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_POLYGON_BIT);
            try {
                pass.colorOverlayFramebuffer(target).bindAsDrawBuffer();
                GLSMPrograms.glUseProgram(program);
                GLSMEnable.glEnable(GL11.GL_BLEND);
                GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GLSMEnable.glDisable(GL11.GL_ALPHA_TEST);
                GLSMDepthStencilAlpha.glDepthMask(false);
                if (coplanar) {
                    // The pack may jitter the base model by a subpixel before writing its depth.
                    GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
                    GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
                    GLSMRasterizer.glPolygonOffset(-1.0f, -1.0f);
                }
                geometry.run();
            } finally {
                GLSMAttribStack.glPopAttrib();
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
                GLSMPrograms.glUseProgram(previousProgram);
            }
        } finally {
            GLStateManager.endForeignDraw();
        }
        return true;
    }

    /**
     * Restores the current Iris pass after a foreign renderer has returned control.
     */
    public void restorePassAfterModProgram(int newProgram) {
        if (refreshingPass || drivingProgram || linkingVariant || !modProgramOverrode) {
            return;
        }
        if (newProgram != 0 && newProgram != programBeforeModOverride) {
            return;
        }
        restorePassAfterForeignDraw();
    }

    @Override
    public void restorePassAfterForeignDraw() {
        if (refreshingPass || drivingProgram || isBindingProgramVariant()
            || !isRenderingWorld
            || isRenderingFullScreenPass
            || isPostChain
            || (!isMainBound && !isRenderingShadow)) {
            return;
        }

        refreshingPass = true;
        try {
            if (programMatch.isPending()) {
                programMatch.resolve();
            } else if (current != null) {
                drivingProgram = true;
                try {
                    programMatch.runUnrecorded(current::use);
                } finally {
                    drivingProgram = false;
                }
            } else {
                matchPass();
            }
        } finally {
            modProgramOverrode = false;
            overriddenPass = null;
            programBeforeModOverride = -1;
            refreshingPass = false;
        }
    }

    /**
     * Re-evaluates entity translucency after vanilla changes blend state. A declared translucency
     * wins over the live blend state, so the selection cannot change while one is active.
     */
    public void onVanillaBlendChanged() {
        if (isRenderingShadow || matchingBlend || drivingProgram || refreshingPass) {
            return;
        }

        if (conditions.declaredTranslucent != null) {
            return;
        }

        final WorldRenderingPhase activePhase = getPhase();
        if (activePhase != WorldRenderingPhase.ENTITIES && activePhase != WorldRenderingPhase.BLOCK_ENTITIES) {
            return;
        }

        matchingBlend = true;
        try {
            programMatch.request();
        } finally {
            matchingBlend = false;
        }
    }

    private void matchPass() {
        programMatch.matchNow();
    }

	private record InstancedVariantKey(String sourceName, InputAvailability availability, InputAvailability transformAvailability, boolean shadow, Instancing kind, boolean clipped) {}

	/**
	 * Variants keyed by source and layout. Passes that share a program also share the variant built
	 * from it, so one link serves every condition that resolved to the same source. A key that
	 * produced no variant is kept as a null entry so a failing source is not re-linked on every query.
	 */
	private final InstancedVariantCache<Program> instancedVariantPrograms =
		new InstancedVariantCache<>(Program::destroy);

	@Nullable
	private Program buildClipVariant(ProgramSource source, InstancedVariantKey key) {
		if (source.getGeometrySource().isPresent() || source.getTessControlSource().isPresent() || source.getTessEvalSource().isPresent()) {
			return null;
		}
		final String name = source.getName() + key.kind().variantSuffix + "_clipped";
		try {
			final Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
				source, key.transformAvailability(), key.kind(), true);
			return linkVariant(name, transformed, key.availability(), key.shadow());
		} catch (RuntimeException e) {
			Iris.logger.warn("Clip plane variant failed for {}; using the unclipped program", name, e);
			return null;
		}
	}

	@Nullable
	private Program buildInstancedVariant(InstancedVariantKey key) {
		final Map<Pair<String, InputAvailability>, Map<PatchShaderType, String>> transforms = instancedAttributeTransforms.get(key.kind());
		final Map<PatchShaderType, String> transformed = transforms != null ? transforms.get(Pair.of(key.sourceName(), key.transformAvailability())) : null;
		if (transformed == null) return null;
		try {
			return linkVariant(key.sourceName() + key.kind().variantSuffix, transformed, key.availability(), key.shadow());
		} catch (RuntimeException e) {
			Iris.logger.warn("{} instanced variant link failed for {}; disabling it", key.kind(), key.sourceName(), e);
			supportsInstancing[key.kind().ordinal()] = false;
			return null;
		}
	}

	private Program linkVariant(String name, Map<PatchShaderType, String> transformed, InputAvailability availability, boolean shadow) {
		final String vertex = transformed.get(PatchShaderType.VERTEX);
		final String geometry = transformed.get(PatchShaderType.GEOMETRY);
		final String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
		final String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
		final String fragment = transformed.get(PatchShaderType.FRAGMENT);
		PatchedShaderPrinter.debugPatchedShaders(name, vertex, geometry, tessControl, tessEval, fragment);
		final long linkToken = RenderProfiling.beginCpu(VARIANT_LINK);
		linkingVariant = true;
        try (var replay = prepareVertexReplay(name, transformed, availability, shadow)) {
			RenderProfiling.detail(linkToken, name);
            final ProgramBuilder builder = ProgramBuilder.begin(name, vertex, geometry, tessControl, tessEval, fragment,
                IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS, replay == null ? null : replay.link, pendingLinks);
            try (builder) {
                wireGbufferProgram(builder, availability, shadow);
                final Program variant = builder.build();
                try {
                    customUniforms.mapholderToPass(builder, variant);
                    if (construction != null) construction.own(variant);
                    if (replay != null) replay.attach(variant);
                    return variant;
                } catch (RuntimeException | Error failure) {
                    PipelineConstruction.cleanup(failure, () -> customUniforms.removePass(variant));
                    PipelineConstruction.cleanup(failure, variant::discard);
                    throw failure;
                }
            } catch (RuntimeException | Error failure) {
                PipelineConstruction.cleanup(failure, () -> customUniforms.removePass(builder));
                throw failure;
            }
		} finally {
			linkingVariant = false;
			RenderProfiling.endCpu(linkToken);
		}
	}

    private void matchPassNow() {
        if (!isRenderingWorld || isRenderingFullScreenPass || isPostChain || (!isMainBound && !isRenderingShadow)) {
            IrisGlDebug.logPipelineSkip(
                "match-pass-skip",
                getPhase().name(),
                isRenderingShadow,
                isMainBound,
                isRenderingWorld,
                isRenderingFullScreenPass,
                isPostChain);
            return;
        }

        final RenderCondition condition = conditions.select(getPhase(), isRenderingShadow);
        final Pass matched = table.match(condition, conditions.inputs(condition, inputs));
        beginPass(matched);
        IrisGlDebug.logPipelineMatch(
            "match-pass",
            getPhase().name(),
            condition.name(),
            isRenderingShadow,
            isMainBound,
            isRenderingWorld,
            isRenderingFullScreenPass,
            isPostChain,
            matched != null && matched.getProgram() != null ? matched.getProgram().getProgramId() : -1);
    }

    /** Looks up the material of a particle using the pack that built this pipeline. */
    public Object2IntMap<NamespacedId> getParticleIdMap() {
        return materials.ids().getParticleIdMap();
    }

    /** Looks up the source block for the second lane of a particle material. */
    public int getParticleBlockId(IBlockState state) {
        final var block = state.getBlock();
        final var metas = materials.blocks().blockMetaMap().get(block);
        return metas == null ? -1 : BlockMaterialMapping.resolveId(metas, block.getMetaFromState(state));
    }

    /** The ordinary particle vertex format supplies both texture coordinates and lightmap. */
    public boolean readsParticleMaterial() {
        if (!isRenderingWorld || isRenderingFullScreenPass || isPostChain || (!isMainBound && !isRenderingShadow)) return false;
        final RenderCondition condition = conditions.select(getPhase(), isRenderingShadow);
        final Pass pass = table.match(condition, conditions.inputs(condition, InputAvailability.of(true, true)));
        final Program program = pass == null ? null : pass.getProgram();
        return program != null && program.readsCurrentEntityAttribute();
    }

    /** Shadow replay retains the main program's projection while the shadow shader receives a disabled transform. */
    public boolean usesInlineGlint() {
        if (!isRenderingWorld || isRenderingFullScreenPass || isPostChain || (!isMainBound && !isRenderingShadow)) return false;
        RenderCondition condition = conditions.select(getPhase(), false);
        return switch (condition) {
            case ENTITIES, ENTITIES_TRANSLUCENT, BLOCK_ENTITIES, BLOCK_ENTITIES_TRANSLUCENT, HAND_OPAQUE, HAND_TRANSLUCENT -> {
                Pass pass = table.match(condition, conditions.inputs(condition, InputAvailability.of(true, true)));
                Program program = pass == null ? null : pass.getProgram();
                yield program != null && program.readsInlineGlint();
            }
            default -> false;
        };
    }

    public boolean supportsInstancing(Instancing kind) {
        return supportsInstancing[kind.ordinal()];
    }

    @Override
    public boolean hasInstancedVariant(Instancing kind) {
        return current != null && current.instancedVariant(kind) != null;
    }

    public GlFramebuffer createDHFramebuffer(ProgramSource sources, boolean trans) {
        return renderTargets.createDHFramebuffer(trans ? flippedAfterTranslucent : flippedAfterPrepare,
            sources.getDirectives().getDrawBuffers());
    }

    public boolean hasShadowRenderTargets() {
        return shadowRenderTargets != null;
    }

    public void beginPass(Pass pass) {
        programMatch.runUnrecorded(bindPass, pass);
    }

    public boolean bindLineProgram() {
        if (lineDrawState != null || !isRenderingWorld || isRenderingFullScreenPass || isPostChain
            || (!isMainBound && !isRenderingShadow) || selectionOwnedElsewhere()
            || DisplayListManager.isRecording() || activeInstancing != Instancing.NONE) {
            return false;
        }
        final int requestedProgram = GLSMPrograms.getActiveProgram();
        final Pass previous = current;
        if (previous == null || previous.liveProgram == null
            || (requestedProgram != 0 && requestedProgram != previous.liveProgram.getProgramId())) {
            return false;
        }
        final Pass target = isRenderingShadow ? table.match(RenderCondition.SHADOW, SHADOW_INPUTS)
            : linePass != null ? linePass : previous;
        if (target == null) return false;
        final LineProgram variant = target.lineProgram(isRenderingShadow ? LineMode.WIDE : lineMode,
            GLSMRasterizer.clipEmulationActive());
        if (variant == null) return false;

        final var viewport = GLSMRasterizer.getViewportState();
        lineDrawState = new LineDrawState(previous, requestedProgram, GLSMFramebuffer.getReadFramebuffer(),
            GLSMFramebuffer.getDrawFramebuffer(), viewport.x, viewport.y, viewport.width, viewport.height);
        try {
            programMatch.runUnrecorded(() -> {
                if (target != previous) {
                    previous.stopUsing();
                    current = target;
                }
                target.use(variant);
                final var targetViewport = GLSMRasterizer.getViewportState();
                if (variant.width() >= 0) {
                    RenderSystem.uniform1f(variant.width(), GLSMRasterizer.getLineState().getWidth());
                }
                if (variant.screenSize() >= 0) {
                    RenderSystem.uniform2f(variant.screenSize(), targetViewport.width, targetViewport.height);
                }
            });
            return true;
        } catch (RuntimeException | Error e) {
            try {
                restoreAfterLines();
            } catch (RuntimeException | Error restoreFailure) {
                e.addSuppressed(restoreFailure);
            }
            throw e;
        }
    }

    public void restoreAfterLines() {
        final LineDrawState state = lineDrawState;
        if (state == null) return;
        try {
            programMatch.runUnrecorded(() -> {
                try {
                    if (current != state.pass()) {
                        current.stopUsing();
                        current = state.pass();
                    }
                    current.use();
                } finally {
                    if (state.program() == 0) Program.unbind();
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, state.readFramebuffer());
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, state.drawFramebuffer());
                    GLSMRasterizer.glViewport(state.x(), state.y(), state.width(), state.height());
                }
            });
        } finally {
            lineDrawState = null;
        }
    }

    private record LineDrawState(Pass pass, int program, int readFramebuffer, int drawFramebuffer,
                                 int x, int y, int width, int height) {}

    private record LineProgram(Program program, int width, int screenSize) {}

    private void compileVariants(@Nullable CompletableFuture<Map<PatchShaderType, String>> shadowLines) {
        final long prewarmToken = RenderProfiling.beginCpu(VARIANT_PREWARM);
        try {
            forEachInstancingTarget(table, Pass::instancedVariant);
            final Pass shadowPass = table.match(RenderCondition.SHADOW, SHADOW_INPUTS);
            if (shadowPass != null) shadowPass.lineProgram(LineMode.WIDE, false, shadowLines);
        } finally {
            RenderProfiling.endCpu(prewarmToken);
        }
    }

    private IntSet getFlippedDuringShadow() {
        return (shouldRenderPrepareBeforeShadow || hasRenderedPreparePass) ? flippedAfterPrepare : flippedBeforeShadow;
    }

    private int currentOverlayTexture() {
        // A fallback shader can be shared by passes with different vertex formats.
        return conditions.hasOverlay(getPhase(), isRenderingShadow) ? entityOverlay.getAsInt() : whitePixel.getGlTextureId();
    }

    private void addLevelSamplers(ProgramSamplers.CustomTextureSamplerInterceptor samplers, InputAvailability availability,
                                  IntSupplier overlay) {
        if (!shouldBindPBR) {
            shouldBindPBR = IrisSamplers.hasPBRSamplers(samplers);
            if (shouldBindPBR && isRenderingWorld) beginPbrFrame();
            if (GLSMPerfDebug.isEnabled() && (shouldBindPBR || samplers.hasSampler("normals") || samplers.hasSampler("specular"))) {
                Iris.logger.info("[IrisPBR] program={} loadAlbedoMaps={} overrideNormals={} overrideSpecular={}",
                    samplers.getProgramId(), shouldBindPBR, samplers.hasOverride("normals"), samplers.hasOverride("specular"));
            }
        }
        IrisSamplers.addLevelSamplers(samplers, this, whitePixel, availability, overlay);
    }

    private void wireGbufferResources(SamplerHolder samplers, ImageHolder images, InputAvailability availability, boolean shadow) {
        final Supplier<IntSet> flipped;

        if (shadow) {
            flipped = this::getFlippedDuringShadow;
        } else {
            flipped = () -> isBeforeTranslucent ? flippedAfterPrepare : flippedAfterTranslucent;
        }

        TextureStage textureStage = TextureStage.GBUFFERS_AND_SHADOW;

        ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor =
            ProgramSamplers.customTextureSamplerInterceptor(samplers,
                customTextureManager.getCustomTextureIdMap(textureStage));

        IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, flipped, renderTargets, false, this);
        IrisImages.addRenderTargetImages(images, flipped, renderTargets);

        addLevelSamplers(customTextureSamplerInterceptor, availability, this::currentOverlayTexture);
        GlintUniforms.addSampler(customTextureSamplerInterceptor, shadow, whitePixel::getGlTextureId);

        IrisSamplers.addWorldDepthSamplers(customTextureSamplerInterceptor, renderTargets);
        IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());

        IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
        IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());
        IrisImages.addCustomImages(images, customImages);

        IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
            hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
        if (IrisImages.hasShadowImages(images)) {
            IrisImages.addShadowColorImages(images, shadowTargetsSupplier.get(), null);
        }
    }

	/**
     * Destroys the instanced variants once each. They are keyed by source and layout rather than
     * owned by a pass, so several passes can reference the same program.
	 */
    private void destroyInstancedVariants() {
        instancedVariantPrograms.destroyAll();
    }

    private Pass createPassInner(@Nullable Program program, ProgramDirectives programDirectives, boolean shadow, ProgramId id) {
        GlFramebuffer framebufferBeforeTranslucents;
        GlFramebuffer framebufferAfterTranslucents;

        if (shadow) {
            framebufferBeforeTranslucents = shadowTargetsSupplier.get().createShadowFramebuffer(shadowRenderTargets.snapshot(), programDirectives.getDrawBuffers());
            framebufferAfterTranslucents = framebufferBeforeTranslucents;
        } else {
            framebufferBeforeTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterPrepare, programDirectives.getDrawBuffers());
            framebufferAfterTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterTranslucent, programDirectives.getDrawBuffers());
        }

        AlphaTestOverride alphaTestOverride = programDirectives.getAlphaTestOverride()
                                                               .orElse(id.getDefaultAlphaTestOverride());

        ObjectArrayList<BufferBlendOverride> bufferOverrides = new ObjectArrayList<>();

        programDirectives.getBufferBlendOverrides().forEach(information -> {
            int index = Ints.indexOf(programDirectives.getDrawBuffers(), information.getIndex());
            if (index > -1) {
                bufferOverrides.add(new BufferBlendOverride(index, information.getBlendMode()));
            }
        });

        Pass pass = new Pass(program, framebufferBeforeTranslucents, framebufferAfterTranslucents, alphaTestOverride,
            programDirectives.getBlendModeOverride().orElse(id.getBlendModeOverride()), bufferOverrides, shadow);
        int[] buffers = programDirectives.getDrawBuffers();
        if (!shadow && buffers.length > 1) pass.overlayColorTarget = buffers[0];
        return pass;
	}

	@Override
	public void destroy() {
		programMatch.clear();
        celeritasTerrainPipeline.discardPreparedGbuffers();
        vertexWriteReplays.destroy();
        for (TerrainReplay replay : new ObjectOpenHashSet<>(terrainReplays.values())) {
            replay.program.destroy();
        }
        terrainReplays.clear();
		DepthColorStorage.unlockDepthColor();
		BlendModeOverride.restore();
		AlphaTestOverride.restore();

		FullScreenQuadRenderer.clearLocCache();
		destroyPasses(table);
        if (linePass != null) linePass.destroy();
		destroyInstancedVariants();

		beginRenderer.destroy();
		prepareRenderer.destroy();
		compositeRenderer.destroy();
		deferredRenderer.destroy();
		finalPassRenderer.destroy();
		colorSpaceConverter.close();
		centerDepthSampler.destroy();

        for (ComputeProgram compute : setup) {
            compute.destroy();
        }

		if (shadowComputes != null) {
			for (ComputeProgram compute : shadowComputes) {
				if (compute != null) {
					compute.destroy();
				}
			}
		}

		if (shadowCompositeRenderer != null) {
			shadowCompositeRenderer.destroy();
		}

		horizonRenderer.destroy();

		// Make sure that any custom framebuffers are not bound before destroying render targets
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);

		renderTargets.destroy();
		dhCompat.clearPipeline();

		if (shadowRenderTargets != null) {
			shadowRenderTargets.destroy();
		}

		customTextureManager.destroy();
		pbrSamplers.destroy();
        entityOverlay.close();
		whitePixel.deleteGlTexture();

		for (GlImage image : customImages) {
			image.destroy();
		}
		customImages.clear();

		AdaptiveShadowBoundsStats.deactivate(adaptiveShadowBoundsStats);
		adaptiveShadowBoundsStats.destroy();
		if (ssboHolder != null) {
			ssboHolder.destroyBuffers();
        }

        MinecraftFramebufferHelper.restoreMainFramebuffer(false);
    }

    @Nullable
    public TerrainReplay getTerrainReplay(IrisTerrainPass pass) {
        return terrainReplays.get(pass);
    }

    @Nullable
    public ShadowRenderer getShadowRenderer() {
        return shadowRenderer;
    }

    /** A replay uses the vertex layout and matrix locations of its own linked compute program. */
    public final class TerrainReplay {
        private final ComputeProgram program;
        private final ChunkVoxelizationLayout layout;
        private final TerrainMatrices uniforms;
        private final ChunkFadeUniform fade;

        private TerrainReplay(ComputeProgram program, String source) {
            this.program = program;
            final int id = program.getProgramId();
            layout = new ChunkVoxelizationLayout(id, source);
            uniforms = new TerrainMatrices(id);
            fade = new ChunkFadeUniform(GLSMPrograms.glGetUniformLocation(id, "iris_ChunkFade"));
        }

        public ChunkFadeUniform chunkFade() {
            return fade;
        }

        public int bind(ChunkRenderMatrices matrices, GlVertexFormat format) {
            program.use();
            layout.bind(format);
            uniforms.setProjection(matrices.projection());
            uniforms.setModelView(matrices.modelView());
            customUniforms.push(program);
            return program.getProgramId();
        }
    }

    public void addGbufferOrShadowSamplers(SamplerHolder samplers, ImageHolder images, Supplier<IntSet> flipped,
                                           boolean isShadowPass, boolean hasTexture, boolean hasLightmap, boolean hasOverlay) {
        TextureStage textureStage = TextureStage.GBUFFERS_AND_SHADOW;

        ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor =
            ProgramSamplers.customTextureSamplerInterceptor(samplers, customTextureManager.getCustomTextureIdMap(textureStage));

        IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, flipped, renderTargets, false, this);
        IrisImages.addRenderTargetImages(images, flipped, renderTargets);

        addLevelSamplers(customTextureSamplerInterceptor, InputAvailability.of(hasTexture, hasLightmap),
            hasOverlay ? entityOverlay : whitePixel::getGlTextureId);
        IrisSamplers.addWorldDepthSamplers(customTextureSamplerInterceptor, renderTargets);
        IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());
        IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
        IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());
        IrisImages.addCustomImages(images, customImages);

        IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
            hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));

        if (isShadowPass || IrisImages.hasShadowImages(images)) {
            IrisImages.addShadowColorImages(images, shadowTargetsSupplier.get(), null);
        }
	}

    private void runSetupPrograms() {
        if (setup.length == 0) return;
        try {
            for (ComputeProgram program : setup) {
                program.use();
                customUniforms.push(program);
                program.dispatch(1, 1);
            }
        } finally {
            ComputeProgram.unbind();
        }
        RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
            | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
    }

    static void clearRenderTargets(RenderTargets targets, List<ClearPass> full, List<ClearPass> frame,
                                   Vector4f fogColor, Runnable setup) {
        boolean fullClear = targets.isFullClearRequired();
        for (ClearPass pass : fullClear ? full : frame) {
            pass.execute(fogColor);
        }
        MinecraftFramebufferHelper.restoreWorldFramebuffer(true);
        if (fullClear) {
            // A full clear erases both sides, including the main texture that setup seeds for the first frame.
            setup.run();
            targets.onFullClear();
        }
    }

    private void rebuildClearPasses() {
        clearPassesFull.forEach(pass -> renderTargets.destroyFramebuffer(pass.getFramebuffer()));
        clearPasses.forEach(pass -> renderTargets.destroyFramebuffer(pass.getFramebuffer()));
        var directives = packDirectives.getRenderTargetDirectives();
        clearPassesFull = ClearPassCreator.createClearPasses(renderTargets, true, directives);
        clearPasses = ClearPassCreator.createClearPasses(renderTargets, false, directives);
        clearTargetCount = renderTargets.getAllocatedCount();
        renderTargets.logAllocation(clearPassesFull.size(), clearPasses.size());
    }

    private void prepareRenderTargets() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        AdaptiveShadowBoundsStats.activate(adaptiveShadowBoundsStats);
        final Framebuffer main = WorldViewBridge.framebuffer();
        final boolean changed = renderTargets.resizeIfNeeded(main, packDirectives);

		if (changed) {
			beginRenderer.recalculateSizes();
			prepareRenderer.recalculateSizes();
			deferredRenderer.recalculateSizes();
			compositeRenderer.recalculateSizes();
			finalPassRenderer.recalculateSwapPassSize();

			for (GlImage image : customImages) {
				image.updateNewSize(main.framebufferWidth, main.framebufferHeight);
			}

			if (ssboHolder != null) {
				ssboHolder.hasResizedScreen(main.framebufferWidth, main.framebufferHeight);
			}
		}

        if (changed || clearTargetCount != renderTargets.getAllocatedCount()) rebuildClearPasses();

        boolean pendingSetup = setup.length > 0 && renderTargets.isFullClearRequired();
        boolean shadowsEnabled = packDirectives.getShadowDirectives().isShadowEnabled() != OptionalBoolean.FALSE;
        prepareFrameInputs(ssboHolder, imagesToClear, pendingSetup ? null : shadowRenderTargets,
            shadowsEnabled, shadowComputes, customUniforms);

        final Vector3d fogColor3 = CapturedRenderingState.INSTANCE.getFogColor();
        // Sildur's Vibrant Shaders needs opaque fog to avoid pink reflections.
        final Vector4f fogColor = new Vector4f((float) fogColor3.x, (float) fogColor3.y, (float) fogColor3.z, 1.0F);
        clearRenderTargets(renderTargets, clearPassesFull, clearPasses, fogColor, this::runSetupPrograms);
        if (pendingSetup && shadowRenderTargets != null) {
            prepareShadowInputs(shadowRenderTargets, shadowsEnabled, shadowComputes, customUniforms);
            MinecraftFramebufferHelper.restoreWorldFramebuffer(true);
        }
    }

    static void prepareFrameInputs(@Nullable ShaderStorageBufferHolder buffers, GlImage[] imagesToClear,
                                   ShadowRenderTargets shadowRenderTargets, boolean shadowsEnabled,
                                   ComputeProgram[] shadowComputes, CustomUniforms customUniforms) {
        if (buffers != null) buffers.setupBuffers();
        if (imagesToClear.length != 0) {
            RenderSystem.imageMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            for (GlImage image : imagesToClear) image.clear();
        }
        if (shadowRenderTargets != null) prepareShadowInputs(shadowRenderTargets, shadowsEnabled, shadowComputes, customUniforms);
    }

    private static void prepareShadowInputs(ShadowRenderTargets shadowRenderTargets, boolean shadowsEnabled,
                                            ComputeProgram[] shadowComputes, CustomUniforms customUniforms) {
        if (!shadowsEnabled) {
            if (!shadowRenderTargets.isFullClearRequired()) return;
        } else {
            shadowRenderTargets.getDepthSourceFb().bind();
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            if (Minecraft.IS_RUNNING_ON_MAC) {
                GLSMQueries.glGetError();
            }

            for (ComputeProgram computeProgram : shadowComputes) {
                if (computeProgram != null) {
                    computeProgram.use();
                    customUniforms.push(computeProgram);
                    computeProgram.dispatch(shadowRenderTargets.getResolution(), shadowRenderTargets.getResolution());
                }
            }
        }
        shadowRenderTargets.clearColorBuffers();
    }

    public int getWhitePixelTextureId() {
        return whitePixel.getGlTextureId();
    }

    public IntSet getFlippedBeforeShadow() {
        return flippedBeforeShadow;
	}

	@Override
	public void beginHand() {
        IrisGlDebug.check("level:begin-hand:start");
        renderTargets.capturePreHandDepth();
        IrisGlDebug.check("level:begin-hand:copy-depth");
	}

	@Override
	public void beginTranslucents() {
        IrisGlDebug.check("level:begin-translucents:start");
		if (isBeforeTranslucent) {
			ModelDrawInputs.invalidateCurrent();
		}
		isBeforeTranslucent = false;

        renderTargets.capturePreTranslucentDepth();
        IrisGlDebug.check("level:begin-translucents:copy-depth");

		beginPass(null);
        IrisGlDebug.check("level:begin-translucents:begin-pass-null");

		if (!isRenderingFullScreenPass) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingFullScreenPass = true;

		deferredRenderer.renderAll();
		IrisGlDebug.check("level:begin-translucents:deferred");

		GLStateManager.enableBlend();
		GLStateManager.enableAlphaTest();

		// note: we are careful not to touch the lightmap texture unit or overlay color texture unit here,
		// so we don't need to do anything to restore them if needed.
		//
		// Previous versions of the code tried to "restore" things by enabling the lightmap & overlay color
		// but that actually broke rendering of clouds and rain by making them appear red in the case of
		// a pack not overriding those shader programs.
		//
		// Not good!

		if (isRenderingFullScreenPass) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingFullScreenPass = false;
	}

	@Override
	public void renderShadows(EntityRenderer levelRenderer, Camera playerCamera) {
        IrisGlDebug.check("level:shadows:start");
		if (shouldRenderPrepareBeforeShadow && !hasRenderedPreparePass) {
			renderPreparePass("level:shadows:prepare-before");
		}

		if (shadowRenderer != null) {
			if (!isRenderingShadow) {
				ModelDrawInputs.invalidateCurrent();
			}
			isRenderingShadow = true;
			try {
				matchPass();
				IrisGlDebug.check("level:shadows:match-pass");
				shadowRenderer.renderShadows(levelRenderer, playerCamera);
				IrisGlDebug.check("level:shadows:render");
			} finally {
				try {
					beginPass(null);
					IrisGlDebug.check("level:shadows:begin-pass-null");
				} finally {
					ModelDrawInputs.invalidateCurrent();
					isRenderingShadow = false;
				}
			}
		}

		if (!shouldRenderPrepareBeforeShadow && !hasRenderedPreparePass) {
			renderPreparePass("level:shadows:prepare-after");
		}
        IrisGlDebug.check("level:shadows:end");
	}

	@Override
	public void renderPreSkyPrepare() {
		renderPreparePass("level:pre-sky-prepare");
	}

	private void renderPreparePass(String debugStage) {
		if (hasRenderedPreparePass) {
			return;
		}

		if (!isRenderingFullScreenPass) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingFullScreenPass = true;
		prepareRenderer.renderAll();
		IrisGlDebug.check(debugStage);
		if (isRenderingFullScreenPass) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingFullScreenPass = false;
		hasRenderedPreparePass = true;
	}

	@Override
	public void addDebugText(List<String> messages) {
		messages.add("[" + Iris.MODNAME + "] Color space: " + IrisVideoSettings.colorSpace.displayName());
		if (shadowRenderer != null) {
			shadowRenderer.addDebugText(messages);
		} else {
			messages.add("[" + Iris.MODNAME + "] Shadow Maps: not used by shader pack");
		}
	}

	@Override
	public OptionalInt getForcedShadowRenderDistanceChunksForDisplay() {
		return forcedShadowRenderDistanceChunks;
	}

	// TODO: better way to avoid this global state?
	private boolean isRenderingWorld = false;
	private boolean isRenderingFullScreenPass = false;

    public IntSet getFlippedAfterPrepare() {
        return flippedAfterPrepare;
    }

    public IntSet getFlippedAfterTranslucent() {
        return flippedAfterTranslucent;
	}

	/**
	 * A failed world pass skips final composition. The crash GUI can draw immediately, before
	 * another frame calls checkWorld(). Stop matching world programs before releasing the pass
	 * or its blend and texture callbacks can select a gbuffer again.
	 */
	@Override
	public void abortLevelRendering() {
		displayImageReady = false;
		WorldRenderingPipeline.super.abortLevelRendering();
		if (!isRenderingWorld && !isRenderingFullScreenPass) {
			conditions.clear();
			return;
		}
		abortActivePass(conditions, this::releaseWorldPass, () -> MinecraftFramebufferHelper.restoreMainFramebuffer(true));
	}

	static void abortActivePass(PassConditions conditions, Runnable releaseWorld, Runnable bindMain) {
		// Unbinding a texture or restoring the viewport must not repeat a failed batch flush.
		BatchStateGuard.suspend();
		try {
			conditions.clear();
			try {
				releaseWorld.run();
			} finally {
				try {
					resetInterruptedPass();
				} finally {
					bindMain.run();
				}
			}
		} finally {
			BatchStateGuard.resume();
		}
	}

	private void releaseWorldPass() {
		ModelDrawInputs.invalidateCurrent();
		isRenderingWorld = false;
		isRenderingShadow = false;
		isRenderingFullScreenPass = false;
		isPostChain = false;
		phase = WorldRenderingPhase.NONE;
		overridePhase = null;
		programMatch.clear();
		try {
			beginPass(null);
		} finally {
			current = null;
		}
	}

	// A fullscreen pass can own uniforms and overrides without a current gbuffer pass.
	// The crash screen must be able to write color and depth before the next world starts.
	static void resetInterruptedPass() {
		DepthColorStorage.unlockDepthColor();
		BlendModeOverride.restore();
		AlphaTestOverride.restore();
		GLSMDepthStencilAlpha.glDepthMask(true);
		GLSMBlend.glColorMask(true, true, true, true);
		Program.unbind();
		try {
			for (int i = 0; i < SamplerLimits.get().getMaxTextureUnits(); i++) {
				GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
				GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
			}
		} finally {
			GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
		}
	}

	@Override
	public void finalizeLevelRendering() {
        IrisGlDebug.check("level:finalize:start");
		checkWorld();

		if (!isRenderingWorld) {
			Iris.logger.warn("finalizeWorldRendering was called but we are not currently rendering a world?");
			return;
		}

		beginPass(null);
        IrisGlDebug.check("level:finalize:begin-pass-null");

		if (isRenderingWorld) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingWorld = false;
		if (phase != WorldRenderingPhase.NONE) {
			ModelDrawInputs.invalidateCurrent();
		}
		phase = WorldRenderingPhase.NONE;
		if (overridePhase != null) {
			ModelDrawInputs.invalidateCurrent();
		}
		overridePhase = null;
		programMatch.clear();

		if (!isRenderingFullScreenPass) {
			ModelDrawInputs.invalidateCurrent();
		}
		isRenderingFullScreenPass = true;

        long finalizeToken = GpuTimings.begin(GpuStage.WORLD_FINALIZE);
        long finalizeCpuToken = RenderProfiling.beginCpu(ProfilePoint.WORLD_FINALIZE);
        try {
            IrisGlDebug.check("level:finalize:before-center-depth");
            long centerCpuToken = RenderProfiling.beginCpu(ProfilePoint.CENTER_DEPTH);
            try {
                centerDepthSampler.sampleCenterDepth();
            } finally {
                RenderProfiling.endCpu(centerCpuToken);
            }
            IrisGlDebug.check("level:finalize:center-depth");
            IrisGlDebug.check("level:finalize:before-composite");
            long compositeToken = GpuTimings.begin(GpuStage.COMPOSITE);
            long compositeCpuToken = RenderProfiling.beginCpu(ProfilePoint.COMPOSITE);
            try {
                compositeRenderer.renderAll();
            } finally {
                try {
                    GpuTimings.end(compositeToken);
                } finally {
                    RenderProfiling.endCpu(compositeCpuToken);
                }
            }
            IrisGlDebug.check("level:finalize:before-final");
            long finalToken = GpuTimings.begin(GpuStage.FINAL_PASS);
            long finalCpuToken = RenderProfiling.beginCpu(ProfilePoint.FINAL_PASS);
            try {
                finalPassRenderer.renderFinalPass();
            } finally {
                try {
                    GpuTimings.end(finalToken);
                } finally {
                    RenderProfiling.endCpu(finalCpuToken);
                }
            }
        } finally {
            try {
                GpuTimings.end(finalizeToken);
            } finally {
                RenderProfiling.endCpu(finalizeCpuToken);
            }
        }
        // Only successful composition releases ownership here. On failure the outer
        // renderWorldPass guard still needs to restore the main framebuffer and viewport.
        if (isRenderingFullScreenPass) ModelDrawInputs.invalidateCurrent();
        isRenderingFullScreenPass = false;
        IrisGlDebug.check("level:finalized");
        displayImageReady = true;
    }

    /** The display target has its native size again, even if the pack rendered into a smaller view. */
    public void finalizeGameRendering(Framebuffer display) {
        if (!displayImageReady) return;
        displayImageReady = false;
        colorSpaceConverter.process(display, IrisVideoSettings.colorSpace);
    }

	@Override
	public CeleritasTerrainPipeline getCeleritasTerrainPipeline() {
		return celeritasTerrainPipeline;
	}

	@Override
	public FrameUpdateNotifier getFrameUpdateNotifier() {
		return updateNotifier;
	}

	@Override
	public DHCompat getDHCompat() {
		return dhCompat;
	}

	@Override
	public WorldRenderingPhase getPhase() {
		if (overridePhase != null) {
			return overridePhase;
		}

		return phase;
	}

	@Override
	public void setOverridePhase(WorldRenderingPhase phase) {
		if (this.overridePhase != phase) {
			ModelDrawInputs.invalidateCurrent();
		}
		this.overridePhase = phase;
		programMatch.request();
		GbufferPrograms.runPhaseChangeNotifier();
	}

	@Override
	public void setPhase(WorldRenderingPhase phase) {
		WorldRenderingPhase previousPhase = this.phase;
		if (this.phase != phase) {
			ModelDrawInputs.invalidateCurrent();
		}
		this.phase = phase;
		if (IrisGlDebug.shouldCaptureGlState()) {
			IrisGlDebug.logPhaseChange(
				"set-phase",
				previousPhase.name(),
				phase.name(),
				isRenderingShadow,
				isMainBound,
				isRenderingWorld,
				isRenderingFullScreenPass,
				isPostChain,
				inputs.toString()
			);
		}
		programMatch.request();
		GbufferPrograms.runPhaseChangeNotifier();
	}

	@Override
	public void setInputs(InputAvailability availability) {
		if (!this.inputs.equals(availability)) {
			ModelDrawInputs.invalidateCurrent();
		}
		this.inputs = availability;
		if (IrisGlDebug.shouldCaptureGlState()) {
			IrisGlDebug.logPipelineInputs(
				"set-inputs",
				getPhase().name(),
				availability.toString(),
				isRenderingShadow,
				isMainBound,
				isRenderingFullScreenPass,
				isPostChain
			);
		}
		programMatch.request();
	}

	@Override
	public void setSpecialCondition(SpecialCondition special) {
		conditions.setSpecialCondition(special, isRenderingShadow, whitePixel.getGlTextureId());
		programMatch.request();
	}

	@Override
	public void setDeclaredTranslucency(@Nullable Boolean translucent) {
		conditions.setDeclaredTranslucency(translucent);
		programMatch.request();
	}

	@Override
	public RenderTargetStateListener getRenderTargetStateListener() {
		return this;
	}

	@Override
	public int getCurrentNormalTexture() {
		return pbrSamplers.texture(PBRType.NORMAL);
	}

	@Override
	public int getCurrentSpecularTexture() {
		return pbrSamplers.texture(PBRType.SPECULAR);
	}

	@Override
	public int getCurrentPbrSampler(PBRType type) {
		return pbrSamplers.sampler(type);
	}

    private void beginPbrFrame() {
        pbrSamplers.beginFrame(ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider
            ? provider.getTerrainQualityAnisotropy() : 1);
        // Rebinding the same atlas can be elided by GLSM and generate no notification this frame.
        int albedo = GLSMTextures.getBoundTextureForServerState(IrisSamplers.ALBEDO_TEXTURE_UNIT);
        var textures = PBRTextureManager.INSTANCE;
        pbrSamplers.bind(albedo > 0 ? textures.getOrLoadHolder(albedo) : textures.getHolder(albedo), TextureFormatLoader.getFormat());
    }

	@Override
	public void onBindTexture(int id) {
		if (shouldBindPBR && isRenderingWorld) {
			pbrSamplers.bind(PBRTextureManager.INSTANCE.getOrLoadHolder(id), TextureFormatLoader.getFormat());
			PBRTextureManager.notifyPBRTexturesChanged();
		}
	}

    private static final InputAvailability INPUT_NONE = InputAvailability.of(false, false);
    private static final InputAvailability INPUT_TEXTURE_NO_COLOR = new InputAvailability(true, false, false);
    static final List<InputAvailability> INPUT_AVAILABILITIES = List.of(
        INPUT_NONE, InputAvailability.of(true, false), InputAvailability.of(true, true), InputAvailability.of(false, true));
    private static final Map<ProgramId, Set<InputAvailability>> PROGRAM_INPUTS = collectProgramInputs();

    public GlFramebuffer createDHFramebufferShadow(ProgramSource sources) {

        return shadowRenderTargets.createDHFramebuffer(IntSets.EMPTY_SET, new int[]{0, 1});
    }

    private boolean createTerrainReplays(boolean shadow, Supplier<IntSet> flipped) {
        if (RenderSystem.supportsGraphicsStageStorageWrites()) return false;
        Map<String, TerrainReplay> bySource = new Object2ObjectOpenHashMap<>();
        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            if (pass.isShadow() != shadow) continue;
            var info = celeritasTerrainPipeline.getPassInfo(pass);
            String source = info.sources().get(PatchShaderType.COMPUTE).orElse(null);
            if (RwImageStoreExtractor.parseSentinel(source) != RwImageStoreExtractor.RwExtractMode.CHUNK) continue;
            terrainReplays.put(pass, bySource.computeIfAbsent(source,
                src -> createTerrainReplay(info.sourceName(), src, shadow, flipped)));
        }
        return !bySource.isEmpty();
    }

    private TerrainReplay createTerrainReplay(String name, String source, boolean shadow, Supplier<IntSet> flipped) {
        PatchedShaderPrinter.debugPatchedShaders(name + "_voxelization_compute", null, null, null, source);
        try (var builder = ProgramBuilder.beginCompute(name + "_voxelization", source, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS)) {
            CommonUniforms.addDynamicUniforms(builder, FogMode.PER_VERTEX);
            BuiltinReplacementUniforms.addBuiltinReplacementUniforms(builder);
            customUniforms.assignTo(builder);
            addGbufferOrShadowSamplers(builder, builder, flipped, shadow, true, true, false);
            ComputeProgram program = construction.own(builder.buildCompute());
            customUniforms.mapholderToPass(builder, program);
            return new TerrainReplay(program, source);
        } catch (RuntimeException e) {
            throw ShaderCompileException.wrap(name + ".vsh", e);
        }
    }

    private ProgramBuildContext programBuildContext(TextureStage stage) {
        return new ProgramBuildContext(renderTargets, customTextureManager.getNoiseTexture(), updateNotifier,
            centerDepthSampler, shadowTargetsSupplier, customTextureManager.getCustomTextureIdMap(stage),
            customUniforms, customImages, customTextureManager.getIrisCustomTextures(), this, ssboHolder);
    }

    private ComputeProgram[] createShadowComputes(ComputeSource[] compute) {
        ComputeProgram[] programs = new ComputeProgram[compute.length];
        for (int i = 0; i < programs.length; i++) {
            ComputeSource source = compute[i];
            if (source == null || !source.getSource().isPresent()) {
                continue;
            } else {
                ProgramBuilder builder;

                try {
                    String transformed = TransformPatcher.patchCompute(source,
                        TextureStage.GBUFFERS_AND_SHADOW, getTextureMap(), renderTargets);
                    PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_compute", null, null, null, transformed);
                    builder = ProgramBuilder.beginCompute(source.getName(), transformed, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
                } catch (RuntimeException e) {
                    throw new RuntimeException("Shader compilation failed for shadow compute " + source.getName(), e);
                }

                try (builder) {
                    CommonUniforms.addDynamicUniforms(builder, FogMode.PER_VERTEX);
                    this.customUniforms.assignTo(builder);

                    Supplier<IntSet> flipped;

                    flipped = () -> flippedBeforeShadow;

                    TextureStage textureStage = TextureStage.GBUFFERS_AND_SHADOW;

                    ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor =
                        ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureManager.getCustomTextureIdMap(textureStage));

                    IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, flipped, renderTargets, false, this);
                    IrisImages.addRenderTargetImages(builder, flipped, renderTargets);

                    addLevelSamplers(customTextureSamplerInterceptor, InputAvailability.of(true, true), whitePixel::getGlTextureId);

                    IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());

                    IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
                    IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());

                    IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
                        hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
                    if (IrisImages.hasShadowImages(builder)) {
                        IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
                    }

                    IrisImages.addCustomImages(builder, customImages);

                    programs[i] = construction.own(builder.buildCompute(source, ssboHolder));

                    this.customUniforms.mapholderToPass(builder, programs[i]);
                }
            }
        }

        return programs;
    }

    private ComputeProgram[] createSetupComputes(ComputeSource[] compute) {
        ComputeProgram[] programs = new ComputeProgram[compute.length];
        for (int i = 0; i < programs.length; i++) {
            ComputeSource source = compute[i];
            if (source == null || !source.getSource().isPresent()) {
                continue;
            } else {
                ProgramBuilder builder;

                try {
                    String transformed = TransformPatcher.patchCompute(source,
                        TextureStage.SETUP, getTextureMap(), renderTargets);
                    PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_compute", null, null, null, transformed);
                    builder = ProgramBuilder.beginCompute(source.getName(), transformed, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
                } catch (RuntimeException e) {
                    throw new RuntimeException("Shader compilation failed for setup compute " + source.getName() + "!", e);
                }

                try (builder) {
                    CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);
                    this.customUniforms.assignTo(builder);

                    IntSet empty = IntSets.EMPTY_SET;
                    Supplier<IntSet> flipped = () -> empty;

                    ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor =
                        ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureManager.getCustomTextureIdMap(TextureStage.SETUP));

                    IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, flipped, renderTargets, true, this);
                    IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
                    IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, customTextureManager.getIrisCustomTextures());

                    IrisImages.addRenderTargetImages(builder, flipped, renderTargets);
                    IrisImages.addCustomImages(builder, customImages);

                    IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, customTextureManager.getNoiseTexture());
                    IrisSamplers.addCompositeSamplers(customTextureSamplerInterceptor, renderTargets);

                    IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier,
                        hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
                    if (IrisImages.hasShadowImages(builder)) {
                        IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
                    }

                    programs[i] = construction.own(builder.buildCompute(source, ssboHolder));

                    this.customUniforms.mapholderToPass(builder, programs[i]);
                }
            }
        }

        return programs;
    }

    @Override
    public void beginLevelRendering() {
        displayImageReady = false;
        IrisGlDebug.markStage("level:begin");
        if (isRenderingFullScreenPass) {
            ModelDrawInputs.invalidateCurrent();
        }
        isRenderingFullScreenPass = false;
        hasRenderedPreparePass = false;
        programMatch.clear();
        if (!isRenderingWorld) {
            ModelDrawInputs.invalidateCurrent();
        }
        isRenderingWorld = true;
        if (shouldBindPBR) beginPbrFrame();
        if (!isBeforeTranslucent) {
            ModelDrawInputs.invalidateCurrent();
        }
        isBeforeTranslucent = true;
        if (!isMainBound) {
            ModelDrawInputs.invalidateCurrent();
        }
        isMainBound = true;
        if (isPostChain) {
            ModelDrawInputs.invalidateCurrent();
        }
        isPostChain = false;
        if (phase != WorldRenderingPhase.NONE) {
            ModelDrawInputs.invalidateCurrent();
        }
        phase = WorldRenderingPhase.NONE;
        if (overridePhase != null) {
            ModelDrawInputs.invalidateCurrent();
        }
        overridePhase = null;

        checkWorld();

        if (!isRenderingWorld) {
            Iris.logger.warn("beginWorldRender was called but we are not currently rendering a world?");
            return;
        }

        if (current != null) {
            throw new IllegalStateException("Called beginLevelRendering but level rendering appears to still be in progress?");
        }

        WorldTimeUniforms.snapshot(packDirectives.isEndFlashShadows());
        updateNotifier.onNewFrame();

        this.customUniforms.update();

        renderTargets.onLevelRenderStart();
        prepareRenderTargets();

        if (!isRenderingFullScreenPass) {
            ModelDrawInputs.invalidateCurrent();
        }
        isRenderingFullScreenPass = true;
        beginRenderer.renderAll();
        if (isRenderingFullScreenPass) {
            ModelDrawInputs.invalidateCurrent();
        }
        isRenderingFullScreenPass = false;

        setPhase(WorldRenderingPhase.SKY);

        // Draw the horizon before dimension and mod sky renderers run.
        if (shouldRenderSkyDisc) {
            GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
            GLSMDepthStencilAlpha.glDepthMask(false);

            final Vector3d fogColor = CapturedRenderingState.INSTANCE.getFogColor();
            GLSMCurrentAttribs.glColor4f((float) fogColor.x, (float) fogColor.y, (float) fogColor.z, 1.0F);

            horizonRenderer.renderHorizon(RenderingState.INSTANCE.getModelViewBuffer());

            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        }
    }


    private final class Pass {
        private int overlayColorTarget = -1;
        private GlFramebuffer overlayBeforeTranslucents;
        private GlFramebuffer overlayAfterTranslucents;

        private GlFramebuffer colorOverlayFramebuffer(GlFramebuffer original) {
            if (overlayColorTarget < 0) return original;
            if (isBeforeTranslucent) {
                if (overlayBeforeTranslucents == null) {
                    overlayBeforeTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterPrepare, new int[]{overlayColorTarget});
                }
                return overlayBeforeTranslucents;
            }
            if (overlayAfterTranslucents == null) {
                overlayAfterTranslucents = renderTargets.createGbufferFramebuffer(flippedAfterTranslucent, new int[]{overlayColorTarget});
            }
            return overlayAfterTranslucents;
        }
        @Nullable
        private final Program program;
        private final GlFramebuffer framebufferBeforeTranslucents;
        private final GlFramebuffer framebufferAfterTranslucents;
        @Nullable
        private final AlphaTestOverride alphaTestOverride;
        @Nullable
        private final BlendModeOverride blendModeOverride;
        @Nullable
        private final List<BufferBlendOverride> bufferBlendOverrides;
        private final boolean shadowViewport;
        private final Program[] instancedVariants = new Program[Instancing.VALUES.length];
        private final boolean[] instancedVariantAttempted = new boolean[Instancing.VALUES.length];
        private final Program[] clippedVariants = new Program[Instancing.VALUES.length];
        private final boolean[] clippedVariantAttempted = new boolean[Instancing.VALUES.length];
        private ProgramSource variantSource;
        private InputAvailability variantAvailability;
        private InputAvailability baseTransformAvailability;
        private boolean variantShadow;
        private Program boundBaseProgram;
        private Program liveProgram;
        private LineProgram[] linePrograms;
        private int lineProgramsAttempted;

        private Pass(@Nullable Program program, GlFramebuffer framebufferBeforeTranslucents, GlFramebuffer framebufferAfterTranslucents,
                     @Nullable AlphaTestOverride alphaTestOverride, @Nullable BlendModeOverride blendModeOverride, @Nullable List<BufferBlendOverride> bufferBlendOverrides, boolean shadowViewport) {
            this.program = program;
            this.boundBaseProgram = program;
            this.framebufferBeforeTranslucents = framebufferBeforeTranslucents;
            this.framebufferAfterTranslucents = framebufferAfterTranslucents;
            this.alphaTestOverride = alphaTestOverride;
            this.blendModeOverride = blendModeOverride;
            this.bufferBlendOverrides = bufferBlendOverrides;
            this.shadowViewport = shadowViewport;
        }

        public void use() {
            use(null);
        }

        private void use(@Nullable LineProgram lines) {
            DepthColorStorage.unlockDepthColor();

            if (isBeforeTranslucent) {
                framebufferBeforeTranslucents.bind();
            } else {
                framebufferAfterTranslucents.bind();
            }

            if (shadowViewport) {
                GLSMRasterizer.glViewport(0, 0, shadowMapResolution, shadowMapResolution);
            } else {
                final Framebuffer main = WorldViewBridge.framebuffer();
                GLSMRasterizer.glViewport(0, 0, main.framebufferWidth, main.framebufferHeight);
            }

            // Apply state overrides before program.use() so that uniforms (e.g. iris_currentAlphaTest)
            // read the correct GLSM state during upload, not the stale vanilla state.
            if (alphaTestOverride != null) {
                alphaTestOverride.apply();
            } else {
                // Previous program on the stack might have applied an override
                AlphaTestOverride.restore();
            }

            if (blendModeOverride != null) {
                blendModeOverride.apply();
            } else {
                // Previous program on the stack might have applied an override
                BlendModeOverride.restore();
            }

            if (bufferBlendOverrides != null && !bufferBlendOverrides.isEmpty()) {
                final var bufferBlendOverridesSize = bufferBlendOverrides.size();
                final Object[] bufferBlendOverridesArray = ((ObjectArrayList<BufferBlendOverride>) bufferBlendOverrides).elements();
                for (int overrideIndex = 0; overrideIndex < bufferBlendOverridesSize; overrideIndex++) {
                    BufferBlendOverride override = (BufferBlendOverride) bufferBlendOverridesArray[overrideIndex];
                    override.apply();
                }
            }

            bind(lines != null ? lines.program() : selectProgram(activeInstancing));
        }

        private void bind(@Nullable Program selected) {
            if (liveProgram != selected) {
                ModelDrawInputs.invalidateCurrent();
            }
            liveProgram = selected;
            if (activeInstancing == Instancing.NONE) {
                boundBaseProgram = selected;
            }
            if (selected != null) {
                selected.use();
            } else {
                Program.unbind();
            }
            Object key = selected == null || selected == program ? this : selected;
            if (selected != null && RenderSystem.isOpenGL() && !GLStateManager.isForeignDraw()
                && GLSMPrograms.getActiveProgram() == selected.getProgramId()) {
                customUniforms.pushForProgram(key);
            } else {
                customUniforms.push(key);
            }
        }

        public void stopUsing() {
            DepthColorStorage.unlockDepthColor();

            if (alphaTestOverride != null) {
                AlphaTestOverride.restore();
            }

            if (blendModeOverride != null || (bufferBlendOverrides != null && !bufferBlendOverrides.isEmpty())) {
                BlendModeOverride.restore();
            }
        }

        @Nullable
        public Program getProgram() {
            return program;
        }

        void setVariantSource(ProgramSource source, InputAvailability availability, InputAvailability baseAvailability, boolean shadow) {
            variantSource = source;
            variantAvailability = availability;
            baseTransformAvailability = baseAvailability;
            variantShadow = shadow;
        }

        @Nullable
        Program instancedVariant(Instancing kind) {
            final int index = kind.ordinal();
            if (!instancedVariantAttempted[index]) {
                instancedVariantAttempted[index] = true;
                if (variantSource != null && supportsInstancing[index]) {
                    final InstancedVariantKey key = new InstancedVariantKey(variantSource.getName(), variantAvailability, variantAvailability, variantShadow, kind, false);
                    instancedVariants[index] = instancedVariantPrograms.get(key, DeferredWorldRenderingPipeline.this::buildInstancedVariant);
                }
            }
            return instancedVariants[index];
        }

        @Nullable
        Program selectProgram(Instancing kind) {
            Program plain = kind != Instancing.NONE ? instancedVariant(kind) : program;
            if (plain == null) {
                kind = Instancing.NONE;
                plain = program;
            }
            if (plain == null || variantSource == null || !GLSMRasterizer.clipEmulationActive()) return plain;
            final int index = kind.ordinal();
            if (!clippedVariantAttempted[index]) {
                clippedVariantAttempted[index] = true;
                final InputAvailability transformAvailability = kind == Instancing.NONE ? baseTransformAvailability : variantAvailability;
                final InstancedVariantKey key = new InstancedVariantKey(variantSource.getName(), variantAvailability, transformAvailability, variantShadow, kind, true);
                clippedVariants[index] = instancedVariantPrograms.get(key, k -> buildClipVariant(variantSource, k));
            }
            return clippedVariants[index] != null ? clippedVariants[index] : plain;
        }

        @Nullable
        LineProgram lineProgram(LineMode mode, boolean clipped) {
            return lineProgram(mode, clipped, null);
        }

        @Nullable
        LineProgram lineProgram(LineMode mode, boolean clipped, @Nullable CompletableFuture<Map<PatchShaderType, String>> prepared) {
            if (variantSource == null) return null;
            if (unsafeWideLine(variantSource, mode)) {
                Iris.logger.warn("Skipping wide-line shader {} because its vertex stage has side effects", variantSource.getName());
                return null;
            }
            final int index = clipped ? 1 : 0;
            final int bit = 1 << index;
            if ((lineProgramsAttempted & bit) == 0) {
                lineProgramsAttempted |= bit;
                if (linePrograms == null) linePrograms = new LineProgram[2];
                final String name = variantSource.getName() + "_line_quads" + (clipped ? "_clipped" : "");
                try {
                    final var transformed = prepared != null ? prepared.join() : TransformPatcher.patchLine(variantSource, variantAvailability, clipped, mode);
                    final Program variant = linkVariant(name, transformed, variantAvailability, variantShadow);
                    if (variant.getActiveImages() != 0) {
                        variant.destroy();
                        Iris.logger.warn("Skipping line shader {} because it uses image bindings", variantSource.getName());
                        return null;
                    }
                    final int id = variant.getProgramId();
                    linePrograms[index] = new LineProgram(variant, GLSMPrograms.glGetUniformLocation(id, "iris_LineWidth"),
                        GLSMPrograms.glGetUniformLocation(id, "iris_ScreenSize"));
                } catch (RuntimeException e) {
                    Iris.logger.warn("Could not build the line quad program {}", name, e);
                }
            }
            return linePrograms[index];
        }

        public void destroy() {
            if (linePrograms != null) {
                for (LineProgram line : linePrograms) {
                    if (line != null) line.program().destroy();
                }
            }
            if (this.program != null) {
                this.program.destroy();
            }
        }
	}

	private static final String[] MV_BUILTINS = {
		"gl_ModelViewMatrix", "gl_ModelViewMatrixInverse",
		"gl_ModelViewProjectionMatrix", "gl_ModelViewProjectionMatrixInverse",
		"gl_NormalMatrix", "ftransform",
		"modelViewMatrix", "modelViewMatrixInverse", "normalMatrix"
	};

	static boolean referencesMvBuiltins(String source) {
		if (source == null) {
			return false;
		}
		boolean mentioned = false;
		for (String builtin : MV_BUILTINS) {
			if (source.contains(builtin)) {
				mentioned = true;
				break;
			}
		}
		if (!mentioned) {
			return false;
		}
		try {
			final Transformer transformer = new Transformer(GlslTransformUtils.parseShader(source).full());
			for (String builtin : MV_BUILTINS) {
				if (transformer.containsCall(builtin)) {
					return true;
				}
			}
			return false;
		} catch (Exception e) {
			Iris.logger.warn("Failed to parse a shader stage while checking for model-view builtins; keeping the CPU path", e);
			return true;
		}
	}

	private static boolean referencesMvBuiltinsOutsideVertex(ProgramSource source) {
		return referencesMvBuiltins(source.getGeometrySource().orElse(null))
			|| referencesMvBuiltins(source.getTessControlSource().orElse(null))
			|| referencesMvBuiltins(source.getTessEvalSource().orElse(null))
			|| referencesMvBuiltins(source.getFragmentSource().orElse(null));
	}

	private static void logBlockMappingSummary() {
		if (!ShaderRegressionDebug.isEnabled()) {
			return;
		}

		ShaderRegressionDebug.logBlockMetaMap("minecraft:web", Blocks.WEB, 0);
		ShaderRegressionDebug.logBlockMetaMap("minecraft:reeds", Blocks.REEDS, 0, 1, 2, 4, 6);
		ShaderRegressionDebug.logBlockMetaMap("minecraft:leaves", Blocks.LEAVES, 0, 1, 2, 8, 9, 10);
		ShaderRegressionDebug.logBlockMetaMap("minecraft:leaves2", Blocks.LEAVES2, 0, 1, 8, 9);
		ShaderRegressionDebug.logBlockMetaMap("minecraft:rail", Blocks.RAIL, 0, 1, 9);
		ShaderRegressionDebug.logBlockMetaMap("minecraft:lit_redstone_ore", Blocks.LIT_REDSTONE_ORE, 0);
	}
}
