package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.util.FastColor;
import org.jetbrains.annotations.Nullable;

/** Library artwork combines tintable grayscale strands and fixed colors in one PNG. */
public record HairTextureLayers(@Nullable NativeImage tinted, @Nullable NativeImage fixed) {
    /** Single-pass artwork borrows the source. Mixed artwork returns two owned, disjoint images. */
    public static HairTextureLayers split(NativeImage source) {
        boolean gray = false;
        boolean colored = false;
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) {
                int pixel = source.getPixelRGBA(x, y);
                if (FastColor.ABGR32.alpha(pixel) == 0) continue;
                if (isGray(pixel)) gray = true;
                else colored = true;
                if (gray && colored) {
                    NativeImage tinted = source.mappedCopy(p -> isGray(p) ? p : 0);
                    try {
                        return new HairTextureLayers(tinted, source.mappedCopy(p -> isGray(p) ? 0 : p));
                    } catch (RuntimeException | Error failure) {
                        tinted.close();
                        throw failure;
                    }
                }
            }
        }
        return colored ? new HairTextureLayers(null, source) : new HairTextureLayers(source, null);
    }

    private static boolean isGray(int pixel) {
        return FastColor.ABGR32.red(pixel) == FastColor.ABGR32.green(pixel)
                && FastColor.ABGR32.green(pixel) == FastColor.ABGR32.blue(pixel);
    }
}
