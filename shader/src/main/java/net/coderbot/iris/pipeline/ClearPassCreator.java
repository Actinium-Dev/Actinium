package net.coderbot.iris.pipeline;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import org.joml.Vector2i;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

public class ClearPassCreator {
	public static ImmutableList<ClearPass> createClearPasses(RenderTargets renderTargets, boolean fullClear,
															 PackRenderTargetDirectives renderTargetDirectives) {
		final int maxDrawBuffers = GLSMQueries.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
        Map<Vector2i, Map<ClearPassInformation, IntList>> clearByColor = new Object2ObjectOpenHashMap<>();

        for (var iterator = FastutilIterators.fastIterator(renderTargetDirectives.getRenderTargetSettings()); iterator.hasNext(); ) {
            var entry = iterator.next();
            final int buffer = entry.getIntKey();
            PackRenderTargetDirectives.RenderTargetSettings settings = entry.getValue();

			RenderTarget target = renderTargets.get(buffer);
			if (target != null && (fullClear || settings.shouldClear())) {
				Vector4f clearColor = settings.getClearColor(buffer);
                clearByColor.computeIfAbsent(new Vector2i(target.getWidth(), target.getHeight()), size -> new Object2ObjectOpenHashMap<>()).computeIfAbsent(new ClearPassInformation(clearColor, target.getWidth(), target.getHeight()), color -> new IntArrayList()).add(buffer);
			}
        }

        List<ClearPass> clearPasses = new ObjectArrayList<>();

		clearByColor.forEach((passSize, vector4fIntListMap) -> {
			vector4fIntListMap.forEach((clearInfo, buffers) -> {
				int startIndex = 0;

				while (startIndex < buffers.size()) {
					int[] clearBuffers = new int[Math.min(buffers.size() - startIndex, maxDrawBuffers)];

					for (int i = 0; i < clearBuffers.length; i++) {
						clearBuffers[i] = buffers.getInt(startIndex);
						startIndex++;
					}

					int[] types = clearTypes(clearBuffers, renderTargets::get);
					clearPasses.add(new ClearPass(clearInfo.getColor(), clearInfo::getWidth, clearInfo::getHeight,
						renderTargets.createClearFramebuffer(true, clearBuffers), types));
					clearPasses.add(new ClearPass(clearInfo.getColor(), clearInfo::getWidth, clearInfo::getHeight,
						renderTargets.createClearFramebuffer(false, clearBuffers), types));
				}
			});
		});

		return ImmutableList.copyOf(clearPasses);
	}

	public static ImmutableList<ClearPass> createShadowClearPasses(ShadowRenderTargets renderTargets, boolean fullClear,
																   PackShadowDirectives renderTargetDirectives) {
		final int maxDrawBuffers = GLSMQueries.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
        Map<Vector4f, IntList> clearByColor = new Object2ObjectOpenHashMap<>();

		for (int i = 0; i < Math.min(renderTargetDirectives.getColorSamplingSettings().size(), renderTargets.getNumColorTextures()); i++) {
			PackShadowDirectives.SamplingSettings settings = renderTargetDirectives.getColorSamplingSettings().get(i);

			if (fullClear || settings.getClear()) {
				Vector4f clearColor = settings.getClearColor();
				clearByColor.computeIfAbsent(clearColor, color -> new IntArrayList()).add(i);
			}
		}

        List<ClearPass> clearPasses = new ObjectArrayList<>();

		clearByColor.forEach((clearColor, buffers) -> {
			int startIndex = 0;

			while (startIndex < buffers.size()) {
				int[] clearBuffers = new int[Math.min(buffers.size() - startIndex, maxDrawBuffers)];

				for (int i = 0; i < clearBuffers.length; i++) {
					clearBuffers[i] = buffers.getInt(startIndex);
					startIndex++;
				}

				int[] types = clearTypes(clearBuffers, renderTargets::getOrCreate);
				clearPasses.add(new ClearPass(clearColor, renderTargets::getResolution, renderTargets::getResolution,
					renderTargets.createFramebufferWritingToAlt(clearBuffers), types));

				clearPasses.add(new ClearPass(clearColor, renderTargets::getResolution, renderTargets::getResolution,
					renderTargets.createFramebufferWritingToMain(clearBuffers), types));
			}
		});

		return ImmutableList.copyOf(clearPasses);
	}

	private static int[] clearTypes(int[] buffers, IntFunction<RenderTarget> targets) {
		int[] types = null;
		for (int slot = 0; slot < buffers.length; slot++) {
			int type = targets.apply(buffers[slot]).getInternalFormat().getClearType();
			if (type == GL11.GL_FLOAT) continue;
			if (types == null) {
				types = new int[buffers.length];
				Arrays.fill(types, GL11.GL_FLOAT);
			}
			types[slot] = type;
		}
		return types;
	}
}
