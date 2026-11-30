package com.duelco.wardrobe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every character's saved skins and the one picked for it, in config/jimmytools/wardrobe/wardrobe.json.
 * Characters are known by name, as the character selector shows them.
 */
public final class Wardrobe {
    public static final class SavedSkin {
        public String label = "";
        /** textures.minecraft.net link: what /skin is given and what the server serves back. */
        public String url = "";
        public String model = "classic";
        /** The "textures" property, kept so the face can be drawn without asking anyone. */
        public String value = "";
        public String signature = "";
        /** "seen" (worn on this character before), "file", or "link". */
        public String source = "seen";
        public long addedMs;
        /** The hat worn with this outfit: its name, "" for no hat, null while not yet known. */
        public String hat;
        /** True to leave the hat alone with this outfit (never put one on or take it off). */
        public boolean hatFree;

        public Textures.Skin skin() {
            return new Textures.Skin(url, model, value, signature);
        }
    }

    public static final class Character {
        public String name = "";
        public List<SavedSkin> skins = new ArrayList<>();
        /** The skin to put on when this character is played; "" for none. */
        public String chosenUrl = "";
        /**
         * What the server served back the last time the chosen skin was put on. Re-uploading can give
         * the same picture a new link, so this counts as already wearing it.
         */
        public String servedAs = "";
    }

    public static final class HatInfo {
        public String name = "";
        /** The item_model the hat is drawn with. */
        public String model = "";
    }

    public static final class Data {
        public Map<String, Character> characters = new LinkedHashMap<>();
        /** The character played last: the server brings it back on login without naming it. */
        public String lastCharacter = "";
        /** Every hat seen in the hat closet, by id: its name and model, for the hat picker and the stage. */
        public Map<String, HatInfo> hats = new LinkedHashMap<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path FILE = WardrobeFeature.DIR.resolve("wardrobe.json");
    private static Data data = new Data();

    private Wardrobe() {}

    public static void load() {
        if (!Files.exists(FILE)) return;
        try {
            Data loaded = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), Data.class);
            if (loaded != null) {
                if (loaded.characters == null) loaded.characters = new LinkedHashMap<>();
                if (loaded.lastCharacter == null) loaded.lastCharacter = "";
                if (loaded.hats == null) loaded.hats = new LinkedHashMap<>();
                for (Character c : loaded.characters.values()) {
                    if (c.skins == null) c.skins = new ArrayList<>();
                    if (c.chosenUrl == null) c.chosenUrl = "";
                    if (c.servedAs == null) c.servedAs = "";
                }
                data = loaded;
            }
        } catch (IOException | RuntimeException e) {
            WardrobeFeature.LOGGER.error("[Wardrobe] could not read {}", FILE, e);
        }
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(data), StandardCharsets.UTF_8);
        } catch (IOException e) {
            WardrobeFeature.LOGGER.error("[Wardrobe] could not write {}", FILE, e);
        }
    }

    /**
     * A character's name as the selector shows it, with the gender sign the server hangs on the end
     * and any colour codes taken off, so "Mash ♂" and "Mash" are the same character.
     */
    public static String clean(String name) {
        if (name == null) return "";
        String s = net.minecraft.ChatFormatting.stripFormatting(name);
        if (s == null) return "";
        s = s.replaceAll("[♀♂⚥⚢⚣⚤]", "").replaceAll("\\s{2,}", " ").trim();
        return s;
    }

    public static String key(String name) {
        return clean(name).toLowerCase(Locale.ROOT);
    }

    /** The character's record, made if new. */
    public static Character character(String name) {
        String k = key(name);
        Character c = data.characters.get(k);
        if (c == null) {
            c = new Character();
            c.name = clean(name);
            data.characters.put(k, c);
        }
        return c;
    }

    /** Every character with a wardrobe. */
    public static java.util.Collection<Character> all() {
        return data.characters.values();
    }

    public static Character find(String name) {
        return data.characters.get(key(name));
    }

    /** The hats seen in the hat closet, by id. */
    public static Map<String, HatInfo> hats() {
        return data.hats;
    }

    public static String lastCharacter() {
        return data.lastCharacter;
    }

    public static void setLastCharacter(String name) {
        String n = clean(name);
        if (n.equals(data.lastCharacter)) return;
        data.lastCharacter = n;
        save();
    }

    public static SavedSkin chosen(Character c) {
        if (c == null || c.chosenUrl.isBlank()) return null;
        for (SavedSkin s : c.skins) if (s.url.equals(c.chosenUrl)) return s;
        return null;
    }

    /** Keep a skin this character has worn; nothing changes if it is already saved. Returns true when it was new. */
    public static boolean remember(String name, Textures.Skin skin) {
        if (skin == null || name == null || clean(name).isBlank()) return false;
        Character c = character(name);
        for (SavedSkin s : c.skins) if (s.url.equals(skin.url()) || hash(s.url).equals(skin.hash())) return false;
        SavedSkin s = new SavedSkin();
        s.url = skin.url();
        s.model = skin.model();
        s.value = skin.value();
        s.signature = skin.signature();
        s.source = "seen";
        s.addedMs = System.currentTimeMillis();
        s.label = "Worn " + java.time.LocalDate.now();
        c.skins.add(s);
        save();
        return true;
    }

    /** Add an uploaded skin to a character; returns the saved entry (the existing one when it is already there). */
    public static SavedSkin add(String name, Textures.Skin skin, String label, String source) {
        Character c = character(name);
        for (SavedSkin s : c.skins) if (s.url.equals(skin.url())) return s;
        SavedSkin s = new SavedSkin();
        s.url = skin.url();
        s.model = skin.model();
        s.value = skin.value();
        s.signature = skin.signature();
        s.source = source;
        s.label = label == null || label.isBlank() ? "Added " + java.time.LocalDate.now() : label;
        s.addedMs = System.currentTimeMillis();
        c.skins.add(s);
        save();
        return s;
    }

    /** Put a repainted skin in place of an outfit, keeping its spot; returns whether it was the chosen one. */
    public static boolean replace(Character c, SavedSkin s, Textures.Skin skin, String label) {
        boolean wasChosen = c.chosenUrl.equals(s.url);
        s.url = skin.url();
        s.model = skin.model();
        s.value = skin.value();
        s.signature = skin.signature();
        if (label != null && !label.isBlank()) s.label = label;
        if (wasChosen) {
            c.chosenUrl = s.url;
            c.servedAs = "";
        }
        save();
        return wasChosen;
    }

    public static void remove(Character c, SavedSkin s) {
        c.skins.remove(s);
        if (c.chosenUrl.equals(s.url)) {
            c.chosenUrl = "";
            c.servedAs = "";
        }
        save();
    }

    public static void choose(Character c, SavedSkin s) {
        c.chosenUrl = s == null ? "" : s.url;
        c.servedAs = "";
        save();
    }

    public static String hash(String url) {
        int i = url.lastIndexOf('/');
        return i < 0 ? url : url.substring(i + 1);
    }
}
