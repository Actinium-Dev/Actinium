package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderIndex.hasStorageQualifier;

/** GLSL stage interfaces before their qualifiers are removed for compute. */
final class CompositeInterface {
    record Slot(String key, String expression, String type, int location, int component, String interpolation) {
        boolean matches(Slot output) {
            if (location >= 0 && output.location >= 0) return location == output.location && component == output.component;
            return key.equals(output.key);
        }
    }

    final List<Slot> slots = new ObjectArrayList<>();
    final Map<String, String> attributes = new Object2ObjectOpenHashMap<>();
    final Map<String, String> uniforms = new Object2ObjectOpenHashMap<>();
    final Map<String, GLSLParser.DeclarationContext> blocks = new Object2ObjectOpenHashMap<>();
    final Set<String> privateNames = new ObjectOpenHashSet<>();
    final Set<GLSLParser.Struct_declaratorContext> anonymousMembers = new ObjectOpenHashSet<>();
    private final Map<String, GLSLParser.Struct_declaration_listContext> structures = new Object2ObjectOpenHashMap<>();
    private final Set<String> references = new ObjectOpenHashSet<>();
    private final ConstantInts constants;
    private final boolean vertex;

    CompositeInterface(ShaderIndex index, boolean vertex) {
        this.vertex = vertex;
        constants = new ConstantInts(index);
        for (var use : GlslAstHelpers.collectAll(index.root(), GLSLParser.Variable_identifierContext.class)) references.add(use.getText());
        for (var external : index.root().external_declaration()) {
            var declaration = external.declaration();
            var function = external.function_definition() != null ? external.function_definition().function_prototype()
                : declaration == null ? null : declaration.function_prototype();
            if (function != null) {
                privateNames.add(function.IDENTIFIER().getText());
            } else if (declaration != null && declaration.init_declarator_list() != null) {
                variables(declaration.init_declarator_list());
            } else if (declaration != null && declaration.struct_declaration_list() != null) {
                block(declaration);
            }
        }
        privateNames.remove("main");
    }

    Slot producer(Slot input) {
        Slot found = null;
        for (var output : slots) {
            if (!input.matches(output)) continue;
            if (found != null || !input.type.equals(output.type)) {
                throw new IllegalArgumentException("Incompatible vertex output for composite input " + input.key);
            }
            found = output;
        }
        if (found == null) throw new IllegalArgumentException("Missing vertex output for composite input " + input.key);
        return found;
    }

    private void variables(GLSLParser.Init_declarator_listContext list) {
        var spec = list.single_declaration().fully_specified_type();
        if (spec == null) return;
        var type = spec.type_specifier();
        var structure = type.type_specifier_nonarray().struct_specifier();
        if (structure != null && structure.IDENTIFIER() != null) {
            String key = structure.IDENTIFIER().getText();
            structures.put(key, structure.struct_declaration_list());
            privateNames.add(key);
        }
        var q = spec.type_qualifier();
        boolean varying = hasStorageQualifier(q, vertex ? "out" : "in") || hasStorageQualifier(q, "varying");
        boolean attribute = vertex && (hasStorageQualifier(q, "in") || hasStorageQualifier(q, "attribute"));
        int location = varying || attribute ? layout(q, "location", -1) : -1;
        for (var d : ShaderIndex.declarators(list)) {
            if (d.IDENTIFIER() == null) continue;
            String name = d.IDENTIFIER().getText();
            if (name.startsWith("gl_")) continue;
            if (hasStorageQualifier(q, "uniform")) {
                uniforms.put(name, type.getText() + (d.array_specifier() == null ? "" : d.array_specifier().getText()));
                continue;
            }
            privateNames.add(name);
            if (attribute && references.contains(name)) {
                if (location > 2) throw new IllegalArgumentException("No composite quad attribute at location " + location);
                attributes.put(name, type.getText());
            } else if (varying) {
                location = variable(name, name, type, d.array_specifier(), location, layout(q, "component", 0),
                    interpolation(q, "smooth"), vertex || references.contains(name));
            }
        }
    }

    private void block(GLSLParser.DeclarationContext d) {
        String block = d.IDENTIFIER(0).getText();
        if (block.startsWith("gl_")) return;
        String instance = d.IDENTIFIER().size() > 1 ? d.IDENTIFIER(1).getText() : "";
        var q = d.type_qualifier();
        if (hasStorageQualifier(q, "buffer") || hasStorageQualifier(q, "uniform")) {
            blocks.put(block, d);
            return;
        }
        privateNames.add(block);
        if (!instance.isEmpty()) privateNames.add(instance);
        if (!hasStorageQualifier(q, vertex ? "out" : "in")) return;
        int location = layout(q, "location", -1);
        for (String suffix : suffixes(null, d.array_specifier())) {
            location = fields(block + suffix, instance + suffix, d.struct_declaration_list(), location,
                interpolation(q, "smooth"), vertex || instance.isEmpty() || references.contains(instance));
        }
    }

    private int fields(String key, String expression, GLSLParser.Struct_declaration_listContext fields, int location,
                       String interpolation, boolean active) {
        for (var group : fields.struct_declaration()) {
            var q = group.type_qualifier();
            location = layout(q, "location", location);
            int component = layout(q, "component", 0);
            String mode = interpolation(q, interpolation);
            if (q != null) q.children.removeIf(node -> node instanceof GLSLParser.Single_type_qualifierContext part && part.layout_qualifier() != null);
            for (var d : group.struct_declarator_list().struct_declarator()) {
                String name = d.IDENTIFIER().getText();
                if (expression.isEmpty()) {
                    anonymousMembers.add(d);
                    privateNames.add(name);
                }
                location = variable(key + "." + name, expression.isEmpty() ? name : expression + "." + name, group.type_specifier(),
                    d.array_specifier(), location, component, mode, active && (vertex || !expression.isEmpty() || references.contains(name)));
            }
        }
        return location;
    }

    private int variable(String key, String expression, GLSLParser.Type_specifierContext type, GLSLParser.Array_specifierContext suffix,
                         int location, int component, String mode, boolean active) {
        var base = type.type_specifier_nonarray();
        String name = base.getText();
        var fields = base.struct_specifier() != null ? base.struct_specifier().struct_declaration_list() : structures.get(name);
        for (String index : suffixes(type, suffix)) {
            if (fields != null) {
                location = fields(key + index, expression + index, fields, location, mode, active);
            } else {
                if (active) slots.add(new Slot(key + index, expression + index, name, location, component, mode));
                if (location >= 0) {
                    int columns = name.contains("mat") ? name.charAt(name.indexOf("mat") + 3) - '0' : 1;
                    location += columns * (name.startsWith("d") && (name.endsWith("3") || name.endsWith("4")) ? 2 : 1);
                }
            }
        }
        return location;
    }

    private List<String> suffixes(GLSLParser.Type_specifierContext type, GLSLParser.Array_specifierContext array) {
        List<String> suffixes = List.of("");
        for (var spec : new GLSLParser.Array_specifierContext[]{array, type == null ? null : type.array_specifier()}) {
            if (spec == null) continue;
            for (var dimension : spec.dimension()) {
                Integer count = constants.value(dimension.constant_expression());
                if (count == null || count <= 0) throw new IllegalArgumentException("Invalid composite varying size " + spec.getText());
                List<String> next = new ObjectArrayList<>();
                for (String suffix : suffixes) for (int i = 0; i < count; i++) next.add(suffix + "[" + i + "]");
                suffixes = next;
            }
        }
        return suffixes;
    }

    int layout(GLSLParser.Type_qualifierContext qualifier, String key, int defaultValue) {
        if (qualifier != null) for (var part : qualifier.single_type_qualifier()) {
            if (part.layout_qualifier() == null) continue;
            for (var id : part.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                if (!key.equals(id.getStart().getText())) continue;
                Integer value = constants.value(id.constant_expression());
                if (value == null) throw new IllegalArgumentException("Invalid composite varying layout " + id.getText());
                return value;
            }
        }
        return defaultValue;
    }

    private static String interpolation(GLSLParser.Type_qualifierContext q, String mode) {
        if (q != null) for (var part : q.single_type_qualifier()) {
            if (part.interpolation_qualifier() != null) return part.getText();
        }
        return mode;
    }
}
