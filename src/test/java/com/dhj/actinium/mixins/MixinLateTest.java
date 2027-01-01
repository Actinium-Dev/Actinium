package com.dhj.actinium.mixins;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MixinLateTest {
    @Test
    void selectsExactConfigsForLoadedMods() {
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor(modId -> false, className -> false)));

        // The lumenized config is gated on the embedded bloom class, not on a mod id:
        // it loads when the class is present even with no matching mod (GTCEu provides the
        // same class without a "lumenized" mod id), and stays off when only the mod id matches
        // but the class is absent.
        assertEquals(
            Set.of("mixins.actinium.lumenized.json"),
            Set.copyOf(MixinLate.configsFor(modId -> false, "gregtech.client.utils.BloomEffectUtil"::equals))
        );

        assertEquals(
            Set.of(),
            Set.copyOf(MixinLate.configsFor("lumenized"::equals, className -> false))
        );

        assertEquals(
            Set.of(),
            Set.copyOf(MixinLate.configsFor("betterfoliage"::equals, className -> false))
        );

        assertEquals(
            Set.of("mixins.actinium.betterfoliage.json"),
            Set.copyOf(MixinLate.configsFor(
                "betterfoliage"::equals,
                "mods.betterfoliage.client.Hooks"::equals
            ))
        );

        assertEquals(
            Set.of("mixins.actinium.rlfoliage.json"),
            Set.copyOf(MixinLate.configsFor(
                "betterfoliage"::equals,
                "betterfoliage.render.feature.RenderingHandler"::equals
            ))
        );

        assertEquals(
            Set.of("mixins.actinium.ccl.json"),
            Set.copyOf(MixinLate.configsFor("codechickenlib"::equals, className -> false))
        );

        assertEquals(
            Set.of("mixins.actinium.cofhcore.json"),
            Set.copyOf(MixinLate.configsFor("cofhcore"::equals, className -> false))
        );

        assertEquals(
            Set.of("mixins.actinium.gvclib.json"),
            Set.copyOf(MixinLate.configsFor("gvclib"::equals, className -> false))
        );

        assertEquals(
            Set.of("mixins.actinium.dsurround.json"),
            Set.copyOf(MixinLate.configsFor("dsurround"::equals, className -> false))
        );

        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("mekanism"::equals, name -> false)));
        assertEquals(
            Set.of("mixins.actinium.mekanism.json"),
            Set.copyOf(MixinLate.configsFor("mekanism"::equals, "mekanism.client.entity.ParticleLaser"::equals))
        );

        String errorMarker = "zmaster587.libVulpes.entity.fx.FxErrorBlock";
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("libvulpes"::equals, name -> false)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor(modId -> false, errorMarker::equals)));
        assertEquals(Set.of("mixins.actinium.libvulpes.json"),
            Set.copyOf(MixinLate.configsFor("libvulpes"::equals, errorMarker::equals)));

        assertEquals(
            Set.of("mixins.actinium.embers.json"),
            Set.copyOf(MixinLate.configsFor("embers"::equals, className -> false))
        );

        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("librarianlib"::equals, name -> false)));
        assertEquals(
            Set.of("mixins.actinium.librarianlib.json"),
            Set.copyOf(MixinLate.configsFor(
                "librarianlib"::equals, "com.teamwizardry.librarianlib.core.client.RenderHookHandler$blockHooks$1"::equals
            ))
        );

        assertEquals(
            Set.of("mixins.actinium.mmce.json"),
            Set.copyOf(MixinLate.configsFor("modularmachinery"::equals, className -> false))
        );

        assertEquals(
            Set.of(
                "mixins.actinium.gibbed.json",
                "mixins.actinium.ichunutil.json",
                "mixins.actinium.betterportals.json",
                "mixins.actinium.lumenized.json",
                "mixins.actinium.replaymod.json",
                "mixins.actinium.revoui.json",
                "mixins.actinium.betterfoliage.json",
                "mixins.actinium.rlfoliage.json",
                "mixins.actinium.ccl.json",
                "mixins.actinium.avaritia.json",
                "mixins.actinium.galacticraft.json",
                "mixins.actinium.galacticraft.playerapi.json",
                "mixins.actinium.voxelmap.json",
                "mixins.actinium.extrautils2.json",
                "mixins.actinium.cofhcore.json",
                "mixins.actinium.oldresearch.json",
                "mixins.actinium.botania.json",
                "mixins.actinium.hbm.json",
                "mixins.actinium.gvclib.json",
                "mixins.actinium.storagedrawers.json",
                "mixins.actinium.scannable.json",
                "mixins.actinium.littletiles.json",
                "mixins.actinium.architecturecraft.json",
                "mixins.actinium.obscuretooltips.json",
                "mixins.actinium.dragoncore.json",
                "mixins.actinium.dsurround.json",
                "mixins.actinium.mekanism.json",
                "mixins.actinium.mekceumoremachine.json",
                "mixins.actinium.loliasm.json",
                "mixins.actinium.mekeng.json",
                "mixins.actinium.libvulpes.json",
                "mixins.actinium.embers.json",
                "mixins.actinium.mmce.json",
                "mixins.actinium.thaumicaugmentation.json",
                "mixins.actinium.whimcraft.json",
                "mixins.actinium.librarianlib.json",
                "mixins.actinium.evilcraft.json"
            ),
            Set.copyOf(MixinLate.configsFor(modId -> true, className -> true))
        );
    }

    @Test
    void thaumicShaderTilesRequireTheModAndItsRenderHook() {
        String handler = "thecodex6824.thaumicaugmentation.client.event.RenderEventHandler";
        String transformer = "thecodex6824.thaumicaugmentation.core.transformer.TransformerRenderEntities";
        String core = "thecodex6824.thaumicaugmentation.core.ThaumicAugmentationCore";
        Set<String> classes = Set.of(handler, transformer, core);
        assertEquals(List.of(), MixinLate.configsFor(id -> false, classes::contains));
        for (String missing : classes) {
            assertEquals(List.of(), MixinLate.configsFor("thaumicaugmentation"::equals,
                name -> classes.contains(name) && !name.equals(missing)));
        }
        assertEquals(List.of("mixins.actinium.thaumicaugmentation.json"),
            MixinLate.configsFor("thaumicaugmentation"::equals, classes::contains));
    }

    @Test
    void chunkRecoveryRequiresLoliAsmAndItsCrashInterface() {
        String stateful = "zone.rong.loliasm.common.crashes.IStateful";
        assertEquals(List.of(), MixinLate.configsFor(id -> false, stateful::equals));
        assertEquals(List.of(), MixinLate.configsFor("loliasm"::equals, name -> false));
        assertEquals(List.of("mixins.actinium.loliasm.json"),
            MixinLate.configsFor("loliasm"::equals, stateful::equals));
    }

    @Test
    void gasIndicatorsRequireBothModsAndTheUvLightLoader() {
        Set<String> mods = Set.of("mekeng", "appliedenergistics2");
        String bus = "appeng.client.render.cablebus.CableBusModel";
        String loader = "appeng.client.render.model.UVLModelLoader";
        Set<String> api = Set.of(bus, loader);
        assertEquals(List.of(), MixinLate.configsFor("mekeng"::equals, api::contains));
        assertEquals(List.of(), MixinLate.configsFor("appliedenergistics2"::equals, api::contains));
        assertEquals(List.of(), MixinLate.configsFor(mods::contains, bus::equals));
        assertEquals(List.of(), MixinLate.configsFor(mods::contains, loader::equals));
        assertEquals(List.of("mixins.actinium.mekeng.json"), MixinLate.configsFor(mods::contains, api::contains));
    }

    @Test
    void whimCraftRequiresTheDrawableApiUsedByItsHeldItemRedirect() {
        Set<String> apis = Set.of("com.xinyihl.whimcraft.common.api.IItemDrawable", "com.xinyihl.whimcraft.api.IItemDrawable");
        List<String> config = List.of("mixins.actinium.whimcraft.json");
        assertEquals(List.of(), MixinLate.configsFor("whimcraft"::equals, name -> false));
        assertEquals(List.of(), MixinLate.configsFor(mod -> false, apis::contains));
        for (String api : apis) {
            assertEquals(config, MixinLate.configsFor("whimcraft"::equals, api::equals), api);
        }
        assertEquals(config, MixinLate.configsFor("whimcraft"::equals, apis::contains));
    }

    @Test
    void galacticraftPlayerBaseRequiresPlayerApiAndItsGalacticraftIntegration() {
        String lander = "micdoodle8.mods.galacticraft.core.entities.EntityLanderBase";
        String player = "micdoodle8.mods.galacticraft.core.entities.player.GCPlayerBaseSP";
        String api = "api.player.client.ClientPlayerBase";
        String coreConfig = "mixins.actinium.galacticraft.json";
        String playerConfig = "mixins.actinium.galacticraft.playerapi.json";

        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor(mod -> false, Set.of(lander, player, api)::contains)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("galacticraftcore"::equals, name -> false)));
        assertEquals(Set.of(coreConfig),
            Set.copyOf(MixinLate.configsFor("galacticraftcore"::equals, Set.of(lander, player)::contains)));
        assertEquals(Set.of(coreConfig),
            Set.copyOf(MixinLate.configsFor("galacticraftcore"::equals, Set.of(lander, api)::contains)));
        assertEquals(Set.of(coreConfig, playerConfig),
            Set.copyOf(MixinLate.configsFor("galacticraftcore"::equals, Set.of(lander, player, api)::contains)));
    }

    @Test
    void replayCaptureRequiresTheModAndBothRenderHooks() {
        String blend = "com.replaymod.render.blend.BlendState";
        String handler = "com.replaymod.render.hooks.EntityRendererHandler";
        Set<String> hooks = Set.of(blend, handler);
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor(id -> false, hooks::contains)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("replaymod"::equals, blend::equals)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("replaymod"::equals, handler::equals)));
        assertEquals(Set.of("mixins.actinium.replaymod.json"),
            Set.copyOf(MixinLate.configsFor("replaymod"::equals, hooks::contains)));
    }

    @Test
    void evilCraftConfigRequiresBothModsAndTheChaliceRenderer() {
        var mods = Set.of("evilcraft", "cyclopscore");
        String renderer = "org.cyclops.evilcraft.client.render.tileentity.RenderTileEntityEntangledChalice";

        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("evilcraft"::equals, renderer::equals)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor("cyclopscore"::equals, renderer::equals)));
        assertEquals(Set.of(), Set.copyOf(MixinLate.configsFor(mods::contains, name -> false)));
        assertEquals(Set.of("mixins.actinium.evilcraft.json"),
            Set.copyOf(MixinLate.configsFor(mods::contains, renderer::equals)));
    }
}
