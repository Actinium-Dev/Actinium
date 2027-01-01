package net.coderbot.iris.compat.dh;

import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class DhRendererTest {
    @Test
    void onlyCloudGroupsOverrideTheCurrentStage() {
        WorldRenderingPhase previous = WorldRenderingPhase.TERRAIN_SOLID;
        assertSame(previous, IrisGenericRenderProgram.phaseForGroup(null, previous));
        assertSame(WorldRenderingPhase.CLOUDS, IrisGenericRenderProgram.phaseForGroup("clouds", previous));
        assertSame(previous, IrisGenericRenderProgram.phaseForGroup("Markers", previous));
    }

    private final IDhApiRenderProxy proxy = mock(IDhApiRenderProxy.class, withSettings().mockMaker(MockMakers.PROXY));
    private final IDhApiConfig config = mock(IDhApiConfig.class,
        withSettings().mockMaker(MockMakers.PROXY).defaultAnswer(RETURNS_DEEP_STUBS));
    private final DhRenderer renderer = new DhRenderer(proxy, config);

    DhRendererTest() {
        when(config.graphics().fog().enableDhFog().setValue(false, "Actinium")).thenReturn(true);
        when(config.graphics().ambientOcclusion().enabled().setValue(false, "Actinium")).thenReturn(true);
    }

    @Test
    void switchesBeforePassSelectionAndSerializesRapidShaderToggles() {
        var install = new CompletableFuture<DhApiResult<String>>();
        var remove = new CompletableFuture<DhApiResult<String>>();
        when(proxy.setRenderDefinitionOverrideAsync(any(), anyString())).thenReturn(install);
        when(proxy.clearRenderDefinitionOverrideAsync()).thenReturn(remove);

        renderer.update(true);
        verify(proxy).setDeferTransparentRendering(true);
        var definition = ArgumentCaptor.forClass(AbstractDhApiRenderDefinition.class);
        verify(proxy).setRenderDefinitionOverrideAsync(definition.capture(), anyString());
        var pass = new DhApiRenderParam();
        assertFalse(renderer.accepts(pass, true));
        pass.renderDefinition = definition.getValue();
        assertTrue(renderer.accepts(pass, true));
        assertSame(EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET,
            pass.renderDefinition.getTerrainVertexFormat());
        assertSame(EDhApiDepthDirection.FORWARD_Z, pass.renderDefinition.getDepthDirection());

        renderer.update(false);
        verify(proxy, never()).clearRenderDefinitionOverrideAsync();
        assertFalse(renderer.accepts(pass, false));
        install.complete(DhApiResult.createSuccess());
        renderer.update(false);
        verify(proxy).clearRenderDefinitionOverrideAsync();
        remove.complete(DhApiResult.createSuccess());
        renderer.update(false);
        verify(proxy).setDeferTransparentRendering(false);
        verify(config.graphics().fog().enableDhFog()).clearValue();
        verify(config.graphics().ambientOcclusion().enabled()).clearValue();
        pass.renderDefinition = null;
        assertTrue(renderer.accepts(pass, false));
    }

    @Test
    void failedInstallationReleasesOverridesAndAllowsRetry() {
        var install = new CompletableFuture<DhApiResult<String>>();
        when(proxy.setRenderDefinitionOverrideAsync(any(), anyString())).thenReturn(install);
        renderer.update(true);
        install.completeExceptionally(new IllegalStateException("DH rejected the switch"));
        assertThrows(IllegalStateException.class, () -> renderer.update(true));
        verify(proxy).setDeferTransparentRendering(false);
        verify(config.graphics().fog().enableDhFog()).clearValue();
        verify(config.graphics().ambientOcclusion().enabled()).clearValue();
        assertTrue(renderer.accepts(new DhApiRenderParam(), false));
        renderer.update(true);
        verify(proxy, times(2)).setRenderDefinitionOverrideAsync(any(), anyString());
    }
}
