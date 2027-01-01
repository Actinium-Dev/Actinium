package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.pipeline.transform.CommonTransformer;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.grammar.GLSLParserBaseListener;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Specializes the cached fragment source after each terrain pass has resolved its alpha state. */
final class SolidPassAlphaDiscardTransformer {
    private static final String ALPHA_SWIZZLE = "a";
    private static final Pattern VERSION_DIRECTIVE = Pattern.compile("#version\\s+(\\d+)");

    private SolidPassAlphaDiscardTransformer() {
    }

    /** Shared opaque fallbacks ignore atlas alpha. Other passes retain all pack-authored discards. */
    static String forPass(IrisTerrainPass pass, String sourceName, AlphaTestOverride alphaTest,
                          @Nullable String fragmentSource) {
        if (fragmentSource == null) return null;
        boolean opaqueFallback = pass.usesOpaqueAlpha(sourceName);
        if (!opaqueFallback && (!alphaTest.isDisabled() || !fragmentSource.contains("iris_currentAlphaTest"))) {
            return fragmentSource;
        }
        return stripAlphaDiscards(pass, fragmentSource, opaqueFallback);
    }

    private static String stripAlphaDiscards(IrisTerrainPass pass, String fragmentSource, boolean opaqueFallback) {
        final int version = readVersion(pass, fragmentSource);
        // Legacy shaders can use newer keywords such as "sample" as identifiers.
        final ShaderParser.ParsedShader parsed = parse(pass,
            GlslTransformUtils.renameReservedWords(GlslTransformUtils.protectUserNames(fragmentSource), version));
        final ObjectArrayList<GLSLParser.Selection_statementContext> guards = collectGuards(parsed.full(), opaqueFallback);
        if (guards.isEmpty()) {
            return fragmentSource;
        }
        final var guardsSize = guards.size();
        final Object[] guardsArray = guards.elements();
        for (int guardIndex = 0; guardIndex < guardsSize; guardIndex++) {
            GLSLParser.Selection_statementContext guard = (GLSLParser.Selection_statementContext) guardsArray[guardIndex];
            detachStatement(guard);
        }
        Iris.logger.debug("[TerrainAlpha] pass={} opaqueFallback={} removed={}", pass, opaqueFallback, guards.size());

        GlslTransformUtils.restoreReservedWordsInTree(parsed.full());
        final String header = GlslTransformUtils.restorePreprocessorNames(
            GlslTransformUtils.getFormattedShader(parsed.pre(), "").trim());
        if (!header.contains("#version")) {
            throw new IllegalStateException("Stripped fragment source has no #version directive: " + pass);
        }
        return GlslTransformUtils.restoreUserNames(GlslTransformUtils.getFormattedShader(parsed.full(), header));
    }

    private static int readVersion(IrisTerrainPass pass, String fragmentSource) {
        final Matcher version = VERSION_DIRECTIVE.matcher(fragmentSource);
        if (!version.find()) {
            throw new IllegalStateException("Fragment source for " + pass + " has no #version directive");
        }
        return Integer.parseInt(version.group(1));
    }

    /** A recovered parse tree can drop tokens when printed back to GLSL. */
    private static ShaderParser.ParsedShader parse(IrisTerrainPass pass, String source) {
        final ShaderParser.ParsedShader parsed = GlslTransformUtils.parseShader(source);
        final int directiveErrors = parsed.preParser().getNumberOfSyntaxErrors();
        final int syntaxErrors = parsed.parser().getNumberOfSyntaxErrors();
        if (directiveErrors != 0 || syntaxErrors != 0) {
            throw new IllegalStateException("Fragment source for " + pass + " does not parse: "
                + syntaxErrors + " syntax error(s), " + directiveErrors + " directive error(s)");
        }
        return parsed;
    }

    private static ObjectArrayList<GLSLParser.Selection_statementContext> collectGuards(
            GLSLParser.Translation_unitContext root, boolean opaqueFallback) {
        final GuardCollector collector = new GuardCollector(opaqueFallback);
        ParseTreeWalker.DEFAULT.walk(collector, root);
        return collector.guards;
    }

    /** Removing the only unbraced statement of an outer condition would invalidate that branch. */
    @Nullable
    private static ParserRuleContext owningStatement(GLSLParser.Selection_statementContext guard) {
        final ParserRuleContext simpleStatement = guard.getParent();
        if (!(simpleStatement instanceof GLSLParser.Simple_statementContext)) {
            return null;
        }
        final ParserRuleContext statement = simpleStatement.getParent();
        if (!(statement instanceof GLSLParser.StatementContext)) {
            return null;
        }
        return statement.getParent() instanceof GLSLParser.Statement_listContext ? statement : null;
    }

    private static void detachStatement(GLSLParser.Selection_statementContext guard) {
        final ParserRuleContext statement = owningStatement(guard);
        if (statement == null) {
            throw new IllegalStateException("Alpha discard guard is not a standalone statement");
        }
        final ParserRuleContext statements = statement.getParent();
        for (int index = 0; index < statements.getChildCount(); index++) {
            if (statements.getChild(index) == statement) {
                statements.children.remove(index);
                return;
            }
        }
        throw new IllegalStateException("Alpha discard guard is detached from its statement list");
    }

    private static boolean isAlphaDiscardGuard(GLSLParser.Selection_statementContext guard) {
        if (!referencesAlpha(guard.expression())) {
            return false;
        }
        final GLSLParser.Selection_rest_statementContext rest = guard.selection_rest_statement();
        if (!isDiscardBranch(rest.statement(0))) {
            return false;
        }
        return rest.statement().size() == 1 || isDiscardBranch(rest.statement(1));
    }

    private static boolean referencesAlpha(GLSLParser.ExpressionContext condition) {
        final AlphaReferenceListener listener = new AlphaReferenceListener();
        ParseTreeWalker.DEFAULT.walk(listener, condition);
        return listener.found;
    }

    private static boolean isDiscardBranch(GLSLParser.StatementContext statement) {
        final ObjectArrayList<GLSLParser.Jump_statementContext> jumps = new ObjectArrayList<>();
        if (!collectJumpStatements(statement, jumps)) return false;
        final var size = jumps.size();
        final Object[] array = jumps.elements();
        for (int i = 0; i < size; i++) {
            if (((GLSLParser.Jump_statementContext) array[i]).DISCARD() != null) return true;
        }
        return false;
    }

    private static boolean collectJumpStatements(GLSLParser.StatementContext statement,
                                                 List<GLSLParser.Jump_statementContext> jumps) {
        final GLSLParser.Compound_statementContext compound = statement.compound_statement();
        if (compound == null) {
            return collectJumpStatement(statement.simple_statement(), jumps);
        }
        final GLSLParser.Statement_listContext statements = compound.statement_list();
        if (statements == null) {
            return false;
        }
        for (GLSLParser.StatementContext child : statements.statement()) {
            if (!collectJumpStatements(child, jumps)) {
                return false;
            }
        }
        return true;
    }

    private static boolean collectJumpStatement(GLSLParser.Simple_statementContext statement,
                                               List<GLSLParser.Jump_statementContext> jumps) {
        final GLSLParser.Jump_statementContext jump = statement.jump_statement();
        if (jump == null || (jump.DISCARD() == null && !isBareReturn(jump))) {
            return false;
        }
        jumps.add(jump);
        return true;
    }

    private static boolean isBareReturn(GLSLParser.Jump_statementContext jump) {
        return jump.RETURN() != null && jump.expression() == null;
    }

    private static final class GuardCollector extends GLSLParserBaseListener {
        private final ObjectArrayList<GLSLParser.Selection_statementContext> guards = new ObjectArrayList<>();
        private final boolean opaqueFallback;

        private GuardCollector(boolean opaqueFallback) {
            this.opaqueFallback = opaqueFallback;
        }

        @Override
        public void enterSelection_statement(GLSLParser.Selection_statementContext context) {
            if (owningStatement(context) != null && (opaqueFallback
                    ? isAlphaDiscardGuard(context) : CommonTransformer.isRuntimeAlphaDiscard(context))) {
                guards.add(context);
            }
        }
    }

    private static final class AlphaReferenceListener extends GLSLParserBaseListener {
        private boolean found;

        @Override
        public void enterField_selection(GLSLParser.Field_selectionContext context) {
            found |= ALPHA_SWIZZLE.equals(context.getText());
        }

        @Override
        public void enterVariable_identifier(GLSLParser.Variable_identifierContext context) {
            final String name = context.getText();
            found |= name.equals("alpha") || name.endsWith("Alpha") || name.endsWith("_alpha");
        }
    }
}
