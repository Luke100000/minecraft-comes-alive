package net.conczin.mca.client.render;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import com.mojang.renderpearl.api.vertex.VertexFormatElement;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.ARGB;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Remembers which entity produced each range of vertex bytes. The final render type
 * determines whether those vertices need skin tint, including batched and bulk writes.
 */
public final class SkinTintRanges {
    private final List<Range> ranges = new ArrayList<>();

    public interface Result {
        void mca$setSkinTintRanges(SkinTintRanges ranges);
        SkinTintRanges mca$takeSkinTintRanges();
    }

    public interface DrawType {
        void mca$setRenderType(RenderType type);
    }

    private static final class Range {
        private final long start;
        private long end;
        private final SkinTintBuffers.TintContext context;

        private Range(long start, long end, SkinTintBuffers.TintContext context) {
            this.start = start;
            this.end = end;
            this.context = context;
        }
    }

    public void record(long start, long end, SkinTintBuffers.TintContext context) {
        if (context == null || start >= end) {
            return;
        }
        Range last = ranges.isEmpty() ? null : ranges.getLast();
        if (last != null && last.end == start && last.context.equals(context)) {
            last.end = end;
        } else {
            ranges.add(new Range(start, end, context));
        }
    }

    public void apply(RenderType type, ByteBuffer vertices, VertexFormat format) {
        VertexFormatElement colorElement = format.getElement(DefaultVertexFormat.COLOR_SEMANTIC_NAME);
        if (colorElement == null || colorElement.format() != GpuFormat.RGBA8_UNORM || type.isOutline()) {
            return;
        }
        int stride = format.getVertexSize();
        int colorOffset = colorElement.offset();
        int length = vertices.remaining();
        int base = vertices.position();
        // RGBA bytes read little-endian form an ABGR integer. Multiply both
        // colors in that order using vanilla's channel-wise color operation.
        ByteBuffer colors = vertices.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        for (Range range : ranges) {
            if (!range.context.matches(type)) {
                continue;
            }
            // Only touch complete vertices belonging to this range.
            long first = Math.max(0, (range.start + stride - 1) / stride * stride);
            long end = Math.min(length, range.end);
            int tint = ARGB.toABGR(range.context.skinTint());
            for (long offset = first; offset + stride <= end; offset += stride) {
                int index = base + (int) offset + colorOffset;
                colors.putInt(index, ARGB.multiply(colors.getInt(index), tint));
            }
        }
    }
}
