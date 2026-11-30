package com.duelco.ui.screen;

import com.duelco.config.ModConfig;
import com.duelco.wardrobe.*;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Util;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelType;
import org.joml.Matrix3x2fStack;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * One character's wardrobe, laid out like {@link CharacterSelectScreen}: the outfit stands on a burning stage, its
 * name slammed in on the left, and every outfit is a tile in the roster strip along the bottom, with a black "?"
 * figure at the end for adding one.
 *
 * <p>Hover a tile to put that outfit on the stage; click it to wear it (click the worn one again to stop),
 * right-click to paint it ({@link PaintScreen}), F twice to delete it, H to choose whether its hat follows it.
 * The arrow keys and the scroll wheel flip too, and the figure can be dragged
 * round. The "?" opens the panel for adding an outfit from a file or a link; a PNG dropped anywhere works.
 */
public final class WardrobeScreen extends Screen {
    private static final int RED = SplashRenderer.RED, GOLD = SplashRenderer.GOLD, GREY = SplashRenderer.GREY;
    private static final int PANEL_W = 240, PANEL_H = 140;
    private static final Identifier NEW_OUTFIT = Identifier.fromNamespaceAndPath(WardrobeFeature.MOD_ID, "textures/entity/new_outfit.png");

    /** The P2 token's blue (the character select's P1 is red). */
    private static final int P2_BLUE = 0xFF2F7BEA;
    /** The header's shout, one picked each time the wardrobe opens. */
    private static final String[] TAGLINES = {
            "CHOOSE YOUR OUTFIT!",
            "DAMN, YOU LOOK GOOD!",
            "IS THAT GUCCI???",
            "FIT CHECK!",
            "DRIP CHECK!",
            "SERVING LOOKS!",
            "SLAY!!!",
            "MAIN CHARACTER ENERGY!",
            "STRIKE A POSE!",
            "OKAY, SUPERMODEL!",
            "10/10, NO NOTES!",
            "ICONIC. TRULY.",
            "ABSOLUTELY DRIPPING!",
            "STRAIGHT OFF THE RUNWAY!",
            "THE TAILOR WEPT!",
            "STEVE COULD NEVER!",
            "PIXEL PERFECT!",
            "64x64 OF PURE STYLE!",
            "HAT SOLD SEPARATELY!",
            "NO REFUNDS!",
            "LOOKS > STATS!",
            "ARMOR IS SO LAST SEASON!",
            "THE GOATS ARE JEALOUS!",
            "ATE. NO CRUMBS.",
            "DRESSED TO IMPRESS!",
            "WHO DRESSED YOU?! (WOW)",
            "CERTIFIED FRESH!",
            "FASHION EMERGENCY!",
            "CHANGING ROOM! KNOCK FIRST!",
    };

    private final String name;
    private final String startUrl;
    private final String tagline = TAGLINES[(int) (Math.random() * TAGLINES.length)];
    private final long openedAt = Util.getMillis();
    private EditBox link;
    private EditBox outfitName;
    /** A PNG dropped before the outfit had a name: added once it has one. */
    private Path pendingFile;
    private String variant = "classic";
    private String status = "";
    private int statusColour = GREY;
    private boolean busy;
    private boolean adding;
    private int featured = -1;
    private long featuredAt = openedAt;
    private float yawOffset;
    private boolean dragging;
    /** The outfit armed for deletion by a first F press, and when; a second F within 4 s deletes it. */
    private int deleting = -1;
    private long deletingAt;

    // the roster strip, as JimmyTools lays it out
    private int tileSize = 48, plateHeight = 10, stripTop, columns = 1;

    private record Btn(int x, int y, int w, int h, String label, Runnable action) {
        boolean over(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    public WardrobeScreen(String name) {
        this(name, null);
    }

    /** Open on a given outfit (by its link), as when coming back from painting it. */
    public WardrobeScreen(String name, String startUrl) {
        super(Component.literal("Wardrobe: " + name));
        this.name = Wardrobe.clean(name);
        this.startUrl = startUrl;
    }

    private Wardrobe.Character character() {
        return Wardrobe.character(name);
    }

    private List<Wardrobe.SavedSkin> skins() {
        return character().skins;
    }

    /** Outfits plus the "?" at the end. */
    private int count() {
        return skins().size() + 1;
    }

    private boolean isNew(int i) {
        return i == skins().size();
    }

    private String tileName(int i) {
        return isNew(i) ? "New" : skins().get(i).label;
    }

    private boolean playingThis() {
        return Applier.ready() && Wardrobe.key(Applier.current()).equals(Wardrobe.key(name));
    }

    /** The outfit on the stage; starts on the chosen one, else the one being worn, else the first. */
    private int featured() {
        if (featured < 0 || featured >= count()) {
            featured = 0;
            Wardrobe.Character c = character();
            Textures.Skin wearing = playingThis() ? Applier.ownSkin() : null;
            List<Wardrobe.SavedSkin> skins = skins();
            for (int i = 0; i < skins.size(); i++) {
                if (startUrl != null && skins.get(i).url.equals(startUrl)) { featured = i; break; }
                if (startUrl == null && skins.get(i).url.equals(c.chosenUrl)) { featured = i; break; }
                if (wearing != null && wearing.hash().equals(Wardrobe.hash(skins.get(i).url))) featured = i;
            }
        }
        return featured;
    }

    private void feature(int i) {
        int n = Math.floorMod(i, count());
        if (n == featured) return;
        featured = n;
        featuredAt = Util.getMillis();
        yawOffset = 0;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.9f, 0.2f));
    }

    // ---------------------------------------------------------------- the roster strip (JimmyTools' layout)

    private void layoutRoster() {
        int count = count();
        int available = width - 32;
        columns = Math.max(1, Math.min(count, (available + 4) / 22));
        int rows = Math.max(1, Mth.ceil((float) count / columns));
        columns = Math.max(1, Mth.ceil((float) count / rows));
        int maxTile = Mth.clamp(height / 10, 18, 48);
        tileSize = Mth.clamp((available - (columns - 1) * 4) / columns, 18, maxTile);
        plateHeight = tileSize >= 28 ? 10 : 0;
        int rowHeight = tileSize + plateHeight;
        stripTop = height - 14 - rows * rowHeight - (rows - 1) * 4;
    }

    private int tileX(int i) {
        int count = count(), row = i / columns, inRow = Math.min(columns, count - row * columns);
        int rowWidth = inRow * tileSize + (inRow - 1) * 4;
        return (width - rowWidth) / 2 + i % columns * (tileSize + 4);
    }

    private int tileY(int i) {
        return stripTop + 7 + i / columns * (tileSize + plateHeight + 4);
    }

    private int tileAt(double mx, double my) {
        for (int i = 0; i < count(); i++) {
            int x = tileX(i), y = tileY(i);
            if (mx >= x && mx < x + tileSize && my >= y && my < y + tileSize + plateHeight) return i;
        }
        return -1;
    }

    // ---------------------------------------------------------------- the stage

    private float fighterX() {
        return width * 0.68f;
    }

    private float chestY() {
        return 26f + (stripTop - 26) * 0.47f;
    }

    private float fighterSize() {
        return (stripTop - 26) * 0.5f;
    }

    private boolean overFighter(double mx, double my) {
        float s = fighterSize(), x = fighterX(), c = chestY();
        return mx >= x - s * 0.6f && mx < x + s * 0.6f && my >= c - s * 1.2f && my < c + s * 1.3f && my < stripTop;
    }

    // ---------------------------------------------------------------- the add panel

    private int panelX() {
        return (width - PANEL_W) / 2;
    }

    private int panelY() {
        return (height - PANEL_H) / 2;
    }

    @Override
    protected void init() {
        layoutRoster();
        outfitName = new EditBox(font, panelX() + 12, panelY() + 34, PANEL_W - 24, 16, Component.literal("Outfit name"));
        outfitName.setMaxLength(40);
        outfitName.setHint(Component.literal("outfit name...").withStyle(ChatFormatting.DARK_GRAY));
        outfitName.visible = adding;
        addRenderableWidget(outfitName);
        link = new EditBox(font, panelX() + 12, panelY() + 86, PANEL_W - 24 - 50, 16, Component.literal("Image link"));
        link.setMaxLength(512);
        link.setHint(Component.literal("or paste an image link...").withStyle(ChatFormatting.DARK_GRAY));
        link.visible = adding;
        addRenderableWidget(link);
    }

    private void openPanel() {
        adding = true;
        link.visible = true;
        outfitName.visible = true;
        status = "";
        setFocused(outfitName);
        outfitName.setFocused(true);
    }

    private void closePanel() {
        adding = false;
        pendingFile = null;
        link.visible = false;
        link.setFocused(false);
        outfitName.visible = false;
        outfitName.setFocused(false);
        outfitName.setValue("");
    }

    private List<Btn> panelButtons() {
        int x = panelX(), y = panelY();
        List<Btn> out = new ArrayList<>();
        String fileLabel = pendingFile == null ? "CHOOSE A FILE" : "ADD " + pendingFile.getFileName().toString().toUpperCase(Locale.ROOT);
        out.add(new Btn(x + 12, y + 58, PANEL_W - 24, 20, fileLabel, () -> {
            if (pendingFile != null) upload(pendingFile);
            else pickFile();
        }));
        out.add(new Btn(x + PANEL_W - 12 - 44, y + 85, 44, 18, "ADD", this::addLink));
        out.add(new Btn(x + 12, y + 112, 96, 18, "", () -> variant = "slim".equals(variant) ? "classic" : "slim"));
        out.add(new Btn(x + PANEL_W - 12 - 70, y + 112, 70, 18, "CANCEL", this::closePanel));
        return out;
    }

    /** The outfit name typed in the panel; blank asks for one and puts the cursor there. */
    private String nameOrAsk() {
        String n = outfitName.getValue().trim();
        if (n.isEmpty()) {
            show("Name the outfit first.", RED);
            setFocused(outfitName);
            outfitName.setFocused(true);
            link.setFocused(false);
        }
        return n;
    }

    // ---------------------------------------------------------------- adding outfits

    private void pickFile() {
        if (busy || nameOrAsk().isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            String chosen;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer filters = stack.mallocPointer(1);
                filters.put(stack.UTF8("*.png"));
                filters.flip();
                chosen = TinyFileDialogs.tinyfd_openFileDialog("Choose a skin for " + name, "", filters, "PNG skin", false);
            }
            if (chosen != null) {
                Path p = Path.of(chosen);
                Minecraft.getInstance().execute(() -> upload(p));
            }
        });
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        for (Path p : paths) {
            if (p.toString().toLowerCase(Locale.ROOT).endsWith(".png") && Files.isRegularFile(p)) {
                // one at a time (MineSkin allows only a few a minute), and only once it has a name
                if (!adding) openPanel();
                pendingFile = p;
                if (!outfitName.getValue().trim().isEmpty()) upload(p);
                else show("Name the outfit, then press Enter.", GOLD);
                return;
            }
        }
        show("That is not a PNG.", RED);
    }

    private void upload(Path file) {
        if (busy) return;
        String label = nameOrAsk();
        if (label.isEmpty()) {
            pendingFile = file;
            return;
        }
        busy = true;
        show("Uploading", GOLD);
        MineSkin.fromFile(file, variant).whenComplete((skin, err) -> Minecraft.getInstance().execute(() -> done(skin, err, label, "file")));
    }

    private void addLink() {
        String url = link.getValue().trim();
        if (busy || url.isEmpty()) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            show("Not a web link.", RED);
            return;
        }
        String label = nameOrAsk();
        if (label.isEmpty()) return;
        busy = true;
        show("Uploading", GOLD);
        MineSkin.fromUrl(url, variant).whenComplete((skin, err) -> Minecraft.getInstance().execute(() -> {
            if (err == null) link.setValue("");
            done(skin, err, label, "link");
        }));
    }

    private void done(Textures.Skin skin, Throwable err, String label, String source) {
        busy = false;
        if (err != null || skin == null) {
            Throwable cause = err != null && err.getCause() != null ? err.getCause() : err;
            show(cause == null ? "Upload failed." : cause.getMessage(), RED);
            return;
        }
        Wardrobe.SavedSkin s = Wardrobe.add(name, skin, label, source);
        closePanel();
        status = "";
        layoutRoster();
        feature(skins().indexOf(s));
    }

    private void show(String text, int colour) {
        status = text;
        statusColour = colour;
    }

    // ---------------------------------------------------------------- wearing and removing

    private void wear(int i) {
        if (isNew(i)) {
            openPanel();
            return;
        }
        Wardrobe.Character c = character();
        Wardrobe.SavedSkin s = skins().get(i);
        if (s.url.equals(c.chosenUrl)) Wardrobe.choose(c, null);
        else {
            Wardrobe.choose(c, s);
            Applier.chosenFor(c);
        }
    }

    /**
     * A double-click: this outfit is the one (the first click of the pair may have just chosen it, so never undo that),
     * and the character is played now, with /char &lt;name&gt;. The outfit goes on once the character has loaded.
     */
    private void wearAndPlay(int i) {
        Wardrobe.Character c = character();
        Wardrobe.SavedSkin s = skins().get(i);
        if (!s.url.equals(c.chosenUrl)) Wardrobe.choose(c, s);
        Minecraft mc = Minecraft.getInstance();
        if (playingThis()) {
            Applier.chosenFor(c);
            return;
        }
        if (mc.getConnection() == null) return;
        Applier.loading(name);
        mc.getConnection().sendCommand("char " + name);
        mc.gui.setScreen(null); // straight into the game, not back to /char
    }

    /** Open the painter on an outfit, or on the default skin for the "new" tile. */
    private void paint(int i) {
        if (busy) return;
        Minecraft.getInstance().gui.setScreen(new PaintScreen(name, isNew(i) ? null : skins().get(i)));
    }

    // ---------------------------------------------------------------- hats

    /** Leave the hat alone, in the hat picker's list. */
    private static final String HAT_FREE = "\u0000free";
    /** The hat closet is read once a session (or on asking), the first time the picker is used. */
    private static boolean hatsScanned;

    /** What the stage figure wears with an outfit: its hat, or the hat on now when the outfit leaves it alone. */
    private ItemStack hatShown(Wardrobe.SavedSkin s) {
        if (!ModConfig.areWardrobeHatsEnabled) return ItemStack.EMPTY;
        if (s.hatFree) {
            Minecraft mc = Minecraft.getInstance();
            return playingThis() && mc.player != null ? mc.player.getItemBySlot(EquipmentSlot.HEAD) : ItemStack.EMPTY;
        }
        return Hats.validId(s.hat) ? Hats.stack(s.hat) : ItemStack.EMPTY;
    }

    private String hatChoice(Wardrobe.SavedSkin s) {
        if (s.hatFree) return "Leave alone";
        if (s.hat == null || !Hats.validId(s.hat)) return "Not known yet";
        return s.hat.isEmpty() ? "No hat" : Hats.label(s.hat);
    }

    /** Step the featured outfit's hat through: leave alone, no hat, then every hat owned. */
    private void cycleHat(int dir) {
        if (isNew(featured()) || busy) return;
        if (Wardrobe.hats().isEmpty() && !hatsScanned) {
            scanHats();
            return;
        }
        Wardrobe.SavedSkin s = skins().get(featured());
        List<String> options = new ArrayList<>();
        options.add(HAT_FREE);
        options.add("");
        options.addAll(Hats.known());
        if (Hats.validId(s.hat) && s.hat != null && !options.contains(s.hat)) options.add(s.hat);
        int now = s.hatFree ? 0 : s.hat == null || !Hats.validId(s.hat) ? -1 : options.indexOf(s.hat);
        String next = options.get(Math.floorMod(now + dir, options.size()));
        s.hatFree = HAT_FREE.equals(next);
        if (!s.hatFree) s.hat = next;
        Wardrobe.save();
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.4f, 0.25f));
        // worn now? the hat goes on (or off) once this screen closes
        if (s.url.equals(character().chosenUrl) && playingThis()) Hats.wear(s);
    }

    /** Read the hat closet for the hats owned, then come back to this outfit. */
    private void scanHats() {
        hatsScanned = true;
        String url = isNew(featured()) ? null : skins().get(featured()).url;
        String who = name;
        Hats.scan(() -> Minecraft.getInstance().gui.setScreen(new WardrobeScreen(who, url)));
    }

    /** The hat picker, top right of the stage: arrows either side of the hat's name, and a refresh under it. */
    private List<Btn> hatButtons() {
        if (adding || isNew(featured()) || !ModConfig.areWardrobeHatsEnabled) return List.of();
        String choice = hatChoice(skins().get(featured()));
        int w = Math.max(110, font.width(choice) + 44), right = width - 16, y = 32;
        List<Btn> out = new ArrayList<>();
        out.add(new Btn(right - w, y + 10, 16, 16, "<", () -> cycleHat(-1)));
        out.add(new Btn(right - 16, y + 10, 16, 16, ">", () -> cycleHat(1)));
        out.add(new Btn(right - w, y + 28, w, 12, "LOOK THROUGH /HAT AGAIN", this::scanHats));
        return out;
    }

    private void drawHatPicker(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        List<Btn> buttons = hatButtons();
        if (buttons.isEmpty()) return;
        Btn left = buttons.get(0), right = buttons.get(1), refresh = buttons.get(2);
        int x0 = left.x(), x1 = right.x() + right.w();
        SplashRenderer.skewFill(g, x0 - 6, left.y() - 12, x1 + 4, refresh.y() + refresh.h() + 3, 0.3f, 0xB0000000, 0xD0000000);
        g.text(font, Component.literal("HAT").withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC), x0, left.y() - 10, GOLD, true);
        g.text(font, Component.literal("↑↓").withStyle(ChatFormatting.DARK_GRAY), x1 - font.width("↑↓"), left.y() - 10, -1, true);
        String choice = hatChoice(skins().get(featured()));
        g.text(font, choice, (x0 + 16 + right.x() - font.width(choice)) / 2, left.y() + 4, skins().get(featured()).hatFree ? GREY : -1, true);
        for (Btn b : buttons) {
            boolean over = b.over(mouseX, mouseY);
            if (b == refresh) {
                MutableComponent t = Component.literal(b.label()).withStyle(over ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY);
                g.text(font, t, b.x() + (b.w() - font.width(t)) / 2, b.y() + 2, -1, true);
                continue;
            }
            g.fill(b.x() - 1, b.y() - 1, b.x() + b.w() + 1, b.y() + b.h() + 1, over ? GOLD : 0xFF000000);
            g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), over ? 0xFF2A1A10 : RED);
            MutableComponent t = Component.literal(b.label()).withStyle(ChatFormatting.BOLD);
            g.text(font, t, b.x() + (b.w() - font.width(t)) / 2 + 1, b.y() + 4, -1, true);
        }
    }

    private void remove(int i) {
        if (isNew(i)) return;
        Wardrobe.remove(character(), skins().get(i));
        layoutRoster();
        if (featured >= count()) featured = count() - 1;
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        if (adding) {
            if (event.button() == 0) for (Btn b : panelButtons()) if (b.over(mx, my)) { b.action().run(); return true; }
            boolean inside = mx >= panelX() && mx < panelX() + PANEL_W && my >= panelY() && my < panelY() + PANEL_H;
            if (!inside) closePanel();
            super.mouseClicked(event, doubleClick); // the link box takes its own clicks
            return true;
        }
        if (event.button() == 0) for (Btn b : hatButtons()) if (b.over(mx, my)) { b.action().run(); return true; }
        int t = tileAt(mx, my);
        if (t >= 0) {
            feature(t);
            if (event.button() == 0 && doubleClick && !isNew(t)) wearAndPlay(t);
            else if (event.button() == 0) wear(t);
            if (event.button() == 1) paint(t);
            return true;
        }
        if (event.button() == 0 && overFighter(mx, my)) {
            if (isNew(featured())) openPanel();
            else dragging = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging) {
            yawOffset += (float) dx * 2f;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (!adding && dy != 0) feature(featured() + (dy > 0 ? -1 : 1));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (adding) {
            if (event.key() == 256) { closePanel(); return true; } // Esc closes the panel first
            if (event.key() == 257 || event.key() == 335) { // Enter: the dropped file if there is one, else the link
                if (pendingFile != null) upload(pendingFile);
                else addLink();
                return true;
            }
            return super.keyPressed(event);
        }
        // F (the swap-hands key, as on the character select page) begins deleting the outfit shown; again deletes it
        if (Minecraft.getInstance().options.keySwapOffhand.matches(event) && !isNew(featured())) {
            long now = Util.getMillis();
            if (deleting == featured() && now - deletingAt < 4000) {
                remove(featured());
                deleting = -1;
            } else {
                deleting = featured();
                deletingAt = now;
            }
            return true;
        }
        if (event.key() == 72 && !isNew(featured())) { // H: the hat follows this outfit, or is left alone
            Wardrobe.SavedSkin s = skins().get(featured());
            s.hatFree = !s.hatFree;
            Wardrobe.save();
            return true;
        }
        if (event.key() == 265) { cycleHat(-1); return true; } // up arrow: the hat picker
        if (event.key() == 264) { cycleHat(1); return true; } // down arrow
        if (event.key() == 263) { feature(featured() - 1); return true; } // left arrow
        if (event.key() == 262) { feature(featured() + 1); return true; } // right arrow
        if (event.key() == 257 || event.key() == 335) { wear(featured()); return true; } // Enter wears it
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---------------------------------------------------------------- drawing

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        long now = Util.getMillis();
        layoutRoster();
        int mx = adding ? -1 : mouseX, my = adding ? -1 : mouseY; // the panel takes the mouse while open
        if (!adding && !dragging) {
            int hover = tileAt(mx, my);
            if (hover >= 0) feature(hover);
        }
        extractStage(g, now);
        extractHeader(g, now);
        extractStrip(g, now, mx, my);
        drawHatPicker(g, mx, my);
        if (adding) drawPanel(g, mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, delta); // the link box, over the panel
    }

    private void extractStage(GuiGraphicsExtractor g, long now) {
        int f = featured();
        String outfit = tileName(f);
        SplashRenderer.Palette palette = SplashRenderer.Palette.of(SplashRenderer.hue(name + outfit));
        float since = now - featuredAt;
        float lands = SplashRenderer.easeOut(SplashRenderer.progress(since, 0f, 280f));
        float opened = SplashRenderer.easeOut(SplashRenderer.progress(now - openedAt, 0f, 400f));
        int stageHeight = stripTop - 26;
        float fighterX = fighterX(), chest = chestY(), size = fighterSize();
        SplashRenderer.backdrop(g, 0, 0, width, stripTop, palette);
        SplashRenderer.burst(g, fighterX, chest, (float) Math.hypot(width, stripTop), palette, now * 1.2E-4f, opened);
        SplashRenderer.emblem(g, font, isNew(f) ? "?" : SplashRenderer.initial(outfit), fighterX, chest, stageHeight * 0.42f, SplashRenderer.fade(0.09f * opened, palette.glow()));
        SplashRenderer.flames(g, 0, width, stripTop, stageHeight * 0.3f, palette, now, 0.45f * opened);
        float yaw = -24f + Mth.sin(now / 1600f) * 4f + yawOffset;
        float x = fighterX + 18f * (1f - lands), s = size * (1.16f - 0.16f * lands);
        g.enableScissor(0, 0, width, stripTop);
        if (isNew(f)) SplashRenderer.fighter(g, PlayerModelType.WIDE, NEW_OUTFIT, x, chest, s, size * 1.16f, yaw, 0f, now);
        else {
            ResolvableProfile profile = Textures.profile(skins().get(f).skin());
            if (!WardrobeFigure.draw(g, profile, hatShown(skins().get(f)), x, chest, s, size * 1.16f, yaw, now)) {
                SplashRenderer.fighter(g, profile, x, chest, s, size * 1.16f, yaw, 0f, now);
            }
        }
        g.disableScissor();
        SplashRenderer.flames(g, 0, width, stripTop, stageHeight * 0.1f, palette, now + 7919L, 0.9f * opened);
        SplashRenderer.embers(g, 0, width, stripTop, stageHeight * 0.75f, palette, now, 36, opened);
        extractNameplate(g, f, outfit, palette, since);
        MutableComponent back = Component.literal("ESC ").withStyle(ChatFormatting.BOLD).append(Component.literal("Back").withStyle(ChatFormatting.GRAY));
        g.text(font, back, width - 16 - font.width(back), stripTop - 14, -1, true);
        if (!status.isEmpty() && !adding) {
            String st = busy ? status + ".".repeat((int) (now / 300 % 4)) : status;
            g.text(font, st, 20, stripTop - 14, statusColour, true);
        }
        float flash = 1f - SplashRenderer.progress(since, 0f, 180f);
        if (flash > 0f) g.fill(0, 0, width, stripTop, SplashRenderer.fade(flash * 0.45f, 0xFFFFFF));
    }

    /** The outfit's name slammed in on the left, its number over it and what it is under it. */
    private void extractNameplate(GuiGraphicsExtractor g, int f, String outfit, SplashRenderer.Palette palette, float since) {
        int left = 20;
        int columnWidth = Math.max(120, (int) (width * 0.55f) - left);
        int stageHeight = stripTop - 26;
        List<String> hints = new ArrayList<>();
        if (isNew(f)) {
            hints.add("Left-click to add an outfit");
            hints.add("Right-click to paint a new outfit");
        } else {
            Wardrobe.Character c = character();
            Wardrobe.SavedSkin s = skins().get(f);
            boolean chosen = s.url.equals(c.chosenUrl);
            Textures.Skin wearing = playingThis() ? Applier.ownSkin() : null;
            boolean worn = wearing != null && (wearing.hash().equals(Wardrobe.hash(s.url)) || (chosen && wearing.hash().equals(Wardrobe.hash(c.servedAs))));
            if (chosen) hints.add("§6§lCHOSEN");
            if (worn) hints.add("§c§lWEARING");
            String key = Minecraft.getInstance().options.keySwapOffhand.getTranslatedKeyMessage().getString();
            hints.add(chosen ? "Left-click to take this outfit off" : "Left-click to set outfit");
            if (!playingThis()) hints.add("Double-click to play " + name + " in it");
            if (deleting == f && Util.getMillis() - deletingAt < 4000) hints.add("§c§lPress " + key + " again to delete this outfit");
            else hints.add(key + " to begin outfit deletion");
            hints.add("Right-click to paint this outfit");
            if (ModConfig.areWardrobeHatsEnabled) hints.add("↑/↓ to change hat, H to " + (s.hatFree ? "let the hat follow this outfit" : "leave the hat alone"));
        }
        int hintsTop = stripTop - 12 - hints.size() * 10;
        if (!hints.isEmpty()) {
            int widest = 0;
            for (String h : hints) widest = Math.max(widest, font.width(h));
            SplashRenderer.skewFill(g, -20, hintsTop - 5, left + widest + 10, stripTop - 5, 0.3f, 0xB0000000, 0xD0000000);
            for (int i = 0; i < hints.size(); i++) g.text(font, hints.get(i), left, hintsTop + i * 10, -1, true);
        }
        float lands = SplashRenderer.easeOut(SplashRenderer.progress(since, 0f, 200f));
        MutableComponent nameText = Component.literal(outfit.toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
        int nameWidth = font.width((FormattedText) nameText);
        float scale = Math.min(Math.min(5f, stageHeight * 0.13f / 8f), (float) columnWidth / nameWidth);
        float slam = scale * (1f + 0.35f * (1f - lands));
        int nameBottom = hintsTop - (hints.isEmpty() ? 2 : 12);
        SplashRenderer.title(g, font, nameText, left - 16f * (1f - lands), nameBottom - 8f * slam, slam, 0xFFFFFF, palette.pale(), palette.ink(), palette.flame(), lands);
        int accent = ARGB.opaque(palette.flame());
        SplashRenderer.skewFill(g, left - 6, nameBottom + 3, left - 6 + (int) ((nameWidth * scale + 12f) * lands), nameBottom + 6, 0.5f, accent, accent);
        MutableComponent number = Component.literal(isNew(f) ? "NEW OUTFIT" : String.format(Locale.ROOT, "OUTFIT NO. %02d", f + 1)).withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
        g.text(font, number, left, nameBottom - (int) (8f * scale) - 13, SplashRenderer.fade(lands, 0xFFD23F), true);
    }

    private void extractHeader(GuiGraphicsExtractor g, long now) {
        float drop = SplashRenderer.easeOut(SplashRenderer.progress(now - openedAt, 0f, 300f));
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(0f, -30f * (1f - drop));
        g.fillGradient(0, 0, width, 40, 0xC0000000, 0);
        MutableComponent title = Component.literal(tagline).withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
        float scale = 1.5f;
        int titleWidth = (int) (font.width((FormattedText) title) * scale);
        SplashRenderer.skewFill(g, -26, 0, 16 + titleWidth + 12, 26, 0.5f, RED, SplashRenderer.DARK_RED);
        SplashRenderer.skewFill(g, -26, 26, 16 + titleWidth + 12, 28, 0.5f, GOLD, GOLD, 26);
        SplashRenderer.scaledText(g, font, title, 16f, (26f - 9f * scale) / 2f + 1f, scale, -1);
        MutableComponent owner = Component.literal(name.toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD).append(Component.literal("'S WARDROBE").withStyle(ChatFormatting.GRAY));
        int outfits = skins().size();
        MutableComponent count = Component.literal(outfits + (outfits == 1 ? " OUTFIT" : " OUTFITS")).withStyle(ChatFormatting.ITALIC);
        int ownerWidth = font.width((FormattedText) owner);
        if (16 + titleWidth + 30 + ownerWidth < width - 16) {
            g.text(font, owner, width - 16 - ownerWidth, 4, GOLD, true);
            g.text(font, count, width - 16 - font.width((FormattedText) count), 14, GREY, true);
        }
        pose.popMatrix();
    }

    private void extractStrip(GuiGraphicsExtractor g, long now, int mouseX, int mouseY) {
        float rise = SplashRenderer.easeOut(SplashRenderer.progress(now - openedAt, 0f, 300f));
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(0f, (height - stripTop) * (1f - rise));
        g.fillGradient(0, stripTop, width, height, 0xF0141019, 0xFA050508);
        g.fill(0, stripTop, width, stripTop + 2, RED);
        g.fill(0, stripTop + 2, width, stripTop + 3, GOLD);
        int hovered = tileAt(mouseX, mouseY);
        for (int i = 0; i < count(); i++) if (i != hovered) extractTile(g, i, now, false);
        if (hovered >= 0) extractTile(g, hovered, now, true);
        int chosen = chosenIndex();
        if (chosen >= 0) {
            int lift = chosen == hovered ? 3 : 0;
            extractToken(g, tileX(chosen) + tileSize - 2, tileY(chosen) - 1 - lift + (int) (Mth.sin(now / 150f) * 1.5f));
        }
        pose.popMatrix();
    }

    private int chosenIndex() {
        Wardrobe.Character c = character();
        for (int i = 0; i < skins().size(); i++) if (skins().get(i).url.equals(c.chosenUrl)) return i;
        return -1;
    }

    private void extractTile(GuiGraphicsExtractor g, int index, long now, boolean hovered) {
        float intro = SplashRenderer.progress(now - openedAt - index * 28L, 120f, 240f);
        if (intro <= 0f) return;
        boolean isFeatured = index == featured();
        String label = tileName(index);
        float hue = SplashRenderer.hue(name + label);
        int w = tileSize, h = tileSize + plateHeight;
        float scale = SplashRenderer.easeOutBack(intro) * (hovered ? 1.1f : 1f);
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(tileX(index) + w / 2f, tileY(index) + h / 2f - (hovered ? 3f : 0f));
        pose.scale(scale, scale);
        pose.translate(-w / 2f, -h / 2f);
        g.fill(-1, -1, w + 1, h + 1, 0xFF000000);
        if (isNew(index)) g.fillGradient(0, 0, w, h, 0xFF2A2A34, 0xFF0A0A10);
        else g.fillGradient(0, 0, w, h, ARGB.opaque(Mth.hsvToRgb(hue, 0.7f, 0.6f)), ARGB.opaque(Mth.hsvToRgb(hue, 0.8f, 0.2f)));
        g.fill(0, 0, w, h / 2, 0x14FFFFFF);
        if (isNew(index)) plus(g, w);
        else PlayerFaceExtractor.extractRenderState(g, Textures.profile(skins().get(index).skin()), 2, 2, w - 4);
        g.fillGradient(2, w - 12, w - 2, w - 2, 0, Integer.MIN_VALUE);
        if (plateHeight > 0) {
            g.fill(0, w - 1, w, h, 0xE6000000);
            g.fill(0, w - 1, w, w, isNew(index) ? GREY : ARGB.opaque(Mth.hsvToRgb(hue, 0.65f, 0.95f)));
            String plate = font.plainSubstrByWidth(label, w - 3);
            g.text(font, plate, (w - font.width(plate)) / 2, w + 1, isFeatured ? GOLD : -1, true);
        }
        if (hovered) {
            int pulse = (int) (176f + 79f * Mth.sin(now / 120f));
            g.outline(-3, -3, w + 6, h + 6, pulse << 24 | 0xFFD23F);
            g.outline(-2, -2, w + 4, h + 4, -1);
        } else if (isFeatured) {
            g.outline(-2, -2, w + 4, h + 4, GOLD);
        }
        float flash = 1f - (now - featuredAt) / 200f;
        if (isFeatured && flash > 0f) g.fill(0, 0, w, h, SplashRenderer.fade(flash * 0.6f, 0xFFFFFF));
        pose.popMatrix();
    }

    /** The "new outfit" tile's mark: a bold plus, white with a dark edge. */
    private static void plus(GuiGraphicsExtractor g, int w) {
        int c = w / 2, arm = Math.max(4, w * 3 / 10), half = Math.max(2, w / 12);
        g.fill(c - arm - 1, c - half - 1, c + arm + 1, c + half + 1, 0xFF000000);
        g.fill(c - half - 1, c - arm - 1, c + half + 1, c + arm + 1, 0xFF000000);
        g.fill(c - arm, c - half, c + arm, c + half, 0xFFFFFFFF);
        g.fill(c - half, c - arm, c + half, c + arm, 0xFFFFFFFF);
    }

    /** Esc goes back to the character select page (the server's /char menu), not out to the game. */
    @Override
    public void onClose() {
        super.onClose();
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) mc.getConnection().sendCommand("char");
    }

    /** A blue "P2" token (the character select has the red P1), marking the outfit chosen for this character. */
    private void extractToken(GuiGraphicsExtractor g, int cx, int cy) {
        g.fill(cx - 9, cy - 6, cx + 9, cy + 6, 0xFF000000);
        g.fill(cx - 7, cy - 8, cx + 7, cy + 8, 0xFF000000);
        g.fill(cx - 8, cy - 5, cx + 8, cy + 5, P2_BLUE);
        g.fill(cx - 6, cy - 7, cx + 6, cy + 7, P2_BLUE);
        g.fill(cx - 6, cy - 7, cx + 6, cy - 4, 0x40FFFFFF);
        MutableComponent on = Component.literal("P2").withStyle(ChatFormatting.BOLD);
        g.text(font, on, cx - font.width((FormattedText) on) / 2 + 1, cy - 3, -1, true);
    }

    /** The add panel: a file, or a link, and which arms. */
    private void drawPanel(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.nextStratum();
        g.fill(0, 0, width, height, 0x90000000);
        int x = panelX(), y = panelY();
        g.fill(x - 1, y - 1, x + PANEL_W + 1, y + PANEL_H + 1, 0xFF000000);
        g.fillGradient(x, y, x + PANEL_W, y + PANEL_H, 0xFF141019, 0xFF050508);
        g.fill(x, y, x + PANEL_W, y + 2, RED);
        g.fill(x, y + 2, x + PANEL_W, y + 3, GOLD);
        g.text(font, Component.literal("ADD AN OUTFIT").withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC), x + 12, y + 12, GOLD, true);
        for (Btn b : panelButtons()) {
            boolean over = b.over(mouseX, mouseY);
            String label = b.label().isEmpty() ? ("slim".equals(variant) ? "SLIM ARMS" : "CLASSIC ARMS") : b.label();
            g.fill(b.x() - 1, b.y() - 1, b.x() + b.w() + 1, b.y() + b.h() + 1, over ? GOLD : 0xFF000000);
            g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), over ? 0xFF2A1A10 : 0xD0000000);
            MutableComponent t = Component.literal(label).withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
            g.text(font, t, b.x() + (b.w() - font.width(t)) / 2, b.y() + (b.h() - 8) / 2, over ? GOLD : -1, true);
        }
        if (!status.isEmpty()) {
            String s = busy ? status + ".".repeat((int) (Util.getMillis() / 300 % 4)) : status;
            while (font.width(s) > PANEL_W - 24 && s.length() > 4) s = s.substring(0, s.length() - 4) + "...";
            g.text(font, s, x + 12, y + PANEL_H + 6, statusColour, true);
        }
    }
}
