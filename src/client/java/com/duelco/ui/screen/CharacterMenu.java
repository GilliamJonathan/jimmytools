package com.duelco.ui.screen;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/**
 * Tells SneakyCharacterManager's character menu apart, in both its forms.
 *
 * <p>The old menu is a plain chest titled "&lt;name&gt;'s Characters" holding a head per character; a left-click on one
 * plays it.
 *
 * <p>The menu rebuilt in late November 2026 draws itself: its title is a picture made of glyphs in a pack font, with the
 * text "Characters" kerned letter by letter with private-use spacing characters, followed by the shown character's
 * details and a PLAY or PLAYING button. Slot 0 and slot 45 hold the background pictures ({@code lom:charmenu_top},
 * {@code lom:charmenu_panel}), the heads sit in slots 1 to 44, and the one shown carries the item model
 * {@code lom:charmenu_head_selected}. A left-click on a head only shows it (the server reopens the menu with a new
 * title); a second left-click on the shown head plays it. The shown head starts as the character being played.
 */
public final class CharacterMenu {
    private static final String OLD_SUFFIX = "'s Characters";
    private static final String NEW_TITLE = "Characters";
    private static final String NEW_ADMIN = "Characters (admin)";
    private static final String SELECTED_MODEL = "lom:charmenu_head_selected";
    private static final String PORTRAIT_MODEL = "lom:charmenu_portrait";
    private static final String DEAD_SUFFIX = " (DEAD)";
    /** The pack's left-click glyph that starts the server's click hints. */
    private static final char CLICK_GLYPH = '';
    private static final String PICTURE_PREFIX = "lom:charmenu_";
    private static final String INVISIBLE_MODEL = "lom:invisible";

    private CharacterMenu() {}

    /** Whether a screen title is the character menu's, old or new (the admin view of someone else's is left alone). */
    public static boolean is(Component title) {
        return isOld(title) || isNew(title);
    }

    public static boolean isOld(Component title) {
        return title != null && title.getString().endsWith(OLD_SUFFIX);
    }

    public static boolean isNew(Component title) {
        if (title == null) return false;
        String text = plain(title);
        return text.startsWith(NEW_TITLE) && !text.startsWith(NEW_ADMIN);
    }

    /** Whose characters these are: the old title names them; the new one is only ever your own. */
    public static String owner(Component title, String self) {
        if (isOld(title)) {
            String text = title.getString();
            return text.substring(0, text.length() - OLD_SUFFIX.length());
        }
        return self;
    }

    /** The new title's button reads PLAYING when the character shown is the one being played. */
    public static boolean showsPlaying(Component title) {
        return isNew(title) && plain(title).contains("PLAYING");
    }

    /** The title's text without the pack font's spacing and kerning characters (Unicode private use area). */
    static String plain(Component title) {
        String text = title.getString();
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '' || c > '') sb.append(c);
        }
        return sb.toString().trim();
    }

    /**
     * In the new menu, whether this chest head is the one currently shown (a click on it plays). The November build
     * gave it the item model {@code lom:charmenu_head_selected}; the December one draws a frame in the title instead
     * and sends a portrait head ({@code lom:charmenu_portrait}, named after the shown character) into the player's
     * own slots, so the shown head is the chest head with the portrait's name.
     */
    public static boolean isShown(AbstractContainerMenu menu, ItemStack stack) {
        if (!isCharacter(stack)) return false;
        if (SELECTED_MODEL.equals(model(stack))) return true;
        if (model(stack).startsWith(PORTRAIT_MODEL) || menu == null) return false;
        String shown = shownName(menu);
        String name = stack.getHoverName().getString();
        return shown != null && (shown.equals(name) || (shown + DEAD_SUFFIX).equals(name));
    }

    /** The name on the December menu's portrait head (alive or dead), or null (November menu, or not sent yet). */
    public static String shownName(AbstractContainerMenu menu) {
        for (Slot s : menu.slots) {
            if (s.container == menu.getSlot(0).container) continue;
            ItemStack st = s.getItem();
            if (model(st).startsWith(PORTRAIT_MODEL)) return st.getHoverName().getString();
        }
        return null;
    }

    /** A character tile: a head, or (5 Dec build) a dead character's icon, "Name (DEAD)", which has no skin. */
    public static boolean isCharacter(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.has(DataComponents.PROFILE) || isDead(stack);
    }

    public static boolean isDead(ItemStack stack) {
        return stack != null && !stack.isEmpty() && !stack.has(DataComponents.PROFILE)
                && stack.getHoverName().getString().endsWith(DEAD_SUFFIX);
    }

    // ---- The 5 December build: F moves characters, and race / title and pronouns can be changed ----

    /** The panel rows that open the server's race picker and its title and pronouns page (raw slots). */
    public static final int RACE_SLOT = 72, IDENTITY_SLOT = 73;

    /**
     * Whether F on a character picks it up to move it (5 December build) rather than starting its deletion (the
     * builds before, which had deletion in this menu; it is gone from this one).
     */
    public static boolean fMoves(AbstractContainerMenu menu, Component title) {
        if (title != null && plain(title).contains("Moving ")) return true;
        if (isOption(menu, IDENTITY_SLOT)) return true;
        int chest = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < chest; i++) {
            for (String line : lore(menu.getSlot(i).getItem())) {
                if (line.startsWith("F ") && (line.contains("move") || line.contains("Move") || line.contains("Put it back"))) return true;
            }
        }
        return false;
    }

    /** Whether a character is picked up for moving: the next F on a character (or on Create) puts it there. */
    public static boolean moving(Component title) {
        return isNew(title) && plain(title).contains("Moving ");
    }

    /** Whether Jimmy's tile (he stays first and cannot be moved). */
    public static boolean isJimmy(ItemStack stack) {
        for (String line : lore(stack)) if (line.contains("Everyone has a Jimmy")) return true;
        return false;
    }

    /** Whether the panel holds the race or the title and pronouns row (raw slot 72 or 73). */
    public static boolean isOption(AbstractContainerMenu menu, int raw) {
        if (raw >= menu.slots.size()) return false;
        String name = menu.getSlot(raw).getItem().getHoverName().getString();
        ItemStack st = menu.getSlot(raw).getItem();
        if (st.isEmpty()) return false;
        return raw == RACE_SLOT ? name.startsWith("Race:") : name.startsWith("Title & Pronouns");
    }

    /** The server's reason that option can't be used now ("Play this character to change its race."), or null. */
    public static String refusal(AbstractContainerMenu menu, int raw) {
        if (!isOption(menu, raw)) return "";
        List<String> lines = lore(menu.getSlot(raw).getItem());
        for (String line : lines) if (line.indexOf(CLICK_GLYPH) >= 0) return null;
        return lines.isEmpty() ? "" : lines.getLast();
    }

    /** Whether a lore line is a click hint (it starts with the pack's mouse glyph). */
    public static boolean isClickHint(String line) {
        return line.indexOf(CLICK_GLYPH) >= 0;
    }

    static List<String> lore(ItemStack stack) {
        List<String> out = new java.util.ArrayList<>();
        if (stack == null || stack.isEmpty()) return out;
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) for (Component c : lore.lines()) out.add(c.getString());
        return out;
    }

    /**
     * Whether a chest item belongs on the roster: everything but the new menu's background pictures (the heads,
     * the create and page buttons stay).
     */
    public static boolean isTile(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.has(DataComponents.PROFILE)) return true;
        String model = model(stack);
        if (model.equals(INVISIBLE_MODEL)) return false;
        return !model.startsWith(PICTURE_PREFIX) || model.equals("lom:charmenu_icon");
    }

    /** The "Create Character" button (the new menu puts one in every free character slot). */
    public static boolean isCreate(ItemStack stack) {
        return stack != null && !stack.isEmpty() && !stack.has(DataComponents.PROFILE)
                && stack.getHoverName().getString().toLowerCase(java.util.Locale.ROOT).contains("create character");
    }

    /**
     * One of the new menu's detail rows for the shown character, sent into the player's own slots. The November build
     * drew them as icons named "Race" with the value in the lore; the December one sends invisible items named
     * "Race: Elf", "Played: 3h", "Total level: 40" (the PLAY button among them is left out by the caller).
     */
    public static boolean isStat(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.has(DataComponents.PROFILE) || isCoin(stack)) return false;
        if ("lom:charmenu_icon".equals(model(stack))) return !isCreate(stack);
        String name = stack.getHoverName().getString();
        return name.contains(":") || name.startsWith("Title & Pronouns");
    }

    /** One of the wallet rows: "Pennies: 12", "Silver: 3", "Gold: 1" (a coin item in November, invisible since December). */
    public static boolean isCoin(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return model(stack).startsWith("lom:coin_") || coinModel(stack) != null;
    }

    /** The coin picture for a wallet row, by its name: lom:coin_copper, _silver or _gold; null when it is not one. */
    public static String coinModel(ItemStack stack) {
        String name = stack.getHoverName().getString().trim().toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith("pennies:")) return "lom:coin_copper";
        if (name.startsWith("silver:")) return "lom:coin_silver";
        if (name.startsWith("gold:")) return "lom:coin_gold";
        return null;
    }

    private static String model(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        Identifier id = stack.get(DataComponents.ITEM_MODEL);
        return id == null ? "" : id.toString();
    }
}
