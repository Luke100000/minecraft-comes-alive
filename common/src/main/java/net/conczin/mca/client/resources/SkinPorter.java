package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;

import java.util.List;

public class SkinPorter {
    private static final List<UVMapping> mappings = List.of(
            // leg
            new UVMapping(4, 16, 8, 20, 16, 32, true), // top
            new UVMapping(8, 16, 12, 20, 16, 32, true), // bottom
            new UVMapping(0, 20, 4, 32, 24, 32, true), // left
            new UVMapping(4, 20, 8, 32, 16, 32, true), // front
            new UVMapping(8, 20, 12, 32, 8, 32, true), // right
            new UVMapping(12, 20, 16, 32, 16, 32, true), // back

            // arm
            new UVMapping(44, 16, 48, 20, -8, 32, true), // top
            new UVMapping(48, 16, 52, 20, -8, 32, true), // bottom
            new UVMapping(40, 20, 44, 32, 0, 32, true), // left
            new UVMapping(44, 20, 48, 32, -8, 32, true), // front
            new UVMapping(48, 20, 52, 32, -16, 32, true), // right
            new UVMapping(52, 20, 56, 32, -8, 32, true) // back
    );

    /**
     * Ports a legacy 32px skin to a 64px skin, mirroring and filling the right arm and left, leaving the rest blank
     */
    public static NativeImage portLegacySkin(NativeImage image) {
        NativeImage ported = new NativeImage(64, 64, false);

        // copy upper part
        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 32; y++) {
                ported.setPixelRGBA(x, y, image.getPixelRGBA(x, y));
            }
        }

        // clear lower part
        for (int x = 0; x < 64; x++) {
            for (int y = 32; y < 64; y++) {
                ported.setPixelRGBA(x, y, 0);
            }
        }

        // copy new parts
        for (UVMapping mapping : mappings) {
            for (int x = mapping.x0; x < mapping.x1; x++) {
                for (int y = mapping.y0; y < mapping.y1; y++) {
                    ported.setPixelRGBA(x + mapping.offsetX, y + mapping.offsetY, image.getPixelRGBA(mapping.flip ? (mapping.x1 - (x - mapping.x0) - 1) : x, y));
                }
            }
        }

        image.close();
        return ported;
    }

    /**
     * Checks if that skin could be a slim format
     */
    public static boolean isSlimFormat(NativeImage image) {
        return image.getLuminanceOrAlpha(54, 25) == 0;
    }

    /**
     * Converts a slim skin to a default one by stretching the center pixel. Not fancy but at least valid.
     */
    public static void convertSlimToDefault(NativeImage image) {
        stretch(image, 40, 20);
        stretch(image, 40, 36);
        stretch(image, 32, 52);
        stretch(image, 48, 52);
    }

    /**
     * Converts the four default-width arm UV islands to the vanilla slim layout.
     * Four-pixel-wide side faces stay intact while the faces that become three
     * pixels wide lose one center column.
     */
    public static void convertDefaultToSlim(NativeImage image) {
        int width = image.getWidth();
        if (width < 64 || width % 64 != 0 || width != image.getHeight()) {
            throw new IllegalArgumentException("Slim conversion requires a square multiple of 64 pixels");
        }
        int scale = width / 64;
        squeeze(image, 40, 20, scale);
        squeeze(image, 40, 36, scale);
        squeeze(image, 32, 52, scale);
        squeeze(image, 48, 52, scale);
    }

    private static void stretch(NativeImage image, int offsetX, int offsetY) {
        int target = offsetX + 16 - 1;
        int original = offsetX + 14 - 1;
        for (int p = 0; p < 12; p++) {
            for (int y = 0; y < 12; y++) {
                image.setPixelRGBA(target, offsetY + y, image.getPixelRGBA(original, offsetY + y));
            }
            target--;
            if (p != 6 && p != 9) {
                original--;
            }
        }

        offsetY -= 4;
        target = offsetX + 16 - 1 - 4;
        original = offsetX + 14 - 1 - 4;
        for (int p = 0; p < 8; p++) {
            for (int y = 0; y < 4; y++) {
                image.setPixelRGBA(target, offsetY + y, image.getPixelRGBA(original, offsetY + y));
            }
            target--;
            if (p != 1 && p != 5) {
                original--;
            }
        }
    }

    private static void squeeze(NativeImage image, int offsetX, int offsetY, int scale) {
        // Side strip: default uses 4 + 4 + 4 columns after the west face,
        // while slim uses 3 + 4 + 3. Preserve the 4-wide east face intact.
        squeezeStrip(image, offsetX, offsetY, 12, scale, new int[]{4, 5, 7, 8, 9, 10, 11, 12, 13, 15});

        // Top and bottom faces shrink from 4+4 columns to 3+3 columns.
        squeezeStrip(image, offsetX, offsetY - 4, 4, scale, new int[]{4, 5, 7, 8, 9, 11});
    }

    private static void squeezeStrip(NativeImage image, int offsetX, int offsetY, int height, int scale, int[] sourceColumns) {
        int x = offsetX * scale;
        int y = offsetY * scale;
        for (int dy = 0; dy < height * scale; dy++) {
            // Copy complete logical columns left to right, preserving HD subpixels.
            for (int p = 0; p < sourceColumns.length; p++) {
                for (int dx = 0; dx < scale; dx++) {
                    image.setPixelRGBA(x + (4 + p) * scale + dx, y + dy,
                            image.getPixelRGBA(x + sourceColumns[p] * scale + dx, y + dy));
                }
            }
            int end = (4 + sourceColumns.length) * scale;
            for (int dx = end; dx < end + 2 * scale; dx++) {
                image.setPixelRGBA(x + dx, y + dy, 0);
            }
        }
    }

    private record UVMapping(int x0, int y0, int x1, int y1, int offsetX, int offsetY, boolean flip) {
    }
}
