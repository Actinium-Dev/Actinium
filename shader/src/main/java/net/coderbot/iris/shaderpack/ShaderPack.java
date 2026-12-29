package net.coderbot.iris.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.stream.JsonReader;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.buffer.ShaderStorageInfo;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureDefinition;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.SamplerToStorageImageRewriter;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.IncludeProcessor;
import net.coderbot.iris.shaderpack.include.ShaderPackSourceNames;
import net.coderbot.iris.shaderpack.option.ProfileSet;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shaderpack.option.menu.OptionMenuContainer;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.coderbot.iris.shaderpack.parsing.BooleanParser;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;
import net.coderbot.iris.shaderpack.texture.CustomTextureData;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.uniforms.VanillaBiomeList;
import net.coderbot.iris.uniforms.VanillaBiomeList.MacroUsage;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class ShaderPack {
	private static final Gson GSON = new Gson();
	private static final Set<String> PINNED_DIMENSIONS = Set.of(
		DimensionId.OVERWORLD.getCanonicalId(),
		DimensionId.NETHER.getCanonicalId(),
		DimensionId.END.getCanonicalId()
	);
	// Configurable via -Diris.dimensionCacheSize=X (default: 12)
	// Set to 0 to disable caching entirely (only vanilla dimensions kept)
	// Minimum effective cache size is 3
	private static final int MAX_DIMENSION_CACHE;
	static {
		int configured = Math.max(0, Integer.getInteger("iris.dimensionCacheSize", 12));
		MAX_DIMENSION_CACHE = configured == 0 ? 0 : Math.max(PINNED_DIMENSIONS.size(), configured);
	}

    public final CustomUniforms.Builder customUniforms;

	private final ProgramSet base;
	private final Set<FeatureFlags> activeFeatures;
	@Getter private final boolean translucencySorting;
	@Getter private final List<String> missingFeatures;

	private final Map<String, String> dimensionMap;
    private final Object2ObjectLinkedOpenHashMap<String, ProgramSet> dimensionProgramSets;
	private final Set<String> foldersWithShaderFiles;
	private final boolean mappedByDimensionProperties;
	private final String legacyDefaultFolder;
	private final Function<AbsolutePackPath, String> sourceProvider;
	private final ImmutableList<AbsolutePackPath> sourceFiles;
	private final ShaderProperties shaderProperties;

	public boolean breaksAnisotropy() {
		return shaderProperties.getBreaksAnisotropy().orElse(false);
	}
	private boolean hasLoggedCacheLimitReached = false;

	@Getter private final IdMap idMap;
	@Getter private final LanguageMap languageMap;
	@Getter private final EnumMap<TextureStage, Object2ObjectMap<String, CustomTextureData>> customTextureDataMap = new EnumMap<>(TextureStage.class);
	@Getter private final Object2ObjectMap<String, CustomTextureData> irisCustomTextureDataMap = new Object2ObjectOpenHashMap<>();
	private final CustomTextureData customNoiseTexture;
	@Getter private final Object2ObjectMap<String, ImageInformation> customImages;
	@Getter private final Int2ObjectMap<ShaderStorageInfo> bufferObjects;
	@Getter private @Nullable Path shaderStorageDirectory;
	@Getter private final ShaderPackOptions shaderPackOptions;
	private final ProfileSet profiles;
	private OptionMenuContainer menuContainer;

	private String profileInfo;

	public ShaderPack(Path root, Iterable<StringPair> environmentDefines) throws IOException, IllegalStateException {
		this(root, Collections.emptyMap(), environmentDefines);
	}

	/**
	 * Reads a shader pack from the disk.
	 *
	 * @param root The pack's "shaders" directory. File-backed shader storage uses this directory when a pipeline allocates its buffers.
	 * @throws IOException if there are any IO errors during shader pack loading.
	 */
	public ShaderPack(Path root, Map<String, String> changedConfigs, Iterable<StringPair> environmentDefines) throws IOException, IllegalStateException {
		this(root, changedConfigs, environmentDefines, FeatureFlags::isUsable);
	}

	ShaderPack(Path root, Map<String, String> changedConfigs, Iterable<StringPair> environmentDefines,
			   Predicate<FeatureFlags> supported) throws IOException {
		Objects.requireNonNull(root);

		final ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
		final ImmutableList<String> potentialFileNames = ShaderPackSourceNames.POTENTIAL_STARTS;

		ShaderPackSourceNames.findPresentSources(starts, root, AbsolutePackPath.fromAbsolutePath("/"), potentialFileNames);

        this.dimensionMap = new Object2ObjectOpenHashMap<>();
        this.foldersWithShaderFiles = new ObjectOpenHashSet<>();

		Iris.logger.info("Dimension shader cache size: {} (3 vanilla pinned + {} modded), configurable via -Diris.dimensionCacheSize",
			MAX_DIMENSION_CACHE, Math.max(0, MAX_DIMENSION_CACHE - PINNED_DIMENSIONS.size()));

		// LRU cache to prevent memory leaks in modpacks with many dimensions (Mystcraft, Galacticraft, etc.)
		// Vanilla dimensions (Overworld, Nether, End) are pinned and never evicted
        this.dimensionProgramSets = new Object2ObjectLinkedOpenHashMap<>(Math.max(12, MAX_DIMENSION_CACHE), 0.75f);

        @Nullable Properties dimensionProperties = loadPropertiesFile(root, "dimension.properties");
        boolean hasDimensionProperties = dimensionProperties != null;

        ObjectArrayList<String> dimensionFolders = new ObjectArrayList<>();
		String legacyDefault = null;

		if (hasDimensionProperties) {
            dimensionFolders.addAll(parseDimensionMap(dimensionProperties, "dimension."));
		}

		this.mappedByDimensionProperties = !dimensionFolders.isEmpty();

		if (mappedByDimensionProperties) {
            final var dimensionFoldersSize = dimensionFolders.size();
            final Object[] dimensionFoldersArray = dimensionFolders.elements();
            for (int folderNameIndex = 0; folderNameIndex < dimensionFoldersSize; folderNameIndex++) {
                String folderName = (String) dimensionFoldersArray[folderNameIndex];
				boolean folderExists = checkAndAddDimensionFolder(starts, root, potentialFileNames, folderName);
				if (folderExists) {
					foldersWithShaderFiles.add(folderName);
				} else {
					Iris.logger.warn("dimension.properties references folder '{}' but it doesn't exist or has no shader files", folderName);
				}
			}

			if (!dimensionMap.containsKey("*") && PINNED_DIMENSIONS.stream().noneMatch(dimensionMap::containsKey)) {
				Iris.logger.warn("dimension.properties exists but doesn't define mappings for vanilla dimensions (Overworld/Nether/End) or a wildcard (*)");
			}
		} else {
			if (hasDimensionProperties) {
				Iris.logger.warn("dimension.properties exists but has no valid dimension mappings, falling back to legacy folder detection");
			}

			// Scan for all world{ID} folders to support old OptiFine packs with dimension IDs
            Set<String> foundFolders = new ObjectOpenHashSet<>();
			try (var paths = Files.list(root)) {
				paths
					.filter(Files::isDirectory)
					.map(Path::getFileName)
					.map(Path::toString)
					.filter(name -> name.matches("world-?\\d+"))
					.forEach(folderName -> {
						try {
							boolean exists = checkAndAddDimensionFolder(starts, root, potentialFileNames, folderName);
							if (exists) {
								foundFolders.add(folderName);
								foldersWithShaderFiles.add(folderName);
							}
						} catch (IOException e) {
							Iris.logger.warn("Failed to scan dimension folder: {}", folderName, e);
						}
					});
			} catch (IOException e) {
				Iris.logger.warn("Failed to scan for dimension folders", e);
			}

			if (foundFolders.contains("world0")) {
				dimensionMap.put(DimensionId.OVERWORLD.getCanonicalId(), "world0");
				legacyDefault = "world0";
			}
			if (foundFolders.contains("world-1")) {
				dimensionMap.put(DimensionId.NETHER.getCanonicalId(), "world-1");
			}
			if (foundFolders.contains("world1")) {
				dimensionMap.put(DimensionId.END.getCanonicalId(), "world1");
			}
		}
		this.legacyDefaultFolder = legacyDefault;

		final CompletableFuture<LanguageMap> languageMapFuture = AngelicaWorkers.submit(() -> {
			try {
				return new LanguageMap(root.resolve("lang"));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});

		this.sourceFiles = starts.build();
		IncludeGraph graph = new IncludeGraph(root, sourceFiles);
		if (!graph.getFailures().isEmpty()) {
			var failures = graph.getFailures().values();
			String log = failures.stream().map(Object::toString).collect(Collectors.joining("\n"));
			throw new IOException("Failed to resolve #include directives",
				new ShaderCompileException(failures.iterator().next().getFile(), log));
		}

		final String shaderPropertiesSource = readProperties(root, "shaders.properties");
		final boolean hasLegacySection = IdMap.detectLegacySection(root);
		final boolean legacyBiomeMacros = !hasLegacySection && usesLegacyBiomeMacros(graph, shaderPropertiesSource);
		final Properties realtimeProperties = loadPreprocessedPropertiesFile(root, RealtimeSettings.FILE_NAME, environmentDefines);
		final Map<String, String> propertiesSources = new Object2ObjectLinkedOpenHashMap<>();
		if (shaderPropertiesSource != null) {
			propertiesSources.put("shaders.properties", shaderPropertiesSource);
		}
		if (!realtimeProperties.isEmpty()) {
			for (String name : List.of("block.properties", "item.properties", "entity.properties", "particle.properties")) {
				final String source = readProperties(root, name);
				if (source != null) {
					propertiesSources.put(name, source);
				}
			}
		}
		this.shaderPackOptions = new ShaderPackOptions(graph, changedConfigs, realtimeProperties, propertiesSources);
		graph = this.shaderPackOptions.getIncludes();

		// Properties can test device capabilities before the pack declares its optional features.
		var available = EnumSet.noneOf(FeatureFlags.class);
		var propertyDefines = ImmutableList.<StringPair>builder().addAll(environmentDefines);
		for (FeatureFlags flag : FeatureFlags.VALUES) {
			if (flag != FeatureFlags.UNKNOWN && supported.test(flag)) {
				available.add(flag);
				addFeatureDefine(propertyDefines, flag, flag.name());
			}
		}
		this.shaderProperties = shaderPropertiesSource == null ? ShaderProperties.empty()
			: new ShaderProperties(shaderPropertiesSource, shaderPackOptions, propertyDefines.build(),
				() -> available.contains(FeatureFlags.PER_BUFFER_BLENDING));

		var declared = EnumSet.noneOf(FeatureFlags.class);
		var required = shaderProperties.getRequiredFeatureFlags();
		for (String name : required) declared.add(FeatureFlags.getValue(name));
		declared.remove(FeatureFlags.UNKNOWN);
		this.missingFeatures = FeatureFlags.missingFeatures(required, available::contains);
		if (!available.containsAll(declared)) {
			throw new ShaderCompileException("shaders.properties", "Unsupported required features: " + String.join(", ", missingFeatures));
		}
		if (!missingFeatures.isEmpty()) {
			Iris.logger.warn("Unrecognized shader pack requirements: {}", String.join(", ", missingFeatures));
		}

		var sourceDefines = ImmutableList.<StringPair>builder().addAll(environmentDefines);
		if (shaderProperties.getSupportsColorCorrection().orElse(false)) {
			for (var space : DisplayColorSpace.values()) {
				sourceDefines.add(new StringPair("COLOR_SPACE_" + space.name(), Integer.toString(space.ordinal())));
			}
		}
		for (String name : shaderProperties.getOptionalFeatureFlags()) {
			FeatureFlags flag = FeatureFlags.getValue(name);
			declared.add(flag);
			if (available.contains(flag)) addFeatureDefine(sourceDefines, flag, name);
		}
		if (!shaderProperties.getBufferObjects().isEmpty()) {
			requireResourceFeature("bufferObject", FeatureFlags.SSBO, declared, available);
		}
		if (!shaderProperties.getCustomImages().isEmpty()) {
			requireResourceFeature("image", FeatureFlags.CUSTOM_IMAGES, declared, available);
		}
		declared.retainAll(available);
		this.activeFeatures = Collections.unmodifiableSet(declared);
		final var finalEnvironmentDefines = sourceDefines.build();
		this.translucencySorting = finalEnvironmentDefines.stream()
			.anyMatch(define -> define.getKey().equals("IRIS_HAS_TRANSLUCENCY_SORTING"));
		Iris.logger.info("Shader pack features: available={}, active={}", available, activeFeatures);

		this.profiles = ProfileSet.fromTree(shaderProperties.getProfiles(), this.shaderPackOptions.getOptionSet());
		final RealtimeSettings realtimeSettings = shaderPackOptions.getRealtimeSettings();
		realtimeSettings.trackProgramProfiles(profiles);
		final ProfileSet.ProfileResult profile = refreshProfileInfo();

        List<String> disabledPrograms = new ObjectArrayList<>();
		profile.current.ifPresent(active -> disabledPrograms.addAll(active.disabledPrograms));
		shaderProperties.getConditionallyEnabledPrograms().forEach((program, shaderOption) -> {
			if (!BooleanParser.parse(shaderOption, this.shaderPackOptions.getOptionValues())) {
				disabledPrograms.add(program);
			}
		});

		Iris.logger.info(this.profileInfo);

		this.sourceProvider = createSourceProvider(graph, finalEnvironmentDefines, realtimeSettings, disabledPrograms);

		this.base = loadProgramSet(AbsolutePackPath.fromAbsolutePath("/"));

		final CompletableFuture<IdMap> idMapFuture = AngelicaWorkers.submit(
			() -> new IdMap(root, hasLegacySection, legacyBiomeMacros, shaderPackOptions, finalEnvironmentDefines));

		customNoiseTexture = shaderProperties.getNoiseTexturePath().map(path -> {
			try {
				return readTexture(root, path);
			} catch (IOException e) {
				Iris.logger.error("Unable to read the custom noise texture at " + path, e);

				return null;
			}
		}).orElse(null);

		shaderProperties.getCustomTextures().forEach((textureStage, customTexturePropertiesMap) -> {
			Object2ObjectMap<String, CustomTextureData> innerCustomTextureDataMap = new Object2ObjectOpenHashMap<>();
			customTexturePropertiesMap.forEach((samplerName, definition) -> {
				try {
					innerCustomTextureDataMap.put(samplerName, readTexture(root, definition));
				} catch (IOException e) {
					Iris.logger.error("Unable to read the custom texture at " + definition.getName(), e);
				}
			});

			customTextureDataMap.put(textureStage, innerCustomTextureDataMap);
		});

		shaderProperties.getIrisCustomTextures().forEach((samplerName, definition) -> {
			try {
				irisCustomTextureDataMap.put(samplerName, readTexture(root, definition));
				Iris.logger.debug("[CustomTextures] Loaded customTexture.{} from {}", samplerName, definition.getName());
			} catch (IOException e) {
				Iris.logger.error("Unable to read custom texture for sampler " + samplerName + " at " + definition.getName(), e);
			}
		});

        this.customUniforms = shaderProperties.getCustomUniforms();
		this.customImages = shaderProperties.getCustomImages();
		SamplerToStorageImageRewriter.setActiveCandidates(SamplerToStorageImageRewriter.buildCandidates(this.customImages.values()));
		RwImageStoreExtractor.setActiveCustomImages(this.customImages);
		this.bufferObjects = shaderProperties.getBufferObjects();
		for (ShaderStorageInfo info : bufferObjects.values()) {
			if (info.initializerPath() != null) {
				shaderStorageDirectory = root;
				break;
			}
		}

		this.idMap = await(idMapFuture);
		this.languageMap = await(languageMapFuture);
	}

	static Function<AbsolutePackPath, String> createSourceProvider(IncludeGraph graph, Iterable<StringPair> defines,
			RealtimeSettings realtime, List<String> disabledPrograms) {
		IncludeProcessor includes = new IncludeProcessor(graph);
		return path -> {
			String absolute = path.getPathString();
			String program = absolute.substring(1, absolute.lastIndexOf('.'));
			if (disabledPrograms.contains(program)) return null;
			byte[] hash = includes.getIncludedFileHash(path);
			if (hash == null) return null;
			String file = absolute.substring(absolute.lastIndexOf('/') + 1);
			boolean voxy = file.startsWith("voxy");
			Supplier<String> source = () -> {
				ImmutableList<String> lines = includes.getIncludedFile(path);
				int length = 0;
				for (String line : lines) length += line.length() + 1;
				StringBuilder builder = new StringBuilder(length);
				for (String line : lines) builder.append(line).append('\n');
				return voxy ? builder.toString() : ShaderPackWorkarounds.apply(builder.toString());
			};
			return voxy
				? JcppProcessor.voxyPreprocessSource(file, hash, source, defines, realtime)
				: JcppProcessor.glslPreprocessSource(hash, source, defines, realtime);
		};
	}

	/** Resolves a Voxy descriptor or shader in exactly the dimension folder used by the world pipeline. */
	public Optional<String> getVoxySource(String dimensionName, String file) {
		return getProgramSet(dimensionName).getVoxySource(file);
	}

	private static void addFeatureDefine(ImmutableList.Builder<StringPair> defines, FeatureFlags flag, String name) {
		if (flag == FeatureFlags.TESSELLATION_SHADERS) {
			defines.add(new StringPair("IRIS_FEATURE_TESSELLATION_SHADERS", ""));
			defines.add(new StringPair("IRIS_FEATURE_TESSELATION_SHADERS", ""));
		} else {
			defines.add(new StringPair("IRIS_FEATURE_" + name, ""));
		}
	}

	private static void requireResourceFeature(String directive, FeatureFlags feature, Set<FeatureFlags> declared,
											   Set<FeatureFlags> available) {
		if (!declared.contains(feature)) {
			throw new ShaderCompileException("shaders.properties", "Using " + directive + ".* requires declaring " + feature
				+ " in iris.features.required or iris.features.optional");
		}
		if (!available.contains(feature)) {
			throw new ShaderCompileException("shaders.properties", "This device does not support " + feature + ". Guard " + directive
				+ ".* with #ifdef IRIS_FEATURE_" + feature);
		}
	}

	static boolean usesLegacyBiomeMacros(IncludeGraph graph, @Nullable String shaderPropertiesSource) {
		boolean foundLegacyVariant = false;
		if (shaderPropertiesSource != null && shaderPropertiesSource.contains("BIOME_")) {
			MacroUsage usage = VanillaBiomeList.scanMacroUsage(() -> PropertiesPreprocessor.cleanLines(shaderPropertiesSource).lines()
				.filter(line -> !line.startsWith("!"))
				.iterator());
			if (usage == MacroUsage.MODERN) {
				return false;
			}
			foundLegacyVariant = usage == MacroUsage.LEGACY_VARIANT;
		}
		for (var node : graph.getNodes().values()) {
			MacroUsage usage = VanillaBiomeList.scanMacroUsage(node.getLines());
			if (usage == MacroUsage.MODERN) {
				return false;
			}
			foundLegacyVariant |= usage == MacroUsage.LEGACY_VARIANT;
		}
		return foundLegacyVariant;
	}

	public OptionMenuContainer getMenuContainer() {
		if (menuContainer == null) {
			menuContainer = new OptionMenuContainer(shaderProperties, shaderPackOptions, profiles);
		}
		return menuContainer;
	}

	private static <T> T await(CompletableFuture<T> future) throws IOException {
		try {
			return future.join();
		} catch (CompletionException e) {
			if (e.getCause() instanceof UncheckedIOException io) throw io.getCause();
			if (e.getCause() instanceof IOException io) throw io;
			if (e.getCause() instanceof RuntimeException runtime) throw runtime;
			if (e.getCause() instanceof Error error) throw error;
			throw e;
		}
	}

	/** Keep the F3 profile and override count in sync after an edit that skips pack loading. */
	public ProfileSet.ProfileResult refreshProfileInfo() {
		OptionValues values = shaderPackOptions.getOptionValues();
		ProfileSet.ProfileResult profile = profiles.scan(values.getOptionSet(), values);
		String name = profile.current.map(p -> p.name).orElse("Custom");
		int profileChanges = profile.current.map(p -> new MutableOptionValues(values.getOptionSet(), p.optionValues).getOptionsChanged()).orElse(0);
		int changed = values.getOptionsChanged() - profileChanges;
		profileInfo = "Profile: " + name + " (+" + changed + " option" + (changed == 1 ? "" : "s") + " changed by user)";
		return profile;
	}

	public String getProfileInfo() {
		return profileInfo;
	}

    @Nullable
    private static Properties loadPropertiesFile(Path shaderPath, String name) {
		return parseProperties(shaderPath, name, readProperties(shaderPath, name));
	}

	private static Properties loadPreprocessedPropertiesFile(Path shaderPath, String name, Iterable<StringPair> environmentDefines) {
		final String source = readProperties(shaderPath, name);
		if (source == null) {
			return new Properties();
		}

		final String processed = PropertiesPreprocessor.preprocessSource(source, environmentDefines);
		return Objects.requireNonNullElseGet(parseProperties(shaderPath, name, processed), Properties::new);
	}

	@Nullable
	private static Properties parseProperties(Path shaderPath, String name, @Nullable String fileContents) {
		if (fileContents == null) {
            return null;
		}

		Properties properties = new OrderBackedProperties();
		try {
			properties.load(new StringReader(fileContents));
		} catch (IOException e) {
			Iris.logger.error("Error loading " + name + " at " + shaderPath, e);
            return null;
		}

        return properties;
	}

    /**
     * Resolves every vanilla dimension through the production folder-selection rules for cache pinning.
     */
    static Set<String> resolvePinnedDimensionFolders(Map<String, String> mappings, Set<String> availableFolders) {
        Set<String> pinnedFolders = new ObjectOpenHashSet<>();

        for (DimensionId dimension : DimensionId.VALUES) {
            String folderName = resolveDimensionFolder(
                mappings,
                availableFolders,
                dimension.getCanonicalId(),
                dimension.getNumericId()
            );
            if (folderName != null) {
                pinnedFolders.add(folderName);
            }
        }

        return pinnedFolders;
	}

	/**
	 * Checks if a dimension folder exists and adds it to the starts list
	 */
	private boolean checkAndAddDimensionFolder(ImmutableList.Builder<AbsolutePackPath> starts, Path root,
											   ImmutableList<String> potentialFileNames, String folderName) throws IOException {
		return ShaderPackSourceNames.findPresentSources(starts, root,
				AbsolutePackPath.fromAbsolutePath("/" + folderName), potentialFileNames);
	}

	/**
	 * Reads a texture from a TextureDefinition. Handles both PNG and raw texture types.
	 */
	public void useShaderStorageDirectory(Path directory) {
		if (shaderStorageDirectory != null) shaderStorageDirectory = directory;
	}

	public CustomTextureData readTexture(Path root, TextureDefinition definition) throws IOException {
		if (definition instanceof TextureDefinition.RawDefinition rawDef) {
			return readRawTexture(root, rawDef);
		} else {
			return readTexture(root, definition.getName());
		}
	}

	static CustomTextureData readRawTexture(Path root, TextureDefinition.RawDefinition rawDef) throws IOException {
		int required = rawTextureSize(rawDef);
		String path = rawDef.getName();

		if (path.startsWith("/")) {
			path = path.substring(1);
		}

		// Read mcmeta for filtering data. Raw textures default to linear/clamped filtering,
		// matching Iris and preventing shaderpack LUTs from displaying banding artifacts.
		boolean blur = true;
		boolean clamp = true;

		String mcMetaPath = path + ".mcmeta";
		Path mcMetaResolvedPath = root.resolve(mcMetaPath);

		if (Files.exists(mcMetaResolvedPath)) {
			try {
				JsonObject meta = loadMcMeta(mcMetaResolvedPath);
				if (meta.get("texture") != null) {
					if (meta.get("texture").getAsJsonObject().get("blur") != null) {
						blur = meta.get("texture").getAsJsonObject().get("blur").getAsBoolean();
					}
					if (meta.get("texture").getAsJsonObject().get("clamp") != null) {
						clamp = meta.get("texture").getAsJsonObject().get("clamp").getAsBoolean();
					}
				}
			} catch (IOException e) {
				Iris.logger.error("Unable to read the custom texture mcmeta at " + mcMetaPath + ", ignoring: " + e);
			}
		}

		byte[] content = Files.readAllBytes(root.resolve(path));
		if (content.length < required) {
			throw new IOException("Custom texture " + rawDef.getName() + " has " + content.length + " bytes, but its size and format need " + required);
		}
		TextureFilteringData filteringData = new TextureFilteringData(blur, clamp);

		return switch (rawDef.getTarget()) {
			case TEXTURE_1D -> new CustomTextureData.RawData1D(content, filteringData,
					rawDef.getInternalFormat(), rawDef.getFormat(), rawDef.getPixelType(),
					rawDef.getSizeX());
			case TEXTURE_2D -> new CustomTextureData.RawData2D(content, filteringData,
					rawDef.getInternalFormat(), rawDef.getFormat(), rawDef.getPixelType(),
					rawDef.getSizeX(), rawDef.getSizeY());
			case TEXTURE_3D -> new CustomTextureData.RawData3D(content, filteringData,
					rawDef.getInternalFormat(), rawDef.getFormat(), rawDef.getPixelType(),
					rawDef.getSizeX(), rawDef.getSizeY(), rawDef.getSizeZ());
			case TEXTURE_RECTANGLE -> new CustomTextureData.RawDataRect(content, filteringData,
					rawDef.getInternalFormat(), rawDef.getFormat(), rawDef.getPixelType(),
					rawDef.getSizeX(), rawDef.getSizeY());
		};
	}

	private static int rawTextureSize(TextureDefinition.RawDefinition definition) throws IOException {
		int width = definition.getSizeX();
		int height = definition.getTarget() == TextureType.TEXTURE_1D ? 1 : definition.getSizeY();
		int depth = definition.getTarget() == TextureType.TEXTURE_3D ? definition.getSizeZ() : 1;
		if (width <= 0 || height <= 0 || depth <= 0) {
			throw new IOException("Custom texture " + definition.getName() + " has invalid dimensions: " + width + "x" + height + "x" + depth);
		}

		PixelType type = definition.getPixelType();
		PixelFormat format = definition.getFormat();
		if ((type == PixelType.UNSIGNED_INT_10F_11F_11F_REV || type == PixelType.UNSIGNED_INT_5_9_9_9_REV) && format != PixelFormat.RGB) {
			throw new IOException("Custom texture " + definition.getName() + " requires RGB for " + type);
		}

		long pixelsPerSlice = (long) width * height;
		long bytesAcrossSlices = (long) depth * GLTypes.pixelBytes(format.getGlFormat(), type.getGlFormat());
		if (pixelsPerSlice > Integer.MAX_VALUE / bytesAcrossSlices) {
			throw new IOException("Custom texture " + definition.getName() + " exceeds the supported byte count");
		}
		return (int) (pixelsPerSlice * bytesAcrossSlices);
	}

	/**
	 * Reads a texture from a path string (for PNG textures and resource locations).
	 */
	public CustomTextureData readTexture(Path root, String path) throws IOException {
		CustomTextureData customTextureData;
		if (path.contains(":")) {
			String[] parts = path.split(":");

			if (parts.length > 2) {
				Iris.logger.warn("Resource location " + path + " contained more than two parts?");
			}

			if (parts[0].equals("minecraft") && (parts[1].equals("dynamic/lightmap_1") || parts[1].equals("dynamic/light_map_1"))) {
				customTextureData = new CustomTextureData.LightmapMarker();
			} else {
				customTextureData = new CustomTextureData.ResourceData(parts[0], parts[1]);
			}
		} else {
			if (path.startsWith("/")) {
				// NB: This does not guarantee the resulting path is in the shaderpack as a double slash could be used,
				// this just fixes shaderpacks like Continuum 2.0.4 that use a leading slash in texture paths
				path = path.substring(1);
			}

			boolean blur = false;
			boolean clamp = false;

			String mcMetaPath = path + ".mcmeta";
			Path mcMetaResolvedPath = root.resolve(mcMetaPath);

			if (Files.exists(mcMetaResolvedPath)) {
				try {
					JsonObject meta = loadMcMeta(mcMetaResolvedPath);
					if (meta.get("texture") != null) {
						if (meta.get("texture").getAsJsonObject().get("blur") != null) {
							blur = meta.get("texture").getAsJsonObject().get("blur").getAsBoolean();
						}
						if (meta.get("texture").getAsJsonObject().get("clamp") != null) {
							clamp = meta.get("texture").getAsJsonObject().get("clamp").getAsBoolean();
						}
					}
				} catch (IOException e) {
					Iris.logger.error("Unable to read the custom texture mcmeta at " + mcMetaPath + ", ignoring: " + e);
				}
			}

			byte[] content = Files.readAllBytes(root.resolve(path));

			customTextureData = new CustomTextureData.PngData(new TextureFilteringData(blur, clamp), content);
		}
		return customTextureData;
	}

	private static JsonObject loadMcMeta(Path mcMetaPath) throws IOException, JsonParseException {
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(mcMetaPath), StandardCharsets.UTF_8))) {
			JsonReader jsonReader = new JsonReader(reader);
			return GSON.getAdapter(JsonObject.class).read(jsonReader);
		}
	}

	@Nullable
	private static String readProperties(Path shaderPath, String name) {
		try {
			// Property files should be encoded in ISO_8859_1.
			return new String(Files.readAllBytes(shaderPath.resolve(name)), StandardCharsets.ISO_8859_1);
		} catch (NoSuchFileException e) {
			Iris.logger.debug("An " + name + " file was not found in the current shaderpack");

			return null;
		} catch (IOException e) {
			Iris.logger.error("An IOException occurred reading " + name + " from the current shaderpack", e);

			return null;
		}
	}

    @Nullable
    static String resolveDimensionFolder(Map<String, String> mappings, Set<String> availableFolders,
                                         String legacyDefaultFolder, String dimensionName, int dimensionId) {
        String canonicalDimension = DimensionId.canonicalize(dimensionName, dimensionId);
        String folderName = mappings.get(canonicalDimension);

        if (folderName == null) {
            folderName = mappings.get("*");
		}

        if (folderName == null) {
            String legacyFolder = "world" + dimensionId;
            folderName = availableFolders.contains(legacyFolder) ? legacyFolder : legacyDefaultFolder;
        }

        return folderName != null && availableFolders.contains(folderName) ? folderName : null;
    }

    /**
     * Gets or creates the appropriate ProgramSet for the given dimension.
     *
     * Resolution order:
     *
     *   Exact match in dimension.properties (dimension.<folder> = dimensionName)
     *   Wildcard match (dimension.<folder> = *)
     *   Legacy world{ID} folder (e.g., world0, world-1)
     *   world0 for legacy packs without dimension.properties
     *   Fallback to base ProgramSet
     *
     *
     * ProgramSets are lazily created and cached. When cache exceeds limit,
     * least recently used non-vanilla dimensions are evicted.
     *
     * @param dimensionName The canonical dimension key returned by Iris
     * @return The ProgramSet for this dimension, or base ProgramSet if no override exists
     */
    public ProgramSet getProgramSet(String dimensionName) {
		int dimensionId = Iris.getCurrentDimensionId();
		String canonicalDimension = DimensionId.canonicalize(dimensionName, dimensionId);

		String folderName = resolveDimensionFolder(
			dimensionMap,
			foldersWithShaderFiles,
			legacyDefaultFolder,
			canonicalDimension,
			dimensionId
		);

		if (folderName != null && foldersWithShaderFiles.contains(folderName)) {
			final ProgramSet programSet = getFolderProgramSet(folderName);

			if (programSet != null) {
				return programSet;
			}
		}

		// Warn if dimension.properties exists but this dimension has no mapping and no wildcard
		if (mappedByDimensionProperties && !dimensionMap.containsKey(canonicalDimension) && !dimensionMap.containsKey("*")) {
			Iris.logger.warn("Dimension '{}' has no shader mapping in dimension.properties and no wildcard (*) fallback is defined. " +
					"Falling back to base shaders. Consider adding 'dimension.<folder>={}' or 'dimension.<folder>=*' to dimension.properties",
					canonicalDimension, canonicalDimension);
		}

		// NB: If a dimension overrides directory is present, none of the files from the parent directory are "merged"
		//     into the override. Rather, we act as if the overrides directory contains a completely different set of
		//     shader programs unrelated to that of the base shader pack.
		//
		//     This makes sense because if base defined a composite pass and the override didn't, it would make it
		//     impossible to "un-define" the composite pass. It also removes a lot of complexity related to "merging"
		//     program sets. At the same time, this might be desired behavior by shader pack authors. It could make
		//     sense to bring it back as a configurable option, and have a more maintainable set of code backing it.

		return base;
	}

	/**
	 * The shader folder a dimension resolves to, or null when it renders the base shaders.
	 */
	@Nullable
	public String folderForDimension(String dimensionName) {
		final int dimensionId = Iris.getCurrentDimensionId();
		final String canonicalDimension = DimensionId.canonicalize(dimensionName, dimensionId);
		final String folderName = resolveDimensionFolder(dimensionMap, foldersWithShaderFiles, legacyDefaultFolder, canonicalDimension, dimensionId);
		return folderName != null && foldersWithShaderFiles.contains(folderName) ? folderName : null;
	}

    /**
     * Resolves a dimension folder without loading shader sources or touching OpenGL state.
     */
    @Nullable
    static String resolveDimensionFolder(Map<String, String> mappings, Set<String> availableFolders,
                                         String dimensionName, int dimensionId) {
        return resolveDimensionFolder(mappings, availableFolders, null, dimensionName, dimensionId);
    }

    /**
     * @return whether some dimension resolves to no folder of its own and therefore renders the base shaders
     */
    static boolean canFallBackToBase(Map<String, String> dimensionMap, Set<String> foldersWithShaderFiles, String legacyDefaultFolder) {
        for (String folderName : dimensionMap.values()) {
            if (!foldersWithShaderFiles.contains(folderName)) return true;
        }
        // A dimension that is named nowhere and has no world<id> folder of its own
        return resolveDimensionFolder(dimensionMap, foldersWithShaderFiles, legacyDefaultFolder, "\0", Integer.MIN_VALUE) == null;
    }

    /**
     * Evicts the least recently used non-pinned dimension from the cache if it exceeds the size limit.
     * Pinned dimensions (Overworld, Nether, The End) are never evicted.
     * The LinkedHashMap maintains access order, so oldest entries are at the front.
     */
    private void evictOldDimensions() {
        Set<String> pinnedFolders = resolvePinnedDimensionFolders(dimensionMap, foldersWithShaderFiles);

        // If cache is disabled, evict everything except pinned folders
        if (MAX_DIMENSION_CACHE == 0) {
            for (var iterator = FastutilIterators.fastIterator(dimensionProgramSets); iterator.hasNext(); ) {
                if (!pinnedFolders.contains(iterator.next().getKey())) iterator.remove();
            }
            return;
        }

        long nonPinnedCount = 0;
        for (var iterator = FastutilIterators.fastIterator(dimensionProgramSets); iterator.hasNext(); ) {
            if (!pinnedFolders.contains(iterator.next().getKey())) nonPinnedCount++;
        }

        int maxNonPinned = Math.max(0, MAX_DIMENSION_CACHE - PINNED_DIMENSIONS.size());

        while (nonPinnedCount > maxNonPinned) {
            if (!hasLoggedCacheLimitReached) {
                Iris.logger.info("Dimension shader cache limit reached (max {} total: {} vanilla + {} modded). Now evicting least recently used dimensions.",
                    MAX_DIMENSION_CACHE, PINNED_DIMENSIONS.size(), maxNonPinned);
                hasLoggedCacheLimitReached = true;
            }

            String toEvict = null;
            for (var iterator = FastutilIterators.fastIterator(dimensionProgramSets); iterator.hasNext(); ) {
                var entry = iterator.next();
                if (!pinnedFolders.contains(entry.getKey())) {
                    toEvict = entry.getKey();
                    break;
                }
            }

            if (toEvict != null) {
                dimensionProgramSets.remove(toEvict);
                nonPinnedCount--;
            } else {
                // Shouldn't happen, but break to avoid infinite loop
                break;
            }
        }
    }

    /**
     * Resolves one shader folder for the precompile screen; a null folder means the pack base, which only
     * exists when some dimension can still fall back to it.
     */
    @Nullable
    public ProgramSet getProgramSetForFolder(@Nullable String folder) {
        if (folder == null) {
            return canFallBackToBase(dimensionMap, foldersWithShaderFiles, legacyDefaultFolder) ? base : null;
        }
        return getFolderProgramSet(folder);
    }

	/**
	 * Creates or returns the cached ProgramSet for a dimension folder.
	 */
	@Nullable
	private ProgramSet getFolderProgramSet(String folderName) {
        ProgramSet programSet = dimensionProgramSets.getAndMoveToLast(folderName);

		if (programSet == null) {
			try {
				final AbsolutePackPath directory = AbsolutePackPath.fromAbsolutePath("/" + folderName);
				programSet = loadProgramSet(directory);
                dimensionProgramSets.putAndMoveToLast(folderName, programSet);

				evictOldDimensions();
			} catch (Exception e) {
				Iris.logger.error("Failed to create ProgramSet for dimension folder '{}', falling back to base", folderName, e);
				programSet = null;
			}
		}

		return programSet;
    }

    /**
     * Every ProgramSet a full compile has to cover, keyed by folder name in sorted order; the base shaders are
     * under the null key and are only included when some dimension can still fall back to them.
     */
    public Map<String, ProgramSet> getEveryProgramSet() {
        final Map<String, ProgramSet> sets = new Object2ObjectLinkedOpenHashMap<>();
        for (String folderName : new TreeSet<>(foldersWithShaderFiles)) {
            final ProgramSet programSet = getFolderProgramSet(folderName);
            if (programSet != null) sets.put(folderName, programSet);
        }
        if (canFallBackToBase(dimensionMap, foldersWithShaderFiles, legacyDefaultFolder)) {
            sets.put(null, base);
        }
        return sets;
    }

    /**
     * Parses dimension mappings from dimension.properties and populates the dimensionMap field.
     * <p>
     * Format: dimension.<folder> = <dimension names...>
     * Example: dimension.world0 = Overworld "Twilight Forest" minecraft:overworld
     * <p>
     * For each entry, creates mappings from each dimension name to its folder name in dimensionMap.
     *
     * @param keyPrefix The prefix to filter keys by (typically "dimension.")
     * @return List of folder names found in the properties (e.g., ["world0", "world-1", "custom_dim"])
     */
    private List<String> parseDimensionMap(Properties properties, String keyPrefix) {
        List<String> folderNames = new ObjectArrayList<>();

        properties.forEach((keyObject, valueObject) -> {
            String key = (String) keyObject;
            String value = (String) valueObject;

            if (!key.startsWith(keyPrefix)) {
                return;
            }

            // Extract folder name (e.g., "world0" from "dimension.world0")
            String folderName = key.substring(keyPrefix.length());

            if (folderName.isEmpty()) {
                Iris.logger.warn("Ignoring dimension.properties entry with empty folder name: {}", key);
                return;
            }

            List<String> dimensionNames = IdMap.parseIdentifierList(value, "dimension.properties", key);

            if (dimensionNames.isEmpty()) {
                Iris.logger.warn("Ignoring dimension.properties entry '{}' with no dimension names", key);
                return;
            }

            folderNames.add(folderName);

            for (String dimensionName : dimensionNames) {
                dimensionMap.put(DimensionId.canonicalize(dimensionName), folderName);
            }
        });

        return folderNames;
	}

	/** Preprocesses a directory in parallel and reports source failures at the corresponding read. */
	private ProgramSet loadProgramSet(AbsolutePackPath directory) {
		final String directoryPath = directory.getPathString();
		final String prefix = directoryPath.endsWith("/") ? directoryPath : directoryPath + "/";
        final ObjectArrayList<AbsolutePackPath> files = new ObjectArrayList<>();
        final List<Supplier<String>> tasks = new ObjectArrayList<>();

		for (AbsolutePackPath file : sourceFiles) {
			final String path = file.getPathString();

			if (path.startsWith(prefix) && path.indexOf('/', prefix.length()) < 0) {
				files.add(file);
				tasks.add(() -> {
					try {
						return sourceProvider.apply(file);
					} catch (RuntimeException e) {
						Iris.logger.debug("Deferring preprocessing of {} to its reader", file.getPathString(), e);
						return null;
					}
				});
			}
		}

		final List<String> sources = AngelicaWorkers.invokeAll(tasks);
        final Object2ObjectOpenHashMap<AbsolutePackPath, String> preprocessed = new Object2ObjectOpenHashMap<>();

        final var filesSize = files.size();
        final Object[] filesArray = files.elements();
        final Object[] sourcesArray = ((ObjectArrayList<String>) sources).elements();
        for (int i = 0; i < filesSize; i++) {
            final String source = (String) sourcesArray[i];
            if (source != null) {
                preprocessed.put(((AbsolutePackPath) filesArray[i]), source);
			}
		}

		ProgramSet programs = new ProgramSet(directory, path -> {
			String cached = preprocessed.get(path);
			if (cached != null) return cached;
			try {
				return sourceProvider.apply(path);
			} catch (RuntimeException e) {
				throw ShaderCompileException.wrap(path.getPathString(), e);
			}
		}, shaderProperties, this);
		// Only companion files remain readable through the provider after program construction.
		String voxyPrefix = prefix + "voxy";
		preprocessed.keySet().removeIf(path -> !path.getPathString().startsWith(voxyPrefix));
		preprocessed.trim();
		Iris.logger.debug("Preprocessed {} sources in {}, retained {} Voxy sources", filesSize, directoryPath, preprocessed.size());
		return programs;
	}

    public Optional<CustomTextureData> getCustomNoiseTexture() {
		return Optional.ofNullable(customNoiseTexture);
	}

	public Set<FeatureFlags> getActiveFeatures() {
		return activeFeatures;
	}

	public boolean hasFeature(FeatureFlags feature) {
		return activeFeatures.contains(feature);
	}
}
