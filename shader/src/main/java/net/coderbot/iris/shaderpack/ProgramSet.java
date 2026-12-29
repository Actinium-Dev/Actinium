package net.coderbot.iris.shaderpack;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.ShaderPackSourceNames;
import net.coderbot.iris.shaderpack.loading.ProgramGroup;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Token;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

public class ProgramSet {
	private static final ComputeSource[] NO_COMPUTES = new ComputeSource[0];
	private final PackDirectives packDirectives;
	private final ShaderProperties shaderProperties;

	private final Map<ProgramId, ProgramSource> namedPrograms = new EnumMap<>(ProgramId.class);
	private final ComputeSource[] shadowCompute;

	private final ProgramSource[] shadowcomp;
	private final ComputeSource[][] shadowCompCompute;
	private final ComputeSource[] setup;
	private final ProgramSource[] begin;
	private final ComputeSource[][] beginCompute;
	private final ProgramSource[] prepare;
	private final ComputeSource[][] prepareCompute;

	private final ProgramSource[] deferred;
	private final ComputeSource[][] deferredCompute;

	private final ProgramSource[] composite;
	private final ComputeSource[][] compositeCompute;
	private final ComputeSource[] finalCompute;

	private final ShaderPack pack;
	private final Function<String, String> voxySources;

	public ProgramSet(AbsolutePackPath directory, Function<AbsolutePackPath, String> sourceProvider,
					  ShaderProperties shaderProperties, ShaderPack pack) {
		this.packDirectives = new PackDirectives(PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, shaderProperties);
		this.shaderProperties = shaderProperties;
		this.pack = pack;
		this.voxySources = sourceProvider.compose(directory::resolve);
		Set<String> imageUniforms = new HashSet<>();
		if (RenderSystem.isGLES()) {
			var preprocessedSources = sourceProvider;
			sourceProvider = path -> {
				String source = preprocessedSources.apply(path);
				collectImageUniforms(source, imageUniforms);
				return source;
			};
		}

		this.shadowCompute = readComputeArray(directory, sourceProvider, "shadow");

		this.shadowcomp = readProgramArray(directory, sourceProvider, "shadowcomp", shaderProperties);

		this.shadowCompCompute = new ComputeSource[shadowcomp.length][];
		for (int i = 0; i < shadowcomp.length; i++) {
			this.shadowcomp[i] = validateShadowTargets(this.shadowcomp[i]);
			this.shadowCompCompute[i] = readComputeArray(directory, sourceProvider, "shadowcomp" + ((i == 0) ? "" : i));
		}

		this.setup = readComputeProgramArray(directory, sourceProvider, "setup");

		this.begin = readProgramArray(directory, sourceProvider, "begin", shaderProperties);
		this.beginCompute = new ComputeSource[begin.length][];
		for (int i = 0; i < begin.length; i++) {
			this.beginCompute[i] = readComputeArray(directory, sourceProvider, "begin" + ((i == 0) ? "" : i));
		}

		this.prepare = readProgramArray(directory, sourceProvider, "prepare", shaderProperties);
		this.prepareCompute = new ComputeSource[prepare.length][];
		for (int i = 0; i < prepare.length; i++) {
			this.prepareCompute[i] = readComputeArray(directory, sourceProvider, "prepare" + ((i == 0) ? "" : i));
		}

		for (ProgramId id : ProgramId.VALUES) {
			ProgramSource source = id.getGroup() == ProgramGroup.Shadow
				? readShadowProgram(directory, sourceProvider, id)
				: readProgramSource(directory, sourceProvider, id.getSourceName(), this, shaderProperties, id.getBlendModeOverride());
			namedPrograms.put(id, source);
		}

		this.deferred = readProgramArray(directory, sourceProvider, "deferred", shaderProperties);
		this.deferredCompute = new ComputeSource[deferred.length][];
		for (int i = 0; i < deferred.length; i++) {
			this.deferredCompute[i] = readComputeArray(directory, sourceProvider, "deferred" + ((i == 0) ? "" : i));
		}

		this.composite = readProgramArray(directory, sourceProvider, "composite", shaderProperties);
		this.compositeCompute = new ComputeSource[composite.length][];
		for (int i = 0; i < composite.length; i++) {
			this.compositeCompute[i] = readComputeArray(directory, sourceProvider, "composite" + ((i == 0) ? "" : i));
		}
		this.finalCompute = readComputeArray(directory, sourceProvider, "final");

		locateDirectives();
		locateGlesImageFormats(imageUniforms);

		if (!namedPrograms.get(ProgramId.DamagedBlock).isValid()) {
			// Old packs expect the terrain fallback for block cracks to write only to colortex0.
			first(getGbuffersTerrain(), getGbuffersTexturedLit(), getGbuffersTextured(), getGbuffersBasic()).ifPresent(src -> {
				ProgramDirectives overrideDirectives = src.getDirectives().withOverriddenDrawBuffers(new int[] { 0 });
				namedPrograms.put(ProgramId.DamagedBlock, src.withDirectiveOverride(overrideDirectives));
			});
		}
	}

	private static void collectImageUniforms(String source, Set<String> imageUniforms) {
		if (source == null || !source.contains("colorimg") || !source.contains("image2D")) return;

		var tokens = new CommonTokenStream(GlslTransformUtils.quietLexer(source));
		var parser = new GLSLParser(tokens);
		boolean uniform = false;
		while (tokens.LA(1) != Token.EOF) {
			switch (tokens.LA(1)) {
				case GLSLLexer.UNIFORM -> uniform = true;
				case GLSLLexer.SEMICOLON, GLSLLexer.LEFT_BRACE, GLSLLexer.RIGHT_BRACE -> uniform = false;
				case GLSLLexer.IMAGE2D, GLSLLexer.IIMAGE2D, GLSLLexer.UIMAGE2D -> {
					if (uniform) {
						for (var declarator : ShaderIndex.declarators(parser.init_declarator_list())) {
							if (declarator.IDENTIFIER() != null) imageUniforms.add(declarator.IDENTIFIER().getText());
						}
						continue;
					}
				}
			}
			tokens.consume();
		}
	}

	private void locateGlesImageFormats(Set<String> imageUniforms) {
		if (imageUniforms.isEmpty()) return;

		Map<String, InternalTextureFormat> formats = new HashMap<>();
		for (var entry : packDirectives.getRenderTargetDirectives().getRenderTargetSettings().int2ObjectEntrySet()) {
			String name = "colorimg" + entry.getIntKey();
			if (imageUniforms.contains(name)) formats.put(name, entry.getValue().getInternalFormat());
		}
		var shadowSettings = packDirectives.getShadowDirectives().getColorSamplingSettings();
		int shadowBufferCount = shadowColorBufferCount();
		for (int i = 0; i < shadowBufferCount; i++) {
			String name = "shadowcolorimg" + i;
			if (imageUniforms.contains(name)) formats.put(name, shadowSettings.get(i).getFormat());
		}
		packDirectives.setGlesImageFormats(formats);
	}

	@SafeVarargs
	private static <T> Optional<T> first(Optional<T>... candidates) {
		for (Optional<T> candidate : candidates) {
			if (candidate.isPresent()) {
				return candidate;
			}
		}

		return Optional.empty();
	}

	private ProgramSource[] readProgramArray(AbsolutePackPath directory,
											 Function<AbsolutePackPath, String> sourceProvider, String name,
											 ShaderProperties shaderProperties) {
		ProgramSource[] programs = new ProgramSource[100];

		for (int i = 0; i < programs.length; i++) {
			String suffix = i == 0 ? "" : Integer.toString(i);

			programs[i] = readProgramSource(directory, sourceProvider, name + suffix, this, shaderProperties);
		}

		return programs;
	}

	private ComputeSource[] readComputeProgramArray(AbsolutePackPath directory, Function<AbsolutePackPath, String> sourceProvider, String name) {
		ComputeSource[] programs = new ComputeSource[100];

		for (int i = 0; i < programs.length; i++) {
			String suffix = i == 0 ? "" : Integer.toString(i);

			programs[i] = readComputeSource(directory, sourceProvider, name + suffix, this);
		}

		return programs;
	}

	private ComputeSource[] readComputeArray(AbsolutePackPath directory,
											 Function<AbsolutePackPath, String> sourceProvider, String name) {
		ComputeSource first = readComputeSource(directory, sourceProvider, name, this);
		ComputeSource next = readComputeSource(directory, sourceProvider, name + "_a", this);
		if (next == null) return first == null ? NO_COMPUTES : new ComputeSource[]{first};

		// A pack may start with "_a" and omit the unsuffixed program.
		ComputeSource[] programs = new ComputeSource[27];
		programs[0] = first;
		programs[1] = next;
		int size = 2;
		for (char suffix = 'b'; suffix <= 'z'; suffix++) {
			next = readComputeSource(directory, sourceProvider, name + "_" + suffix, this);
			if (next == null) break;
			programs[size++] = next;
		}
		return Arrays.copyOf(programs, size);
	}

	private void locateDirectives() {
        ObjectArrayList<ProgramSource> programs = new ObjectArrayList<>();
        ObjectArrayList<ComputeSource> computes = new ObjectArrayList<>();

		programs.addAll(Arrays.asList(shadowcomp));
		programs.addAll(Arrays.asList(begin));
		programs.addAll(Arrays.asList(prepare));

		programs.addAll(namedPrograms.values());

		for (ComputeSource[] computeSources : compositeCompute) {
			computes.addAll(Arrays.asList(computeSources));
		}

		for (ComputeSource[] computeSources : deferredCompute) {
			computes.addAll(Arrays.asList(computeSources));
		}

		for (ComputeSource[] computeSources : prepareCompute) {
			computes.addAll(Arrays.asList(computeSources));
		}

		for (ComputeSource[] computeSources : shadowCompCompute) {
			computes.addAll(Arrays.asList(computeSources));
		}

		for (ComputeSource computeSource : setup) {
			if (computeSource != null) {
				computes.add(computeSource);
			}
		}

		for (ComputeSource[] computeSources : beginCompute) {
			computes.addAll(Arrays.asList(computeSources));
		}

		Collections.addAll(computes, finalCompute);
		Collections.addAll(computes, shadowCompute);
        final var computesSize = computes.size();
        final Object[] computesArray = computes.elements();
        for (int sourceIndex = 0; sourceIndex < computesSize; sourceIndex++) {
            ComputeSource source = (ComputeSource) computesArray[sourceIndex];
			if (source != null) {
				source.getSource().map(ConstDirectiveParser::findDirectives).ifPresent(constDirectives -> {
					for (ConstDirectiveParser.ConstDirective directive : constDirectives) {
						if (directive.getType() == ConstDirectiveParser.Type.IVEC3 && directive.getKey().equals("workGroups")) {
							ComputeDirectiveParser.setComputeWorkGroups(source, directive);
						} else if (directive.getType() == ConstDirectiveParser.Type.VEC2 && directive.getKey().equals("workGroupsRender")) {
							ComputeDirectiveParser.setComputeWorkGroupsRelative(source, directive);
						}
					}
				});
			}
		}

		programs.addAll(Arrays.asList(deferred));
		programs.addAll(Arrays.asList(composite));

		DispatchingDirectiveHolder packDirectiveHolder = new DispatchingDirectiveHolder();

		packDirectives.acceptDirectivesFrom(packDirectiveHolder);
        final var programsSize = programs.size();
        final Object[] programsArray = programs.elements();
        for (int sourceIndex = 0; sourceIndex < programsSize; sourceIndex++) {
            ProgramSource source = (ProgramSource) programsArray[sourceIndex];
			if (source == null) {
				continue;
			}

			source.getFragmentSource().map(ConstDirectiveParser::findDirectives).ifPresent(directives -> {
				for (ConstDirectiveParser.ConstDirective directive : directives) {
					packDirectiveHolder.processDirective(directive);
				}
			});
		}

        for (var iterator = FastutilIterators.fastIterator(packDirectives.getRenderTargetDirectives().getRenderTargetSettings()); iterator.hasNext(); ) {
            var entry = iterator.next();
            Iris.logger.debug("Render target settings for colortex" + entry.getIntKey() + ": " + entry.getValue());
        }
	}

	public Optional<ProgramSource> getShadow() {
		return namedPrograms.get(ProgramId.Shadow).requireValid();
	}

	public Optional<ProgramSource> getShadowWater() {
		return namedPrograms.get(ProgramId.ShadowWater).requireValid();
	}

	public ProgramSource[] getShadowComposite() {
		return shadowcomp;
	}

	public ComputeSource[] getSetup() {
		return setup;
	}

	public ProgramSource[] getBegin() {
		return begin;
	}

	public ComputeSource[][] getBeginCompute() {
		return beginCompute;
	}

	public ProgramSource[] getPrepare() {
		return prepare;
	}

	public Optional<ProgramSource> getGbuffersBasic() {
		return namedPrograms.get(ProgramId.Basic).requireValid();
	}

	public Optional<ProgramSource> getGbuffersBeaconBeam() {
		return namedPrograms.get(ProgramId.BeaconBeam).requireValid();
	}

	public Optional<ProgramSource> getGbuffersTextured() {
		return namedPrograms.get(ProgramId.Textured).requireValid();
	}

	public Optional<ProgramSource> getGbuffersTexturedLit() {
		return namedPrograms.get(ProgramId.TexturedLit).requireValid();
	}

	public Optional<ProgramSource> getGbuffersTerrain() {
		return namedPrograms.get(ProgramId.Terrain).requireValid();
	}

	public Optional<ProgramSource> getGbuffersDamagedBlock() {
		return namedPrograms.get(ProgramId.DamagedBlock).requireValid();
	}

	public Optional<ProgramSource> getGbuffersSkyBasic() {
		return namedPrograms.get(ProgramId.SkyBasic).requireValid();
	}

	public Optional<ProgramSource> getGbuffersSkyTextured() {
		return namedPrograms.get(ProgramId.SkyTextured).requireValid();
	}

	public Optional<ProgramSource> getGbuffersClouds() {
		return namedPrograms.get(ProgramId.Clouds).requireValid();
	}

	public Optional<ProgramSource> getGbuffersWeather() {
		return namedPrograms.get(ProgramId.Weather).requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntities() {
		return namedPrograms.get(ProgramId.Entities).requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntitiesTrans() {
		return namedPrograms.get(ProgramId.EntitiesTrans).requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntitiesGlowing() {
		return namedPrograms.get(ProgramId.EntitiesGlowing).requireValid();
	}

	public Optional<ProgramSource> getGbuffersParticles() {
		return namedPrograms.get(ProgramId.Particles).requireValid();
	}

	public Optional<ProgramSource> getGbuffersParticlesTrans() {
		return namedPrograms.get(ProgramId.ParticlesTrans).requireValid();
	}

	public Optional<ProgramSource> getGbuffersGlint() {
		return namedPrograms.get(ProgramId.ArmorGlint).requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntityEyes() {
		return namedPrograms.get(ProgramId.SpiderEyes).requireValid();
	}

	public Optional<ProgramSource> getGbuffersBlock() {
		return namedPrograms.get(ProgramId.Block).requireValid();
	}

	public Optional<ProgramSource> getGbuffersBlockTrans() {
		return namedPrograms.get(ProgramId.BlockTrans).requireValid();
	}

	public Optional<ProgramSource> getGbuffersHand() {
		return namedPrograms.get(ProgramId.Hand).requireValid();
	}

	public Optional<ProgramSource> getDhTerrain() {
		return namedPrograms.get(ProgramId.DhTerrain).requireValid();
	}

	public Optional<ProgramSource> getDhGeneric() {
		return namedPrograms.get(ProgramId.DhGeneric).requireValid();
	}

	public Optional<ProgramSource> getDhWater() {
		return namedPrograms.get(ProgramId.DhWater).requireValid();
	}

	public Optional<ProgramSource> getDhShadow() {
		return namedPrograms.get(ProgramId.DhShadow).requireValid();
	}

	public Optional<ProgramSource> get(ProgramId programId) {
		if (programId == ProgramId.ShadowWater) return first(getShadowWater(), getShadow());
		return namedPrograms.get(programId).requireValid();
	}

	public ProgramSource[] getDeferred() {
		return deferred;
	}

	public Optional<ProgramSource> getGbuffersWater() {
		return namedPrograms.get(ProgramId.Water).requireValid();
	}

	public Optional<ProgramSource> getGbuffersHandWater() {
		return namedPrograms.get(ProgramId.HandWater).requireValid();
	}

	public ProgramSource[] getComposite() {
		return composite;
	}

	public Optional<ProgramSource> getCompositeFinal() {
		return namedPrograms.get(ProgramId.Final).requireValid();
	}

	public ComputeSource[] getShadowCompute() {
		return shadowCompute;
	}

	public ComputeSource[][] getShadowCompCompute() {
		return shadowCompCompute;
	}

	public ComputeSource[][] getPrepareCompute() {
		return prepareCompute;
	}

	public ComputeSource[][] getDeferredCompute() {
		return deferredCompute;
	}

	public ComputeSource[][] getCompositeCompute() {
		return compositeCompute;
	}

	public ComputeSource[] getFinalCompute() {
		return finalCompute;
	}

	public PackDirectives getPackDirectives() {
		return packDirectives;
	}

	/** Reads a preprocessed companion file from this program set without inheriting files from other dimensions. */
	public Optional<String> getVoxySource(String file) {
		if (!ShaderPackSourceNames.isVoxySource(file)) return Optional.empty();
		return Optional.ofNullable(voxySources.apply(file));
	}

	public ShaderPack getPack() {
		return pack;
	}

	private int shadowColorBufferCount() {
		return pack.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR)
			? PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS : PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_OF;
	}

	private ProgramSource readShadowProgram(AbsolutePackPath directory, Function<AbsolutePackPath, String> sourceProvider, ProgramId id) {
		// Translucent geometry is sorted relative to the player, not the shadow camera.
		return validateShadowTargets(readProgramSource(directory, sourceProvider, id.getSourceName(), this, shaderProperties, BlendModeOverride.OFF));
	}

	private ProgramSource validateShadowTargets(ProgramSource source) {
		if (!source.isValid()) return source;

		ProgramDirectives directives = source.getDirectives();
		boolean useDefault = directives.hasUnknownDrawBuffers();
		if (!useDefault) {
			int limit = shadowColorBufferCount();
			for (int buffer : directives.getDrawBuffers()) {
				if (buffer < 0 || buffer >= limit) {
					Iris.logger.warn("{} requests unavailable shadowcolor{}, using shadowcolor0 and shadowcolor1", source.getName(), buffer);
					useDefault = true;
					break;
				}
			}
		}
		return useDefault ? source.withDirectiveOverride(directives.withOverriddenDrawBuffers(new int[]{0, 1})) : source;
	}

	private static ProgramSource readProgramSource(AbsolutePackPath directory,
												   Function<AbsolutePackPath, String> sourceProvider, String program,
												   ProgramSet programSet, ShaderProperties properties) {
		return readProgramSource(directory, sourceProvider, program, programSet, properties, null);
	}

	private static ProgramSource readProgramSource(AbsolutePackPath directory,
												   Function<AbsolutePackPath, String> sourceProvider, String program,
												   ProgramSet programSet, ShaderProperties properties,
												   BlendModeOverride defaultBlendModeOverride) {
		AbsolutePackPath vertexPath = directory.resolve(program + ".vsh");
		String vertexSource = sourceProvider.apply(vertexPath);

		AbsolutePackPath geometryPath = directory.resolve(program + ".gsh");
		String geometrySource = sourceProvider.apply(geometryPath);

		String tessControlSource = null;
		String tessEvalSource = null;
		if (programSet.pack.hasFeature(FeatureFlags.TESSELLATION_SHADERS) && FeatureFlags.TESSELLATION_SHADERS.isUsable()) {
			AbsolutePackPath tessControlPath = directory.resolve(program + ".tcs");
			tessControlSource = sourceProvider.apply(tessControlPath);

			AbsolutePackPath tessEvalPath = directory.resolve(program + ".tes");
			tessEvalSource = sourceProvider.apply(tessEvalPath);
		}

		AbsolutePackPath fragmentPath = directory.resolve(program + ".fsh");
		String fragmentSource = sourceProvider.apply(fragmentPath);

		if (vertexSource == null && fragmentSource != null) {
			Iris.logger.warn("Using fixed-function vertex inputs for fragment-only shader " + program);
			vertexSource = """
				#version 120
				void main() {
				    gl_Position = ftransform();
				    gl_TexCoord[0] = gl_TextureMatrix[0] * gl_MultiTexCoord0;
				    gl_TexCoord[1] = gl_TextureMatrix[1] * gl_MultiTexCoord1;
				    gl_TexCoord[2] = gl_TextureMatrix[1] * gl_MultiTexCoord2;
				    gl_FrontColor = gl_Color;
				}
				""";
		}

		return new ProgramSource(program, vertexSource, geometrySource, tessControlSource, tessEvalSource,
				fragmentSource, programSet, properties, defaultBlendModeOverride);
	}

	private static ComputeSource readComputeSource(AbsolutePackPath directory,
												   Function<AbsolutePackPath, String> sourceProvider, String program,
												   ProgramSet programSet) {
		AbsolutePackPath computePath = directory.resolve(program + ".csh");
		String computeSource = sourceProvider.apply(computePath);

		if (computeSource == null) {
			return null;
		}

		return new ComputeSource(program, computeSource, programSet, programSet.shaderProperties);
	}
}
