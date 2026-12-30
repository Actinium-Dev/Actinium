package net.coderbot.iris.shaderpack;

import java.util.Optional;

/** The last occurrence of a directive determines the render targets and its precedence over other directives. */
public class CommentDirectiveParser {
	private CommentDirectiveParser() {}

	public static Optional<CommentDirective> findDirective(String source, CommentDirective.Type type) {
		String prefix = type.name() + ":";
		int key = -1;
		for (int found = source.indexOf(prefix); found >= 0; found = source.indexOf(prefix, found + prefix.length())) {
			key = found;
		}
		if (key < 0) return Optional.empty();

		int marker = key;
		while (marker > 0 && source.charAt(marker - 1) <= ' ') marker--;
		if (!source.startsWith("/*", marker - 2)) return Optional.empty();

		int start = key + prefix.length();
		int end = source.indexOf("*/", start);
		if (end < 0) return Optional.empty();
		return Optional.of(new CommentDirective(type, source.substring(start, end).trim(), key));
	}
}
