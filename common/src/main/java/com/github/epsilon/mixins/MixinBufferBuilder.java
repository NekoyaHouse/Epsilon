package com.github.epsilon.mixins;

import com.github.epsilon.interfaces.BulkEntityVertexConsumer;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.nio.ByteOrder;

@Mixin(BufferBuilder.class)
public abstract class MixinBufferBuilder implements BulkEntityVertexConsumer {

    @Unique
    private static final boolean EPSILON$IS_LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    @Unique
    private static final int EPSILON$MAX_VERTEX_COUNT = 16777215;

    @Unique
    private static final int EPSILON$ENTITY_VERTEX_SIZE = 36;

    @Unique
    private static final int EPSILON$PACKED_STRIDE = 6;

    @Shadow
    @Final
    private ByteBufferBuilder buffer;

    @Shadow
    @Final
    private boolean entityFormat;

    @Shadow
    @Final
    private int vertexSize;

    @Shadow
    private int vertices;

    @Shadow
    private long vertexPointer;

    @Shadow
    private int elementsToFill;

    @Shadow
    protected abstract void ensureBuilding();

    @Shadow
    protected abstract void endLastVertex();

    @Override
    public boolean putPackedEntityQuads(int[] packedVertices, int[] indices, int overlay, int light) {
        if (!this.entityFormat || this.vertexSize != EPSILON$ENTITY_VERTEX_SIZE || !EPSILON$IS_LITTLE_ENDIAN) {
            return false;
        }
        int triangleCount = indices.length / 3;
        if (triangleCount == 0) {
            return true;
        }
        int quadVertices = triangleCount * 4;
        this.ensureBuilding();
        this.endLastVertex();
        if (this.vertices + quadVertices > EPSILON$MAX_VERTEX_COUNT) {
            throw new IllegalStateException("Trying to write too many vertices (>16777215) into BufferBuilder");
        }

        long ptr = this.buffer.reserve(quadVertices * EPSILON$ENTITY_VERTEX_SIZE);
        for (int i = 0; i + 2 < indices.length; i += 3) {
            int b0 = indices[i] * EPSILON$PACKED_STRIDE;
            epsilon$writeVertex(ptr, packedVertices, b0, overlay, light);
            ptr += EPSILON$ENTITY_VERTEX_SIZE;

            int b1 = indices[i + 1] * EPSILON$PACKED_STRIDE;
            epsilon$writeVertex(ptr, packedVertices, b1, overlay, light);
            ptr += EPSILON$ENTITY_VERTEX_SIZE;

            int b2 = indices[i + 2] * EPSILON$PACKED_STRIDE;
            int px = packedVertices[b2];
            int py = packedVertices[b2 + 1];
            int pz = packedVertices[b2 + 2];
            int u = packedVertices[b2 + 3];
            int v = packedVertices[b2 + 4];
            int normal = packedVertices[b2 + 5];

            epsilon$writeVertexValues(ptr, px, py, pz, u, v, overlay, light, normal);
            ptr += EPSILON$ENTITY_VERTEX_SIZE;
            epsilon$writeVertexValues(ptr, px, py, pz, u, v, overlay, light, normal);
            ptr += EPSILON$ENTITY_VERTEX_SIZE;
        }

        this.vertices += quadVertices;
        this.vertexPointer = ptr - EPSILON$ENTITY_VERTEX_SIZE;
        this.elementsToFill = 0;
        return true;
    }

    @Unique
    private static void epsilon$writeVertex(long dst, int[] src, int base, int overlay, int light) {
        MemoryUtil.memPutInt(dst, src[base]);
        MemoryUtil.memPutInt(dst + 4L, src[base + 1]);
        MemoryUtil.memPutInt(dst + 8L, src[base + 2]);
        MemoryUtil.memPutInt(dst + 12L, -1);
        MemoryUtil.memPutInt(dst + 16L, src[base + 3]);
        MemoryUtil.memPutInt(dst + 20L, src[base + 4]);
        MemoryUtil.memPutInt(dst + 24L, overlay);
        MemoryUtil.memPutInt(dst + 28L, light);
        MemoryUtil.memPutInt(dst + 32L, src[base + 5]);
    }

    @Unique
    private static void epsilon$writeVertexValues(
            long dst, int px, int py, int pz, int u, int v, int overlay, int light, int normal
    ) {
        MemoryUtil.memPutInt(dst, px);
        MemoryUtil.memPutInt(dst + 4L, py);
        MemoryUtil.memPutInt(dst + 8L, pz);
        MemoryUtil.memPutInt(dst + 12L, -1);
        MemoryUtil.memPutInt(dst + 16L, u);
        MemoryUtil.memPutInt(dst + 20L, v);
        MemoryUtil.memPutInt(dst + 24L, overlay);
        MemoryUtil.memPutInt(dst + 28L, light);
        MemoryUtil.memPutInt(dst + 32L, normal);
    }

}
