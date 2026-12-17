package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import net.coderbot.iris.shaderpack.option.values.OptionValues;

import java.util.Collections;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Shares the pack's resolved options between source transforms and live uniforms. */
public class ShaderPackOptions {
	private final OptionSet optionSet;
	private final MutableOptionValues optionValues;
	private final IncludeGraph includes;
	private final RealtimeSettings realtimeSettings;

	public ShaderPackOptions(IncludeGraph graph, Map<String, String> changedConfigs) {
		this(graph, changedConfigs, new Properties(), Map.of());
	}

	public ShaderPackOptions(IncludeGraph graph, Map<String, String> changedConfigs,
			Properties realtimeProperties, Map<String, String> propertiesSources) {
        Map<AbsolutePackPath, OptionAnnotatedSource> allAnnotations = new Object2ObjectOpenHashMap<>();
		OptionSet.Builder setBuilder = OptionSet.builder();

		graph.computeWeaklyConnectedComponents().forEach(subgraph -> {
			ImmutableMap.Builder<AbsolutePackPath, OptionAnnotatedSource> annotationBuilder = ImmutableMap.builder();
            Set<String> referencedBooleanDefines = new ObjectOpenHashSet<>();

			subgraph.getNodes().forEach((path, node) -> {
				OptionAnnotatedSource annotatedSource = new OptionAnnotatedSource(node.getLines());
				annotationBuilder.put(path, annotatedSource);
				referencedBooleanDefines.addAll(annotatedSource.getBooleanDefineReferences().keySet());
			});

			ImmutableMap<AbsolutePackPath, OptionAnnotatedSource> annotations = annotationBuilder.build();
			Set<String> referencedBooleanDefinesU = Collections.unmodifiableSet(referencedBooleanDefines);

			annotations.forEach((path, annotatedSource) -> {
				OptionSet set = annotatedSource.getOptionSet(path, referencedBooleanDefinesU);
				setBuilder.addAll(set);
			});

			allAnnotations.putAll(annotations);
		});

		this.optionSet = setBuilder.build();
		this.optionValues = new MutableOptionValues(optionSet, changedConfigs);
		this.realtimeSettings = RealtimeSettings.create(realtimeProperties, optionSet, graph, propertiesSources, optionValues);
		this.includes = graph.map(path -> allAnnotations.get(path).asTransform(optionValues, realtimeSettings));
	}

	public RealtimeSettings getRealtimeSettings() {
		return realtimeSettings;
	}

	public OptionSet getOptionSet() {
		return optionSet;
	}

	public OptionValues getOptionValues() {
		return optionValues;
	}

	public IncludeGraph getIncludes() {
		return includes;
	}
}
