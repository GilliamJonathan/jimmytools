package com.duelco.ui.screen;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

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

    /** In the new menu, the head currently shown (a click on it plays). */
    public static boolean isShown(ItemStack stack) {
        return SELECTED_MODEL.equals(model(stack));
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

    /** One of the new menu's detail rows for the shown character (Race, Occupation, Played), drawn over the hotbar. */
    public static boolean isStat(ItemStack stack) {
        return "lom:charmenu_icon".equals(model(stack)) && !isCreate(stack);
    }

    /** One of the new menu's wallet coins (lore: "Pennies: 12", "Silver: 3", "Gold: 1"). */
    public static boolean isCoin(ItemStack stack) {
        return model(stack).startsWith("lom:coin_");
    }

    private static String model(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        Identifier id = stack.get(DataComponents.ITEM_MODEL);
        return id == null ? "" : id.toString();
    }
}
