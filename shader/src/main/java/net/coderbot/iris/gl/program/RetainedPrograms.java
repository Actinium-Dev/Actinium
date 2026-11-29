package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;

/**
 * Linked programs kept from destroyed pipelines. Turning shaders off and on, reloading an unchanged pack, or
 * travelling between two dimensions rebuilds programs from identical sources; taking them from here skips compile and
 * link.
 */
public final class RetainedPrograms {
	record Sources(@Nullable String vertex, @Nullable String geometry, @Nullable String tessControl,
				   @Nullable String tessEval, @Nullable String fragment, @Nullable String compute) {}

    private static Object2ObjectMap<Sources, IntArrayFIFOQueue> recent = new Object2ObjectOpenHashMap<>();
    private static Object2ObjectMap<Sources, IntArrayFIFOQueue> older = new Object2ObjectOpenHashMap<>();
	private static String configuration;

	private RetainedPrograms() {}

	public static void useConfiguration(@Nullable String settings) {
		if (settings == null || !settings.equals(configuration)) {
			afterPipelineBuilt();
			afterPipelineBuilt();
		}
		configuration = settings;
	}

	static void retain(Sources sources, int program) {
        recent.computeIfAbsent(sources, key -> new IntArrayFIFOQueue()).enqueue(program);
	}

	static int take(Sources sources) {
		final int program = take(recent, sources);
		return program != 0 ? program : take(older, sources);
	}

    private static int take(Object2ObjectMap<Sources, IntArrayFIFOQueue> pool, Sources sources) {
		if (pool.isEmpty()) return 0;
        final IntArrayFIFOQueue programs = pool.get(sources);
		if (programs == null) return 0;
        final int program = programs.dequeueInt();
		if (programs.isEmpty()) pool.remove(sources);
		return program;
	}

	public static void afterPipelineBuilt() {
        Iterator<IntArrayFIFOQueue> iterator = older.values().iterator();
        while (iterator.hasNext()) {
            IntArrayFIFOQueue programs = iterator.next();
            while (!programs.isEmpty()) {
                GLSMPrograms.glDeleteProgram(programs.firstInt());
                programs.dequeueInt();
			}
            iterator.remove();
		}
		older = recent;
        recent = new Object2ObjectOpenHashMap<>();
	}
}
