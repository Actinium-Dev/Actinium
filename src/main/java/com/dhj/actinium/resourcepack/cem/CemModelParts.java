package com.dhj.actinium.resourcepack.cem;

import net.minecraft.client.model.ModelArmorStand;
import net.minecraft.client.model.ModelBanner;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBat;
import net.minecraft.client.model.ModelBed;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelBlaze;
import net.minecraft.client.model.ModelBoat;
import net.minecraft.client.model.ModelBook;
import net.minecraft.client.model.ModelChest;
import net.minecraft.client.model.ModelChicken;
import net.minecraft.client.model.ModelCreeper;
import net.minecraft.client.model.ModelDragon;
import net.minecraft.client.model.ModelDragonHead;
import net.minecraft.client.model.ModelEnderCrystal;
import net.minecraft.client.model.ModelEnderMite;
import net.minecraft.client.model.ModelEvokerFangs;
import net.minecraft.client.model.ModelGhast;
import net.minecraft.client.model.ModelGuardian;
import net.minecraft.client.model.ModelHorse;
import net.minecraft.client.model.ModelHumanoidHead;
import net.minecraft.client.model.ModelIllager;
import net.minecraft.client.model.ModelIronGolem;
import net.minecraft.client.model.ModelLeashKnot;
import net.minecraft.client.model.ModelMagmaCube;
import net.minecraft.client.model.ModelMinecart;
import net.minecraft.client.model.ModelOcelot;
import net.minecraft.client.model.ModelParrot;
import net.minecraft.client.model.ModelQuadruped;
import net.minecraft.client.model.ModelRabbit;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelShulker;
import net.minecraft.client.model.ModelShulkerBullet;
import net.minecraft.client.model.ModelSign;
import net.minecraft.client.model.ModelSilverfish;
import net.minecraft.client.model.ModelSkeletonHead;
import net.minecraft.client.model.ModelSlime;
import net.minecraft.client.model.ModelSnowMan;
import net.minecraft.client.model.ModelSpider;
import net.minecraft.client.model.ModelSquid;
import net.minecraft.client.model.ModelVex;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelWitch;
import net.minecraft.client.model.ModelWither;
import net.minecraft.client.model.ModelWolf;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Maps G5 part names to the 1.12.2 model fields through statically checked access. */
public final class CemModelParts {
    private CemModelParts() {}

    static Set<ModelRenderer> retained(ModelBase model) {
        Set<ModelRenderer> retained = Collections.newSetFromMap(new IdentityHashMap<>());
        retained.addAll(of(model).values());
        if (model instanceof ModelWitch witch) {
            retained.remove(witch.witchHat);
        } else if (model instanceof ModelHumanoidHead head) {
            retained.remove(head.head);
        }
        return retained;
    }

    public static Map<String, ModelRenderer> of(ModelBase model) {
        Map<String, ModelRenderer> parts = new LinkedHashMap<>();
        switch (model) {
            case ModelArmorStand value -> {
                parts.put("head", value.bipedHead);
                parts.put("headwear", value.bipedHeadwear);
                parts.put("body", value.bipedBody);
                parts.put("left_arm", value.bipedLeftArm);
                parts.put("right_arm", value.bipedRightArm);
                parts.put("left_leg", value.bipedLeftLeg);
                parts.put("right_leg", value.bipedRightLeg);
                parts.put("right", value.standRightSide);
                parts.put("left", value.standLeftSide);
                parts.put("waist", value.standWaist);
                parts.put("base", value.standBase);
            }
            case ModelVex value -> {
                parts.put("head", value.bipedHead);
                parts.put("headwear", value.bipedHeadwear);
                parts.put("body", value.bipedBody);
                parts.put("left_arm", value.bipedLeftArm);
                parts.put("right_arm", value.bipedRightArm);
                parts.put("left_leg", value.bipedLeftLeg);
                parts.put("right_leg", value.bipedRightLeg);
                parts.put("left_wing", value.leftWing);
                parts.put("right_wing", value.rightWing);
            }
            case ModelWitch value -> {
                parts.put("head", value.villagerHead);
                parts.put("body", value.villagerBody);
                parts.put("arms", value.villagerArms);
                parts.put("left_leg", value.leftVillagerLeg);
                parts.put("right_leg", value.rightVillagerLeg);
                parts.put("nose", value.villagerNose);
                parts.put("mole", value.mole);
                parts.put("hat", value.witchHat);
            }
            case ModelHumanoidHead value -> {
                parts.put("head", value.skeletonHead);
                parts.put("head2", value.head);
            }
            case ModelBanner value -> {
                parts.put("slate", value.bannerSlate);
                parts.put("stand", value.bannerStand);
                parts.put("top", value.bannerTop);
            }
            case ModelBat value -> {
                parts.put("head", value.batHead);
                parts.put("body", value.batBody);
                parts.put("right_wing", value.batRightWing);
                parts.put("left_wing", value.batLeftWing);
                parts.put("outer_right_wing", value.batOuterRightWing);
                parts.put("outer_left_wing", value.batOuterLeftWing);
            }
            case ModelBed value -> {
                parts.put("head", value.headPiece);
                parts.put("foot", value.footPiece);
                parts.put("leg1", value.legs[0]);
                parts.put("leg2", value.legs[1]);
                parts.put("leg3", value.legs[2]);
                parts.put("leg4", value.legs[3]);
            }
            case ModelBiped value -> {
                parts.put("head", value.bipedHead);
                parts.put("headwear", value.bipedHeadwear);
                parts.put("body", value.bipedBody);
                parts.put("left_arm", value.bipedLeftArm);
                parts.put("right_arm", value.bipedRightArm);
                parts.put("left_leg", value.bipedLeftLeg);
                parts.put("right_leg", value.bipedRightLeg);
            }
            case ModelBlaze value -> {
                parts.put("head", value.blazeHead);
                parts.put("stick1", value.blazeSticks[0]);
                parts.put("stick2", value.blazeSticks[1]);
                parts.put("stick3", value.blazeSticks[2]);
                parts.put("stick4", value.blazeSticks[3]);
                parts.put("stick5", value.blazeSticks[4]);
                parts.put("stick6", value.blazeSticks[5]);
                parts.put("stick7", value.blazeSticks[6]);
                parts.put("stick8", value.blazeSticks[7]);
                parts.put("stick9", value.blazeSticks[8]);
                parts.put("stick10", value.blazeSticks[9]);
                parts.put("stick11", value.blazeSticks[10]);
                parts.put("stick12", value.blazeSticks[11]);
            }
            case ModelBoat value -> {
                parts.put("bottom", value.boatSides[0]);
                parts.put("back", value.boatSides[1]);
                parts.put("front", value.boatSides[2]);
                parts.put("right", value.boatSides[3]);
                parts.put("left", value.boatSides[4]);
                parts.put("paddle_left", value.paddles[0]);
                parts.put("paddle_right", value.paddles[1]);
                parts.put("bottom_no_water", value.noWater);
            }
            case ModelBook value -> {
                parts.put("cover_right", value.coverRight);
                parts.put("cover_left", value.coverLeft);
                parts.put("pages_right", value.pagesRight);
                parts.put("pages_left", value.pagesLeft);
                parts.put("flipping_page_right", value.flippingPageRight);
                parts.put("flipping_page_left", value.flippingPageLeft);
                parts.put("book_spine", value.bookSpine);
            }
            case ModelChest value -> {
                parts.put("lid", value.chestLid);
                parts.put("base", value.chestBelow);
                parts.put("knob", value.chestKnob);
            }
            case ModelChicken value -> {
                parts.put("head", value.head);
                parts.put("body", value.body);
                parts.put("right_leg", value.rightLeg);
                parts.put("left_leg", value.leftLeg);
                parts.put("right_wing", value.rightWing);
                parts.put("left_wing", value.leftWing);
                parts.put("bill", value.bill);
                parts.put("chin", value.chin);
            }
            case ModelCreeper value -> {
                parts.put("head", value.head);
                parts.put("armor", value.creeperArmor);
                parts.put("body", value.body);
                parts.put("leg1", value.leg1);
                parts.put("leg2", value.leg2);
                parts.put("leg3", value.leg3);
                parts.put("leg4", value.leg4);
            }
            case ModelDragon value -> {
                parts.put("head", value.head);
                parts.put("spine", value.spine);
                parts.put("jaw", value.jaw);
                parts.put("body", value.body);
                parts.put("rear_leg", value.rearLeg);
                parts.put("front_leg", value.frontLeg);
                parts.put("rear_leg_tip", value.rearLegTip);
                parts.put("front_leg_tip", value.frontLegTip);
                parts.put("rear_foot", value.rearFoot);
                parts.put("front_foot", value.frontFoot);
                parts.put("wing", value.wing);
                parts.put("wing_tip", value.wingTip);
            }
            case ModelEnderCrystal value -> {
                parts.put("cube", value.cube);
                parts.put("glass", value.glass);
                parts.put("base", value.base);
            }
            case ModelEnderMite value -> {
                parts.put("body1", value.bodyParts[0]);
                parts.put("body2", value.bodyParts[1]);
                parts.put("body3", value.bodyParts[2]);
                parts.put("body4", value.bodyParts[3]);
            }
            case ModelEvokerFangs value -> {
                parts.put("base", value.base);
                parts.put("upper_jaw", value.upperJaw);
                parts.put("lower_jaw", value.lowerJaw);
            }
            case ModelGhast value -> {
                parts.put("body", value.body);
                parts.put("tentacle1", value.tentacles[0]);
                parts.put("tentacle2", value.tentacles[1]);
                parts.put("tentacle3", value.tentacles[2]);
                parts.put("tentacle4", value.tentacles[3]);
                parts.put("tentacle5", value.tentacles[4]);
                parts.put("tentacle6", value.tentacles[5]);
                parts.put("tentacle7", value.tentacles[6]);
                parts.put("tentacle8", value.tentacles[7]);
                parts.put("tentacle9", value.tentacles[8]);
            }
            case ModelGuardian value -> {
                parts.put("body", value.guardianBody);
                parts.put("eye", value.guardianEye);
                parts.put("spine1", value.guardianSpines[0]);
                parts.put("spine2", value.guardianSpines[1]);
                parts.put("spine3", value.guardianSpines[2]);
                parts.put("spine4", value.guardianSpines[3]);
                parts.put("spine5", value.guardianSpines[4]);
                parts.put("spine6", value.guardianSpines[5]);
                parts.put("spine7", value.guardianSpines[6]);
                parts.put("spine8", value.guardianSpines[7]);
                parts.put("spine9", value.guardianSpines[8]);
                parts.put("spine10", value.guardianSpines[9]);
                parts.put("spine11", value.guardianSpines[10]);
                parts.put("spine12", value.guardianSpines[11]);
                parts.put("tail1", value.guardianTail[0]);
                parts.put("tail2", value.guardianTail[1]);
                parts.put("tail3", value.guardianTail[2]);
            }
            case ModelDragonHead value -> {
                parts.put("head", value.head);
                parts.put("jaw", value.jaw);
            }
            case ModelSkeletonHead value -> {
                parts.put("head", value.skeletonHead);
            }
            case ModelHorse value -> {
                parts.put("head", value.head);
                parts.put("upper_mouth", value.upperMouth);
                parts.put("lower_mouth", value.lowerMouth);
                parts.put("horse_left_ear", value.horseLeftEar);
                parts.put("horse_right_ear", value.horseRightEar);
                parts.put("mule_left_ear", value.muleLeftEar);
                parts.put("mule_right_ear", value.muleRightEar);
                parts.put("neck", value.neck);
                parts.put("horse_face_ropes", value.horseFaceRopes);
                parts.put("mane", value.mane);
                parts.put("body", value.body);
                parts.put("tail_base", value.tailBase);
                parts.put("tail_middle", value.tailMiddle);
                parts.put("tail_tip", value.tailTip);
                parts.put("back_left_leg", value.backLeftLeg);
                parts.put("back_left_shin", value.backLeftShin);
                parts.put("back_left_hoof", value.backLeftHoof);
                parts.put("back_right_leg", value.backRightLeg);
                parts.put("back_right_shin", value.backRightShin);
                parts.put("back_right_hoof", value.backRightHoof);
                parts.put("front_left_leg", value.frontLeftLeg);
                parts.put("front_left_shin", value.frontLeftShin);
                parts.put("front_left_hoof", value.frontLeftHoof);
                parts.put("front_right_leg", value.frontRightLeg);
                parts.put("front_right_shin", value.frontRightShin);
                parts.put("front_right_hoof", value.frontRightHoof);
                parts.put("mule_left_chest", value.muleLeftChest);
                parts.put("mule_right_chest", value.muleRightChest);
                parts.put("horse_saddle_bottom", value.horseSaddleBottom);
                parts.put("horse_saddle_front", value.horseSaddleFront);
                parts.put("horse_saddle_back", value.horseSaddleBack);
                parts.put("horse_left_saddle_rope", value.horseLeftSaddleRope);
                parts.put("horse_left_saddle_metal", value.horseLeftSaddleMetal);
                parts.put("horse_right_saddle_rope", value.horseRightSaddleRope);
                parts.put("horse_right_saddle_metal", value.horseRightSaddleMetal);
                parts.put("horse_left_face_metal", value.horseLeftFaceMetal);
                parts.put("horse_right_face_metal", value.horseRightFaceMetal);
                parts.put("horse_left_rein", value.horseLeftRein);
                parts.put("horse_right_rein", value.horseRightRein);
            }
            case ModelIllager value -> {
                parts.put("head", value.head);
                parts.put("body", value.body);
                parts.put("arms", value.arms);
                parts.put("left_leg", value.leg1);
                parts.put("right_leg", value.leg0);
                parts.put("nose", value.nose);
                parts.put("left_arm", value.leftArm);
                parts.put("right_arm", value.rightArm);
            }
            case ModelIronGolem value -> {
                parts.put("head", value.ironGolemHead);
                parts.put("body", value.ironGolemBody);
                parts.put("left_arm", value.ironGolemLeftArm);
                parts.put("right_arm", value.ironGolemRightArm);
                parts.put("left_leg", value.ironGolemLeftLeg);
                parts.put("right_leg", value.ironGolemRightLeg);
            }
            case ModelLeashKnot value -> {
                parts.put("knot", value.knotRenderer);
            }
            case ModelMagmaCube value -> {
                parts.put("core", value.core);
                parts.put("segment1", value.segments[0]);
                parts.put("segment2", value.segments[1]);
                parts.put("segment3", value.segments[2]);
                parts.put("segment4", value.segments[3]);
                parts.put("segment5", value.segments[4]);
                parts.put("segment6", value.segments[5]);
                parts.put("segment7", value.segments[6]);
                parts.put("segment8", value.segments[7]);
            }
            case ModelMinecart value -> {
                parts.put("bottom", value.sideModels[0]);
                parts.put("back", value.sideModels[1]);
                parts.put("front", value.sideModels[2]);
                parts.put("right", value.sideModels[3]);
                parts.put("left", value.sideModels[4]);
                parts.put("dirt", value.sideModels[5]);
            }
            case ModelOcelot value -> {
                parts.put("back_left_leg", value.ocelotBackLeftLeg);
                parts.put("back_right_leg", value.ocelotBackRightLeg);
                parts.put("front_left_leg", value.ocelotFrontLeftLeg);
                parts.put("front_right_leg", value.ocelotFrontRightLeg);
                parts.put("tail", value.ocelotTail);
                parts.put("tail2", value.ocelotTail2);
                parts.put("head", value.ocelotHead);
                parts.put("body", value.ocelotBody);
            }
            case ModelParrot value -> {
                parts.put("body", value.body);
                parts.put("tail", value.tail);
                parts.put("left_wing", value.wingLeft);
                parts.put("right_wing", value.wingRight);
                parts.put("head", value.head);
                parts.put("left_leg", value.legLeft);
                parts.put("right_leg", value.legRight);
            }
            case ModelQuadruped value -> {
                parts.put("head", value.head);
                parts.put("body", value.body);
                parts.put("leg1", value.leg1);
                parts.put("leg2", value.leg2);
                parts.put("leg3", value.leg3);
                parts.put("leg4", value.leg4);
            }
            case ModelRabbit value -> {
                parts.put("left_foot", value.rabbitLeftFoot);
                parts.put("right_foot", value.rabbitRightFoot);
                parts.put("left_thigh", value.rabbitLeftThigh);
                parts.put("right_thigh", value.rabbitRightThigh);
                parts.put("body", value.rabbitBody);
                parts.put("left_arm", value.rabbitLeftArm);
                parts.put("right_arm", value.rabbitRightArm);
                parts.put("head", value.rabbitHead);
                parts.put("right_ear", value.rabbitRightEar);
                parts.put("left_ear", value.rabbitLeftEar);
                parts.put("tail", value.rabbitTail);
                parts.put("nose", value.rabbitNose);
            }
            case ModelShulker value -> {
                parts.put("head", value.head);
                parts.put("base", value.base);
                parts.put("lid", value.lid);
            }
            case ModelShulkerBullet value -> {
                parts.put("bullet", value.renderer);
            }
            case ModelSign value -> {
                parts.put("board", value.signBoard);
                parts.put("stick", value.signStick);
            }
            case ModelSilverfish value -> {
                parts.put("body1", value.silverfishBodyParts[0]);
                parts.put("body2", value.silverfishBodyParts[1]);
                parts.put("body3", value.silverfishBodyParts[2]);
                parts.put("body4", value.silverfishBodyParts[3]);
                parts.put("body5", value.silverfishBodyParts[4]);
                parts.put("body6", value.silverfishBodyParts[5]);
                parts.put("body7", value.silverfishBodyParts[6]);
                parts.put("wing1", value.silverfishWings[0]);
                parts.put("wing2", value.silverfishWings[1]);
                parts.put("wing3", value.silverfishWings[2]);
            }
            case ModelSlime value -> {
                parts.put("body", value.slimeBodies);
                parts.put("left_eye", value.slimeRightEye);
                parts.put("right_eye", value.slimeLeftEye);
                parts.put("mouth", value.slimeMouth);
            }
            case ModelSnowMan value -> {
                parts.put("body", value.body);
                parts.put("body_bottom", value.bottomBody);
                parts.put("head", value.head);
                parts.put("left_hand", value.leftHand);
                parts.put("right_hand", value.rightHand);
            }
            case ModelSpider value -> {
                parts.put("head", value.spiderHead);
                parts.put("neck", value.spiderNeck);
                parts.put("body", value.spiderBody);
                parts.put("leg1", value.spiderLeg1);
                parts.put("leg2", value.spiderLeg2);
                parts.put("leg3", value.spiderLeg3);
                parts.put("leg4", value.spiderLeg4);
                parts.put("leg5", value.spiderLeg5);
                parts.put("leg6", value.spiderLeg6);
                parts.put("leg7", value.spiderLeg7);
                parts.put("leg8", value.spiderLeg8);
            }
            case ModelSquid value -> {
                parts.put("body", value.squidBody);
                parts.put("tentacle1", value.squidTentacles[0]);
                parts.put("tentacle2", value.squidTentacles[1]);
                parts.put("tentacle3", value.squidTentacles[2]);
                parts.put("tentacle4", value.squidTentacles[3]);
                parts.put("tentacle5", value.squidTentacles[4]);
                parts.put("tentacle6", value.squidTentacles[5]);
                parts.put("tentacle7", value.squidTentacles[6]);
                parts.put("tentacle8", value.squidTentacles[7]);
            }
            case ModelVillager value -> {
                parts.put("head", value.villagerHead);
                parts.put("body", value.villagerBody);
                parts.put("arms", value.villagerArms);
                parts.put("left_leg", value.leftVillagerLeg);
                parts.put("right_leg", value.rightVillagerLeg);
                parts.put("nose", value.villagerNose);
            }
            case ModelWither value -> {
                parts.put("body1", value.upperBodyParts[0]);
                parts.put("body2", value.upperBodyParts[1]);
                parts.put("body3", value.upperBodyParts[2]);
                parts.put("head1", value.heads[0]);
                parts.put("head2", value.heads[1]);
                parts.put("head3", value.heads[2]);
            }
            case ModelWolf value -> {
                parts.put("head", value.wolfHeadMain);
                parts.put("body", value.wolfBody);
                parts.put("leg1", value.wolfLeg1);
                parts.put("leg2", value.wolfLeg2);
                parts.put("leg3", value.wolfLeg3);
                parts.put("leg4", value.wolfLeg4);
                parts.put("tail", value.wolfTail);
                parts.put("mane", value.wolfMane);
            }
            default -> throw new IllegalArgumentException("Unsupported CEM model: " + model.getClass().getName());
        }
        parts.values().removeIf(value -> value == null);
        return parts;
    }
}
