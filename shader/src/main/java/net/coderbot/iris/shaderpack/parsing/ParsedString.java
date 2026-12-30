package net.coderbot.iris.shaderpack.parsing;

import org.jetbrains.annotations.Nullable;

public class ParsedString {
	private String text;

	public ParsedString(String text) {
		this.text = text;
	}

	public boolean takeLiteral(String token) {
		if (!text.startsWith(token)) {
			return false;
		}

		text = text.substring(token.length());

		return true;
	}

	public boolean takeSomeWhitespace() {
		if (text.isEmpty() || !Character.isWhitespace(text.charAt(0))) {
			return false;
		}

		text = text.trim();

		return true;
	}

	public boolean takeComments() {
		if (!text.startsWith("//")) {
			return false;
		}

		text = text.substring(2);

		while (text.startsWith("/")) {
			text = text.substring(1);
		}

		return true;
	}

	public boolean currentlyContains(String text) {
		return this.text.contains(text);
	}

	public boolean isEnd() {
		return text.isEmpty();
	}

	public String takeRest() {
		return text;
	}

	private String takeCharacters(int numChars) {
		String result = text.substring(0, numChars);
		text = text.substring(numChars);

		return result;
	}

	@Nullable
	public String takeWord() {
		if (isEnd()) {
			return null;
		}

		int position = 0;

		while (position < text.length()) {
			char character = text.charAt(position);
			if (!Character.isDigit(character)
				&& !Character.isAlphabetic(character)
				&& character != '_') {
				break;
			}

			position += 1;
		}

		if (position == 0) {
			return null;
		}

		return takeCharacters(position);
	}

	@Nullable
	public String takeNumber() {
		if (isEnd()) return null;
		int start = text.charAt(0) == '+' || text.charAt(0) == '-' ? 1 : 0;
		int end = skipDigits(start);
		if (start != 0 && start == end) return null;
		if (followedByDigit(end) && text.charAt(end) == '.') end = skipDigits(end + 1);
		if (end == 0) return null;
		if (followedByDigit(end) && (text.charAt(end) == 'e' || text.charAt(end) == 'E')) {
			end = skipDigits(end + 1);
		}
		// Iris treats a non-numeric token with characters between digits, such as 0x41, as one word.
		if (followedByDigit(end)) return null;
		if (end + 1 < text.length() && (text.charAt(end) == 'f' || text.charAt(end) == 'F')) end++;
		return takeCharacters(end);
	}

	private boolean followedByDigit(int position) {
		return position + 1 < text.length() && Character.isDigit(text.charAt(position + 1));
	}

	private int skipDigits(int position) {
		while (position < text.length() && Character.isDigit(text.charAt(position))) position++;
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
