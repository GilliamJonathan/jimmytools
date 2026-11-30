package com.duelco.wardrobe;

import com.duelco.config.ModConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Each outfit remembers the hat worn with it, and puts it on (or takes it off) when the outfit goes on.
 *
 * <p>Hats on LoM come from SneakyInventoryUtils' hat closet ({@code /hat}): a chest titled "Wardrobe"
 * whose first slot is "Remove Hat", then every hat owned. Clicking a hat hands over the hat as an item,
 * and a left-click with it in the main hand puts it on the head (using up the item). The worn hat is the
 * helmet slot; no hat is a placeholder drawn with the {@code lom:invisible} model.
 *
 * <p>Learning: while the chosen outfit is worn, whatever hat is on the head becomes that outfit's hat.
 * Putting on: when the outfit is put on (character loaded, or chosen in the wardrobe), the mod drives the
 * closet as above. Nothing is learnt until that has finished, so the old hat is never taken for the new outfit.
 *
 * <p>Started from the wardrobe or the painter (a {@link Stays} screen), the closet is worked behind it: the closet's
 * screen and its closing are kept off the screen ({@link #keepsScreen}), so the wardrobe stays up throughout.
 */
public final class Hats {
    /** A screen that stays up while the hat closet is worked behind it. */
    public interface Stays {}

    private static final Identifier INVISIBLE = Identifier.fromNamespaceAndPath("lom", "invisible");
    private static final String MENU_TITLE = "Wardrobe";

    private enum Step { IDLE, WAIT_CLEAR, WAIT_MENU, WAIT_ITEM, AIM, WAIT_WORN, SCAN }

    private static Step step = Step.IDLE;
    private static String want; // "" for no hat
    private static long stepAt;
    private static int ticks, pages, swings;
    private static int prevSelected = -1, swappedFrom = -1;
    private static float savedPitch = Float.NaN;
    /** False from a character load until the outfit's hat has been put on: no learning meanwhile. */
    private static boolean armed;
    /** Whether the hat closet has been read this session. */
    private static boolean scanned;
    /** The hat items seen this session, by id: drawn as they are, rather than rebuilt from the saved model. */
    private static final Map<String, ItemStack> SEEN = new HashMap<>();

    /** The screen the closet is worked behind, or null to let the closet show. */
    private static Screen cover;
    /** The closet's menu, when its screen was kept off. */
    private static AbstractContainerMenu hiddenCloset;
    /** Until when the closet's closing (which would close the cover) is expected; see {@link #keepsScreen}. */
    private static long closingUntil;

    private Hats() {}

    // ---- The hats owned ----

    /** Keep a closet icon (or a hat item in the inventory) in the list of hats. */
    private static void record(ItemStack s) {
        String id = hatId(s);
        if (!id.startsWith("hat-")) return; // the closet's own buttons, and anything that isn't a hat
        SEEN.put(id, s.copyWithCount(1));
        String name = hatName(s);
        Identifier model = s.get(DataComponents.ITEM_MODEL);
        Wardrobe.HatInfo info = Wardrobe.hats().get(id);
        if (info != null && info.name.equals(name) && (model == null || info.model.equals(model.toString()))) return;
        if (info == null) info = new Wardrobe.HatInfo();
        info.name = name;
        if (model != null) info.model = model.toString();
        Wardrobe.hats().put(id, info);
        Wardrobe.save();
    }

    private static void recordMenu(AbstractContainerMenu menu) {
        int chest = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < chest; i++) record(menu.getSlot(i).getItem());
    }

    private static boolean isCloset(Screen sc) {
        return sc instanceof AbstractContainerScreen<?> && sc.getTitle() != null && MENU_TITLE.equals(sc.getTitle().getString().trim());
    }

    /** The open hat closet's menu (shown, or kept behind the cover), or null. */
    private static AbstractContainerMenu closet(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) return null;
        if (hiddenCloset != null && p.containerMenu == hiddenCloset) return hiddenCloset;
        Screen sc = mc.gui.screen();
        return isCloset(sc) ? ((AbstractContainerScreen<?>) sc).getMenu() : null;
    }

    /** Close the closet; if it is behind the cover, the cover stays. */
    private static void closeCloset(Minecraft mc) {
        if (mc.player == null || closet(mc) == null) return;
        closingUntil = System.currentTimeMillis() + 3000;
        mc.player.closeContainer();
    }

    /**
     * Called as a screen is about to be shown (GuiMixin): true keeps the current one instead. While the closet is
     * worked behind the wardrobe, its screen isn't shown (its menu is still the open one), and its closing (no screen)
     * doesn't close the wardrobe.
     */
    public static boolean keepsScreen(Screen next) {
        Minecraft mc = Minecraft.getInstance();
        Screen now = mc.gui.screen();
        // the closet's closing, which can land just after a run has finished
        if (next == null && now instanceof Stays && System.currentTimeMillis() < closingUntil) {
            closingUntil = 0;
            hiddenCloset = null;
            return true;
        }
        if (cover != null && now == cover && step != Step.IDLE && isCloset(next)) {
            hiddenCloset = ((AbstractContainerScreen<?>) next).getMenu();
            return true;
        }
        return false;
    }

    /** Whether the hat closet has been read this session (by {@link #scan}). */
    public static boolean scanned() {
        return scanned;
    }

    /** Every hat known, by name. */
    public static List<String> known() {
        List<String> ids = new ArrayList<>(Wardrobe.hats().keySet());
        ids.sort(Comparator.comparing(Hats::label, String.CASE_INSENSITIVE_ORDER));
        return ids;
    }

    /** A hat to draw on the wardrobe's figure: the item itself if seen this session, else one rebuilt from its model. */
    public static ItemStack stack(String id) {
        if (id == null || id.isEmpty()) return ItemStack.EMPTY;
        ItemStack seen = SEEN.get(id);
        if (seen != null) return seen;
        Wardrobe.HatInfo info = Wardrobe.hats().get(id);
        Identifier model = info == null || info.model.isEmpty() ? null : Identifier.tryParse(info.model);
        if (model == null) return ItemStack.EMPTY;
        ItemStack s = new ItemStack(Items.PAPER);
        s.set(DataComponents.ITEM_MODEL, model);
        return s;
    }

    /** Look through the hat closet for every hat owned: opens /hat, reads each page and closes it, behind the screen open now. */
    public static void scan() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.player == null) return;
        cancel();
        scanned = true;
        pages = 0;
        coverWith(mc);
        mc.getConnection().sendCommand("hat");
        go(Step.SCAN);
    }

    private static void scanDone(Minecraft mc, String failure) {
        closeCloset(mc);
        step = Step.IDLE;
        cover = null;
        if (failure != null) Applier.say(failure);
    }

    /** Work the closet behind the screen open now, if it's one that stays; else the closet shows as usual. */
    private static void coverWith(Minecraft mc) {
        Screen sc = mc.gui.screen();
        cover = sc instanceof Stays ? sc : null;
        hiddenCloset = null;
        closingUntil = 0;
    }

    // ---- Which hat ----

    /** The hat on the head now: its id, or "" for none. */
    public static String worn() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return "";
        return hatId(p.getItemBySlot(EquipmentSlot.HEAD));
    }

    /**
     * Which hat an item is, the same for the closet icon, the item in hand and the hat on the head: the
     * SneakyItems key ("hat-CowboyHat") kept in the item's custom data, else its model. Not the name: the
     * server renames every worn hat "Select an option".
     */
    public static String hatId(ItemStack s) {
        if (s == null || s.isEmpty()) return "";
        Identifier model = s.get(DataComponents.ITEM_MODEL);
        if (INVISIBLE.equals(model)) return "";
        CustomData data = s.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            CompoundTag bukkit = data.copyTag().getCompound("PublicBukkitValues").orElse(null);
            if (bukkit != null) {
                for (String k : bukkit.keySet()) {
                    if (!k.endsWith(":magicitem")) continue;
                    String key = bukkit.getStringOr(k, "");
                    if (key.isEmpty()) continue;
                    // the Paladin Scouter is worn as hat-PaladinScouter2/3 for its heights
                    return key.startsWith("hat-PaladinScouter") ? "hat-PaladinScouter" : key;
                }
            }
        }
        return model == null ? "item:" + s.getItem() : "model:" + model;
    }

    /** True for a hat id this version can match; older versions saved names, which are no use now. */
    public static boolean validId(String id) {
        return id == null || id.isEmpty() || id.startsWith("hat-") || id.startsWith("model:") || id.startsWith("item:");
    }

    /** A readable name for a hat id: its name in the closet, else made from the id ("hat-CowboyHat" is "Cowboy Hat"). */
    public static String label(String id) {
        if (id == null || id.isEmpty()) return "no hat";
        Wardrobe.HatInfo info = Wardrobe.hats().get(id);
        if (info != null && !info.name.isEmpty()) return info.name;
        String s = id.startsWith("hat-") ? id.substring(4) : id.startsWith("model:") ? id.substring(id.lastIndexOf('/') + 1) : id;
        s = s.replace('_', ' ').replaceAll("([a-z])([A-Z0-9])", "$1 $2").trim();
        return s.isEmpty() ? id : s;
    }

    static String hatName(ItemStack s) {
        if (s == null || s.isEmpty()) return "";
        String n = ChatFormatting.stripFormatting(s.getHoverName().getString());
        return n == null ? "" : n.trim();
    }

    // ---- Putting it on ----

    /** A character is being loaded: hold learning until its outfit's hat is sorted. */
    static void loading() {
        armed = false;
        cancel();
    }

    public static boolean busy() {
        return step != Step.IDLE;
    }

    /**
     * The outfit is going on: put its hat on, or take the hat off, if that differs from now. From the wardrobe or the
     * painter this starts at once, behind it; otherwise it waits for any open screen to close.
     */
    public static void wear(Wardrobe.SavedSkin outfit) {
        if (!ModConfig.areWardrobeHatsEnabled || outfit == null || outfit.hatFree || !validId(outfit.hat) || outfit.hat == null || outfit.hat.equals(worn())) {
            armed = true;
            return;
        }
        cancel();
        want = outfit.hat;
        armed = false;
        coverWith(Minecraft.getInstance());
        go(Step.WAIT_CLEAR);
        Applier.say(want.isEmpty() ? "Taking the hat off for " + outfit.label + "." : "Putting on " + label(want) + " for " + outfit.label + ".");
    }

    private static void go(Step s) {
        step = s;
        stepAt = System.currentTimeMillis();
        ticks = 0;
    }

    private static void cancel() {
        if (step == Step.IDLE) return;
        closeCloset(Minecraft.getInstance());
        restore();
        step = Step.IDLE;
        cover = null;
    }

    private static void finish(String failure) {
        closeCloset(Minecraft.getInstance());
        restore();
        step = Step.IDLE;
        cover = null;
        armed = true;
        if (failure != null) Applier.say(failure);
    }

    /** Put the hand and the view back the way they were. */
    private static void restore() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.gameMode == null) return;
        int hotbar = p.getInventory().getSelectedSlot();
        // swapping the same two slots again undoes the swap: with the hat used up, the old item comes back
        // to the hand; with the hat still there, both go back where they were
        if (swappedFrom >= 0) mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, swappedFrom, hotbar, ContainerInput.SWAP, p);
        if (prevSelected >= 0) p.getInventory().setSelectedSlot(prevSelected);
        if (!Float.isNaN(savedPitch)) p.setXRot(savedPitch);
        swappedFrom = -1;
        prevSelected = -1;
        savedPitch = Float.NaN;
    }

    public static void onEndTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.getConnection() == null || mc.gameMode == null) {
            step = Step.IDLE;
            cover = null;
            armed = false;
            return;
        }
        // the cover closed (Esc) partway: carry on with nothing to keep up
        if (cover != null && mc.gui.screen() != cover) cover = null;
        ticks++;
        long since = System.currentTimeMillis() - stepAt;
        switch (step) {
            case IDLE -> {
                // the closet opened by hand: note the hats in it
                AbstractContainerMenu open = closet(mc);
                if (open != null) {
                    if (ticks % 10 == 0) recordMenu(open);
                } else {
                    learn(mc);
                }
            }
            case SCAN -> {
                if (since > 8000) {
                    scanDone(mc, "The hat closet did not open.");
                    return;
                }
                AbstractContainerMenu menu = closet(mc);
                if (menu == null || ticks < 4) return; // let the items arrive
                recordMenu(menu);
                if (nextPage(mc, menu)) {
                    stepAt = System.currentTimeMillis();
                    return;
                }
                scanDone(mc, null);
            }
            case WAIT_CLEAR -> {
                if (cover == null) {
                    // wait for any open screen (the character select, a chest) to close, then a second's quiet
                    if (mc.gui.screen() != null) {
                        ticks = 0;
                        if (since > 120_000) finish(null);
                        return;
                    }
                    if (ticks < 20) return;
                }
                pages = 0;
                mc.getConnection().sendCommand("hat");
                go(Step.WAIT_MENU);
            }
            case WAIT_MENU -> {
                if (since > 6000) {
                    finish("The hat closet did not open.");
                    return;
                }
                AbstractContainerMenu menu = closet(mc);
                if (menu == null || ticks < 4) return; // let the items arrive
                recordMenu(menu);
                int chest = Math.max(0, menu.slots.size() - 36);
                if (want.isEmpty()) { // "Remove Hat" is always the first option
                    click(mc, menu, 0);
                    go(Step.WAIT_WORN);
                    return;
                }
                for (int i = 0; i < chest; i++) {
                    if (hatId(menu.getSlot(i).getItem()).equals(want)) {
                        click(mc, menu, i);
                        go(Step.WAIT_ITEM);
                        return;
                    }
                }
                if (nextPage(mc, menu)) return;
                StringBuilder seen = new StringBuilder();
                for (int i = 0; i < chest; i++) if (!menu.getSlot(i).getItem().isEmpty()) seen.append(i).append("=").append(hatId(menu.getSlot(i).getItem())).append(" ");
                WardrobeFeature.LOGGER.info("[Wardrobe] looking for {}; the closet holds {}", want, seen);
                finish("Could not find " + label(want) + " in your hats.");
            }
            case WAIT_ITEM -> {
                if (since > 6000) {
                    finish("The hat did not arrive (is your inventory full?).");
                    return;
                }
                if (closet(mc) != null) return; // the server closes it as it hands the hat over
                int found = -1;
                for (int i = 0; i < 36; i++) if (hatId(p.getInventory().getItem(i)).equals(want)) { found = i; break; }
                if (found < 0) return;
                prevSelected = p.getInventory().getSelectedSlot();
                if (found < 9) {
                    p.getInventory().setSelectedSlot(found);
                } else {
                    // swap it into the hand's hotbar slot; the item there goes where the hat was, and back after
                    mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, found, prevSelected, ContainerInput.SWAP, p);
                    swappedFrom = found;
                }
                go(Step.AIM);
            }
            case AIM -> {
                if (since > 4000) {
                    finish("Could not get the hat into your hand.");
                    return;
                }
                if (!hatId(p.getMainHandItem()).equals(want)) return;
                // the hat goes on with a left-click at nothing: look up if a block or someone is in the way
                if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) {
                    if (Float.isNaN(savedPitch)) savedPitch = p.getXRot();
                    p.setXRot(-90f);
                    return;
                }
                if (ticks < 3) return; // let the new slot and view reach the server first
                p.swing(InteractionHand.MAIN_HAND);
                swings = 1;
                go(Step.WAIT_WORN);
            }
            case WAIT_WORN -> {
                if (worn().equals(want)) {
                    finish(null);
                    return;
                }
                if (!want.isEmpty() && since > 1500 * swings && swings < 3 && hatId(p.getMainHandItem()).equals(want)) {
                    p.swing(InteractionHand.MAIN_HAND);
                    swings++;
                }
                if (since > 5000) finish("The hat did not go on.");
            }
        }
    }

    /** Turn the closet to its next page, if there is one; true if it turned. */
    private static boolean nextPage(Minecraft mc, AbstractContainerMenu menu) {
        int chest = Math.max(0, menu.slots.size() - 36);
        if (chest > 53 && "Next Page".equalsIgnoreCase(hatName(menu.getSlot(53).getItem())) && pages++ < 20) {
            click(mc, menu, 53);
            ticks = 0;
            return true;
        }
        return false;
    }

    private static void click(Minecraft mc, AbstractContainerMenu menu, int slot) {
        // a pick closes the closet (the server does it): that closing mustn't close the wardrobe in front
        if (slot != 53) closingUntil = System.currentTimeMillis() + 3000;
        mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.PICKUP, mc.player);
    }

    private static int learnTick;

    /** While the chosen outfit is worn, remember the hat on the head for it. */
    private static void learn(Minecraft mc) {
        if (!ModConfig.areWardrobeHatsEnabled || !armed || ++learnTick % 20 != 0 || !Applier.ready() || mc.gui.screen() != null) return;
        Wardrobe.Character c = Wardrobe.find(Applier.current());
        Wardrobe.SavedSkin chosen = Wardrobe.chosen(c);
        if (chosen == null || chosen.hatFree || !Applier.wearing(c, chosen, Applier.ownSkin())) return;
        String now = worn();
        if (now.equals(chosen.hat)) return;
        chosen.hat = now;
        WardrobeFeature.LOGGER.info("[Wardrobe] {} goes with hat {}", chosen.label, now.isEmpty() ? "(none)" : now);
        Wardrobe.save();
    }
}
