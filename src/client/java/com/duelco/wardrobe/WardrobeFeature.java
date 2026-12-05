package com.duelco.wardrobe;

import com.duelco.config.ModConfig;
import com.duelco.mixin.client.ContainerScreenAccessor;
import com.duelco.ui.screen.CharacterMenu;
import com.duelco.ui.screen.CharacterSelectScreen;
import com.duelco.ui.screen.WardrobeScreen;
import com.duelco.util.ServerUtils;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

/**
 * Character Wardrobe: saved skins (and hats) per character. Right-click a character in the character select to open
 * its wardrobe, add outfits from a PNG, an image link or the paint screen, and the chosen one is put on whenever that
 * character is played.
 *
 * <p>The character select is SneakyCharacterManager's character menu (the old "&lt;player&gt;'s Characters" chest or the
 * rebuilt one, see {@link CharacterMenu}), or {@link CharacterSelectScreen} over the same menu. Every character tile is a
 * head with that character's skin; each skin seen there is remembered.
 */
public final class WardrobeFeature {
    public static final String MOD_ID = "jimmytools";
    public static final Logger LOGGER = LoggerFactory.getLogger("jimmytools-wardrobe");
    /** config/jimmytools/wardrobe: the wardrobe file, cached skins and painted outfits. */
    public static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("jimmytools").resolve("wardrobe");

    private WardrobeFeature() {}

    public static boolean enabled() {
        return ModConfig.isWardrobeEnabled && ServerUtils.isLordsServer();
    }

    public static void init() {
        importStandalone();
        Wardrobe.load();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (ModConfig.isWardrobeEnabled) Applier.onLine(message);
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!ModConfig.isWardrobeEnabled) return;
            Applier.onEndTick(mc);
            Hats.onEndTick(mc);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> Applier.reset());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) ->
            dispatcher.register(ClientCommands.literal("wardrobe")
                .executes(ctx -> open(Applier.current().isBlank() ? Wardrobe.lastCharacter() : Applier.current()))
                .then(ClientCommands.argument("character", StringArgumentType.greedyString())
                    .executes(ctx -> open(StringArgumentType.getString(ctx, "character"))))));
        hookPlainSelector();
    }

    private static int open(String name) {
        if (name == null || Wardrobe.clean(name).isBlank()) {
            Applier.say("Which character? Right-click one in the character select, or /wardrobe <name>.");
            return 0;
        }
        Minecraft mc = Minecraft.getInstance();
        // the chat screen closes after a command runs: open on the next tick
        mc.execute(() -> mc.gui.setScreen(new WardrobeScreen(name)));
        return 1;
    }

    // ---- The character select ----

    /** Whether a character tile (by its name) is the character being played, as far as the wardrobe knows. */
    public static boolean isPlaying(String tileName) {
        String now = Applier.current();
        return enabled() && !now.isBlank() && Wardrobe.key(tileName).equals(Wardrobe.key(now));
    }

    /** Whether the wardrobe knows which character is being played (so the character select can mark them). */
    public static boolean knowsPlaying() {
        return enabled() && !Applier.current().isBlank();
    }

    public static boolean isSelector(Screen screen) {
        return screen instanceof AbstractContainerScreen<?> && CharacterMenu.is(screen.getTitle());
    }

    /** The new character menu's button reads PLAYING over this character: if nothing else has said who it is, now we know. */
    public static void menuShowsPlaying(String tileName) {
        if (enabled()) Applier.playing(tileName);
    }

    /** Remember the skin on every character tile (the chest part of the menu, not the player's own slots). */
    public static void rememberAll(AbstractContainerMenu menu) {
        if (!enabled()) return;
        int chest = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < chest; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            ResolvableProfile profile = stack.get(DataComponents.PROFILE);
            if (profile == null) continue;
            Wardrobe.remember(stack.getHoverName().getString(), Textures.of(profile.partialProfile()));
        }
    }

    /**
     * A click on a character tile. Right-click, which the server ignores, opens that character's wardrobe (returns
     * true: the click is used up). Left-click is the server's pick, and tells the wardrobe which character is next.
     */
    public static boolean tileClicked(Minecraft mc, ItemStack stack, int button) {
        if (!enabled() || stack == null || stack.isEmpty() || !stack.has(DataComponents.PROFILE)) return false;
        String name = Wardrobe.clean(stack.getHoverName().getString());
        if (name.isBlank()) return false;
        if (button == 1) {
            ResolvableProfile profile = stack.get(DataComponents.PROFILE);
            if (profile != null) Wardrobe.remember(name, Textures.of(profile.partialProfile()));
            if (mc.player != null) mc.player.closeContainer();
            mc.gui.setScreen(new WardrobeScreen(name));
            return true;
        }
        if (button == 0) Applier.loading(name);
        return false;
    }

    /** The server's own chest, when the custom character select is turned off. */
    private static void hookPlainSelector() {
        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (screen instanceof CharacterSelectScreen || !isSelector(screen)) return;
            AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
            int[] ticks = {0};
            boolean newMenu = CharacterMenu.isNew(screen.getTitle());
            boolean showsPlaying = CharacterMenu.showsPlaying(screen.getTitle());
            ScreenEvents.afterTick(screen).register(sc -> {
                if (++ticks[0] % 10 != 0) return;
                rememberAll(container.getMenu());
                ItemStack shown = showsPlaying ? shownHead(container.getMenu()) : ItemStack.EMPTY;
                if (!shown.isEmpty()) menuShowsPlaying(shown.getHoverName().getString());
            });
            ScreenMouseEvents.allowMouseClick(screen).register((sc, event) -> {
                Slot slot = ((ContainerScreenAccessor) container).jimmytools$hoveredSlot();
                if (slot == null) return true;
                if (newMenu && event.button() == 0) {
                    // The new menu plays on a click of the head already shown, or of its PLAY button (the first
                    // three hotbar slots, drawn over by the menu); a click on another head only shows that one
                    AbstractContainerMenu menu = container.getMenu();
                    ItemStack stack = slot.getItem();
                    if (slot.index >= PLAY_FIRST && slot.index <= PLAY_LAST) stack = shownHead(menu);
                    else if (!CharacterMenu.isShown(menu, stack)) return true;
                    tileClicked(mc, stack, 0);
                    return true;
                }
                return !tileClicked(mc, slot.getItem(), event.button());
            });
        });
    }

    /** The new menu's PLAY button: raw slots 81 to 83 (the hotbar's first three), as the server counts them. */
    private static final int PLAY_FIRST = 81, PLAY_LAST = 83;

    private static ItemStack shownHead(AbstractContainerMenu menu) {
        int chest = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < chest; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (CharacterMenu.isShown(menu, stack)) return stack;
        }
        return ItemStack.EMPTY;
    }

    // ---- Coming from the standalone Character Wardrobe mod ----

    /** Bring over config/lomwardrobe (the standalone mod's files) the first time, if there is no wardrobe here yet. */
    private static void importStandalone() {
        Path old = FabricLoader.getInstance().getConfigDir().resolve("lomwardrobe");
        if (Files.exists(DIR.resolve("wardrobe.json")) || !Files.exists(old.resolve("wardrobe.json"))) return;
        try (Stream<Path> files = Files.walk(old)) {
            for (Path from : (Iterable<Path>) files::iterator) {
                Path to = DIR.resolve(old.relativize(from).toString());
                if (Files.isDirectory(from)) Files.createDirectories(to);
                else Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
            }
            LOGGER.info("[Wardrobe] brought over the Character Wardrobe files from {}", old);
        } catch (IOException e) {
            LOGGER.error("[Wardrobe] could not bring over {}", old, e);
        }
    }
}
