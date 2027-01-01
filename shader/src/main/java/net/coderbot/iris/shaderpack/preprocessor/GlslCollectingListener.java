package net.coderbot.iris.shaderpack.preprocessor;

import org.anarres.cpp.DefaultPreprocessorListener;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Source;

import java.util.regex.Pattern;

public class GlslCollectingListener extends DefaultPreprocessorListener {
	public static final String VERSION_MARKER = "#warning IRIS_JCPP_GLSL_VERSION";
	public static final String EXTENSION_MARKER = "#warning IRIS_JCPP_GLSL_EXTENSION";
	private static final Pattern COMMENT = Pattern.compile("//.*|/\\*.*?\\*/", Pattern.DOTALL);

	private final StringBuilder directives = new StringBuilder();
	private final StringBuilder body;

	public GlslCollectingListener(StringBuilder body) {
		this.body = body;
	}

	@Override
	public void handleWarning(Source source, int line, int column, String msg) throws LexerException {
		if (msg.startsWith(VERSION_MARKER)) {
			appendDirective(msg.replace(VERSION_MARKER, "#version "));
		} else if (msg.startsWith(EXTENSION_MARKER)) {
			appendDirective(msg.replace(EXTENSION_MARKER, "#extension "));
		} else {
			super.handleWarning(source, line, column, msg);
		}
	}

	private void appendDirective(String directive) {
		// GLSLLexer needs consecutive, comment-free directives. Keep DRAWBUFFERS and other comments in source order.
		if (directive.indexOf('/') >= 0) {
			directive = COMMENT.matcher(directive).replaceAll(comment -> {
				body.append(comment.group()).append('\n');
				return " ";
			});
		}
		directives.append(directive).append('\n');
	}

	public String collectLines() {
		return directives.toString();
	}
}
