package net.coderbot.iris.shaderpack.include;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.coderbot.iris.shaderpack.transform.line.LineTransform;
import net.coderbot.iris.util.ReadOnlyIntMaps;

import java.util.Objects;

public class FileNode {
	private final AbsolutePackPath path;
	private final ImmutableList<String> lines;
	private final Int2ObjectMap<AbsolutePackPath> includes;

	// Line transforms must preserve include directives and their original line numbers.
	private FileNode(AbsolutePackPath path, ImmutableList<String> lines,
					 Int2ObjectMap<AbsolutePackPath> includes) {
		this.path = path;
		this.lines = lines;
		this.includes = includes;
	}

	public FileNode(AbsolutePackPath path, ImmutableList<String> lines) {
		this.path = path;
		this.lines = lines;

		AbsolutePackPath currentDirectory = path.parent().orElseThrow(
				() -> new IllegalArgumentException("Not a valid shader file name: " + path));

		this.includes = findIncludes(currentDirectory, lines);
	}

	public AbsolutePackPath getPath() {
		return path;
	}

	public ImmutableList<String> getLines() {
		return lines;
	}

	private static Int2ObjectMap<AbsolutePackPath> findIncludes(AbsolutePackPath currentDirectory,
			ImmutableList<String> lines) {
		Int2ObjectMap<AbsolutePackPath> foundIncludes = new Int2ObjectLinkedOpenHashMap<>(0);

		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i);
			int start = 0;
			while (start < line.length() && line.charAt(start) <= ' ') start++;
			if (!line.startsWith("#include", start)) continue;

			String target = line.trim().substring("#include ".length()).trim();

			if (target.startsWith("\"")) {
				target = target.substring(1);
			}

			if (target.endsWith("\"")) {
				target = target.substring(0, target.length() - 1);
			}

			foundIncludes.put(i, currentDirectory.resolve(target));
		}

		return ReadOnlyIntMaps.objectView(foundIncludes);
	}

	public FileNode map(LineTransform transform) {
		ImmutableList.Builder<String> newLines = ImmutableList.builder();
		int index = 0;

		for (String line : lines) {
			String transformedLine = transform.transform(index, line);

			if (includes.containsKey(index)) {
				if (!Objects.equals(line, transformedLine)) {
					throw new IllegalStateException("Attempted to modify an #include line in LineTransform.");
				}
			}

			newLines.add(transformedLine);
			index += 1;
		}

		return new FileNode(path, newLines.build(), includes);
	}

	public Int2ObjectMap<AbsolutePackPath> getIncludes() {
		return includes;
	}
}
