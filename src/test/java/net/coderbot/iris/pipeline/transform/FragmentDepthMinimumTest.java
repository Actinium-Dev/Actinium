package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.FragmentDepthMinimum;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FragmentDepthMinimumTest {
    private static final String SHADER = """
        #version 430 core
        layout(r32ui) uniform uimage2D depths;
        layout(location=0) out vec4 color;
        void main() {
            if (gl_FragCoord.x > 2.0)
                imageAtomicMin(depths, ivec2(gl_FragCoord.xy), floatBitsToUint(gl_FragCoord.z));
            color = vec4(1.0);
        }
        """;

    @Test
    void onlyFloatDepthStorageUsesRasterMinBlending() {
        var previous = RwImageStoreExtractor.activeCustomImages();
        try {
            var depth = new ImageInformation("depths", null, TextureType.TEXTURE_2D, PixelFormat.RED,
                InternalTextureFormat.R32F, PixelType.FLOAT, 0, 0, 1, false, true, 1, 1);
            var flags = new ImageInformation("depths", null, TextureType.TEXTURE_2D, PixelFormat.RED_INTEGER,
                InternalTextureFormat.R32UI, PixelType.UNSIGNED_INT, 0, 0, 1, false, true, 1, 1);
            for (var patch : new Patch[]{Patch.CELERITAS_TERRAIN, Patch.ATTRIBUTES}) {
                assertEquals("depths", extract(depth, patch).image());
                assertNull(extract(flags, patch));
            }
        } finally {
            RwImageStoreExtractor.setActiveCustomImages(previous);
        }
    }

    private static FragmentDepthMinimum extract(ImageInformation info, Patch patch) {
        RwImageStoreExtractor.setActiveCustomImages(Map.of(info.name(), info));
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.FRAGMENT, SHADER);
        ShaderTransformer.extractRwImageStores(stages, patch, image -> false);
        return FragmentDepthMinimum.split(stages.get(PatchShaderType.FRAGMENT));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "layout(early_fragment_tests) in;",
        "layout(std430, binding=1) buffer Values { uint bits[]; };",
        "layout(pixel_center_integer) in vec4 gl_FragCoord;"
    })
    void rejectsIncompatibleFragmentSemantics(String declaration) {
        assertNull(FragmentDepthMinimum.split(SHADER.replace("void main", declaration + "\nvoid main")));
    }

    @Test
    void rejectsDependentAtomicResultsOtherPixelsAndArbitraryFloatBits() {
        assertNull(FragmentDepthMinimum.split(SHADER.replace("imageAtomicMin", "color.r = float(imageAtomicMin")
            .replace("gl_FragCoord.z));", "gl_FragCoord.z)));")));
        assertNull(FragmentDepthMinimum.split(SHADER.replace("ivec2(gl_FragCoord.xy)", "ivec2(0)")));
        assertNull(FragmentDepthMinimum.split(SHADER.replace("gl_FragCoord.z", "-gl_FragCoord.z")));
    }
}
