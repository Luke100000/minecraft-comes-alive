package net.conczin.mca.client.gui.immersive_library;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.client.gui.SkinLibraryScreen;
import net.conczin.mca.client.gui.immersive_library.types.LiteContent;
import net.conczin.mca.client.resources.SkinMeta;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

import java.util.*;
import java.util.stream.Collectors;

public final class Workspace implements AutoCloseable {
    private static final int MAX_HISTORY = 50;
    // Tags the library and the editor manage, not the player
    public static final Set<String> SYSTEM_TAGS = Set.of("clothing", "hair", "invalid");
    public static final int MIN_TAGS = 3;

    public final NativeImage currentImage;
    public final DynamicTexture backendTexture;
    public SkinLibraryScreen.SkinType skinType;
    public int contentid = -1;
    public int temperature;
    public double chance = 1.0;
    public String title = "";
    public String tags = "";
    public String profession;
    public Gender gender = Gender.NEUTRAL;
    public int fillToolThreshold = 32;
    public LinkedList<NativeImage> history = new LinkedList<>();
    private boolean invalid;

    private boolean dirty;
    private boolean dirtySinceSnapshot;
    private boolean closed;

    private static NativeImage copyImage(NativeImage image) {
        NativeImage copy = new NativeImage(image.format(), image.getWidth(), image.getHeight(), false);
        copy.copyFrom(image);
        return copy;
    }

    public Workspace(NativeImage image) {
        this.currentImage = image;
        this.backendTexture = new DynamicTexture(() -> "immersive_library/workspace", currentImage);
        this.dirty = true;
    }

    public Workspace(NativeImage image, SkinMeta meta, LiteContent content) {
        this(copyImage(image));

        this.contentid = content.content_id();
        this.title = content.title();

        this.skinType = content.hasTag("clothing") ? SkinLibraryScreen.SkinType.CLOTHING : SkinLibraryScreen.SkinType.HAIR;

        this.chance = meta.getChance();
        this.gender = meta.getGender();
        this.profession = meta.getProfession();
        this.temperature = meta.getTemperature();

        this.invalid = content.hasTag("invalid");
        String professionTag = getProfessionTag();
        this.tags = content.tags().stream()
                .filter(tag -> !SYSTEM_TAGS.contains(tag) && !tag.equals(professionTag))
                .sorted()
                .collect(Collectors.joining(", "));
    }

    private String getProfessionTag() {
        return profession == null ? null : profession.replace("mca.", "");
    }

    public Set<String> getCustomTags() {
        return Arrays.stream(tags.split(","))
                .map(tag -> tag.trim().toLowerCase(Locale.ROOT))
                .filter(tag -> !tag.isEmpty() && !SYSTEM_TAGS.contains(tag))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * The upload replaces all tags, so this includes the type, the profession, and an existing invalid mark.
     */
    public List<String> getUploadTags() {
        Set<String> uploadTags = getCustomTags();
        uploadTags.add(skinType.name().toLowerCase(Locale.ROOT));
        if (profession != null) {
            uploadTags.add(getProfessionTag());
        }
        if (invalid) {
            uploadTags.add("invalid");
        }
        return List.copyOf(uploadTags);
    }

    public SkinListEntry toListEntry() {
        if (skinType == SkinLibraryScreen.SkinType.CLOTHING) {
            return new Clothing(SkinCache.libraryIdentifier(contentid), profession, temperature, false, gender);
        } else {
            return new Hair(SkinCache.libraryIdentifier(contentid));
        }
    }

    private void fillDeleteFunc(FillTodo entry, Queue<FillTodo> todo, int x, int y) {
        if (x < 0 || y < 0 || x >= 64 || y >= 64) return;

        int pixel = currentImage.getPixel(x, y);
        FillTodo nextEntry = new FillTodo(x, y, ARGB.red(pixel), ARGB.green(pixel), ARGB.blue(pixel), ARGB.alpha(pixel));

        if (Math.abs(nextEntry.red - entry.red) > fillToolThreshold) return;
        if (Math.abs(nextEntry.green - entry.green) > fillToolThreshold) return;
        if (Math.abs(nextEntry.blue - entry.blue) > fillToolThreshold) return;
        if (Math.abs(nextEntry.alpha - entry.alpha) > fillToolThreshold) return;

        todo.add(nextEntry);
    }

    public void removeSaturation() {
        saveSnapshot(true);

        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 64; y++) {
                int pixel = currentImage.getPixel(x, y);
                int r = ARGB.red(pixel);
                int g = ARGB.green(pixel);
                int b = ARGB.blue(pixel);
                int a = ARGB.alpha(pixel);
                int l = Mth.clamp((int) (0.2126 * r + 0.7152 * g + 0.0722 * b), 0, 255);
                currentImage.setPixel(x, y, ARGB.color(a, l, l, l));
            }
        }

        dirty = true;
    }

    public void addBrightness(int i) {
        saveSnapshot(true);

        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 64; y++) {
                int pixel = currentImage.getPixel(x, y);
                int r = Mth.clamp(ARGB.red(pixel) + i, 0, 255);
                int g = Mth.clamp(ARGB.green(pixel) + i, 0, 255);
                int b = Mth.clamp(ARGB.blue(pixel) + i, 0, 255);
                int a = ARGB.alpha(pixel);
                currentImage.setPixel(x, y, ARGB.color(a, r, g, b));
            }
        }

        dirty = true;
    }

    public void addContrast(float c) {
        int average = 0;
        int samples = 0;
        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 64; y++) {
                int pixel = currentImage.getPixel(x, y);
                int a = ARGB.alpha(pixel);
                if (a > 0) {
                    average += ARGB.red(pixel);
                    average += ARGB.blue(pixel);
                    average += ARGB.green(pixel);
                    samples += 3;
                }
            }
        }
        if (samples == 0) {
            return;
        }
        average /= samples;
        saveSnapshot(true);

        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 64; y++) {
                int pixel = currentImage.getPixel(x, y);
                int r = Mth.clamp((int) ((ARGB.red(pixel) - average) * (1.0f + c) + average), 0, 255);
                int g = Mth.clamp((int) ((ARGB.green(pixel) - average) * (1.0f + c) + average), 0, 255);
                int b = Mth.clamp((int) ((ARGB.blue(pixel) - average) * (1.0f + c) + average), 0, 255);
                int a = ARGB.alpha(pixel);
                currentImage.setPixel(x, y, ARGB.color(a, r, g, b));
            }
        }

        dirty = true;
    }

    public void fillDelete(int x, int y) {
        if (x < 0 || y < 0 || x >= 64 || y >= 64) return;

        saveSnapshot(true);

        Queue<FillTodo> todo = new LinkedList<>();
        int pixel = currentImage.getPixel(x, y);
        todo.add(new FillTodo(x, y, ARGB.red(pixel), ARGB.green(pixel), ARGB.blue(pixel), ARGB.alpha(pixel)));

        while (!todo.isEmpty()) {
            FillTodo entry = todo.poll();

            if (ARGB.alpha(currentImage.getPixel(entry.x, entry.y)) == 0) {
                continue;
            }

            currentImage.setPixel(entry.x, entry.y, 0);
            dirty = true;

            for (int ox = -1; ox <= 1; ox++) {
                for (int oy = -1; oy <= 1; oy++) {
                    if (ox != 0 || oy != 0) {
                        fillDeleteFunc(entry, todo, entry.x + ox, entry.y + oy);
                    }
                }
            }
        }
    }

    public boolean validPixel(int x, int y) {
        return x >= 0 && x < 64 && y >= 0 && y < 64;
    }

    public void saveSnapshot(boolean always) {
        if (always || dirtySinceSnapshot) {
            dirtySinceSnapshot = false;
            while (history.size() >= MAX_HISTORY) {
                history.removeFirst().close();
            }
            NativeImage image = new NativeImage(64, 64, false);
            image.copyFrom(currentImage);
            history.add(image);
        }
    }

    public void undo() {
        if (!history.isEmpty()) {
            NativeImage image = history.removeLast();
            currentImage.copyFrom(image);
            image.close();
            dirty = true;
            dirtySinceSnapshot = false;
        }
    }

    public boolean isDirty() {
        return dirty;
    }

    public void setDirty(boolean dirty) {
        this.dirty = dirty;
        if (dirty) {
            dirtySinceSnapshot = true;
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        history.forEach(NativeImage::close);
        history.clear();
        // DynamicTexture owns currentImage and closes it with the GPU texture.
        backendTexture.close();
    }

    private record FillTodo(int x, int y, int red, int green, int blue, int alpha) {

    }
}
