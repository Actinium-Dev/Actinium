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
import net.coderbot.iris.shaderpack.loading.ProgramId;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Token;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Arrays;
import java.util.Collections;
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

	private final ProgramSource shadow;
	private final ProgramSource shadowSolid;
	private final ProgramSource shadowCutout;
	private final ProgramSource shadowWater;
	private final ProgramSource shadowEntities;
	private final ProgramSource shadowLightning;
	private final ProgramSource shadowBlock;
	private final ComputeSource[] shadowCompute;

	private final ProgramSource[] shadowcomp;
	private final ComputeSource[][] shadowCompCompute;
	private final ComputeSource[] setup;
	private final ProgramSource[] begin;
	private final ComputeSource[][] beginCompute;
	private final ProgramSource[] prepare;
	private final ComputeSource[][] prepareCompute;

	private final ProgramSource gbuffersBasic;
	private final ProgramSource gbuffersLine;
	private final ProgramSource gbuffersBeaconBeam;
	private final ProgramSource gbuffersTextured;
	private final ProgramSource gbuffersTexturedLit;
	private final ProgramSource gbuffersTerrain;
	private final ProgramSource gbuffersTerrainSolid;
	private final ProgramSource gbuffersTerrainCutout;
	private ProgramSource gbuffersDamagedBlock;
	private final ProgramSource gbuffersSkyBasic;
	private final ProgramSource gbuffersSkyTextured;
	private final ProgramSource gbuffersClouds;
	private final ProgramSource gbuffersWeather;
	private final ProgramSource gbuffersEntities;
	private final ProgramSource gbuffersEntitiesTrans;
    private final ProgramSource gbuffersLightning;
	private final ProgramSource gbuffersEntitiesGlowing;
	private final ProgramSource gbuffersParticles;
	private final ProgramSource gbuffersParticlesTrans;
	private final ProgramSource gbuffersGlint;
	private final ProgramSource gbuffersEntityEyes;
	private final ProgramSource gbuffersBlock;
	private final ProgramSource gbuffersBlockTrans;
	private final ProgramSource gbuffersHand;

	private final ProgramSource[] deferred;
	private final ComputeSource[][] deferredCompute;

	private final ProgramSource gbuffersWater;
	private final ProgramSource gbuffersHandWater;

	private final ProgramSource[] composite;
	private final ComputeSource[][] compositeCompute;
	private final ProgramSource compositeFinal;
	private final ComputeSource[] finalCompute;
	private final ProgramSource dhTerrain;
	private final ProgramSource dhGeneric;
	private final ProgramSource dhWater;
	private final ProgramSource dhShadow;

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

		this.shadow = readShadowProgram(directory, sourceProvider, ProgramId.Shadow);
		this.shadowSolid = readShadowProgram(directory, sourceProvider, ProgramId.ShadowSolid);
		this.shadowCutout = readShadowProgram(directory, sourceProvider, ProgramId.ShadowCutout);
		this.shadowWater = readShadowProgram(directory, sourceProvider, ProgramId.ShadowWater);
		this.shadowEntities = readShadowProgram(directory, sourceProvider, ProgramId.ShadowEntities);
		this.shadowLightning = readShadowProgram(directory, sourceProvider, ProgramId.ShadowLightning);
		this.shadowBlock = readShadowProgram(directory, sourceProvider, ProgramId.ShadowBlock);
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

		this.gbuffersBasic = readProgramSource(directory, sourceProvider, "gbuffers_basic", this, shaderProperties);
		this.gbuffersLine = readProgramSource(directory, sourceProvider, "gbuffers_line", this, shaderProperties);
		this.gbuffersBeaconBeam = readProgramSource(directory, sourceProvider, "gbuffers_beaconbeam", this, shaderProperties);
		this.gbuffersTextured = readProgramSource(directory, sourceProvider, "gbuffers_textured", this, shaderProperties);
		this.gbuffersTexturedLit = readProgramSource(directory, sourceProvider, "gbuffers_textured_lit", this, shaderProperties);
		this.gbuffersTerrain = readProgramSource(directory, sourceProvider, "gbuffers_terrain", this, shaderProperties);
		this.gbuffersTerrainSolid = readProgramSource(directory, sourceProvider, ProgramId.TerrainSolid.getSourceName(), this, shaderProperties);
		this.gbuffersTerrainCutout = readProgramSource(directory, sourceProvider, ProgramId.TerrainCutout.getSourceName(), this, shaderProperties);
		this.gbuffersDamagedBlock = readProgramSource(directory, sourceProvider, "gbuffers_damagedblock", this, shaderProperties);
		this.gbuffersSkyBasic = readProgramSource(directory, sourceProvider, "gbuffers_skybasic", this, shaderProperties);
		this.gbuffersSkyTextured = readProgramSource(directory, sourceProvider, "gbuffers_skytextured", this, shaderProperties);
		this.gbuffersClouds = readProgramSource(directory, sourceProvider, "gbuffers_clouds", this, shaderProperties);
		this.gbuffersWeather = readProgramSource(directory, sourceProvider, "gbuffers_weather", this, shaderProperties);
		this.gbuffersEntities = readProgramSource(directory, sourceProvider, "gbuffers_entities", this, shaderProperties);
		this.gbuffersEntitiesTrans = readProgramSource(directory, sourceProvider, "gbuffers_entities_translucent", this, shaderProperties);
        this.gbuffersLightning = readProgramSource(directory, sourceProvider, "gbuffers_lightning", this, shaderProperties);
		this.gbuffersEntitiesGlowing = readProgramSource(directory, sourceProvider, "gbuffers_entities_glowing", this, shaderProperties);
		this.gbuffersParticles = readProgramSource(directory, sourceProvider, "gbuffers_particles", this, shaderProperties);
		this.gbuffersParticlesTrans = readProgramSource(directory, sourceProvider, "gbuffers_particles_translucent", this, shaderProperties);
		this.gbuffersGlint = readProgramSource(directory, sourceProvider, "gbuffers_armor_glint", this, shaderProperties);
		this.gbuffersEntityEyes = readProgramSource(directory, sourceProvider, "gbuffers_spidereyes", this, shaderProperties);
		this.gbuffersBlock = readProgramSource(directory, sourceProvider, "gbuffers_block", this, shaderProperties);
		this.gbuffersBlockTrans = readProgramSource(directory, sourceProvider, "gbuffers_block_translucent", this, shaderProperties);
		this.gbuffersHand = readProgramSource(directory, sourceProvider, "gbuffers_hand", this, shaderProperties);
		this.dhTerrain = readProgramSource(directory, sourceProvider, "dh_terrain", this, shaderProperties);
		this.dhGeneric = readProgramSource(directory, sourceProvider, "dh_generic", this, shaderProperties);
		this.dhWater = readProgramSource(directory, sourceProvider, "dh_water", this, shaderProperties);
		this.dhShadow = readProgramSource(directory, sourceProvider, "dh_shadow", this, shaderProperties);

		this.deferred = readProgramArray(directory, sourceProvider, "deferred", shaderProperties);
		this.deferredCompute = new ComputeSource[deferred.length][];
		for (int i = 0; i < deferred.length; i++) {
			this.deferredCompute[i] = readComputeArray(directory, sourceProvider, "deferred" + ((i == 0) ? "" : i));
		}

		this.gbuffersWater = readProgramSource(directory, sourceProvider, "gbuffers_water", this, shaderProperties);
		this.gbuffersHandWater = readProgramSource(directory, sourceProvider, "gbuffers_hand_water", this, shaderProperties);

		this.composite = readProgramArray(directory, sourceProvider, "composite", shaderProperties);
		this.compositeCompute = new ComputeSource[composite.length][];
		for (int i = 0; i < deferred.length; i++) {
			this.compositeCompute[i] = readComputeArray(directory, sourceProvider, "composite" + ((i == 0) ? "" : i));
		}
		this.compositeFinal = readProgramSource(directory, sourceProvider, "final", this, shaderProperties);
		this.finalCompute = readComputeArray(directory, sourceProvider, "final");

		locateDirectives();
		locateGlesImageFormats(imageUniforms);

		if (!gbuffersDamagedBlock.isValid()) {
			// Special behavior inherited by OptiFine & Iris from old ShadersMod
			// Presumably this was added before DRAWBUFFERS was a thing? Or just a hardcoded hacky fix for some
			// shader packs - in any case, Sildurs Vibrant Shaders and other packs rely on it.
			first(getGbuffersTerrain(), getGbuffersTexturedLit(), getGbuffersTextured(), getGbuffersBasic()).ifPresent(src -> {
				ProgramDirectives overrideDirectives = src.getDirectives().withOverriddenDrawBuffers(new int[] { 0 });
				this.gbuffersDamagedBlock = src.withDirectiveOverride(overrideDirectives);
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

		programs.add(shadow);
		programs.add(shadowSolid);
		programs.add(shadowCutout);
		programs.add(shadowWater);
		programs.add(shadowEntities);
		programs.add(shadowLightning);
		programs.add(shadowBlock);
		programs.addAll(Arrays.asList(shadowcomp));
		programs.addAll(Arrays.asList(begin));
		programs.addAll(Arrays.asList(prepare));

		programs.addAll (Arrays.asList(
				gbuffersBasic, gbuffersBeaconBeam, gbuffersTextured, gbuffersTexturedLit, gbuffersTerrain,
				gbuffersTerrainSolid, gbuffersTerrainCutout,
				gbuffersDamagedBlock, gbuffersSkyBasic, gbuffersSkyTextured, gbuffersClouds, gbuffersWeather,
                gbuffersEntities, gbuffersEntitiesTrans, gbuffersLightning, gbuffersEntitiesGlowing,
                gbuffersGlint, gbuffersEntityEyes, gbuffersBlock, gbuffersBlockTrans,
				gbuffersHand, dhShadow, dhTerrain, dhGeneric, dhWater
		));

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
		programs.add(gbuffersWater);
		programs.add(gbuffersHandWater);
		programs.addAll(Arrays.asList(composite));
		programs.add(compositeFinal);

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
		return shadow.requireValid();
	}

	public Optional<ProgramSource> getShadowWater() {
		return shadowWater.requireValid();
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
		return gbuffersBasic.requireValid();
	}

	public Optional<ProgramSource> getGbuffersBeaconBeam() {
		return gbuffersBeaconBeam.requireValid();
	}

	public Optional<ProgramSource> getGbuffersTextured() {
		return gbuffersTextured.requireValid();
	}

	public Optional<ProgramSource> getGbuffersTexturedLit() {
		return gbuffersTexturedLit.requireValid();
	}

	public Optional<ProgramSource> getGbuffersTerrain() {
		return gbuffersTerrain.requireValid();
	}

	public Optional<ProgramSource> getGbuffersDamagedBlock() {
		return gbuffersDamagedBlock.requireValid();
	}

	public Optional<ProgramSource> getGbuffersSkyBasic() {
		return gbuffersSkyBasic.requireValid();
	}

	public Optional<ProgramSource> getGbuffersSkyTextured() {
		return gbuffersSkyTextured.requireValid();
	}

	public Optional<ProgramSource> getGbuffersClouds() {
		return gbuffersClouds.requireValid();
	}

	public Optional<ProgramSource> getGbuffersWeather() {
		return gbuffersWeather.requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntities() {
		return gbuffersEntities.requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntitiesTrans() {
		return gbuffersEntitiesTrans.requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntitiesGlowing() {
		return gbuffersEntitiesGlowing.requireValid();
	}

	public Optional<ProgramSource> getGbuffersParticles() {
		return gbuffersParticles.requireValid();
	}

	public Optional<ProgramSource> getGbuffersParticlesTrans() {
		return gbuffersParticlesTrans.requireValid();
	}

	public Optional<ProgramSource> getGbuffersGlint() {
		return gbuffersGlint.requireValid();
	}

	public Optional<ProgramSource> getGbuffersEntityEyes() {
		return gbuffersEntityEyes.requireValid();
	}

	public Optional<ProgramSource> getGbuffersBlock() {
		return gbuffersBlock.requireValid();
	}

	public Optional<ProgramSource> getGbuffersBlockTrans() {
		return gbuffersBlockTrans.requireValid();
	}

	public Optional<ProgramSource> getGbuffersHand() {
		return gbuffersHand.requireValid();
	}

	public Optional<ProgramSource> getDhTerrain() {
		return dhTerrain.requireValid();
	}

	public Optional<ProgramSource> getDhGeneric() {
		return dhGeneric.requireValid();
	}

	public Optional<ProgramSource> getDhWater() {
		return dhWater.requireValid();
	}

	public Optional<ProgramSource> getDhShadow() {
		return dhShadow.requireValid();
	}

	public Optional<ProgramSource> get(ProgramId programId) {
		return switch (programId) {
			case Shadow -> getShadow();
			case ShadowSolid -> shadowSolid.requireValid();
			case ShadowCutout -> shadowCutout.requireValid();
			case ShadowWater -> first(getShadowWater(), getShadow());
			case ShadowEntities -> shadowEntities.requireValid();
			case ShadowLightning -> shadowLightning.requireValid();
			case ShadowBlock -> shadowBlock.requireValid();
			case Basic -> getGbuffersBasic();
			case Line -> gbuffersLine.requireValid();
			case Textured -> getGbuffersTextured();
			case TexturedLit -> getGbuffersTexturedLit();
			case SkyBasic -> getGbuffersSkyBasic();
			case SkyTextured -> getGbuffersSkyTextured();
			case Clouds -> getGbuffersClouds();
			case Terrain -> getGbuffersTerrain();
			case TerrainSolid -> gbuffersTerrainSolid.requireValid();
			case TerrainCutout -> gbuffersTerrainCutout.requireValid();
			case DamagedBlock -> getGbuffersDamagedBlock();
			case Block -> getGbuffersBlock();
            case BlockTrans -> getGbuffersBlockTrans();
			case BeaconBeam -> getGbuffersBeaconBeam();
			case Entities -> getGbuffersEntities();
			case EntitiesTrans -> getGbuffersEntitiesTrans();
            case Lightning -> gbuffersLightning.requireValid();
			case EntitiesGlowing -> getGbuffersEntitiesGlowing();
			case Particles -> getGbuffersParticles();
			case ParticlesTrans -> getGbuffersParticlesTrans();
			case ArmorGlint -> getGbuffersGlint();
			case SpiderEyes -> getGbuffersEntityEyes();
			case Hand -> getGbuffersHand();
			case Weather -> getGbuffersWeather();
			case Water -> getGbuffersWater();
			case HandWater -> getGbuffersHandWater();
			case Final -> getCompositeFinal();
			case DhTerrain -> getDhTerrain();
			case DhGeneric -> getDhGeneric();
			case DhWater -> getDhWater();
			case DhShadow -> getDhShadow();
			default -> Optional.empty();
		};
	}

	public ProgramSource[] getDeferred() {
		return deferred;
	}

	public Optional<ProgramSource> getGbuffersWater() {
		return gbuffersWater.requireValid();
	}

	public Optional<ProgramSource> getGbuffersHandWater() {
		return gbuffersHandWater.requireValid();
	}

	public ProgramSource[] getComposite() {
		return composite;
	}

	public Optional<ProgramSource> getCompositeFinal() {
		return compositeFinal.requireValid();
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
