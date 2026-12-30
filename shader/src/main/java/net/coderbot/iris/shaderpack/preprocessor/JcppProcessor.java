package net.coderbot.iris.shaderpack.preprocessor;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import org.anarres.cpp.Feature;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Preprocessor;
import org.anarres.cpp.StringLexerSource;
import org.anarres.cpp.Token;

import java.util.Set;
import java.util.function.Supplier;

public class JcppProcessor {
	/**
	 * Preprocesses a GLSL source identified by the content hash of the file and every file it includes.
	 *
	 * <p>{@code source} is only called on a cache miss, so a warm entry skips include expansion and the shader pack
	 * workarounds. The key also carries the maximum GLSL version, because the workarounds are selected by it and a
	 * driver change must not serve a source prepared for another driver.
	 */
	public static String glslPreprocessSource(byte[] contentHash, Supplier<String> source, Iterable<StringPair> environmentDefines) {
		return glslPreprocessSource(contentHash, source, environmentDefines, RealtimeSettings.NONE);
	}

	public static String glslPreprocessSource(byte[] contentHash, Supplier<String> source, Iterable<StringPair> environmentDefines,
											  RealtimeSettings realtime) {
		return cached("glsl", contentHash, environmentDefines, realtime,
			() -> glslPreprocessSource(source.get(), environmentDefines, realtime));
	}

	/** Voxy owns the declarations for its GLSL fragments and its JSON descriptor. */
	public static String voxyPreprocessSource(String file, byte[] contentHash, Supplier<String> source,
											  Iterable<StringPair> environmentDefines, RealtimeSettings realtime) {
		String kind = file.equals("voxy.json") ? "voxy-json" : "voxy-glsl";
		return cached(kind, contentHash, environmentDefines, realtime,
			() -> realtime.forVoxy(file, glslPreprocessSource(source.get(), environmentDefines)));
	}

	private static String cached(String kind, byte[] contentHash, Iterable<StringPair> environmentDefines,
								 RealtimeSettings realtime, Supplier<String> preprocess) {
		final ShaderDiskCache.Key cacheKey = PreprocessedSourceCache.key(kind, contentHash, environmentDefines, realtime);
		PreprocessedSourceCache.variant(cacheKey, RenderSystem.getMaxGlslVersion());

		final String cached = PreprocessedSourceCache.get(cacheKey);
		if (cached != null) {
			return cached;
		}

		final String preprocessed = preprocess.get();
		PreprocessedSourceCache.put(cacheKey, preprocessed);

		return preprocessed;
	}

	// Derived from GlShader from Canvas, licenced under LGPL
	public static String glslPreprocessSource(String source, Iterable<StringPair> environmentDefines) {
		return glslPreprocessSource(source, environmentDefines, RealtimeSettings.NONE);
	}

	public static String glslPreprocessSource(String source, Iterable<StringPair> environmentDefines, RealtimeSettings realtime) {
		if (source.contains(GlslCollectingListener.VERSION_MARKER)
				|| source.contains(GlslCollectingListener.EXTENSION_MARKER)) {
			throw new RuntimeException("Some shader author is trying to exploit internal Iris implementation details, stop!");
		}

		// Mesa requires active extension directives to precede all declarations.
		source = source.replace("#version", GlslCollectingListener.VERSION_MARKER);
		source = source.replace("#extension", GlslCollectingListener.EXTENSION_MARKER);
		source = source.replace("\u0000", "");

		final StringBuilder builder = new StringBuilder();
		GlslCollectingListener listener = new GlslCollectingListener(builder);

		@SuppressWarnings("resource")
		final Preprocessor pp = new Preprocessor();

		try {
			for (StringPair envDefine : environmentDefines) {
				pp.addMacro(envDefine.getKey(), envDefine.getValue());
			}
		} catch (LexerException e) {
			throw new RuntimeException("Unexpected LexerException processing macros", e);
		}

		pp.setListener(listener);
		pp.addInput(new StringLexerSource(source, true));
		pp.addFeature(Feature.KEEPCOMMENTS);

		final Set<String> realtimeUniforms = realtime.isEmpty() ? null : new ObjectLinkedOpenHashSet<>();

		try {
			for (;;) {
				final Token tok = pp.token();
				if (tok == null) break;
				if (tok.getType() == Token.EOF) break;
				if (realtimeUniforms != null && tok.getType() == Token.IDENTIFIER && tok.getText().startsWith(RealtimeSettings.UNIFORM_PREFIX)) {
					realtimeUniforms.add(tok.getText());
				}
				builder.append(tok.getText());
			}
		} catch (final Exception e) {
			throw new RuntimeException("GLSL source pre-processing failed", e);
		}

		builder.append("\n");

		final String declarations = realtimeUniforms == null ? "" : realtime.declarationsFor(realtimeUniforms);
		return listener.collectLines() + declarations + builder;
	}
}
