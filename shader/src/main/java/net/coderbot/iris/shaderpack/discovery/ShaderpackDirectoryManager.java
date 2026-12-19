package net.coderbot.iris.shaderpack.discovery;

import net.coderbot.iris.Iris;
import org.apache.commons.io.FileUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ShaderpackDirectoryManager {
	private final Path root;

	public ShaderpackDirectoryManager(Path root) {
		this.root = root;
	}

	public void copyPackIntoDirectory(String name, Path source) throws IOException {
		Path target = root.resolve(name);
		if (Files.exists(target)) {
			throw new FileAlreadyExistsException(target.toString());
		}

		// Publish the pack only after every file has been copied successfully.
		Path staging = Files.createTempDirectory(root, ".import-");
		try {
			Path pack = staging.resolve("pack");
			try (Stream<Path> entries = Files.walk(source)) {
				for (Path entry : entries.toList()) {
					Files.copy(entry, pack.resolve(source.relativize(entry)));
				}
			} catch (UncheckedIOException e) {
				throw e.getCause();
			}
			Files.move(pack, target);
		} finally {
			FileUtils.deleteDirectory(staging.toFile());
		}
	}

	public Collection<String> enumerate() throws IOException {
		Comparator<String> baseComparator = String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());
		Comparator<String> comparator = (a, b) -> {
			a = removeFormatting(a);
			b = removeFormatting(b);

			return baseComparator.compare(a, b);
		};

		try (Stream<Path> list = Files.list(root)) {
			return list.filter(Iris::isValidShaderpack)
				.map(path -> path.getFileName().toString())
				.sorted(comparator).collect(Collectors.toList());
		}
	}

	/**
	 * Straightforward method to use section-sign based chat formatting from a String
	 */
	private static String removeFormatting(String formatted) {
		char[] original = formatted.toCharArray();
		char[] cleaned = new char[original.length];
		int c = 0;

		for (int i = 0; i < original.length; i++) {
			if (original[i] == '\u00a7') {
				i++;
			} else {
				cleaned[c++] = original[i];
			}
		}

		return new String(cleaned, 0, c);
	}

	public URI getDirectoryUri() {
		return root.toUri();
	}
}
