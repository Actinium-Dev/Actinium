package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DisplayColorUniformsTest {
    @Test
    void existingPackUniformFollowsAppliedDisplayChanges() {
        var saved = IrisVideoSettings.colorSpace;
        try {
            var builder = new CustomUniformFixedInputUniformsHolder.Builder();
            IrisExclusiveUniforms.addDisplayUniforms(builder);
            var uniforms = builder.build();
            var current = uniforms.getUniform("currentColorSpace");
            var value = new FunctionReturn();
            for (var space : DisplayColorSpace.values()) {
                IrisVideoSettings.colorSpace = space;
                uniforms.updateAll();
                current.writeTo(value);
                assertEquals(space, DisplayColorSpace.values()[value.intReturn]);
            }
        } finally {
            IrisVideoSettings.colorSpace = saved;
        }
    }
}
