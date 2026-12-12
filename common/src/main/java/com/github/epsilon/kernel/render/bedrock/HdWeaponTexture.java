package com.github.epsilon.kernel.render.bedrock;

import com.github.epsilon.Constants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.util.EnumMap;
import java.util.Map;

/**
 * High-precision weapon texture pipeline for DeltaForce Melee models:
 * <ul>
 *   <li>Bicubic (Catmull-Rom) HD upscaling up to 1024x1024 for 256/512px textures with alpha-aware edge preservation.</li>
 *   <li>Contrast-adaptive unsharp masking (CAS) to keep blade bevels, engravings, and carbon weave crisp.</li>
 *   <li>GPU {@link FilterMode#LINEAR} sampler (instead of vanilla MC {@code NEAREST}) to eliminate jagged aliasing.</li>
 *   <li>LabPBR {@code *_uv_s.png} extraction into dedicated metallic specular sheen &amp; fullbright emissive textures.</li>
 * </ul>
 */
public final class HdWeaponTexture {
    private static final int TARGET_HD_SIZE = 1024;

    public record TextureSet(
            Identifier diffuseHd,
            Identifier specularHd, // nullable if no metallic pixels
            Identifier emissiveHd, // nullable if no emissive pixels
            int width,
            int height
    ) {
    }

    private static final class LinearDynamicTexture extends DynamicTexture {
        LinearDynamicTexture(String label, NativeImage pixels) {
            super(() -> label, pixels);
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }
    }

    private static final Map<DeltaForceMeleePack.KnifeType, TextureSet> HD_CACHE = new EnumMap<>(DeltaForceMeleePack.KnifeType.class);

    private HdWeaponTexture() {
    }

    public static TextureSet getOrBuild(DeltaForceMeleePack.KnifeType type) {
        Minecraft mc = Minecraft.getInstance();
        if (type == null || mc == null) return null;
        TextureSet cached = HD_CACHE.get(type);
        if (cached != null) return cached;

        try {
            TextureSet built = buildAndRegister(mc, type);
            if (built != null) HD_CACHE.put(type, built);
            return built;
        } catch (Throwable t) {
            Constants.LOGGER.warn("[DeltaForceMelee] Failed building HD PBR textures for '{}': {}", type.id, t.getMessage());
            return null;
        }
    }

    public static void clearCache() {
        HD_CACHE.clear();
    }

    private static TextureSet buildAndRegister(Minecraft mc, DeltaForceMeleePack.KnifeType type) throws Exception {
        String diffPath = "/assets/" + DeltaForceMeleePack.NAMESPACE + "/textures/melee/" + type.id + "_uv.png";
        String specPath = "/assets/" + DeltaForceMeleePack.NAMESPACE + "/textures/melee/" + type.id + "_uv_s.png";

        NativeImage rawDiff;
        try (InputStream in = HdWeaponTexture.class.getResourceAsStream(diffPath)) {
            if (in == null) return null;
            rawDiff = NativeImage.read(in);
        }

        NativeImage rawPbr = null;
        try (InputStream in = HdWeaponTexture.class.getResourceAsStream(specPath)) {
            if (in != null) rawPbr = NativeImage.read(in);
        } catch (Throwable ignored) {
        }

        int srcW = rawDiff.getWidth();
        int srcH = rawDiff.getHeight();
        int dstW = srcW < TARGET_HD_SIZE ? Math.min(TARGET_HD_SIZE, srcW * (TARGET_HD_SIZE / Math.max(1, srcW))) : srcW;
        int dstH = srcH < TARGET_HD_SIZE ? Math.min(TARGET_HD_SIZE, srcH * (TARGET_HD_SIZE / Math.max(1, srcH))) : srcH;

        NativeImage hdDiff;
        try {
            if (dstW > srcW || dstH > srcH) {
                NativeImage upscaled = upscaleCatmullRom(rawDiff, dstW, dstH);
                hdDiff = sharpenUnsharp(upscaled, 0.42f);
                upscaled.close();
            } else {
                hdDiff = sharpenUnsharp(rawDiff, 0.25f);
            }

            // Build LabPBR metallic specular sheen & emissive glow textures if *_uv_s.png exists
            NativeImage specImg = null;
            NativeImage emissiveImg = null;
            if (rawPbr != null) {
                PbrLayers layers = extractPbrLayers(rawDiff, rawPbr, dstW, dstH);
                specImg = layers.specular;
                emissiveImg = layers.emissive;
            }

            Identifier diffId = Identifier.fromNamespaceAndPath(Constants.MOD_ID, "delta_wt_hd/" + type.id + "_diff");
            mc.getTextureManager().register(diffId, new LinearDynamicTexture("delta_wt_hd_" + type.id + "_diff", hdDiff));

            Identifier specId = null;
            if (specImg != null) {
                specId = Identifier.fromNamespaceAndPath(Constants.MOD_ID, "delta_wt_hd/" + type.id + "_spec");
                mc.getTextureManager().register(specId, new LinearDynamicTexture("delta_wt_hd_" + type.id + "_spec", specImg));
            }

            Identifier emissiveId = null;
            if (emissiveImg != null) {
                emissiveId = Identifier.fromNamespaceAndPath(Constants.MOD_ID, "delta_wt_hd/" + type.id + "_emissive");
                mc.getTextureManager().register(emissiveId, new LinearDynamicTexture("delta_wt_hd_" + type.id + "_emissive", emissiveImg));
            }

            return new TextureSet(diffId, specId, emissiveId, dstW, dstH);
        } finally {
            rawDiff.close();
            if (rawPbr != null) rawPbr.close();
        }
    }

    private record PbrLayers(NativeImage specular, NativeImage emissive) {
    }

    /**
     * Parses LabPBR 1.3 {@code *_uv_s.png} (R=smoothness, G=F0/metallic, A=emissive 1..254)
     * into linear-filtered specular sheen and emissive glow maps.
     */
    private static PbrLayers extractPbrLayers(NativeImage diff, NativeImage pbr, int dstW, int dstH) {
        int sw = pbr.getWidth();
        int sh = pbr.getHeight();
        int dw = diff.getWidth();
        int dh = diff.getHeight();

        NativeImage rawSpec = new NativeImage(sw, sh, true);
        NativeImage rawEmis = new NativeImage(sw, sh, true);
        boolean anySpec = false;
        boolean anyEmis = false;

        for (int y = 0; y < sh; y++) {
            int dy = Math.min(dh - 1, (y * dh) / sh);
            for (int x = 0; x < sw; x++) {
                int dx = Math.min(dw - 1, (x * dw) / sw);
                int p = pbr.getPixel(x, y); // ARGB
                int pa = (p >>> 24) & 0xFF;
                int pr = (p >>> 16) & 0xFF; // smoothness
                int pg = (p >>> 8) & 0xFF;  // F0 / metallic

                int d = diff.getPixel(dx, dy);
                int da = (d >>> 24) & 0xFF;
                int dr = (d >>> 16) & 0xFF;
                int dg = (d >>> 8) & 0xFF;
                int db = d & 0xFF;

                if (da < 16) {
                    rawSpec.setPixel(x, y, 0);
                    rawEmis.setPixel(x, y, 0);
                    continue;
                }

                // LabPBR metallic (G >= 230) or glossy dielectric (R >= 120)
                float smooth = pr / 255f;
                float metal = pg >= 230 ? 1.0f : (pg / 230f) * 0.45f;
                float specIntensity = smooth * (0.35f + 0.65f * metal);
                if (specIntensity > 0.18f && (pr > 60 || pg >= 230)) {
                    // Metallic reflections tint toward bright albedo; dielectrics reflect neutral white
                    float tint = pg >= 230 ? 0.55f : 0.15f;
                    int sr = clamp255(Math.round(255f * (1f - tint) + Math.min(255f, dr * 1.35f) * tint));
                    int sg = clamp255(Math.round(255f * (1f - tint) + Math.min(255f, dg * 1.35f) * tint));
                    int sb = clamp255(Math.round(255f * (1f - tint) + Math.min(255f, db * 1.35f) * tint));
                    int sa = clamp255(Math.round(specIntensity * 255f));
                    rawSpec.setPixel(x, y, (sa << 24) | (sr << 16) | (sg << 8) | sb);
                    anySpec = true;
                } else {
                    rawSpec.setPixel(x, y, 0);
                }

                // LabPBR emissive: alpha in [1..254]
                if (pa > 0 && pa < 255) {
                    float em = pa / 254f;
                    int ea = clamp255(Math.round(em * 255f));
                    int er = clamp255(Math.round(Math.min(255f, dr * 1.25f + 24f * em)));
                    int eg = clamp255(Math.round(Math.min(255f, dg * 1.25f + 24f * em)));
                    int eb = clamp255(Math.round(Math.min(255f, db * 1.25f + 24f * em)));
                    rawEmis.setPixel(x, y, (ea << 24) | (er << 16) | (eg << 8) | eb);
                    anyEmis = true;
                } else {
                    rawEmis.setPixel(x, y, 0);
                }
            }
        }

        NativeImage finalSpec = null;
        if (anySpec) {
            if (dstW > sw || dstH > sh) {
                finalSpec = upscaleCatmullRom(rawSpec, dstW, dstH);
                rawSpec.close();
            } else {
                finalSpec = rawSpec;
            }
        } else {
            rawSpec.close();
        }

        NativeImage finalEmis = null;
        if (anyEmis) {
            if (dstW > sw || dstH > sh) {
                finalEmis = upscaleCatmullRom(rawEmis, dstW, dstH);
                rawEmis.close();
            } else {
                finalEmis = rawEmis;
            }
        } else {
            rawEmis.close();
        }

        return new PbrLayers(finalSpec, finalEmis);
    }

    /**
     * Alpha-aware separable Catmull-Rom bicubic upscaler: fast, zero-hitch, smooths gradients without dark alpha fringes.
     */
    public static NativeImage upscaleCatmullRom(NativeImage src, int dstW, int dstH) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int[] srcBuf = readArgb(src);

        // Pass 1: horizontal resample (sw x sh -> dstW x sh)
        int[] midBuf = new int[dstW * sh];
        float scaleX = (float) sw / dstW;
        int[] ixArr = new int[dstW];
        float[] wx0 = new float[dstW], wx1 = new float[dstW], wx2 = new float[dstW], wx3 = new float[dstW];
        for (int x = 0; x < dstW; x++) {
            float sx = (x + 0.5f) * scaleX - 0.5f;
            int ix = (int) Math.floor(sx);
            float fx = sx - ix;
            ixArr[x] = ix;
            wx0[x] = catmullWeight(fx + 1f);
            wx1[x] = catmullWeight(fx);
            wx2[x] = catmullWeight(1f - fx);
            wx3[x] = catmullWeight(2f - fx);
        }

        for (int y = 0; y < sh; y++) {
            int srcRow = y * sw;
            int midRow = y * dstW;
            for (int x = 0; x < dstW; x++) {
                int ix = ixArr[x];
                int p0 = srcBuf[srcRow + clamp(ix - 1, 0, sw - 1)];
                int p1 = srcBuf[srcRow + clamp(ix, 0, sw - 1)];
                int p2 = srcBuf[srcRow + clamp(ix + 1, 0, sw - 1)];
                int p3 = srcBuf[srcRow + clamp(ix + 2, 0, sw - 1)];
                midBuf[midRow + x] = blend4Premul(p0, p1, p2, p3, wx0[x], wx1[x], wx2[x], wx3[x]);
            }
        }

        // Pass 2: vertical resample (dstW x sh -> dstW x dstH)
        int[] dstBuf = new int[dstW * dstH];
        float scaleY = (float) sh / dstH;
        for (int y = 0; y < dstH; y++) {
            float sy = (y + 0.5f) * scaleY - 0.5f;
            int iy = (int) Math.floor(sy);
            float fy = sy - iy;
            float wy0 = catmullWeight(fy + 1f);
            float wy1 = catmullWeight(fy);
            float wy2 = catmullWeight(1f - fy);
            float wy3 = catmullWeight(2f - fy);

            int r0 = clamp(iy - 1, 0, sh - 1) * dstW;
            int r1 = clamp(iy, 0, sh - 1) * dstW;
            int r2 = clamp(iy + 1, 0, sh - 1) * dstW;
            int r3 = clamp(iy + 2, 0, sh - 1) * dstW;
            int dstRow = y * dstW;
            for (int x = 0; x < dstW; x++) {
                dstBuf[dstRow + x] = blend4Premul(midBuf[r0 + x], midBuf[r1 + x], midBuf[r2 + x], midBuf[r3 + x], wy0, wy1, wy2, wy3);
            }
        }

        return writeArgb(dstBuf, dstW, dstH);
    }

    private static int blend4Premul(int p0, int p1, int p2, int p3, float w0, float w1, float w2, float w3) {
        float a0 = ((p0 >>> 24) & 0xFF) * (1f / 255f);
        float a1 = ((p1 >>> 24) & 0xFF) * (1f / 255f);
        float a2 = ((p2 >>> 24) & 0xFF) * (1f / 255f);
        float a3 = ((p3 >>> 24) & 0xFF) * (1f / 255f);

        float aSum = a0 * w0 + a1 * w1 + a2 * w2 + a3 * w3;
        int outA = clamp255(Math.round(aSum * 255f));
        if (outA <= 2) return 0;

        float aw0 = w0 * a0, aw1 = w1 * a1, aw2 = w2 * a2, aw3 = w3 * a3;
        float rgbW = aw0 + aw1 + aw2 + aw3;
        if (Math.abs(rgbW) < 1e-4f) return 0;
        float invW = 1f / rgbW;

        int outR = clamp255(Math.round((((p0 >>> 16) & 0xFF) * aw0 + ((p1 >>> 16) & 0xFF) * aw1 + ((p2 >>> 16) & 0xFF) * aw2 + ((p3 >>> 16) & 0xFF) * aw3) * invW));
        int outG = clamp255(Math.round((((p0 >>> 8) & 0xFF) * aw0 + ((p1 >>> 8) & 0xFF) * aw1 + ((p2 >>> 8) & 0xFF) * aw2 + ((p3 >>> 8) & 0xFF) * aw3) * invW));
        int outB = clamp255(Math.round(((p0 & 0xFF) * aw0 + (p1 & 0xFF) * aw1 + (p2 & 0xFF) * aw2 + (p3 & 0xFF) * aw3) * invW));
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    /**
     * Contrast-adaptive unsharp mask (5-tap cross kernel) to restore razor-sharp edges after upscaling.
     */
    public static NativeImage sharpenUnsharp(NativeImage src, float amount) {
        int w = src.getWidth();
        int h = src.getHeight();
        int[] srcBuf = readArgb(src);
        int[] dstBuf = new int[w * h];

        for (int y = 0; y < h; y++) {
            int row = y * w;
            int rowM = Math.max(0, y - 1) * w;
            int rowP = Math.min(h - 1, y + 1) * w;
            for (int x = 0; x < w; x++) {
                int c = srcBuf[row + x];
                int a = (c >>> 24) & 0xFF;
                if (a < 8) {
                    dstBuf[row + x] = c;
                    continue;
                }
                int xm = Math.max(0, x - 1);
                int xp = Math.min(w - 1, x + 1);

                int n1 = srcBuf[row + xm];
                int n2 = srcBuf[row + xp];
                int n3 = srcBuf[rowM + x];
                int n4 = srcBuf[rowP + x];

                int r = sharpenChannel((c >>> 16) & 0xFF, (n1 >>> 16) & 0xFF, (n2 >>> 16) & 0xFF, (n3 >>> 16) & 0xFF, (n4 >>> 16) & 0xFF, amount);
                int g = sharpenChannel((c >>> 8) & 0xFF, (n1 >>> 8) & 0xFF, (n2 >>> 8) & 0xFF, (n3 >>> 8) & 0xFF, (n4 >>> 8) & 0xFF, amount);
                int b = sharpenChannel(c & 0xFF, n1 & 0xFF, n2 & 0xFF, n3 & 0xFF, n4 & 0xFF, amount);
                dstBuf[row + x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return writeArgb(dstBuf, w, h);
    }

    private static int[] readArgb(NativeImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int[] buf = new int[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                buf[row + x] = img.getPixel(x, y);
            }
        }
        return buf;
    }

    private static NativeImage writeArgb(int[] buf, int w, int h) {
        NativeImage dst = new NativeImage(w, h, true);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                dst.setPixel(x, y, buf[row + x]);
            }
        }
        return dst;
    }

    private static int sharpenChannel(int c, int n1, int n2, int n3, int n4, float amount) {
        float avg = (n1 + n2 + n3 + n4) * 0.25f;
        float diff = c - avg;
        // Soft-clamp overshoot to avoid ringing halos
        if (Math.abs(diff) < 2f) return c;
        return clamp255(Math.round(c + diff * amount));
    }

    private static float catmullWeight(float x) {
        float ax = Math.abs(x);
        if (ax <= 1f) {
            return (1.5f * ax - 2.5f) * ax * ax + 1f;
        } else if (ax < 2f) {
            return ((-0.5f * ax + 2.5f) * ax - 4f) * ax + 2f;
        }
        return 0f;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
