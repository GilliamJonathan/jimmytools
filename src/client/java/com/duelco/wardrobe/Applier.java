package com.duelco.wardrobe;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Knows which character is being played and puts the chosen skin on.
 *
 * <p>SneakyCharacterManager says "Loading character `Name`... Please Wait..." when a character is
 * picked, and "Loading your character... Please Wait..." on login, when it brings back the last one
 * played without naming it (so the name played last is remembered). The skin the server puts on
 * arrives a moment later as a profile update; once it has settled, the mod remembers it for that
 * character and, if a different skin was chosen, runs /skin with the chosen one.
 */
public final class Applier {
    private static final Pattern LOADING_NAMED = Pattern.compile("Loading character `([^`]+)`");
    private static final String LOADING_LAST = "Loading your character";
    /** How long to wait for the server's own skin before deciding what the character is wearing. */
    private static final long SETTLE_MIN_MS = 4000, SETTLE_MAX_MS = 15_000, APPLY_WATCH_MS = 90_000;

    private static String current = "";
    private static long loadedAt;
    private static String baseline; // the skin worn before the switch (the previous character's)
    private static boolean settled;
    private static String lastHash = "";
    /** A /skin sent by us: the next new skin is the server serving it. */
    private static Wardrobe.SavedSkin applying;
    private static long applyingSince;
    private static int tick;

    private Applier() {}

    public static String current() {
        return current;
    }

    /** True once the character being played is known and its skin has arrived. */
    public static boolean ready() {
        return settled && !current.isBlank();
    }

    /** A server line: notice a character being loaded. */
    public static void onLine(Component message) {
        if (message == null) return;
        String text = ChatFormatting.stripFormatting(message.getString());
        if (text == null) return;
        Matcher m = LOADING_NAMED.matcher(text);
        if (m.find()) {
            loading(m.group(1));
            return;
        }
        if (text.contains(LOADING_LAST)) loading(Wardrobe.lastCharacter());
    }

    /** Also called when a character tile is clicked in the selector, in case the server's line is missed. */
    public static void loading(String name) {
        if (name == null || Wardrobe.clean(name).isBlank()) return;
        current = Wardrobe.clean(name);
        Wardrobe.setLastCharacter(current);
        loadedAt = System.currentTimeMillis();
        Textures.Skin now = ownSkin();
        baseline = now == null ? null : now.hash();
        settled = false;
        applying = null;
        Hats.loading();
    }

    public static void reset() {
        current = "";
        settled = false;
        applying = null;
        loadedAt = 0;
        lastHash = "";
    }

    public static void onEndTick(Minecraft mc) {
        if (mc.player == null || mc.getConnection() == null) {
            if (!current.isEmpty()) reset();
            return;
        }
        if (++tick % 20 != 0) return;
        Textures.Skin own = ownSkin();
        long now = System.currentTimeMillis();
        if (!settled) {
            if (current.isBlank() || loadedAt == 0) return;
            long waited = now - loadedAt;
            boolean changed = own != null && baseline != null && !own.hash().equals(baseline);
            boolean firstSeen = own != null && baseline == null && waited > SETTLE_MIN_MS;
            if (changed || firstSeen || waited > SETTLE_MAX_MS) settle(own);
            return;
        }
        if (own == null || own.hash().equals(lastHash)) return;
        lastHash = own.hash();
        Wardrobe.Character c = Wardrobe.find(current);
        if (applying != null && now - applyingSince < APPLY_WATCH_MS) {
            // The server has put our choice on. Its link may differ from ours for the same picture.
            if (c != null && !own.hash().equals(Wardrobe.hash(applying.url))) {
                c.servedAs = own.url();
                Wardrobe.save();
            }
            applying = null;
            return;
        }
        applying = null;
        // Changed by hand (a /skin of your own): keep it for this character too.
        if (c == null || !own.hash().equals(Wardrobe.hash(c.servedAs))) Wardrobe.remember(current, own);
    }

    private static void settle(Textures.Skin own) {
        settled = true;
        lastHash = own == null ? "" : own.hash();
        Wardrobe.Character c = Wardrobe.find(current);
        if (own != null && (c == null || !own.hash().equals(Wardrobe.hash(c.servedAs)))) Wardrobe.remember(current, own);
        c = Wardrobe.find(current);
        Wardrobe.SavedSkin chosen = Wardrobe.chosen(c);
        if (chosen != null && !wearing(c, chosen, own)) apply(chosen);
        Hats.wear(chosen);
    }

    /** Whether what is worn now is the chosen skin (by its own link, or the link the server served it under). */
    static boolean wearing(Wardrobe.Character c, Wardrobe.SavedSkin chosen, Textures.Skin own) {
        if (own == null || chosen == null) return false;
        return own.hash().equals(Wardrobe.hash(chosen.url)) || (!c.servedAs.isBlank() && own.hash().equals(Wardrobe.hash(c.servedAs)));
    }

    /** Put a saved skin on the character being played, now. */
    public static void apply(Wardrobe.SavedSkin skin) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;
        applying = skin;
        applyingSince = System.currentTimeMillis();
        mc.getConnection().sendCommand("skin " + skin.url + " " + ("slim".equals(skin.model) ? "slim" : "classic"));
        say("Putting on " + skin.label + " for " + current + ".");
    }

    /** A skin was chosen in the wardrobe: if that character is the one being played, put it on now. */
    public static void chosenFor(Wardrobe.Character c) {
        if (!ready() || !Wardrobe.key(c.name).equals(Wardrobe.key(current))) return;
        Wardrobe.SavedSkin chosen = Wardrobe.chosen(c);
        if (chosen != null && !wearing(c, chosen, ownSkin())) apply(chosen);
        if (chosen != null) Hats.wear(chosen);
    }

    /** The skin the player's own profile wears, as the server last sent it. */
    public static Textures.Skin ownSkin() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        return info == null ? null : Textures.of(info.getProfile());
    }

    static void say(String text) {
        WardrobeFeature.LOGGER.info("[Wardrobe] {}", text);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal("[Wardrobe] ").withStyle(s -> s.withColor(0xFFD23F))
                .append(Component.literal(text).withStyle(ChatFormatting.GRAY)));
        }
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
