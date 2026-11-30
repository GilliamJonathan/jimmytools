package com.duelco.ui.screen;

import com.duelco.config.ModConfig;
import com.duelco.wardrobe.Applier;
import com.duelco.wardrobe.Hats;
import com.duelco.wardrobe.Wardrobe;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * An outfit's hat choice, as the painter's hat picker steps through it: leave the hat alone, no hat, then every hat
 * owned (from the hat closet, see {@link Hats#scan}). A choice is a hat id, "" for no hat, or {@link #FREE}.
 */
final class HatPicker {
    /** Leave the hat alone with this outfit. */
    static final String FREE = "\u0000free";

    private HatPicker() {}

    /** The hat a figure wears for a choice: the hat itself, or with "leave alone" the hat on now (if this character is played). */
    static ItemStack shown(String character, String hat, boolean free) {
        if (!ModConfig.areWardrobeHatsEnabled) return ItemStack.EMPTY;
        if (free) {
            Minecraft mc = Minecraft.getInstance();
            boolean playing = Applier.ready() && Wardrobe.key(Applier.current()).equals(Wardrobe.key(character));
            return playing && mc.player != null ? mc.player.getItemBySlot(EquipmentSlot.HEAD) : ItemStack.EMPTY;
        }
        return Hats.validId(hat) ? Hats.stack(hat) : ItemStack.EMPTY;
    }

    static String label(String hat, boolean free) {
        if (free) return "Leave alone";
        if (hat == null || !Hats.validId(hat)) return "Not known yet";
        return hat.isEmpty() ? "No hat" : Hats.label(hat);
    }

    /** The choice {@code dir} steps on from this one: {@link #FREE}, "" or a hat id. */
    static String next(String hat, boolean free, int dir) {
        List<String> options = new ArrayList<>();
        options.add(FREE);
        options.add("");
        options.addAll(Hats.known());
        if (hat != null && Hats.validId(hat) && !options.contains(hat)) options.add(hat);
        int now = free ? 0 : hat == null || !Hats.validId(hat) ? -1 : options.indexOf(hat);
        return options.get(Math.floorMod(now + dir, options.size()));
    }

    /** True until the hat closet has been read: the picker reads it before its first step. */
    static boolean needsScan() {
        return Wardrobe.hats().isEmpty() && !Hats.scanned();
    }
}
