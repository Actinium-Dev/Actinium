package net.coderbot.iris.shaderpack.parsing;

import org.jetbrains.annotations.Nullable;

public class ParsedString {
	private final String text;
	private int cursor;
	private int limit;

	public ParsedString(String text) {
		this.text = text;
		this.limit = text.length();
	}

	public boolean takeLiteral(String token) {
		if (token.length() > limit - cursor || !text.startsWith(token, cursor)) return false;
		cursor += token.length();
		return true;
	}

	public boolean takeSomeWhitespace() {
		if (isEnd() || !Character.isWhitespace(text.charAt(cursor))) return false;

		// String.trim() only consumes characters up to U+0020 at either end.
		while (cursor < limit && text.charAt(cursor) <= ' ') cursor++;
		while (cursor < limit && text.charAt(limit - 1) <= ' ') limit--;
		return true;
	}

	public boolean takeComments() {
		if (!takeLiteral("//")) return false;
		while (cursor < limit && text.charAt(cursor) == '/') cursor++;
		return true;
	}

	public boolean currentlyContains(String token) {
		int start = text.indexOf(token, cursor);
		return start >= 0 && start + token.length() <= limit;
	}

	public boolean isEnd() {
		return cursor == limit;
	}

	public String takeRest() {
		return text.substring(cursor, limit);
	}

	private String takeUntil(int end) {
		String result = text.substring(cursor, end);
		cursor = end;
		return result;
	}

	@Nullable
	public String takeWord() {
		int position = cursor;
		while (position < limit) {
			char character = text.charAt(position);
			if (!Character.isDigit(character) && !Character.isAlphabetic(character) && character != '_') break;
			position++;
		}
		return position == cursor ? null : takeUntil(position);
	}

	@Nullable
	public String takeNumber() {
		if (isEnd()) return null;
		int start = cursor;
		if (text.charAt(start) == '+' || text.charAt(start) == '-') start++;
		int end = skipDigits(start);
		if (start != cursor && start == end) return null;
		if (followedByDigit(end) && text.charAt(end) == '.') end = skipDigits(end + 1);
		if (end == cursor) return null;
		if (followedByDigit(end) && (text.charAt(end) == 'e' || text.charAt(end) == 'E')) {
			end = skipDigits(end + 1);
		}
		// Iris treats a non-numeric token with characters between digits, such as 0x41, as one word.
		if (followedByDigit(end)) return null;
		if (end + 1 < limit && (text.charAt(end) == 'f' || text.charAt(end) == 'F')) end++;
		return takeUntil(end);
	}

	private boolean followedByDigit(int position) {
		return position + 1 < limit && Character.isDigit(text.charAt(position + 1));
	}

	private int skipDigits(int position) {
		while (position < limit && Character.isDigit(text.charAt(position))) position++;
		return position;
	}

	@Nullable
	public String takeWordOrNumber() {
		String number = takeNumber();

		if (number == null) {
			return takeWord();
		}

		return number;
	}
}
