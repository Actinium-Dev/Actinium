package net.coderbot.iris.shaderpack.include;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.loading.ProgramArrayId;
import net.coderbot.iris.shaderpack.loading.ProgramId;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Discovers shader entry points and companion files in one pack directory. */
public class ShaderPackSourceNames {
	public static final ImmutableList<String> POTENTIAL_STARTS = findPotentialStarts();

	public static boolean findPresentSources(ImmutableList.Builder<AbsolutePackPath> starts, Path packRoot,
										  AbsolutePackPath directory, ImmutableList<String> candidates) throws IOException {
		Path directoryPath = directory.resolved(packRoot);

		if (!Files.exists(directoryPath)) {
			return false;
		}

		boolean anyFound = false;

		Set<String> found;
		try (Stream<Path> stream = Files.list(directoryPath)) {
			found = stream
					.filter(path -> !path.getFileName().toString().startsWith("voxy") || Files.isRegularFile(path))
					.map(path -> path.getFileName().toString())
					.collect(Collectors.toSet());
		}

		for (String candidate : candidates) {
			if (found.contains(candidate)) {
				starts.add(directory.resolve(candidate));
				anyFound = true;
			}
		}

		// Companion files alone must not replace the base pack with an empty dimension program set.
		found.stream().filter(ShaderPackSourceNames::isVoxySource).sorted()
			.forEach(file -> starts.add(directory.resolve(file)));
		return anyFound;
	}

	public static boolean isVoxySource(String file) {
		if (!file.startsWith("voxy") || file.indexOf('/') >= 0 || file.indexOf('\\') >= 0) return false;
		return file.equals("voxy.json") || file.endsWith(".glsl") || file.endsWith(".vsh") || file.endsWith(".fsh")
			|| file.endsWith(".gsh") || file.endsWith(".tcs") || file.endsWith(".tes") || file.endsWith(".csh");
	}

	private static ImmutableList<String> findPotentialStarts() {
		ImmutableList.Builder<String> potentialFileNames = ImmutableList.builder();

        for (ProgramArrayId programArrayId : ProgramArrayId.VALUES) {
			for (int i = 0; i < programArrayId.getNumPrograms(); i++) {
				String name = programArrayId.getSourcePrefix();
				String suffix = "";

				if (i > 0) {
					suffix = Integer.toString(i);
				}

				addComputeStarts(potentialFileNames, name + suffix);
			}
		}

        for (ProgramId programId : ProgramId.VALUES) {
			if (programId == ProgramId.Final || programId == ProgramId.Shadow) {
				addComputeStarts(potentialFileNames, programId.getSourceName());
			} else {
				addStarts(potentialFileNames, programId.getSourceName());
			}
		}

		return potentialFileNames.build();
	}

	private static void addStarts(ImmutableList.Builder<String> potentialFileNames, String baseName) {
		potentialFileNames.add(baseName + ".vsh");
		potentialFileNames.add(baseName + ".tcs");
		potentialFileNames.add(baseName + ".tes");
		potentialFileNames.add(baseName + ".gsh");
		potentialFileNames.add(baseName + ".fsh");
	}

	private static void addComputeStarts(ImmutableList.Builder<String> potentialFileNames, String baseName) {
		addStarts(potentialFileNames, baseName);

		for (int j = 0; j < 27; j++) {
			String suffix2;

			if (j == 0) {
				suffix2 = "";
			} else {
				char letter = (char) ('a' + j - 1);
				suffix2 = "_" + letter;
			}

			potentialFileNames.add(baseName + suffix2 + ".csh");
		}
	}
}
