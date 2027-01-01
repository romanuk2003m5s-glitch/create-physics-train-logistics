package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Machinist;
import com.simibubi.create.content.equipment.hats.EntityHats;
import com.simibubi.create.content.trains.schedule.hat.TrainHatInfo;
import com.simibubi.create.content.trains.schedule.hat.TrainHatInfoReloadListener;
import java.io.IOException;
import java.util.*;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.block.Blocks;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.LoggerFactory;

/**
 * A driver that looks like an animal.
 */
final class Guise {
    private static final float SEAT = 14, GROUND = 24, TALL = 23, LONG = 16, TILT = -80 * Mth.DEG_TO_RAD;

    private enum Role {
        BODY, LEG, ARM, NONE
    }

    private record Skin(ModelPart root, ModelPart coat, Map<Role, ResourceLocation> clothes, String head, float feet,
            float middle, float scale, Seat sit) {}
    private record Seat(float ty, float tz, float headY, float headZ) {}

    private static final ResourceLocation WOOL =
            ResourceLocation.withDefaultNamespace("textures/entity/sheep/sheep_fur.png");
    private static final Map<String, Skin> SKINS = new HashMap<>();
    private static final Map<Machinist, Object[]> DUMMIES = new WeakHashMap<>();

    static void forget() {
        for (Skin skin : SKINS.values()) {
            if (skin != null) {
                skin.clothes.values().forEach(Minecraft.getInstance().getTextureManager()::release);
            }
        }
        SKINS.clear();
        DUMMIES.clear();
    }

    static LivingEntity dummy(Machinist machinist) {
        CompoundTag look = machinist.look();
        if (look.isEmpty()) return null;
        Object[] d = DUMMIES.get(machinist);
        if (d == null || !d[0].equals(look)) {
            LivingEntity entity = null;
            try {
                if (EntityType.byString(look.getString("id"))
                        .map(t -> t.create(machinist.level()))
                        .orElse(null) instanceof LivingEntity x) {
                    x.load(look);
                    entity = x;
                }
            } catch (Exception error) {
                entity = null;
            }
            DUMMIES.put(machinist, d = new Object[] {look.copy(), entity});
        }
        return (LivingEntity) d[1];
    }

    static boolean render(Machinist machinist, LivingEntity entity, PoseStack pose, MultiBufferSource buffers,
            int light, float age, float yaw, float pitch) {
        if (!(Minecraft.getInstance()
                .getEntityRenderDispatcher()
                .getRenderer(entity) instanceof LivingEntityRenderer<?, ?> r)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        ResourceLocation fur = ((LivingEntityRenderer<LivingEntity, ?>) r).getTextureLocation(entity);
        Skin s = skin(entity, fur, machinist.outfit());
        if (s == null) return false;
        ModelPart root = s.root;
        pose.pushPose();
        pose.translate(0, (machinist.isPassenger() ? SEAT : GROUND) / 16, 0);
        Seat sit = machinist.isPassenger() ? s.sit : null;
        if (sit != null) {
            pose.translate(0, sit.ty / 16, sit.tz / 16);
            pose.mulPose(Axis.XP.rotation(TILT));
        } else {
            pose.scale(s.scale, s.scale, s.scale);
            pose.translate(0, -s.feet / 16, -s.middle / 16);
        }
        rest(root, s.head, sit, age, yaw, pitch);
        root.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(fur)), light, OverlayTexture.NO_OVERLAY);
        if (s.coat != null && entity instanceof Sheep sheep) {
            rest(s.coat, s.head, sit, age, yaw, pitch);
            for (var p : children(s.coat).entrySet()) p.getValue().visible = p.getKey().equals(s.head);
            s.coat.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(WOOL)), light,
                    OverlayTexture.NO_OVERLAY, Sheep.getColor(sheep.getColor()));
        }

        for (var layer : s.clothes.entrySet()) {
            ModelPart modelPart = layer.getKey() == Role.BODY && s.coat != null ? s.coat : root;
            rest(modelPart, s.head, sit, age, yaw, pitch);
            for (var p : children(modelPart).entrySet()) {
                p.getValue().visible = role(p.getKey()) == layer.getKey();
                if (p.getValue().visible) grow(p.getValue(), layer.getKey() == Role.BODY ? 1.05f : 1.1f);
            }
            modelPart.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(layer.getValue())), light,
                    OverlayTexture.NO_OVERLAY);
        }
        rest(root, s.head, sit, age, yaw, pitch);
        hat(machinist, entity, root, s.head, pose, buffers, light);
        pose.popPose();
        return true;
    }

    private static void rest(ModelPart root, String name, Seat sit, float age, float yaw, float pitch) {
        root.getAllParts().forEach(ModelPart::resetPose);
        for (ModelPart modelPart : children(root).values()) modelPart.visible = true;
        if (!root.hasChild(name)) return;
        ModelPart head = root.getChild(name);
        float nod = pitch * Mth.DEG_TO_RAD + Mth.sin(age * 0.06f) * 0.03f;
        if (sit == null) {
            head.xRot += nod;
            head.yRot += yaw * Mth.DEG_TO_RAD;
            return;
        }
        head.y += sit.headY;
        head.z += sit.headZ;
        head.xRot = nod - TILT;
        head.zRot = yaw * Mth.DEG_TO_RAD;
        for (var p : children(root).entrySet()) {
            if (p.getKey().contains("front_leg")) {
                p.getValue().xRot += 0.4f;
            } else if (p.getKey().contains("hind_leg")) p.getValue().xRot -= 0.1f;
        }
    }

    private static void hat(Machinist machinist, LivingEntity entity, ModelPart root, String name, PoseStack pose,
            MultiBufferSource buffers, int light) {
        var hat = EntityHats.getHatFor(machinist);
        if (hat == null) return;
        TrainHatInfo info = TrainHatInfoReloadListener.getHatInfoFor(entity);
        List<ModelPart> way = TrainHatInfo.getAdjustedPart(info, root, name);
        if (way.isEmpty()) return;
        pose.pushPose();
        for (ModelPart modelPart : way) modelPart.translateAndRotate(pose);
        List<ModelPart.Cube> cubes = new ArrayList<>();

        ModelPart last = way.get(way.size() - 1);
        String[] inner = {null};
        last.visit(new PoseStack(), (q, path, i, cube) -> {
            if (inner[0] == null) inner[0] = path;
            if (path.equals(inner[0])) cubes.add(cube);
        });
        if (inner[0] != null) {
            for (String n : inner[0].split("/")) {
                if (!n.isEmpty()) (last = last.getChild(n)).translateAndRotate(pose);
            }
        }
        if (!cubes.isEmpty()) {
            ModelPart.Cube cube = cubes.get(Mth.clamp(info.cubeIndex(), 0, cubes.size() - 1));
            pose.translate(info.offset().x / 16, (cube.minY - cube.maxY + info.offset().y) / 16, info.offset().z / 16);
            float k = Math.max(cube.maxX - cube.minX, cube.maxZ - cube.minZ) / 8 * info.scale();
            pose.scale(k, k, k);
        }
        pose.scale(1, -1, -1);
        pose.translate(0, -2.25f / 16, 0);
        pose.mulPose(Axis.XP.rotationDegrees(-8.5f));
        CachedBuffers.partial(hat, Blocks.AIR.defaultBlockState())
                .disableDiffuse()
                .light(light)
                .renderInto(pose, buffers.getBuffer(Sheets.cutoutBlockSheet()));
        pose.popPose();
    }

    private static void grow(ModelPart modelPart, float k) {
        Box box = new Box();
        modelPart.visit(new PoseStack(), (q, path, i, c) -> {
            if (path.isEmpty()) {
                box.add(new Vector3f(c.minX, c.minY, c.minZ));
                box.add(new Vector3f(c.maxX, c.maxY, c.maxZ));
            }
        });
        modelPart.xScale = modelPart.yScale = modelPart.zScale = k;
        if (!box.any()) return;
        Vector3f vector3f = new Vector3f(box.x0 + box.x1, box.y0 + box.y1, box.z0 + box.z1)
                .mul((1 - k) / 2)
                .rotate(new Quaternionf().rotationZYX(modelPart.zRot, modelPart.yRot, modelPart.xRot));
        modelPart.x += vector3f.x;
        modelPart.y += vector3f.y;
        modelPart.z += vector3f.z;
    }

    private static final Map<ModelPart, Map<String, ModelPart>> CHILDREN = new WeakHashMap<>();

    private static Map<String, ModelPart> children(ModelPart root) {
        return CHILDREN.computeIfAbsent(root, k -> {
            Set<String> names = new LinkedHashSet<>();
            root.visit(new PoseStack(), (q, path, i, cube) -> {
                String[] w = path.split("/");
                if (w.length > 1) names.add(w[1]);
            });
            Map<String, ModelPart> r = new LinkedHashMap<>();
            for (String n : names) {
                if (n.contains("baby")) {
                    root.getChild(n).visible = false;
                } else {
                    r.put(n, root.getChild(n));
                }
            }
            root.visit(new PoseStack(), (q, path, i, cube) -> {
                String[] w = path.split("/");
                if (w.length < 3 || !w[w.length - 1].matches(".*(saddle|bridle|chest|baby).*")) return;
                ModelPart modelPart = root;
                for (int n = 1; n < w.length; n++) modelPart = modelPart.getChild(w[n]);
                modelPart.visible = false;
            });
            return r;
        });
    }

    private static Role role(String part) {
        if (part.contains("wing") || part.contains("arm") || part.contains("front_leg")) {
            return part.contains("armor") ? Role.NONE : Role.ARM;
        }
        if (part.contains("leg") || part.contains("foot")) return Role.LEG;
        return part.equals("body") || part.equals("upper_body") || part.equals("torso") ? Role.BODY : Role.NONE;
    }

    private static final class Box {
        float x0 = 1e9f, y0 = 1e9f, z0 = 1e9f, x1 = -1e9f, y1 = -1e9f, z1 = -1e9f;

        void add(Vector3f vector3f) {
            x0 = Math.min(x0, vector3f.x);
            y0 = Math.min(y0, vector3f.y);
            z0 = Math.min(z0, vector3f.z);
            x1 = Math.max(x1, vector3f.x);
            y1 = Math.max(y1, vector3f.y);
            z1 = Math.max(z1, vector3f.z);
        }

        boolean any() {
            return x1 >= x0;
        }
    }

    private static Box box(ModelPart from, String only) {
        return box(from, only, 0);
    }

    private static Box box(ModelPart from, String only, float tilt) {
        Box b = new Box();
        from.visit(new PoseStack(), (q, path, i, c) -> {
            String[] w = path.split("/");
            if (only != null && (only.equals("body") ? w.length != 2 || role(w[1]) != Role.BODY : only.equals("legs")
                    ? w.length != 2 || role(w[1]) != Role.LEG && (role(w[1]) != Role.ARM || !w[1].contains("leg"))
                    : w.length < 2 || !w[1].equals(only))) {
                return;
            }
            if (only != null && Math.min(c.maxX - c.minX, Math.min(c.maxY - c.minY, c.maxZ - c.minZ)) < 1.1f
                    && !only.contains("leg")) {
                return;
            }
            for (int k = 0; k < 8; k++) {
                Vector3f vector3f = q.pose()
                        .transformPosition(new Vector3f((k & 1) == 0 ? c.minX : c.maxX, (k & 2) == 0 ? c.minY : c.maxY,
                            (k & 4) == 0 ? c.minZ : c.maxZ).div(16))
                        .mul(16);
                b.add(vector3f.rotateX(tilt));
            }
        });
        return b;
    }

    private static Skin skin(LivingEntity entity, ResourceLocation fur, int outfit) {
        ResourceLocation type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        boolean woolly = entity instanceof Sheep sheep && !sheep.isSheared();
        String key = type + "|" + fur + "|" + outfit + woolly;
        if (SKINS.containsKey(key)) return SKINS.get(key);
        Skin s = null;
        try {
            ModelPart root = Minecraft.getInstance().getEntityModels().bakeLayer(new ModelLayerLocation(type, "main"));
            var parts = children(root);
            String head = parts.containsKey("head") ? "head" : parts.containsKey("head_parts") ? "head_parts" : "head";
            Box legs = box(root, "legs");
            if (box(root, "body").any()) {
                if (!legs.any()) legs = box(root, "body");
                Seat sit = type.getPath().matches(".*(panda|bear).*") && parts.containsKey("right_hind_leg")
                        && root.hasChild(head) ? seat(root, head) : null;
                ModelPart coat = woolly ? Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.SHEEP_FUR)
                        : null;
                Map<Role, ResourceLocation> clothes = new EnumMap<>(Role.class);
                for (Role role : new Role[] {Role.BODY, Role.LEG, Role.ARM}) {
                    clothes.put(role, role == Role.BODY && coat != null
                            ? paint(coat, size(WOOL), outfit, role, false, key)
                            : paint(root, size(fur), outfit, role, sit != null, key));
                }
                float scale = Math.min(1, Math.min(TALL / (legs.y1 - box(root, null).y0), LONG / (legs.z1 - legs.z0)));
                s = new Skin(root, coat, clothes, head, legs.y1, (legs.z0 + legs.z1) / 2, scale, sit);
            }
        } catch (Exception error) {
            LoggerFactory.getLogger("kreiat-dispatch").warn("Driver: could not dress {}: {}", type, error.toString());
        }
        SKINS.put(key, s);
        return s;
    }

    private static Seat seat(ModelPart root, String name) {
        Box b = box(root, "body", TILT);
        ModelPart modelPart = root.getChild(name);
        Vector3f pivot = new Vector3f(modelPart.x, modelPart.y, modelPart.z).rotateX(TILT);
        modelPart.x = modelPart.y = modelPart.z = modelPart.xRot = modelPart.yRot = modelPart.zRot = 0;
        Box own = box(root, name);
        modelPart.resetPose();

        Vector3f move = new Vector3f(0, b.y0 + 2 - pivot.y - own.y1,
                (b.z0 + b.z1) / 2 - 1 - pivot.z - (own.z0 + own.z1) / 2).rotateX(-TILT);
        return new Seat(-b.y1, 5 - b.z1, move.y, move.z);
    }

    private static int[] size(ResourceLocation fur) throws IOException {
        try (var in = Minecraft.getInstance().getResourceManager().open(fur);
            NativeImage nativeImage = NativeImage.read(in)) {
            return new int[] {nativeImage.getWidth(), nativeImage.getHeight()};
        }
    }

    private static ResourceLocation paint(ModelPart root, int[] size, int outfit, Role part, boolean sits, String key) {
        NativeImage img = new NativeImage(size[0], size[1], true);
        Random rnd = new Random(7);
        root.getAllParts().forEach(ModelPart::resetPose);
        Box trunk = box(root, "body");
        boolean lying = trunk.z1 - trunk.z0 > trunk.y1 - trunk.y0;
        root.visit(new PoseStack(), (q, path, i, c) -> {
            String[] w = path.split("/");
            Role role = w.length != 2 ? Role.NONE : role(w[1]);
            if (role != part) return;
            boolean wing = w[1].contains("wing");
            List<float[]> v = new ArrayList<>();
            c.compile(role == Role.BODY ? q : new PoseStack().last(), new Catch(v), 0, 0, -1);
            for (int k = 0; k + 3 < v.size(); k += 4) {
                float[] a = v.get(k), across = null, down = null;
                for (int j = 1; j < 4; j++) {
                    float[] b = v.get(k + j);
                    boolean du = Math.abs(b[3] - a[3]) > 1e-5f, dv = Math.abs(b[4] - a[4]) > 1e-5f;
                    if (du && !dv) {
                        across = b;
                    } else if (dv && !du) down = b;
                }
                if (across == null || down == null) continue;
                float u0 = Math.min(a[3], across[3]) * size[0], u1 = Math.max(a[3], across[3]) * size[0],
                        v0 = Math.min(a[4], down[4]) * size[1], v1 = Math.max(a[4], down[4]) * size[1];
                for (int y = Math.max(0, Math.round(v0)); y < Math.min(size[1], Math.round(v1)); y++) {
                    for (int x = Math.max(0, Math.round(u0)); x < Math.min(size[0], Math.round(u1)); x++) {
                        float s = ((x + 0.5f) / size[0] - a[3]) / (across[3] - a[3]),
                                t = ((y + 0.5f) / size[1] - a[4]) / (down[4] - a[4]);
                        float[] p = new float[3];
                        for (int n = 0; n < 3; n++) {
                            p[n] = (a[n] + s * (across[n] - a[n]) + t * (down[n] - a[n])) * 16;
                        }
                        boolean body = role == Role.BODY;
                        float side = body ? (p[0] - (trunk.x0 + trunk.x1) / 2) / ((trunk.x1 - trunk.x0) / 2) : 0;
                        float along = !body ? (p[1] - c.minY) / (c.maxY - c.minY) : lying
                                ? (p[2] - trunk.z0) / (trunk.z1 - trunk.z0) : (p[1] - trunk.y0) / (trunk.y1 - trunk.y0);

                        float front = lying ? a[6] : -a[7];

                        if (body && lying && !sits && a[7] < -0.5f) {
                            along = 0.52f * (p[1] - trunk.y0) / (trunk.y1 - trunk.y0);
                            front = 1;
                        }
                        float stripe = Math.abs(a[5]) > 0.5f ? lying ? p[1] : p[2] : p[0];
                        int color = outfit == Machinist.DISPATCHER ? suit(role, along, side, front, wing)
                                : work(role, along, side, front, stripe, trunk.x1 - trunk.x0, wing);
                        if (color != 0) img.setPixelRGBA(x, y, noise(color, rnd));
                    }
                }
            }
        });
        ResourceLocation at = KreiatDispatch.id("guise/" + Integer.toHexString(key.hashCode()) + "_"
                + part.name().toLowerCase(Locale.ROOT));
        Minecraft.getInstance().getTextureManager().register(at, new DynamicTexture(img));
        return at;
    }

    private static final int SHIRT = 0x8FA3B0, STRIPE = 0x6F8596, DENIM = 0x2F4A6B, DARK = 0x21354D, SEAM = 0xB98A3C,
            BRASS = 0xE0B24A, RED = 0xA8322A, GLOVE = 0x6B4A2E, BOOT = 0x26221F;
    private static final int SUIT = 0x34363F, LAPEL = 0x23252C, WHITE = 0xE9E6DD, TIE = 0x8E2430, SHOE = 0x17151A,
            GOLD = 0xD9AE4B;

    private static int work(Role role, float along, float side, float front, float px, float width, boolean wing) {
        int shirt = (Math.floorMod((int) Math.floor(px), 2) == 0) ? STRIPE : SHIRT;
        float s = Math.abs(side);
        if (role == Role.LEG) return along < 0.62f ? DENIM : BOOT;
        if (role == Role.ARM) {
            return along < (wing ? 0.75f : 0.5f) ? shirt : wing || along < 0.62f ? 0 : GLOVE;
        }
        if (along < 0.1f) return RED;
        if (along < 0.17f && front > 0.5f && s < 0.4f) return RED;
        if (along < 0.4f) {
            boolean strap = Math.abs(front) > 0.5f && Math.abs(s - 0.55f) < Math.max(0.12f, 1 / width);
            if (front > 0.5f && along > 0.27f && s < 0.62f) {
                return along < 0.33f ? strap ? BRASS : SEAM : DENIM;
            }
            return strap ? DENIM : shirt;
        }
        if (along > 0.56f && along < 0.63f) return front > 0.5f && s < 0.2f ? BRASS : DARK;
        return DENIM;
    }

    private static int suit(Role role, float along, float side, float front, boolean wing) {
        float s = Math.abs(side);
        if (role == Role.LEG) return along < 0.78f ? SUIT : SHOE;
        if (role == Role.ARM) return along < 0.66f ? SUIT : along < 0.76f ? WHITE : 0;
        if (front > 0.5f) {
            float open = 0.62f * (1 - along / 0.52f);
            if (s < open) return s < 0.2f ? TIE : WHITE;
            if (s < open + 0.22f && along < 0.52f) return LAPEL;
            if (along > 0.52f && s < 0.13f) return ((int) (along * 12)) % 2 == 0 ? GOLD : LAPEL;
        }
        return along < 0.06f ? WHITE : SUIT;
    }

    private static int noise(int rgb, Random rnd) {
        int d = rnd.nextInt(9) - 4, r = Mth.clamp((rgb >> 16 & 255) + d, 0, 255),
                g = Mth.clamp((rgb >> 8 & 255) + d, 0, 255), b = Mth.clamp((rgb & 255) + d, 0, 255);
        return 0xFF000000 | b << 16 | g << 8 | r;
    }

    private record Catch(List<float[]> to) implements VertexConsumer {

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx,
                float ny, float nz) {
            to.add(new float[] {x, y, z, u, v, nx, ny, nz});
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            to.add(new float[] {x, y, z, 0, 0, 0, 0, 0});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            float[] a = to.get(to.size() - 1);
            a[3] = u;
            a[4] = v;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            float[] a = to.get(to.size() - 1);
            a[5] = x;
            a[6] = y;
            a[7] = z;
            return this;
        }
    }
}
