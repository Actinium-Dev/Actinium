package com.dhj.actinium.render.model;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Identifies vanilla models whose render path repeats the renderer's angle calculation. */
public final class VanillaModelAnimationTargets {
    /** Exact runtime classes, including vanilla subclasses which inherit their render method. */
    public static final List<String> CLASSES = List.of(
        "ModelArmorStand", "ModelArmorStandArmor", "ModelBat", "ModelBiped", "ModelBlaze",
        "ModelBook", "ModelChicken", "ModelCow", "ModelCreeper", "ModelEnderMite", "ModelEnderman",
        "ModelGhast", "ModelGuardian", "ModelHumanoidHead", "ModelIllager", "ModelIronGolem",
        "ModelLeashKnot", "ModelLlama", "ModelOcelot", "ModelPig",
        "ModelPlayer", "ModelPolarBear", "ModelQuadruped", "ModelRabbit", "ModelSheep1", "ModelSheep2",
        "ModelShulkerBullet", "ModelSilverfish", "ModelSkeleton", "ModelSkeletonHead",
        "ModelSnowMan", "ModelSpider", "ModelSquid", "ModelVex", "ModelVillager", "ModelWitch",
        "ModelWither", "ModelWolf", "ModelZombie", "ModelZombieVillager"
    ).stream().map(name -> "net.minecraft.client.model." + name).toList();

    private static final Set<String> NAMES = CLASSES.stream().collect(Collectors.toUnmodifiableSet());

    private VanillaModelAnimationTargets() {
    }

    /** Excludes addon subclasses whose animation methods may have independent side effects. */
    public static boolean contains(String name) {
        return NAMES.contains(name);
    }
}
