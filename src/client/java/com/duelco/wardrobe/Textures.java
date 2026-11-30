package com.duelco.wardrobe;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.world.item.component.ResolvableProfile;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.UUID;

/**
 * A skin as Minecraft carries it: the "textures" property of a profile, a base64 JSON whose SKIN
 * entry has the texture URL (textures.minecraft.net/texture/<hash>) and "slim" in its metadata for
 * the thin-armed model. Signed by Mojang when it comes from the server or MineSkin.
 */
public final class Textures {
    /** A decoded skin: where it is, which arms, and the property it came in (kept for drawing it). */
    public record Skin(String url, String model, String value, String signature) {
        /** The part of the URL that names the image; two links to the same picture share it. */
        public String hash() {
            int i = url.lastIndexOf('/');
            return i < 0 ? url : url.substring(i + 1);
        }
    }

    private Textures() {}

    /** The skin in a "textures" property value, or null when there is none. */
    public static Skin decode(String value, String signature) {
        if (value == null || value.isBlank()) return null;
        try {
            JsonObject root = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject skin = root.getAsJsonObject("textures").getAsJsonObject("SKIN");
            if (skin == null || !skin.has("url")) return null;
            String model = "classic";
            if (skin.has("metadata") && skin.getAsJsonObject("metadata").has("model")) {
                model = "slim".equalsIgnoreCase(skin.getAsJsonObject("metadata").get("model").getAsString()) ? "slim" : "classic";
            }
            return new Skin(skin.get("url").getAsString(), model, value, signature == null ? "" : signature);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The skin a profile wears, or null. */
    public static Skin of(GameProfile profile) {
        if (profile == null) return null;
        Collection<Property> textures = profile.properties().get("textures");
        for (Property p : textures) {
            Skin s = decode(p.value(), p.signature());
            if (s != null) return s;
        }
        return null;
    }

    /** A stand-alone profile wearing this skin, for drawing its face. */
    public static ResolvableProfile profile(Skin skin) {
        Property prop = skin.signature() == null || skin.signature().isBlank()
            ? new Property("textures", skin.value())
            : new Property("textures", skin.value(), skin.signature());
        PropertyMap map = new PropertyMap(ImmutableMultimap.of("textures", prop));
        UUID id = UUID.nameUUIDFromBytes(skin.url().getBytes(StandardCharsets.UTF_8));
        return ResolvableProfile.createResolved(new GameProfile(id, "wardrobe", map));
    }
}
