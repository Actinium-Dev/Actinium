package net.coderbot.iris.apiimpl;

import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IrisApiV0Test {
    @BeforeAll
    static void initializeClient() {
        if (Launch.blackboard == null) Launch.blackboard = new HashMap<>();
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        new LanguageManager(new MetadataSerializer(), "en_us");
    }

    @Test
    void createsAUsableScreenForEachParent() {
        var api = IrisApi.getInstance();
        GuiScreen first = assertInstanceOf(ShaderPackScreen.class, api.openMainIrisScreenObj(null));
        GuiScreen nested = assertInstanceOf(ShaderPackScreen.class, api.openMainIrisScreenObj(first));
        assertNotSame(first, nested);
        assertThrows(ClassCastException.class, () -> api.openMainIrisScreenObj(new Object()));
    }
}
