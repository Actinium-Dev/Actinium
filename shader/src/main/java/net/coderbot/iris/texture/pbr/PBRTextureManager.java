package net.coderbot.iris.texture.pbr;

import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputs;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.rendertarget.NativeImageBackedSingleColorTexture;
import net.coderbot.iris.texture.pbr.loader.PBRTextureLoader;
import net.coderbot.iris.texture.pbr.loader.PBRTextureLoader.PBRTextureConsumer;
import net.coderbot.iris.texture.pbr.loader.PBRTextureLoaderRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.opengl.GL11;

public class PBRTextureManager {
	public static final PBRTextureManager INSTANCE = new PBRTextureManager();

	private static final MultiListenerNotifier normalTextureChangeListener = new MultiListenerNotifier();
	private static final MultiListenerNotifier specularTextureChangeListener = new MultiListenerNotifier();

	static {
		StateUpdateNotifiers.normalTextureChangeNotifier = normalTextureChangeListener;
		StateUpdateNotifiers.specularTextureChangeNotifier = specularTextureChangeListener;
	}

	private final Int2ObjectMap<PBRTextureHolder> holders = new Int2ObjectOpenHashMap<>();
	private int holderChanges;
	private final IntSet loadingIds = new IntOpenHashSet();

	private NativeImageBackedSingleColorTexture defaultNormalTexture;
	private NativeImageBackedSingleColorTexture defaultSpecularTexture;
	private final PBRTextureHolder defaultHolder = new PBRTextureHolder() {
		@Override
		public @NotNull AbstractTexture getNormalTexture() {
			return defaultNormalTexture;
		}

		@Override
		public @NotNull AbstractTexture getSpecularTexture() {
			return defaultSpecularTexture;
		}
	};

	private PBRTextureManager() {
	}

	public void init() {
		defaultNormalTexture = new NativeImageBackedSingleColorTexture(PBRType.NORMAL.getDefaultValue());
		defaultSpecularTexture = new NativeImageBackedSingleColorTexture(PBRType.SPECULAR.getDefaultValue());
	}

	public PBRTextureHolder getHolder(int id) {
		PBRTextureHolder holder = holders.get(id);
		if (holder == null) {
			return defaultHolder;
		}
		return holder;
	}

	/** Whether the texture has PBR maps loaded for it, rather than the default holder. */
	public boolean hasLoadedPbrTextures(int id) {
		return getHolder(id) != defaultHolder;
	}

	public PBRTextureHolder getOrLoadHolder(int id) {
		PBRTextureHolder holder = holders.get(id);
		if (holder != null) {
			return holder;
		}
		if (!loadingIds.add(id)) {
			return defaultHolder;
		}
		try {
			holder = loadHolder(id);
			holders.put(id, holder);
			holderChanges++;
			ModelDrawInputs.invalidateCurrent();
			return holder;
		} finally {
			loadingIds.remove(id);
		}
	}

	/** Counts every holder load and removal, so caches derived from PBR maps can drop stale copies. */
	public int holderChanges() {
		return holderChanges;
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private PBRTextureHolder loadHolder(int id) {
		AbstractTexture texture = TextureTracker.INSTANCE.getTexture(id);
		if (texture != null) {
			Class<? extends AbstractTexture> clazz = texture.getClass();
			PBRTextureLoader loader = PBRTextureLoaderRegistry.INSTANCE.getLoader(clazz);
			if (loader != null) {
				int previousTextureBinding = GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
				PBRTextureConsumerImpl consumer = new PBRTextureConsumerImpl();
				try {
					loader.load(texture, Minecraft.getMinecraft().getResourceManager(), consumer);
					return consumer.toHolder();
				} catch (Exception e) {
					Iris.logger.error("Failed to load PBR textures for texture " + id, e);
					closeHolder(consumer.toHolder());
				} finally {
					GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTextureBinding);
				}
			}
		}
		return defaultHolder;
	}

	public void onDeleteTexture(int id) {
		PBRTextureHolder holder = holders.remove(id);
		if (holder != null) {
			holderChanges++;
			ModelDrawInputs.invalidateCurrent();
			closeHolder(holder);
		}
	}

	public void clear() {
		if (holders.isEmpty()) {
			return;
		}
		// Deleting a PBR map can synchronously call onDeleteTexture for its own ID.
		PBRTextureHolder[] cachedHolders = holders.values().toArray(new PBRTextureHolder[0]);
		holders.clear();
		holderChanges++;
		ModelDrawInputs.invalidateCurrent();
		for (PBRTextureHolder holder : cachedHolders) {
			if (holder != defaultHolder) {
				closeHolder(holder);
			}
		}
	}

	public void close() {
		clear();
	}

	private void closeHolder(PBRTextureHolder holder) {
		AbstractTexture normalTexture = holder.getNormalTexture();
		AbstractTexture specularTexture = holder.getSpecularTexture();
		if (normalTexture != defaultNormalTexture) {
			closeTexture(normalTexture);
		}
		if (specularTexture != defaultSpecularTexture) {
			closeTexture(specularTexture);
		}
	}

	private static void closeTexture(AbstractTexture texture) {
		if (texture instanceof PBRAtlasTexture atlasTexture) {
			try {
				atlasTexture.close();
			} catch (RuntimeException e) {
				Iris.logger.error("Failed to close PBR atlas {}", atlasTexture.getAtlasId(), e);
			}
		}
		texture.deleteGlTexture();
	}

	public static void notifyPBRTexturesChanged() {
		normalTextureChangeListener.run();
		specularTextureChangeListener.run();
	}

	private class PBRTextureConsumerImpl implements PBRTextureConsumer {
		private AbstractTexture normalTexture = defaultNormalTexture;
		private AbstractTexture specularTexture = defaultSpecularTexture;
		private boolean changed;

		@Override
		public void acceptNormalTexture(@NotNull AbstractTexture texture) {
			normalTexture = texture;
			changed = true;
		}

		@Override
		public void acceptSpecularTexture(@NotNull AbstractTexture texture) {
			specularTexture = texture;
			changed = true;
		}

		public PBRTextureHolder toHolder() {
			if (changed) {
				return new PBRTextureHolderImpl(normalTexture, specularTexture);
			} else {
				return defaultHolder;
			}
		}
	}

	private static class PBRTextureHolderImpl implements PBRTextureHolder {
		private final AbstractTexture normalTexture;
		private final AbstractTexture specularTexture;

		public PBRTextureHolderImpl(AbstractTexture normalTexture, AbstractTexture specularTexture) {
			this.normalTexture = normalTexture;
			this.specularTexture = specularTexture;
		}

		@Override
		public @NotNull AbstractTexture getNormalTexture() {
			return normalTexture;
		}

		@Override
		public @NotNull AbstractTexture getSpecularTexture() {
			return specularTexture;
		}
	}
}
