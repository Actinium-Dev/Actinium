package com.dhj.actinium.compat.mekeng;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.SimpleResource;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class GasPartModelTest {
    private final Resources resources = new Resources();

    @Test
    void resolvesOnlyTheEightBareLightOverlays() {
        for (String part : List.of("export_bus", "import_bus", "storage_bus", "interface")) {
            for (String state : List.of("_on", "_has_channel", "_off", "_base", "_on_alt")) {
                ResourceLocation gas = new ResourceLocation("mekeng", "part/gas_" + part + state);
                ResourceLocation fluid = new ResourceLocation("appliedenergistics2", "part/fluid_" + part + state);
                resources.put(gas, "{\"parent\":\"" + fluid + "\"}");
                resources.put(fluid, "{\"ae2_uvl_marker\":true,\"elements\":[]}");
                boolean indicator = state.equals("_on") || state.equals("_has_channel");
                assertEquals(indicator ? fluid : gas, GasPartModel.resolve(gas, resources));
            }
        }
        assertEquals(16, resources.reads);
        ResourceLocation other = new ResourceLocation("other", "part/gas_export_bus_on");
        assertSame(other, GasPartModel.resolve(other, resources));
        assertEquals(16, resources.reads);
    }

    @Test
    void resourcePackOverridesAndReloadsAreRespected() {
        ResourceLocation gas = new ResourceLocation("mekeng:part/gas_interface_on");
        ResourceLocation fluid = new ResourceLocation("appliedenergistics2:part/fluid_interface_on");
        String parent = "\"parent\":\"" + fluid + "\"";
        resources.put(gas, "{" + parent + "}");
        assertSame(gas, GasPartModel.resolve(gas, resources));
        for (String marker : List.of("false", "null", "\"true\"", "1")) {
            resources.put(fluid, "{\"ae2_uvl_marker\":" + marker + "}");
            assertSame(gas, GasPartModel.resolve(gas, resources));
        }
        resources.put(fluid, "{\"ae2_uvl_marker\":true}");
        assertEquals(fluid, GasPartModel.resolve(gas, resources));
        for (String override : List.of("{}", "[]", "{", "{\"parent\":\"other:part/example\"}",
                "{" + parent + ",\"textures\":{}}", "{" + parent + ",\"elements\":[]}")) {
            resources.put(gas, override);
            assertSame(gas, GasPartModel.resolve(gas, resources));
        }
        resources.put(gas, "{" + parent + "}");
        assertEquals(fluid, GasPartModel.resolve(gas, resources));
    }

    private static final class Resources implements IResourceManager {
        final Map<ResourceLocation, String> models = new HashMap<>();
        int reads;

        void put(ResourceLocation id, String json) {
            models.put(new ResourceLocation(id.getNamespace(), "models/" + id.getPath() + ".json"), json);
        }

        @Override
        public IResource getResource(ResourceLocation id) throws FileNotFoundException {
            reads++;
            String json = models.get(id);
            if (json == null) throw new FileNotFoundException(id.toString());
            return new SimpleResource("test", id, new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
                    null, null);
        }

        @Override
        public Set<String> getResourceDomains() {
            return Set.of("mekeng", "appliedenergistics2");
        }

        @Override
        public List<IResource> getAllResources(ResourceLocation id) {
            throw new AssertionError("Only the selected resource pack should be read");
        }
    }
}
