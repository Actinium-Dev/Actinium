package net.coderbot.iris.uniforms.custom;

import com.github.bsideup.jabel.Desugar;
import com.google.common.collect.ImmutableMap;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import kroppeb.stareval.element.ExpressionElement;
import kroppeb.stareval.expression.Expression;
import kroppeb.stareval.expression.VariableExpression;
import kroppeb.stareval.function.FunctionContext;
import kroppeb.stareval.function.FunctionReturn;
import kroppeb.stareval.function.Type;
import kroppeb.stareval.parser.Parser;
import kroppeb.stareval.resolver.ExpressionResolver;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.uniform.LocationalUniformHolder;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.parsing.IrisFunctions;
import net.coderbot.iris.parsing.IrisOptions;
import net.coderbot.iris.parsing.VectorType;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.uniforms.custom.cached.CachedUniform;
import net.coderbot.iris.uniforms.custom.cached.Float2VectorCachedUniform;
import org.joml.Vector2fc;
import org.joml.Vector2ic;
import org.joml.Vector3fc;
import org.joml.Vector3ic;
import org.joml.Vector4fc;
import org.joml.Vector4ic;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;


public class CustomUniforms implements FunctionContext {
	private final Map<String, CachedUniform> variables = new Object2ObjectLinkedOpenHashMap<>();
    private final Object2ObjectMap<String, Expression> variablesExpressions = new Object2ObjectLinkedOpenHashMap<>();
	private final CustomUniformFixedInputUniformsHolder inputHolder;
    private final ObjectArrayList<CachedUniform> uniformOrder;
    private ObjectArrayList<CachedUniform> updateOrder;
    private Set<CachedUniform> active;
    private boolean updated;
	private final Map<Object, ProgramBindings> locationMap = new Object2ObjectOpenHashMap<>();
    private long uploadGeneration = 1;
    private long lastForeignDraw;

    // Multiple passes may share one linked program. Variants have their own uniform storage.
    private static final class ProgramBindings {
        private final CachedUniform[] uniforms;
        private final int[] locations;
        private long uploadedGeneration;

        ProgramBindings(Object2IntMap<CachedUniform> entries) {
            uniforms = new CachedUniform[entries.size()];
            locations = new int[entries.size()];
            int i = 0;
            for (var iterator = FastutilIterators.fastIterator(entries); iterator.hasNext(); ) {
                var entry = iterator.next();
                uniforms[i] = entry.getKey();
                locations[i++] = entry.getIntValue();
            }
        }

        void push() {
            for (int i = 0; i < uniforms.length; i++) {
                uniforms[i].pushIfChanged(locations[i]);
            }
        }
    }
    private final Map<CachedUniform, ObjectArrayList<CachedUniform>> dependsOn;
    private CachedUniform temporalJitter;
    private CachedUniform[] viewportUniforms;

	private CustomUniforms(CustomUniformFixedInputUniformsHolder inputHolder, Map<String, Builder.Variable> variables) {
		this.inputHolder = inputHolder;
		ExpressionResolver resolver = new ExpressionResolver(
			IrisFunctions.functions,
			(name) -> {
				Type type = this.inputHolder.getType(name);
				if (type != null)
					return type;
				Builder.Variable variable = variables.get(name);
				if (variable != null)
					return variable.type;
				return null;
			},
			true);

		for (Builder.Variable variable : variables.values()) {
			try {
				Expression expression = resolver.resolveExpression(variable.type, variable.expression);
				CachedUniform cachedUniform = CachedUniform
					.forExpression(variable.name, variable.type, expression, this);
				this.addVariable(expression, cachedUniform);
			} catch (Exception e) {
				Iris.logger
					.warn("Failed to resolve uniform " + variable.name + ", reason: " + e
						.getMessage() + " ( = " + variable.expression + ")", e);
			}
		}

        this.dependsOn = new Object2ObjectOpenHashMap<>();
        Map<CachedUniform, ObjectArrayList<CachedUniform>> requiredBy = new Object2ObjectOpenHashMap<>();
        Object2IntMap<CachedUniform> dependsOnCount = new Object2IntOpenHashMap<>();

        for (CachedUniform input : this.inputHolder.getAll()) {
            requiredBy.put(input, new ObjectArrayList<>());
        }

        for (CachedUniform input : this.variables.values()) {
            requiredBy.put(input, new ObjectArrayList<>());
        }

        FunctionReturn functionReturn = new FunctionReturn();
        Set<VariableExpression> requires = new ObjectOpenHashSet<>();
        Set<CachedUniform> brokenUniforms = new ObjectOpenHashSet<>();

        for (var iterator = FastutilIterators.fastIterator(this.variablesExpressions); iterator.hasNext(); ) {
            var entry = iterator.next();
            requires.clear();

            entry.getValue().listVariables(requires);
            if (requires.isEmpty()) {
                continue;
            }

            CachedUniform uniform = this.variables.get(entry.getKey());

            ObjectArrayList<CachedUniform> dependencies = new ObjectArrayList<>();
            for (VariableExpression v : requires) {
                Expression evaluated = v.partialEval(this, functionReturn);
                if (evaluated instanceof CachedUniform) {
                    dependencies.add((CachedUniform) evaluated);
                } else {
                    brokenUniforms.add(uniform);
                }
            }

            if (dependencies.isEmpty()) {
                continue;
            }

            dependsOn.put(uniform, dependencies);
            dependsOnCount.put(uniform, dependencies.size());
            final var dependenciesSize = dependencies.size();
            final Object[] dependenciesArray = dependencies.elements();
            for (int dependencyIndex = 0; dependencyIndex < dependenciesSize; dependencyIndex++) {
                CachedUniform dependency = (CachedUniform) dependenciesArray[dependencyIndex];
                requiredBy.get(dependency).add(uniform);
            }
        }

        ObjectArrayList<CachedUniform> ordered = new ObjectArrayList<>();
        ObjectArrayList<CachedUniform> free = new ObjectArrayList<>();

        for (CachedUniform entry : requiredBy.keySet()) {
            if (!dependsOnCount.containsKey(entry)) {
                free.add(entry);
            }
        }

        while (!free.isEmpty()) {
            CachedUniform pop = free.remove(free.size() - 1);
            if (!brokenUniforms.contains(pop)) {
                ordered.add(pop);
            } else {
                brokenUniforms.addAll(requiredBy.get(pop));
            }
            final ObjectArrayList<CachedUniform> dependents = requiredBy.get(pop);
            final var dependentsSize = dependents.size();
            final Object[] dependentsArray = dependents.elements();
            for (int dependentIndex = 0; dependentIndex < dependentsSize; dependentIndex++) {
                CachedUniform dependent = (CachedUniform) dependentsArray[dependentIndex];
                int count = dependsOnCount.getInt(dependent) - 1;
                dependsOnCount.put(dependent, count);
                assert count >= 0;
                if (count == 0) {
                    free.add(dependent);
                    dependsOnCount.removeInt(dependent);
                }
            }
        }

        if (!brokenUniforms.isEmpty()) {
            for (CachedUniform broken : brokenUniforms) {
                this.variables.remove(broken.getName());
                this.variablesExpressions.remove(broken.getName());
                this.dependsOn.remove(broken);
            }
            Iris.logger.warn(
                "The following uniforms won't work, either because they are broken, or reference a broken uniform: \n" +
                    brokenUniforms.stream().map(CachedUniform::getName).collect(Collectors.joining(", ")));
        }

        if (!dependsOnCount.isEmpty()) {
            StringJoiner circularReferences = new StringJoiner(", ");
            for (var iterator = FastutilIterators.fastIterator(dependsOnCount); iterator.hasNext(); ) {
                var entry = iterator.next();
                circularReferences.add(entry.getKey().getName() + " (" + entry.getIntValue() + ")");
            }
            throw new IllegalStateException("Circular reference detected between: " +
                circularReferences
            );
        }

        this.uniformOrder = ordered;
        this.updateOrder = ordered;
    }

	private void addVariable(Expression expression, CachedUniform uniform) throws Exception {
		String name = uniform.getName();
		if (this.variables.containsKey(name))
			throw new Exception("Duplicated variable: " + name);
		if (this.inputHolder.containsKey(name))
			throw new Exception("Variable shadows build in uniform: " + name);

		this.variables.put(name, uniform);
		this.variablesExpressions.put(name, expression);
	}

    public void assignTo(LocationalUniformHolder targetHolder) {
        register(targetHolder, collectLocations(targetHolder));
    }

    /** A failed terrain link must not retain the builder or advance newly used smooth inputs. */
    public ProgramUniforms buildForPass(ProgramUniforms.Builder builder, Object pass) {
        var locations = collectLocations(builder);
        var uniforms = builder.buildUniforms();
        register(pass, locations);
        return uniforms;
    }

    private Object2IntMap<CachedUniform> collectLocations(LocationalUniformHolder targetHolder) {
        Object2IntMap<CachedUniform> locations = new Object2IntOpenHashMap<>();
        final var uniformOrderSize = this.uniformOrder.size();
        final Object[] uniformOrderArray = this.uniformOrder.elements();
        for (int uniformIndex = 0; uniformIndex < uniformOrderSize; uniformIndex++) {
            CachedUniform uniform = (CachedUniform) uniformOrderArray[uniformIndex];
            try {
                OptionalInt location = targetHolder.location(uniform.getName(), Type.convert(uniform.getType()));
                if (location.isPresent()) locations.put(uniform, location.getAsInt());
            } catch (Exception e) {
                throw new RuntimeException(uniform.getName(), e);
            }
        }
        return locations;
    }

    private void register(Object pass, Object2IntMap<CachedUniform> locations) {
        if (active != null && !active.containsAll(locations.keySet())) {
            var used = new ObjectOpenHashSet<>(active);
            used.addAll(locations.keySet());
            selectInputs(used);
        }
        locationMap.put(pass, new ProgramBindings(locations));
    }

	public void mapholderToPass(LocationalUniformHolder holder, Object pass) {
		locationMap.put(pass, locationMap.remove(holder));
	}

    /** Releases locations of a destroyed pass or of a builder that failed before producing a pass. */
    public void removePass(Object pass) {
        locationMap.remove(pass);
    }

	public void mapPassLike(Object existingPass, Object pass) {
		final ProgramBindings uniforms = locationMap.get(existingPass);
		if (uniforms != null) locationMap.put(pass, uniforms);
	}


    public void update() {
        try {
            final int count = updateOrder.size();
            final Object[] inputs = updateOrder.elements();
            for (int i = 0; i < count; i++) ((CachedUniform) inputs[i]).update();
            updated = true;
        } finally {
            invalidateProgramUploads();
        }
    }

    public void invalidateProgramUploads() {
        uploadGeneration++;
    }

    /** Only for Iris-owned GL programs, where a bind preserves the linked program's uniform values. */
    public void pushForProgram(Object pass) {
        long foreignDraw = GLStateManager.foreignDrawGeneration();
        if (lastForeignDraw != foreignDraw) {
            lastForeignDraw = foreignDraw;
            invalidateProgramUploads();
        }
        ProgramBindings bindings = locationMap.get(pass);
        long generation = uploadGeneration;
        if (bindings == null || bindings.uploadedGeneration == generation) return;
        bindings.push();
        bindings.uploadedGeneration = generation;
    }

    public void push(Object pass) {
        ProgramBindings bindings = locationMap.get(pass);
        if (bindings != null) {
            bindings.uploadedGeneration = 0;
            bindings.push();
        }
    }

    // Inputs precede their consumers, so a reverse pass reaches all indirect dependencies.
    private void includeDependencies(Set<CachedUniform> used) {
        for (int i = uniformOrder.size() - 1; i >= 0; i--) {
            CachedUniform uniform = uniformOrder.get(i);
            if (used.contains(uniform)) {
                var dependencies = dependsOn.get(uniform);
                if (dependencies != null) used.addAll(dependencies);
            }
        }
    }

    public void initializeSetupInputs(Object pass, RealtimeSettings settings) {
        initializeSetupInputs(Collections.singleton(pass), settings, name -> false);
    }

    /** The first frame clears images, so producers and consumers must run in the same setup batch. */
    public boolean initializeSetupInputs(Collection<?> passes, RealtimeSettings settings, Predicate<String> needsFrame) {
        Set<CachedUniform> used = new ObjectOpenHashSet<>();
        for (Object pass : passes) Collections.addAll(used, locationMap.get(pass).uniforms);
        if (used.isEmpty()) return true;
        includeDependencies(used);
        boolean ready = true;
        for (CachedUniform uniform : used) {
            String name = uniform.getName();
            if (inputHolder.containsKey(name)) {
                settings.requireReloadForUniform(name);
                if (needsFrame.test(name)) ready = false;
            }
        }
        if (!ready) return false;
        try {
            for (CachedUniform uniform : uniformOrder) {
                if (used.contains(uniform)) uniform.update();
            }
        } finally {
            invalidateProgramUploads();
        }
        return true;
    }

    public void optimise() {
        optimise(RealtimeSettings.NONE);
    }

    public void optimise(RealtimeSettings settings) {
        Set<CachedUniform> used = new ObjectOpenHashSet<>();
        if (temporalJitter != null) used.add(temporalJitter);
        if (!settings.isEmpty()) {
            // Terrain programs can bind settings and derived expressions after pipeline creation.
            for (CachedUniform uniform : uniformOrder) {
                var dependencies = dependsOn.get(uniform);
                if (uniform.getName().startsWith(RealtimeSettings.UNIFORM_PREFIX)
                        || uniform.getName().equals(RealtimeSettings.ADJUSTING_UNIFORM)
                        || (dependencies != null && dependencies.stream().anyMatch(used::contains))) {
                    used.add(uniform);
                }
            }
        }
        for (var locations : locationMap.values()) {
            Collections.addAll(used, locations.uniforms);
        }
        selectInputs(used);
    }

    // Terrain and instanced programs can link after the first update. Existing smooth() inputs must advance only once.
    private void selectInputs(Set<CachedUniform> used) {
        includeDependencies(used);
        var order = new ObjectArrayList<CachedUniform>(used.size());
        for (CachedUniform uniform : uniformOrder) {
            if (!used.contains(uniform)) continue;
            if (updated && active != null && !active.contains(uniform)) uniform.update();
            order.add(uniform);
        }
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisCustomUniforms] total={} previous={} active={} afterFirstUpdate={}",
                uniformOrder.size(), updateOrder.size(), order.size(), updated);
        }
        active = used;
        updateOrder = order;
        viewportUniforms = null;
    }

    /** Retains the projection offset and its dependencies even when no shader samples it directly. */
    public Vector2fc retainTemporalJitter(String name) {
        if (!(variables.get(name) instanceof Float2VectorCachedUniform jitter) || !updateOrder.contains(jitter)) {
            throw new IllegalArgumentException("actinium.temporal.jitter needs a valid vec2 uniform or variable: " + name);
        }
        temporalJitter = jitter;
        FunctionReturn value = new FunctionReturn();
        jitter.writeTo(value);
        return (Vector2fc) value.objectReturn;
    }

    /** Refreshes viewport-dependent expressions without advancing frame counters or other stateful inputs. */
    public void refreshViewport() {
        if (viewportUniforms == null) {
            Set<CachedUniform> affected = new ObjectOpenHashSet<>();
            for (CachedUniform uniform : updateOrder) {
                if (uniform == temporalJitter) continue;
                var dependencies = dependsOn.get(uniform);
                if (uniform == inputHolder.getUniform("viewWidth") || uniform == inputHolder.getUniform("viewHeight")
                        || uniform == inputHolder.getUniform("aspectRatio")
                        || (dependencies != null && dependencies.stream().anyMatch(affected::contains))) {
                    affected.add(uniform);
                }
            }
            viewportUniforms = updateOrder.stream().filter(affected::contains).toArray(CachedUniform[]::new);
        }
        try {
            for (CachedUniform uniform : viewportUniforms) uniform.update();
        } finally {
            invalidateProgramUploads();
        }
    }

    public Set<String> names() {
        Set<String> names = new ObjectOpenHashSet<>(variables.keySet());
        for (CachedUniform input : inputHolder.getAll()) names.add(input.getName());
        return names;
    }

    /** Reads active inputs from the current frame and evaluates unused expressions once per query. */
    public Map<String, String> readValues(Collection<String> names) {
        Map<String, String> values = new LinkedHashMap<>();
        Set<CachedUniform> refreshed = new ObjectOpenHashSet<>();
        for (String name : names) {
            CachedUniform uniform = inputHolder.getUniform(name);
            if (uniform == null) uniform = variables.get(name);
            if (uniform == null) {
                values.put(name, null);
                continue;
            }
            refreshForReadout(uniform, refreshed);
            FunctionReturn value = new FunctionReturn();
            uniform.writeTo(value);
            values.put(name, format(uniform.getType(), value));
        }
        return values;
    }

    private void refreshForReadout(CachedUniform uniform, Set<CachedUniform> refreshed) {
        // Re-evaluating a live expression would advance smooth() twice in the same frame.
        if (!refreshed.add(uniform) || active == null || active.contains(uniform)) return;
        var dependencies = dependsOn.get(uniform);
        if (dependencies != null) {
            for (CachedUniform dependency : dependencies) refreshForReadout(dependency, refreshed);
        }
        uniform.update();
    }

    private static String format(Type type, FunctionReturn value) {
        if (type == Type.Boolean) return Boolean.toString(value.booleanReturn);
        if (type == Type.Int) return Integer.toString(value.intReturn);
        if (type == Type.Float) return Float.toString(value.floatReturn);
        return switch (value.objectReturn) {
            case Vector2fc v -> "(" + v.x() + ", " + v.y() + ")";
            case Vector3fc v -> "(" + v.x() + ", " + v.y() + ", " + v.z() + ")";
            case Vector4fc v -> "(" + v.x() + ", " + v.y() + ", " + v.z() + ", " + v.w() + ")";
            case Vector2ic v -> "(" + v.x() + ", " + v.y() + ")";
            case Vector3ic v -> "(" + v.x() + ", " + v.y() + ", " + v.z() + ")";
            case Vector4ic v -> "(" + v.x() + ", " + v.y() + ", " + v.z() + ", " + v.w() + ")";
            case null -> "null";
            default -> value.objectReturn.toString();
        };
    }

	@Override
	public boolean hasVariable(String name) {
		return this.inputHolder.containsKey(name) || this.variables.containsKey(name);
	}

	@Override
	public Expression getVariable(String name) {
		final CachedUniform inputUniform = this.inputHolder.getUniform(name);
		if (inputUniform != null)
			return inputUniform;
		final CachedUniform customUniform = this.variables.get(name);
		if (customUniform != null)
			return customUniform;
		throw new RuntimeException("Unknown variable: " + name);
	}

	public static class Builder {
		final private static Map<String, Type> types = new ImmutableMap.Builder<String, Type>()
			.put("bool", Type.Boolean)
			.put("float", Type.Float)
			.put("int", Type.Int)
			.put("vec2", VectorType.VEC2)
			.put("vec3", VectorType.VEC3)
			.put("vec4", VectorType.VEC4)
			.build();
		final Map<String, Variable> variables = new Object2ObjectLinkedOpenHashMap<>();

		public void addVariable(String type, String name, String expression, boolean isUniform) {
			if (variables.containsKey(name)) {
				Iris.logger.warn("Ignoring duplicated custom uniform name: " + name);
				return;
			}

			Type parsedType = types.get(type);
			if (parsedType == null) {
				Iris.logger.warn("Ignoring invalid uniform type: " + type + " of " + name);
				return;
			}

			try {
				ExpressionElement ast = Parser.parse(expression, IrisOptions.options);
				variables.put(name, new Variable(parsedType, name, ast, isUniform));
			} catch (Exception e) {
				Iris.logger.warn("Failed to parse custom variable/uniform " + name + " with expression " + expression, e);
			}
		}

		public CustomUniforms build(
			CustomUniformFixedInputUniformsHolder inputHolder
		) {
			return new CustomUniforms(inputHolder, this.variables);
		}

		@SafeVarargs
		public final CustomUniforms build(
			Consumer<UniformHolder>... uniforms
		) {
			CustomUniformFixedInputUniformsHolder.Builder inputs = new CustomUniformFixedInputUniformsHolder.Builder();
			for (Consumer<UniformHolder> uniform : uniforms) {
				uniform.accept(inputs);
			}
			return this.build(inputs.build());
		}

		@Desugar
		private record Variable(Type type, String name, ExpressionElement expression, boolean uniform) {
		}


	}
}
