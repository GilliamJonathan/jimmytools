package com.duelco.wardrobe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Turns a skin picture into a Mojang texture link through MineSkin (mineskin.org), the same service the
 * server's character plugin uses: the picture is queued, the job is polled until MineSkin has had a
 * Mojang account wear it, and the finished skin comes back as a signed "textures" property whose URL is
 * on textures.minecraft.net. That link is what /skin is given, and the only kind every server setting accepts.
 *
 * <p>Anonymous use (no key) is rate-limited by MineSkin to roughly ten a minute. Only the picture is sent,
 * marked unlisted, with a generic client name: nothing about the player.
 */
public final class MineSkin {
    private static final String QUEUE = "https://api.mineskin.org/v2/queue";
    private static final String AGENT = "JimmyTools-Wardrobe/1.0";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final long POLL_MS = 2000, GIVE_UP_MS = 90_000;
    /** Skin pictures are 64x64 or 64x32 PNGs, a few kilobytes; anything over this is not a skin. */
    private static final long MAX_BYTES = 256 * 1024;

    private MineSkin() {}

    /** Upload a PNG from disk. Completes with the finished skin, or fails with a message fit to show. */
    public static CompletableFuture<Textures.Skin> fromFile(Path file, String variant) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                long size = Files.size(file);
                if (size > MAX_BYTES) throw new IllegalStateException("That file is " + size / 1024 + " KB: a skin is a small PNG (64 by 64 pixels).");
                byte[] png = Files.readAllBytes(file);
                if (png.length < 8 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') throw new IllegalStateException("That file is not a PNG.");
                String boundary = "----wardrobe" + UUID.randomUUID().toString().replace("-", "");
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                field(body, boundary, "variant", variant);
                field(body, boundary, "visibility", "unlisted");
                field(body, boundary, "name", "wardrobe");
                body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                body.write(png);
                body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                HttpRequest req = HttpRequest.newBuilder(URI.create(QUEUE)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", AGENT).header("Accept", "application/json")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
                return finish(send(req));
            } catch (IOException e) {
                throw new IllegalStateException("Could not read or send the file: " + e.getMessage());
            }
        });
    }

    /** Upload a picture MineSkin fetches itself from a direct image link. */
    public static CompletableFuture<Textures.Skin> fromUrl(String url, String variant) {
        return CompletableFuture.supplyAsync(() -> {
            JsonObject json = new JsonObject();
            json.addProperty("url", url);
            json.addProperty("variant", variant);
            json.addProperty("visibility", "unlisted");
            json.addProperty("name", "wardrobe");
            HttpRequest req = HttpRequest.newBuilder(URI.create(QUEUE)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", AGENT).header("Accept", "application/json").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.toString())).build();
            return finish(send(req));
        });
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    /** Follow a queued job to its skin: a duplicate picture may come back finished straight away. */
    private static Textures.Skin finish(JsonObject first) {
        Textures.Skin done = skinIn(first);
        if (done != null) return done;
        String id = first.has("job") && first.getAsJsonObject("job").has("id") ? first.getAsJsonObject("job").get("id").getAsString() : null;
        if (id == null) throw new IllegalStateException("MineSkin did not accept it: " + errorIn(first));
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < GIVE_UP_MS) {
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Stopped.");
            }
            JsonObject r = send(HttpRequest.newBuilder(URI.create(QUEUE + "/" + id)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", AGENT).header("Accept", "application/json").GET().build());
            String status = r.has("job") && r.getAsJsonObject("job").has("status") ? r.getAsJsonObject("job").get("status").getAsString() : "";
            if (status.equals("completed")) {
                Textures.Skin s = skinIn(r);
                if (s != null) return s;
                throw new IllegalStateException("MineSkin finished but sent no skin back.");
            }
            if (status.equals("failed")) throw new IllegalStateException("MineSkin could not make that skin: " + errorIn(r));
        }
        throw new IllegalStateException("MineSkin took too long; try again in a minute.");
    }

    private static Textures.Skin skinIn(JsonObject r) {
        try {
            JsonObject data = r.getAsJsonObject("skin").getAsJsonObject("texture").getAsJsonObject("data");
            return Textures.decode(data.get("value").getAsString(), data.has("signature") ? data.get("signature").getAsString() : "");
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String errorIn(JsonObject r) {
        try {
            if (r.has("errors") && r.get("errors").isJsonArray() && !r.getAsJsonArray("errors").isEmpty()) {
                JsonElement e = r.getAsJsonArray("errors").get(0);
                if (e.isJsonObject() && e.getAsJsonObject().has("message")) return e.getAsJsonObject().get("message").getAsString();
            }
            if (r.has("message")) return r.get("message").getAsString();
        } catch (RuntimeException ignored) {
        }
        return "no reason given";
    }

    private static JsonObject send(HttpRequest req) {
        try {
            HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonObject body;
            try {
                body = JsonParser.parseString(res.body()).getAsJsonObject();
            } catch (RuntimeException e) {
                throw new IllegalStateException("MineSkin answered " + res.statusCode() + " with something unreadable.");
            }
            if (res.statusCode() == 429) throw new IllegalStateException("MineSkin is busy (too many uploads); try again in a minute.");
            if (res.statusCode() >= 400) throw new IllegalStateException("MineSkin refused it (" + res.statusCode() + "): " + errorIn(body));
            return body;
        } catch (IOException e) {
            throw new IllegalStateException("Could not reach MineSkin: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Stopped.");
        }
    }
}
