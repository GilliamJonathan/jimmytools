package com.duelco.ui.screen;

import com.duelco.wardrobe.Wardrobe;
import com.duelco.wardrobe.WardrobeFeature;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;

/**
 * The 64x64 skin being painted: the pixels (ARGB), a live texture the figure and the flat map are drawn
 * with, and undo/redo by whole snapshots (a skin is only 16 KB).
 *
 * <p>Skins are fetched once from textures.minecraft.net and kept in config/jimmytools/wardrobe/skins/ by hash,
 * so editing an outfit again works offline.
 */
final class SkinCanvas implements AutoCloseable {
    static final int SIZE = 64;
    private static final Path CACHE = WardrobeFeature.DIR.resolve("skins");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private static int counter;

    final Identifier id = Identifier.fromNamespaceAndPath(WardrobeFeature.MOD_ID, "paint/canvas_" + counter++);
    private final int[] px = new int[SIZE * SIZE];
    private final NativeImage image = new NativeImage(SIZE, SIZE, true);
    private final DynamicTexture texture;
    private final Deque<int[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private boolean dirtyTexture, strokeSaved;
    private boolean changed;

    SkinCanvas() {
        texture = new DynamicTexture(() -> "jimmytools paint canvas", image);
        Minecraft.getInstance().getTextureManager().register(id, texture);
    }

    int get(int x, int y) {
        return inside(x, y) ? px[y * SIZE + x] : 0;
    }

    static boolean inside(int x, int y) {
        return x >= 0 && y >= 0 && x < SIZE && y < SIZE;
    }

    /** Start a stroke: the first change in it saves an undo step. */
    void beginStroke() {
        strokeSaved = false;
    }

    boolean set(int x, int y, int argb) {
        if (!inside(x, y) || px[y * SIZE + x] == argb) return false;
        if (!strokeSaved) {
            undo.push(px.clone());
            while (undo.size() > 200) undo.removeLast();
            redo.clear();
            strokeSaved = true;
        }
        px[y * SIZE + x] = argb;
        image.setPixel(x, y, argb);
        dirtyTexture = true;
        changed = true;
        return true;
    }

    boolean undo() {
        if (undo.isEmpty()) return false;
        redo.push(px.clone());
        load(undo.pop());
        return true;
    }

    boolean redo() {
        if (redo.isEmpty()) return false;
        undo.push(px.clone());
        load(redo.pop());
        return true;
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Whether anything changed since it was loaded or last saved. */
    boolean changed() {
        return changed;
    }

    void markSaved() {
        changed = false;
    }

    private void load(int[] pixels) {
        System.arraycopy(pixels, 0, px, 0, px.length);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) image.setPixel(x, y, px[y * SIZE + x]);
        dirtyTexture = true;
        changed = true;
    }

    /** Push this frame's changes to the GPU, once. */
    void upload() {
        if (!dirtyTexture) return;
        texture.upload();
        dirtyTexture = false;
    }

    /** Replace the pixels with a PNG (64x64, or an old 64x32 skin, which is widened the way vanilla does it). */
    void read(byte[] png) throws IOException {
        try (NativeImage in = NativeImage.read(png)) {
            NativeImage src = in;
            NativeImage widened = null;
            if (in.getWidth() == 64 && in.getHeight() == 32) src = widened = widen(in);
            else if (in.getWidth() != SIZE || in.getHeight() != SIZE) throw new IOException("Only 64x64 skins can be painted (this one is " + in.getWidth() + "x" + in.getHeight() + ").");
            int[] pixels = new int[SIZE * SIZE];
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) pixels[y * SIZE + x] = src.getPixel(x, y);
            if (widened != null) widened.close();
            load(pixels);
            undo.clear();
            redo.clear();
            changed = false;
        }
    }

    private static NativeImage widen(NativeImage old) {
        NativeImage img = new NativeImage(SIZE, SIZE, true);
        img.copyFrom(old);
        img.fillRect(0, 32, 64, 32, 0);
        img.copyRect(4, 16, 16, 32, 4, 4, true, false);
        img.copyRect(8, 16, 16, 32, 4, 4, true, false);
        img.copyRect(0, 20, 24, 32, 4, 12, true, false);
        img.copyRect(4, 20, 16, 32, 4, 12, true, false);
        img.copyRect(8, 20, 8, 32, 4, 12, true, false);
        img.copyRect(12, 20, 16, 32, 4, 12, true, false);
        img.copyRect(44, 16, -8, 32, 4, 4, true, false);
        img.copyRect(48, 16, -8, 32, 4, 4, true, false);
        img.copyRect(40, 20, 0, 32, 4, 12, true, false);
        img.copyRect(44, 20, -8, 32, 4, 12, true, false);
        img.copyRect(48, 20, -16, 32, 4, 12, true, false);
        img.copyRect(52, 20, -8, 32, 4, 12, true, false);
        return img;
    }

    /** Write the skin as a PNG. */
    Path write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        image.writeToFile(file);
        return file;
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
    }

    // ---------------------------------------------------------------- fetching skins

    static Path cached(String url) {
        return CACHE.resolve(Wardrobe.hash(url) + ".png");
    }

    /** The PNG behind a textures.minecraft.net link, from the cache when it is there. */
    static CompletableFuture<byte[]> fetch(String url) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Path c = cached(url);
                if (Files.isRegularFile(c)) return Files.readAllBytes(c);
                HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("User-Agent", "JimmyTools-Wardrobe/1.0").GET().build();
                HttpResponse<byte[]> res = HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (res.statusCode() != 200) throw new IOException("The skin server said " + res.statusCode() + ".");
                Files.createDirectories(CACHE);
                Files.write(c, res.body());
                return res.body();
            } catch (IOException e) {
                throw new RuntimeException(e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Interrupted", e);
            }
        });
    }

    /** Vanilla's default skin, for painting an outfit from scratch. */
    static byte[] defaultSkin(boolean slim) throws IOException {
        Identifier res = Identifier.withDefaultNamespace("textures/entity/player/" + (slim ? "slim/alex.png" : "wide/steve.png"));
        try (InputStream in = Minecraft.getInstance().getResourceManager().open(res)) {
            return in.readAllBytes();
        }
    }

    static void remember(String url, Path png) {
        try {
            Files.createDirectories(CACHE);
            Files.copy(png, cached(url), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            WardrobeFeature.LOGGER.warn("[Wardrobe] could not cache {}: {}", url, e.getMessage());
        }
    }
}
