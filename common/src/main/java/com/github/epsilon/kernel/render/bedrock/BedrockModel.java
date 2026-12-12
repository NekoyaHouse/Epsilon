package com.github.epsilon.kernel.render.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.joml.*;

import java.io.Reader;
import java.lang.Math;
import java.util.*;

/**
 * Self-contained Bedrock Geometry (1.12.0) model loader and MC 26.3 {@link SubmitNodeCollector} renderer,
 * matching TACZ / SimpleBedrockModel coordinate, UV, bone hierarchy, and positioning-node conventions.
 */
public final class BedrockModel {
    @FunctionalInterface
    public interface HandRenderCallback {
        void renderHand(boolean isLeft, Matrix4f poseMat, Matrix3f normalMat);
    }

    private final Map<String, Part> partsByName = new LinkedHashMap<>();
    private final List<Part> rootParts = new ArrayList<>();
    private final List<Part> idleViewPath;
    private final List<Part> thirdPersonHandPath;
    private final Part rootNode;
    private final Part cameraNode;

    private BedrockModel(Map<String, Part> partsByName, List<Part> rootParts) {
        this.partsByName.putAll(partsByName);
        this.rootParts.addAll(rootParts);
        this.idleViewPath = buildPath(partsByName.get("idle_view"));
        this.thirdPersonHandPath = buildPath(partsByName.get("thirdperson_hand"));
        this.rootNode = partsByName.get("root");
        this.cameraNode = partsByName.get("camera");
    }

    public Part getPart(String name) {
        return partsByName.get(name);
    }

    public Part getRootNode() {
        return rootNode;
    }

    public Part getCameraNode() {
        return cameraNode;
    }

    public List<Part> getIdleViewPath() {
        return idleViewPath;
    }

    public List<Part> getThirdPersonHandPath() {
        return thirdPersonHandPath;
    }

    public int getBoneCount() {
        return partsByName.size();
    }

    public int getCubeCount() {
        int total = 0;
        for (Part p : partsByName.values()) total += p.cubes.size();
        return total;
    }

    public void resetAnimationTransforms() {
        for (Part p : partsByName.values()) {
            p.resetAnim();
        }
    }

    /**
     * Applies TACZ's inverse positioning-node transform so the target anchor bone (e.g. {@code idle_view}
     * or {@code thirdperson_hand}) aligns cleanly to the local origin.
     */
    public static void applyPositioningNode(List<Part> path, PoseStack poseStack, float sx, float sy, float sz) {
        if (path == null || path.isEmpty()) return;
        poseStack.translate(0.0, 1.5, 0.0);
        for (int i = path.size() - 1; i >= 0; i--) {
            Part part = path.get(i);
            if (part.xRot != 0f) poseStack.rotate(Axis.XN, part.xRot);
            if (part.yRot != 0f) poseStack.rotate(Axis.YN, part.yRot);
            if (part.zRot != 0f) poseStack.rotate(Axis.ZN, part.zRot);
            if (part.parent != null) {
                poseStack.translate(-part.x * sx / 16f, -part.y * sy / 16f, -part.z * sz / 16f);
            } else {
                poseStack.translate(-part.x * sx / 16f, (1.5f - part.y / 16f) * sy, -part.z * sz / 16f);
            }
        }
        poseStack.translate(0.0, -1.5, 0.0);
    }

    /**
     * Submits the complete animated model geometry to MC 26.3's {@link SubmitNodeCollector}
     * with optional real-time LabPBR metallic specular highlight and fullbright emissive layers.
     */
    public void submit(
            PoseStack poseStack,
            SubmitNodeCollector queue,
            Identifier texture,
            int light,
            boolean firstPerson,
            HandRenderCallback handCallback
    ) {
        submit(poseStack, queue, texture, null, null, 0f, false, light, firstPerson, handCallback);
    }

    public void submit(
            PoseStack poseStack,
            SubmitNodeCollector queue,
            Identifier diffuseTexture,
            Identifier specularTexture,
            Identifier emissiveTexture,
            float metallicStrength,
            boolean pbrShading,
            int light,
            boolean firstPerson,
            HandRenderCallback handCallback
    ) {
        List<BakedMeshPart> normalParts = new ArrayList<>();
        List<BakedMeshPart> litParts = new ArrayList<>();
        List<CapturedHand> capturedHands = new ArrayList<>(2);

        for (Part root : rootParts) {
            collectRecursive(root, poseStack, firstPerson, handCallback != null, normalParts, litParts, capturedHands);
        }

        if (!normalParts.isEmpty()) {
            RenderType rt = RenderTypes.entityCutout(diffuseTexture);
            PoseStack identity = new PoseStack();
            queue.submitCustomGeometry(identity, rt, (unusedPose, vc) -> {
                for (BakedMeshPart bmp : normalParts) {
                    bmp.emitBase(vc, light, pbrShading);
                }
            });
        }

        if (!litParts.isEmpty()) {
            RenderType rt = RenderTypes.entityCutout(diffuseTexture);
            int fullBright = 0x00F000F0;
            PoseStack identity = new PoseStack();
            queue.submitCustomGeometry(identity, rt, (unusedPose, vc) -> {
                for (BakedMeshPart bmp : litParts) {
                    bmp.emitBase(vc, fullBright, false);
                }
            });
        }

        // Real-time view-space LabPBR metallic specular sheen pass
        if (specularTexture != null && metallicStrength > 0.01f && (!normalParts.isEmpty() || !litParts.isEmpty())) {
            RenderType specRt = RenderTypes.entityTranslucent(specularTexture);
            float envLight = computeEnvLightFactor(light);
            float strength = metallicStrength * envLight;
            PoseStack identity = new PoseStack();
            queue.submitCustomGeometry(identity, specRt, (unusedPose, vc) -> {
                for (BakedMeshPart bmp : normalParts) {
                    bmp.emitSpecular(vc, strength);
                }
                for (BakedMeshPart bmp : litParts) {
                    bmp.emitSpecular(vc, strength);
                }
            });
        }

        // Fullbright LabPBR emissive glow pass (energy cores, runes, glowing edges)
        if (emissiveTexture != null && (!normalParts.isEmpty() || !litParts.isEmpty())) {
            RenderType emisRt = RenderTypes.entityTranslucentEmissive(emissiveTexture);
            PoseStack identity = new PoseStack();
            queue.submitCustomGeometry(identity, emisRt, (unusedPose, vc) -> {
                for (BakedMeshPart bmp : normalParts) {
                    bmp.emitEmissive(vc);
                }
                for (BakedMeshPart bmp : litParts) {
                    bmp.emitEmissive(vc);
                }
            });
        }

        if (handCallback != null) {
            for (CapturedHand ch : capturedHands) {
                handCallback.renderHand(ch.isLeft, ch.poseMat, ch.normalMat);
            }
        }
    }

    private static float computeEnvLightFactor(int packedLight) {
        int block = (packedLight >>> 4) & 0xF;
        int sky = (packedLight >>> 20) & 0xF;
        float maxLight = Math.max(block, sky) / 15f;
        return 0.28f + 0.72f * maxLight;
    }

    private void collectRecursive(
            Part part,
            PoseStack poseStack,
            boolean firstPerson,
            boolean renderHands,
            List<BakedMeshPart> normalParts,
            List<BakedMeshPart> litParts,
            List<CapturedHand> capturedHands
    ) {
        if (!part.visible) return;

        boolean isLeftHand = "lefthand_pos".equals(part.name);
        boolean isRightHand = "righthand_pos".equals(part.name);
        boolean isHandAnchor = isLeftHand || isRightHand;

        if (part.cubes.isEmpty() && part.children.isEmpty() && !isHandAnchor) return;

        poseStack.pushPose();
        part.applyTransform(poseStack);

        if (isHandAnchor) {
            if (firstPerson && renderHands) {
                poseStack.pushPose();
                poseStack.rotateDegrees(Axis.ZP, 180f);
                PoseStack.Pose last = poseStack.last();
                capturedHands.add(new CapturedHand(isLeftHand, new Matrix4f(last.pose()), new Matrix3f(last.normal())));
                poseStack.popPose();
            }
            // Skip placeholder arm cubes in both first-person and third-person (matches TACZ LeftHandRender/RightHandRender)
        } else if (!part.cubes.isEmpty()) {
            PoseStack.Pose last = poseStack.last();
            BakedMeshPart mesh = new BakedMeshPart(new Matrix4f(last.pose()), new Matrix3f(last.normal()), part.cubes);
            if (part.illuminated) litParts.add(mesh);
            else normalParts.add(mesh);
        }

        for (Part child : part.children) {
            collectRecursive(child, poseStack, firstPerson, renderHands, normalParts, litParts, capturedHands);
        }

        poseStack.popPose();
    }

    private static List<Part> buildPath(Part target) {
        if (target == null) return List.of();
        List<Part> path = new ArrayList<>();
        Part cur = target;
        while (cur != null) {
            path.add(cur);
            cur = cur.parent;
        }
        Collections.reverse(path);
        return Collections.unmodifiableList(path);
    }

    // ---- Parsing ----

    public static BedrockModel parse(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        JsonArray geos = root.getAsJsonArray("minecraft:geometry");
        if (geos == null || geos.isEmpty()) {
            throw new IllegalArgumentException("Missing minecraft:geometry array");
        }
        JsonObject geo = geos.get(0).getAsJsonObject();
        JsonObject desc = geo.getAsJsonObject("description");
        float texW = desc != null && desc.has("texture_width") ? desc.get("texture_width").getAsFloat() : 64f;
        float texH = desc != null && desc.has("texture_height") ? desc.get("texture_height").getAsFloat() : 64f;

        JsonArray bonesArr = geo.getAsJsonArray("bones");
        if (bonesArr == null) {
            return new BedrockModel(Map.of(), List.of());
        }

        Map<String, JsonObject> boneJsonMap = new HashMap<>();
        Map<String, float[]> bonePivotMap = new HashMap<>();
        Map<String, Part> partMap = new LinkedHashMap<>();

        for (JsonElement el : bonesArr) {
            JsonObject bObj = el.getAsJsonObject();
            String name = bObj.get("name").getAsString();
            boneJsonMap.putIfAbsent(name, bObj);
            bonePivotMap.putIfAbsent(name, readVec3(bObj.getAsJsonArray("pivot"), 0f, 0f, 0f));
            partMap.putIfAbsent(name, new Part(name));
        }

        List<Part> roots = new ArrayList<>();
        for (JsonElement el : bonesArr) {
            JsonObject bObj = el.getAsJsonObject();
            String name = bObj.get("name").getAsString();
            Part part = partMap.get(name);
            float[] pivot = bonePivotMap.get(name);
            String parentName = bObj.has("parent") && !bObj.get("parent").isJsonNull() ? bObj.get("parent").getAsString() : null;
            boolean boneMirror = bObj.has("mirror") && bObj.get("mirror").getAsBoolean();

            if (parentName != null && bonePivotMap.containsKey(parentName)) {
                float[] pp = bonePivotMap.get(parentName);
                part.x = pivot[0] - pp[0];
                part.y = pp[1] - pivot[1];
                part.z = pivot[2] - pp[2];
                Part parentPart = partMap.get(parentName);
                parentPart.children.add(part);
                part.parent = parentPart;
            } else {
                part.x = pivot[0];
                part.y = 24f - pivot[1];
                part.z = pivot[2];
                part.parent = null;
                roots.add(part);
            }

            if (bObj.has("rotation") && bObj.get("rotation").isJsonArray()) {
                float[] rot = readVec3(bObj.getAsJsonArray("rotation"), 0f, 0f, 0f);
                part.xRot = (float) Math.toRadians(rot[0]);
                part.yRot = (float) Math.toRadians(rot[1]);
                part.zRot = (float) Math.toRadians(rot[2]);
            }

            if (name.endsWith("_illuminated")) {
                part.illuminated = true;
            }

            if (bObj.has("cubes") && bObj.get("cubes").isJsonArray()) {
                for (JsonElement cubeEl : bObj.getAsJsonArray("cubes")) {
                    JsonObject cObj = cubeEl.getAsJsonObject();
                    float[] origin = readVec3(cObj.getAsJsonArray("origin"), 0f, 0f, 0f);
                    float[] size = readVec3(cObj.getAsJsonArray("size"), 0f, 0f, 0f);
                    float inflate = cObj.has("inflate") ? cObj.get("inflate").getAsFloat() : 0f;
                    boolean mirror = cObj.has("mirror") ? cObj.get("mirror").getAsBoolean() : boneMirror;

                    Matrix4f bakeMatrix = null;
                    float ox, oy, oz;
                    if (cObj.has("rotation") && cObj.get("rotation").isJsonArray()) {
                        float[] cPivot = cObj.has("pivot") && cObj.get("pivot").isJsonArray()
                                ? readVec3(cObj.getAsJsonArray("pivot"), pivot[0], pivot[1], pivot[2])
                                : pivot;
                        float[] cRot = readVec3(cObj.getAsJsonArray("rotation"), 0f, 0f, 0f);
                        ox = origin[0] - cPivot[0];
                        oy = cPivot[1] - origin[1] - size[1];
                        oz = origin[2] - cPivot[2];
                        bakeMatrix = new Matrix4f()
                                .translation(cPivot[0] - pivot[0], pivot[1] - cPivot[1], cPivot[2] - pivot[2])
                                .rotate(Axis.ZP.rotation((float) Math.toRadians(cRot[2])))
                                .rotate(Axis.YP.rotation((float) Math.toRadians(cRot[1])))
                                .rotate(Axis.XP.rotation((float) Math.toRadians(cRot[0])));
                    } else {
                        ox = origin[0] - pivot[0];
                        oy = pivot[1] - origin[1] - size[1];
                        oz = origin[2] - pivot[2];
                    }

                    JsonElement uvEl = cObj.get("uv");
                    if (uvEl != null && uvEl.isJsonObject()) {
                        part.cubes.add(Cube.createPerFace(ox, oy, oz, size[0], size[1], size[2], inflate, texW, texH, uvEl.getAsJsonObject(), bakeMatrix));
                    } else if (uvEl != null && uvEl.isJsonArray()) {
                        JsonArray uvArr = uvEl.getAsJsonArray();
                        float u = uvArr.size() > 0 ? uvArr.get(0).getAsFloat() : 0f;
                        float v = uvArr.size() > 1 ? uvArr.get(1).getAsFloat() : 0f;
                        part.cubes.add(Cube.createBox(u, v, ox, oy, oz, size[0], size[1], size[2], inflate, mirror, texW, texH, bakeMatrix));
                    }
                }
            }
        }

        return new BedrockModel(partMap, roots);
    }

    private static float[] readVec3(JsonArray arr, float dx, float dy, float dz) {
        if (arr == null || arr.size() < 3) return new float[]{dx, dy, dz};
        return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
    }

    // ---- Runtime Data Structures ----

    private record CapturedHand(boolean isLeft, Matrix4f poseMat, Matrix3f normalMat) {
    }

    private record BakedMeshPart(Matrix4f poseMat, Matrix3f normalMat, List<Cube> cubes) {
        // Studio key light (upper-right-front) & cool rim light (left-back) in view space
        private static final float L1X = 0.44f, L1Y = 0.72f, L1Z = 0.53f;
        private static final float L2X = -0.60f, L2Y = 0.42f, L2Z = 0.68f;

        void emitBase(VertexConsumer vc, int light, boolean pbrShading) {
            Matrix4f m = poseMat;
            Matrix3f nm = normalMat;
            Vector3f nTmp = new Vector3f();
            Vector4f pTmp = new Vector4f();
            for (Cube cube : cubes) {
                for (Quad q : cube.quads) {
                    if (q == null) continue;
                    nTmp.set(q.normal).mul(nm);
                    float len = nTmp.length();
                    if (len > 1e-6f) nTmp.div(len);
                    float nx = nTmp.x, ny = nTmp.y, nz = nTmp.z;

                    int color = 0xFFFFFFFF;
                    if (pbrShading) {
                        // Subtle facet contrast + crisp bevel shading so angled knife surfaces pop
                        float key = Math.max(0f, nx * L1X + ny * L1Y + nz * L1Z);
                        float rim = Math.max(0f, nx * L2X + ny * L2Y + nz * L2Z);
                        float shade = 0.84f + 0.14f * key + 0.06f * rim;
                        int r = Math.min(255, Math.round(255f * shade));
                        int g = Math.min(255, Math.round(255f * shade));
                        int b = Math.min(255, Math.round(255f * Math.min(1.04f, shade + 0.02f * rim)));
                        color = 0xFF000000 | (r << 16) | (g << 8) | b;
                    }

                    for (Vertex v : q.vertices) {
                        pTmp.set(v.x / 16f, v.y / 16f, v.z / 16f, 1f).mul(m);
                        vc.addVertex(pTmp.x, pTmp.y, pTmp.z, color, v.u, v.v, OverlayTexture.NO_OVERLAY, light, nx, ny, nz);
                    }
                }
            }
        }

        void emitSpecular(VertexConsumer vc, float strength) {
            Matrix4f m = poseMat;
            Matrix3f nm = normalMat;
            Vector3f nTmp = new Vector3f();
            Vector4f p0 = new Vector4f(), p1 = new Vector4f(), p2 = new Vector4f(), p3 = new Vector4f();
            Vector4f[] pts = {p0, p1, p2, p3};
            for (Cube cube : cubes) {
                for (Quad q : cube.quads) {
                    if (q == null) continue;
                    nTmp.set(q.normal).mul(nm);
                    float nLen = nTmp.length();
                    if (nLen <= 1e-6f) continue;
                    nTmp.div(nLen);
                    float nx = nTmp.x, ny = nTmp.y, nz = nTmp.z;

                    // Compute face center in view space for accurate view vector V
                    float cx = 0f, cy = 0f, cz = 0f;
                    for (int i = 0; i < 4; i++) {
                        Vertex v = q.vertices[i];
                        pts[i].set(v.x / 16f, v.y / 16f, v.z / 16f, 1f).mul(m);
                        cx += pts[i].x;
                        cy += pts[i].y;
                        cz += pts[i].z;
                    }
                    cx *= 0.25f;
                    cy *= 0.25f;
                    cz *= 0.25f;

                    float vLen = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
                    float vx = vLen > 1e-5f ? -cx / vLen : 0f;
                    float vy = vLen > 1e-5f ? -cy / vLen : 0f;
                    float vz = vLen > 1e-5f ? -cz / vLen : 1f;

                    float ndotv = Math.abs(nx * vx + ny * vy + nz * vz);

                    // Blinn-Phong key specular lobe
                    float hx1 = L1X + vx, hy1 = L1Y + vy, hz1 = L1Z + vz;
                    float h1Len = (float) Math.sqrt(hx1 * hx1 + hy1 * hy1 + hz1 * hz1);
                    float ndoth1 = h1Len > 1e-5f ? Math.max(0f, (nx * hx1 + ny * hy1 + nz * hz1) / h1Len) : 0f;
                    float spec1 = (float) Math.pow(ndoth1, 18.0);

                    // Secondary cool rim highlight
                    float hx2 = L2X + vx, hy2 = L2Y + vy, hz2 = L2Z + vz;
                    float h2Len = (float) Math.sqrt(hx2 * hx2 + hy2 * hy2 + hz2 * hz2);
                    float ndoth2 = h2Len > 1e-5f ? Math.max(0f, (nx * hx2 + ny * hy2 + nz * hz2) / h2Len) : 0f;
                    float spec2 = (float) Math.pow(ndoth2, 12.0);

                    // Fresnel metallic edge sheen
                    float fres = (float) Math.pow(1.0 - Math.min(1.0, ndotv), 2.6);

                    float alpha = Math.min(0.88f, (spec1 * 0.72f + spec2 * 0.42f + fres * 0.24f) * strength);
                    if (alpha < 0.025f) continue;

                    int a = Math.min(255, Math.round(alpha * 255f));
                    int r = Math.min(255, Math.round(240f + 15f * spec1));
                    int g = Math.min(255, Math.round(242f + 13f * spec1));
                    int b = Math.min(255, Math.round(248f + 7f * spec2));
                    int argb = (a << 24) | (r << 16) | (g << 8) | b;

                    // Tiny normal offset prevents any Z-fighting with the base geometry
                    float ox = nx * 0.00035f, oy = ny * 0.00035f, oz = nz * 0.00035f;
                    for (int i = 0; i < 4; i++) {
                        Vertex v = q.vertices[i];
                        vc.addVertex(pts[i].x + ox, pts[i].y + oy, pts[i].z + oz, argb, v.u, v.v, OverlayTexture.NO_OVERLAY, 0x00F000F0, nx, ny, nz);
                    }
                }
            }
        }

        void emitEmissive(VertexConsumer vc) {
            Matrix4f m = poseMat;
            Matrix3f nm = normalMat;
            Vector3f nTmp = new Vector3f();
            Vector4f pTmp = new Vector4f();
            for (Cube cube : cubes) {
                for (Quad q : cube.quads) {
                    if (q == null) continue;
                    nTmp.set(q.normal).mul(nm);
                    float nLen = nTmp.length();
                    if (nLen > 1e-6f) nTmp.div(nLen);
                    float nx = nTmp.x, ny = nTmp.y, nz = nTmp.z;
                    float ox = nx * 0.00055f, oy = ny * 0.00055f, oz = nz * 0.00055f;
                    for (Vertex v : q.vertices) {
                        pTmp.set(v.x / 16f, v.y / 16f, v.z / 16f, 1f).mul(m);
                        vc.addVertex(pTmp.x + ox, pTmp.y + oy, pTmp.z + oz, 0xFFFFFFFF, v.u, v.v, OverlayTexture.NO_OVERLAY, 0x00F000F0, nx, ny, nz);
                    }
                }
            }
        }
    }

    public static final class Part {
        public final String name;
        public Part parent;
        public final List<Part> children = new ArrayList<>();
        public final List<Cube> cubes = new ArrayList<>();

        // Static bind pose (Bedrock converted units)
        public float x, y, z;
        public float xRot, yRot, zRot;
        public boolean visible = true;
        public boolean illuminated = false;

        // Animated runtime delta (matches TACZ BedrockPart)
        public float offsetX, offsetY, offsetZ;
        public final Quaternionf additionalQuaternion = new Quaternionf();
        public float xScale = 1f, yScale = 1f, zScale = 1f;

        Part(String name) {
            this.name = name;
        }

        public void resetAnim() {
            offsetX = 0f;
            offsetY = 0f;
            offsetZ = 0f;
            additionalQuaternion.identity();
            xScale = 1f;
            yScale = 1f;
            zScale = 1f;
        }

        public void applyTransform(PoseStack poseStack) {
            if (offsetX != 0f || offsetY != 0f || offsetZ != 0f) {
                poseStack.translate(offsetX, offsetY, offsetZ);
            }
            poseStack.translate(x / 16f, y / 16f, z / 16f);
            if (zRot != 0f) poseStack.rotate(Axis.ZP, zRot);
            if (yRot != 0f) poseStack.rotate(Axis.YP, yRot);
            if (xRot != 0f) poseStack.rotate(Axis.XP, xRot);
            poseStack.rotate(additionalQuaternion);
            if (xScale != 1f || yScale != 1f || zScale != 1f) {
                poseStack.scale(xScale, yScale, zScale);
            }
        }
    }

    private static final class Vertex {
        float x, y, z;
        final float u, v;

        Vertex(float x, float y, float z, float u, float v) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.u = u;
            this.v = v;
        }

        Vertex withUv(float u, float v) {
            return new Vertex(x, y, z, u, v);
        }
    }

    private static final class Quad {
        final Vertex[] vertices;
        final Vector3f normal;

        Quad(Vertex[] rawVerts, float u1, float v1, float u2, float v2, float texW, float texH, boolean mirror, int uvRotation, Direction dir) {
            // Tiny sub-texel inset keeps packed UV strips crisp under GPU LINEAR filtering without bleeding seams
            float du = u2 - u1;
            float dv = v2 - v1;
            float insetU = Math.abs(du) > 1e-4f ? Math.copySign(Math.min(Math.abs(du) * 0.08f, 0.015f), du) : 0f;
            float insetV = Math.abs(dv) > 1e-4f ? Math.copySign(Math.min(Math.abs(dv) * 0.08f, 0.015f), dv) : 0f;

            float ua = (u1 + insetU) / texW;
            float ub = (u2 - insetU) / texW;
            float va = (v1 + insetV) / texH;
            float vb = (v2 - insetV) / texH;

            float[][] uvCorners = new float[][]{
                    {ub, va},
                    {ua, va},
                    {ua, vb},
                    {ub, vb}
            };
            int rotSteps = ((uvRotation / 90) % 4 + 4) % 4;
            this.vertices = new Vertex[]{
                    rawVerts[0].withUv(uvCorners[(0 + rotSteps) & 3][0], uvCorners[(0 + rotSteps) & 3][1]),
                    rawVerts[1].withUv(uvCorners[(1 + rotSteps) & 3][0], uvCorners[(1 + rotSteps) & 3][1]),
                    rawVerts[2].withUv(uvCorners[(2 + rotSteps) & 3][0], uvCorners[(2 + rotSteps) & 3][1]),
                    rawVerts[3].withUv(uvCorners[(3 + rotSteps) & 3][0], uvCorners[(3 + rotSteps) & 3][1])
            };
            if (mirror) {
                int len = this.vertices.length;
                for (int i = 0; i < len / 2; i++) {
                    Vertex tmp = this.vertices[i];
                    this.vertices[i] = this.vertices[len - 1 - i];
                    this.vertices[len - 1 - i] = tmp;
                }
            }
            this.normal = new Vector3f(dir.getStepX(), dir.getStepY(), dir.getStepZ());
            if (mirror) this.normal.mul(-1f, 1f, 1f);
        }

        void bake(Matrix4fc mat, Matrix3f normalMat) {
            Vector4f tmp = new Vector4f();
            for (Vertex v : vertices) {
                tmp.set(v.x, v.y, v.z, 1f).mul(mat);
                v.x = tmp.x;
                v.y = tmp.y;
                v.z = tmp.z;
            }
            normal.mul(normalMat).normalize();
        }
    }

    public static final class Cube {
        final Quad[] quads;

        private Cube(Quad[] quads) {
            this.quads = quads;
        }

        static Cube createBox(
                float texOffX, float texOffY,
                float x, float y, float z,
                float w, float h, float d,
                float inflate, boolean mirror,
                float texW, float texH,
                Matrix4fc bakeMatrix
        ) {
            float x1 = x - inflate;
            float y1 = y - inflate;
            float z1 = z - inflate;
            float x2 = x + w + inflate;
            float y2 = y + h + inflate;
            float z2 = z + d + inflate;
            if (mirror) {
                float tmp = x2;
                x2 = x1;
                x1 = tmp;
            }

            Vertex v0 = new Vertex(x1, y1, z1, 0, 0);
            Vertex v1 = new Vertex(x2, y1, z1, 0, 0);
            Vertex v2 = new Vertex(x2, y2, z1, 0, 0);
            Vertex v3 = new Vertex(x1, y2, z1, 0, 0);
            Vertex v4 = new Vertex(x1, y1, z2, 0, 0);
            Vertex v5 = new Vertex(x2, y1, z2, 0, 0);
            Vertex v6 = new Vertex(x2, y2, z2, 0, 0);
            Vertex v7 = new Vertex(x1, y2, z2, 0, 0);

            float dx = w;
            float dy = h;
            float dz = d;

            float u0 = texOffX;
            float u1 = texOffX + dz;
            float u2 = texOffX + dz + dx;
            float u3 = texOffX + dz + dx + dx;
            float u4 = texOffX + dz + dx + dz;
            float u5 = texOffX + dz + dx + dz + dx;

            float tv0 = texOffY;
            float tv1 = texOffY + dz;
            float tv2 = texOffY + dz + dy;

            Quad[] quads = new Quad[]{
                    new Quad(new Vertex[]{v5, v1, v2, v6}, u2, tv1, u4, tv2, texW, texH, mirror, 0, Direction.EAST),
                    new Quad(new Vertex[]{v0, v4, v7, v3}, u0, tv1, u1, tv2, texW, texH, mirror, 0, Direction.WEST),
                    new Quad(new Vertex[]{v5, v4, v0, v1}, u1, tv0, u2, tv1, texW, texH, mirror, 0, Direction.DOWN),
                    new Quad(new Vertex[]{v2, v3, v7, v6}, u2, tv1, u3, tv0, texW, texH, mirror, 0, Direction.UP),
                    new Quad(new Vertex[]{v1, v0, v3, v2}, u1, tv1, u2, tv2, texW, texH, mirror, 0, Direction.NORTH),
                    new Quad(new Vertex[]{v4, v5, v6, v7}, u4, tv1, u5, tv2, texW, texH, mirror, 0, Direction.SOUTH)
            };
            bakeQuads(quads, bakeMatrix);
            return new Cube(quads);
        }

        static Cube createPerFace(
                float x, float y, float z,
                float w, float h, float d,
                float inflate,
                float texW, float texH,
                JsonObject uvObj,
                Matrix4fc bakeMatrix
        ) {
            float x1 = x - inflate;
            float y1 = y - inflate;
            float z1 = z - inflate;
            float x2 = x + w + inflate;
            float y2 = y + h + inflate;
            float z2 = z + d + inflate;

            Vertex v0 = new Vertex(x1, y1, z1, 0, 0);
            Vertex v1 = new Vertex(x2, y1, z1, 0, 0);
            Vertex v2 = new Vertex(x2, y2, z1, 0, 0);
            Vertex v3 = new Vertex(x1, y2, z1, 0, 0);
            Vertex v4 = new Vertex(x1, y1, z2, 0, 0);
            Vertex v5 = new Vertex(x2, y1, z2, 0, 0);
            Vertex v6 = new Vertex(x2, y2, z2, 0, 0);
            Vertex v7 = new Vertex(x1, y2, z2, 0, 0);

            // Matches TACZ FaceUVsItem.getFace(Direction): Bedrock X/Y are mirrored in MC entity space
            Quad[] quads = new Quad[]{
                    faceQuad(new Vertex[]{v5, v1, v2, v6}, "west", uvObj, texW, texH, Direction.EAST),
                    faceQuad(new Vertex[]{v0, v4, v7, v3}, "east", uvObj, texW, texH, Direction.WEST),
                    faceQuad(new Vertex[]{v5, v4, v0, v1}, "up", uvObj, texW, texH, Direction.DOWN),
                    faceQuad(new Vertex[]{v2, v3, v7, v6}, "down", uvObj, texW, texH, Direction.UP),
                    faceQuad(new Vertex[]{v1, v0, v3, v2}, "north", uvObj, texW, texH, Direction.NORTH),
                    faceQuad(new Vertex[]{v4, v5, v6, v7}, "south", uvObj, texW, texH, Direction.SOUTH)
            };
            bakeQuads(quads, bakeMatrix);
            return new Cube(quads);
        }

        private static Quad faceQuad(Vertex[] verts, String faceKey, JsonObject uvObj, float texW, float texH, Direction dir) {
            if (!uvObj.has(faceKey) || !uvObj.get(faceKey).isJsonObject()) return null;
            JsonObject f = uvObj.getAsJsonObject(faceKey);
            if (!f.has("uv") || !f.has("uv_size")) return null;
            JsonArray uv = f.getAsJsonArray("uv");
            JsonArray sz = f.getAsJsonArray("uv_size");
            if (uv.size() < 2 || sz.size() < 2) return null;
            float u1 = uv.get(0).getAsFloat();
            float v1 = uv.get(1).getAsFloat();
            float u2 = u1 + sz.get(0).getAsFloat();
            float v2 = v1 + sz.get(1).getAsFloat();
            if (u1 == u2 && v1 == v2) return null;
            int uvRot = f.has("uv_rotation") ? f.get("uv_rotation").getAsInt() : 0;
            return new Quad(verts, u1, v1, u2, v2, texW, texH, false, uvRot, dir);
        }

        private static void bakeQuads(Quad[] quads, Matrix4fc bakeMatrix) {
            if (bakeMatrix == null) return;
            Matrix3f normalMat = new Matrix3f();
            bakeMatrix.normal(normalMat);
            for (Quad q : quads) {
                if (q != null) q.bake(bakeMatrix, normalMat);
            }
        }
    }
}
