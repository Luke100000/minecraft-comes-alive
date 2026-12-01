package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.ARGB;

import java.nio.ByteBuffer;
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

    private static final class Range {
        private long start;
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

    /** Rebase offsets when vanilla moves the remaining bytes or returns a result slice. */
    public void rebase(long offset) {
        if (offset != 0) {
            for (Range range : ranges) {
                range.start -= offset;
                range.end -= offset;
            }
        }
    }

    public void apply(RenderType type, ByteBuffer vertices, VertexFormat format) {
        if (!format.contains(VertexFormatElement.COLOR) || type.isOutline()) {
            return;
        }
        int stride = format.getVertexSize();
        int colorOffset = format.getOffset(VertexFormatElement.COLOR);
        int length = vertices.remaining();
        int base = vertices.position();
        for (Range range : ranges) {
            if (!range.context.matches(type)) {
                continue;
            }
            // Only touch complete vertices belonging to this range.
            long first = Math.max(0, (range.start + stride - 1) / stride * stride);
            long end = Math.min(length, range.end);
            int tint = range.context.skinTint();
            int red = ARGB.red(tint), green = ARGB.green(tint), blue = ARGB.blue(tint);
            for (long offset = first; offset + stride <= end; offset += stride) {
                int index = base + (int) offset + colorOffset;
                vertices.put(index, (byte) (Byte.toUnsignedInt(vertices.get(index)) * red / 255));
                vertices.put(index + 1, (byte) (Byte.toUnsignedInt(vertices.get(index + 1)) * green / 255));
                vertices.put(index + 2, (byte) (Byte.toUnsignedInt(vertices.get(index + 2)) * blue / 255));
            }
        }
    }
}
