package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Machinist;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.util.Mth;

final class CrewModel extends HierarchicalModel<Machinist> {
    private static final float EDGE = -3;

    private final ModelPart root, head, clothes, rightArm, leftArm, stand, sit, rightLeg, leftLeg;

    CrewModel(ModelPart root) {
        this.root = root;
        head = root.getChild("head");
        clothes = root.getChild("clothes");
        rightArm = clothes.getChild("right_arm");
        leftArm = clothes.getChild("left_arm");
        stand = clothes.getChild("stand");
        sit = clothes.getChild("sit");
        rightLeg = stand.getChild("right_leg");
        leftLeg = stand.getChild("left_leg");
    }

    static LayerDefinition create() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        PartDefinition head = root.addOrReplaceChild("head",
                CubeListBuilder.create().texOffs(0, 0).addBox(-4, -10, -4, 8, 10, 8), PartPose.ZERO);
        head.addOrReplaceChild("nose", CubeListBuilder.create().texOffs(24, 0).addBox(-1, -1, -6, 2, 4, 2),
                PartPose.offset(0, -2, 0));
        PartDefinition partDefinition = root.addOrReplaceChild("clothes", CubeListBuilder.create()
                .texOffs(0, 0)
                .addBox(-4, 0, -3, 8, 12, 6)
                .texOffs(28, 0)
                .addBox(-4, 0, -3, 8, 14, 6, new CubeDeformation(0.3f)), PartPose.ZERO);
        partDefinition.addOrReplaceChild("right_arm",
                CubeListBuilder.create().texOffs(0, 20).addBox(-3, -2, -2, 4, 12, 4), PartPose.offset(-5, 2, 0));
        partDefinition.addOrReplaceChild("left_arm",
                CubeListBuilder.create().texOffs(0, 20).mirror().addBox(-1, -2, -2, 4, 12, 4),
                PartPose.offset(5, 2, 0));
        PartDefinition stand = partDefinition.addOrReplaceChild("stand", CubeListBuilder.create(), PartPose.ZERO);
        stand.addOrReplaceChild("right_leg", CubeListBuilder.create().texOffs(0, 36).addBox(-2, 0, -2, 4, 12, 4),
                PartPose.offset(-2, 12, 0));
        stand.addOrReplaceChild("left_leg",
                CubeListBuilder.create().texOffs(0, 36).mirror().addBox(-2, 0, -2, 4, 12, 4),
                PartPose.offset(2, 12, 0));
        PartDefinition sit = partDefinition.addOrReplaceChild("sit", CubeListBuilder.create(), PartPose.ZERO);
        for (int side = -1; side <= 1; side += 2) {
            CubeListBuilder leg = CubeListBuilder.create()
                    .mirror(side > 0)
                    .texOffs(16, 20)
                    .addBox(-2, -2, -9, 4, 4, 10)
                    .texOffs(44, 20)
                    .addBox(-2, 2, -9, 4, 8, 4);
            sit.addOrReplaceChild(side < 0 ? "right"
                    : "left", leg, PartPose.offsetAndRotation(side * 2.05f, 12, 0, 0, -side * 0.1f, 0));
        }
        return LayerDefinition.create(mesh, 64, 64);
    }

    @Override
    public ModelPart root() {
        return root;
    }

    void show(boolean face, boolean dress) {
        head.visible = face;
        clothes.visible = dress;
    }

    @Override
    public void setupAnim(Machinist machinist, float swing, float amount, float age, float yaw, float pitch) {
        head.yRot = yaw * Mth.DEG_TO_RAD;
        head.xRot = pitch * Mth.DEG_TO_RAD;
        sit.visible = riding;
        stand.visible = !riding;
        float breath = Mth.sin(age * 0.06f) * 0.03f;
        if (riding) {
            boolean desk = machinist.outfit() == Machinist.DISPATCHER;
            rightArm.xRot = (desk ? -0.95f : -1.1f) + breath;
            leftArm.xRot = (desk ? -0.95f : -1.1f) - breath;
            rightArm.yRot = desk ? -0.45f : -0.08f;
            leftArm.yRot = desk ? 0.45f : 0.08f;
        } else {
            rightArm.xRot = Mth.cos(swing * 0.6662f + Mth.PI) * amount + breath;
            leftArm.xRot = Mth.cos(swing * 0.6662f) * amount - breath;
            rightArm.yRot = leftArm.yRot = 0;
            rightLeg.xRot = Mth.cos(swing * 0.6662f) * 1.4f * amount;
            leftLeg.xRot = Mth.cos(swing * 0.6662f + Mth.PI) * 1.4f * amount;
        }
        head.z = clothes.z = riding ? EDGE : 0;
    }
}
