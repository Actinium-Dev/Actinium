package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;

/**
 * One camera setup. Compare views by identity within the renderer that issued them.
 * The viewport is borrowed and must not be modified.
 *
 * @param id renderer-local setup sequence
 * @param viewport camera used for this search
 * @param frame frame supplied by the caller
 * @param primary whether this is the outer player terrain view
 * @param shadow whether the view selects shadow lists
 * @param portal whether the host supplied a portal camera
 */
public record TerrainView(long id, Viewport viewport, int frame, boolean primary, boolean shadow, boolean portal) {
}
