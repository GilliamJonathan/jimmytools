package com.duelco.ui.screen;

import com.duelco.config.ModConfig;
import com.duelco.wardrobe.*;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Live painting on an outfit: the figure in the middle is painted directly (every stroke shows at once),
 * a flat map of the skin on the right can be painted too, and the tools and colours are on the left.
 *
 * <p>Left mouse paints with the tool, right-drag (or left-drag off the figure) turns the figure,
 * middle-drag moves it, the wheel zooms. Tab switches between the skin and the outer layer (hat, jacket,
 * sleeves, trousers). Saving uploads the picture to MineSkin, the same as adding an outfit from a file.
 */
public final class PaintScreen extends Screen implements Hats.Stays {
    private static final int RED = SplashRenderer.RED, GOLD = SplashRenderer.GOLD, GREY = SplashRenderer.GREY;
    private static final int HEADER = 24, BAR = 24, LEFT_W = 112;
    /** The hat panel under the skin map, and the right column's least width (for it). */
    private static final int HAT_H = 50, COL_MIN = 120;
    private static final int[] PALETTE = {
            0xFF000000, 0xFF404040, 0xFF808080, 0xFFC0C0C0, 0xFFFFFFFF, 0xFF5A3A22, 0xFF8B5A2B, 0xFFC68642, 0xFFE0AC69, 0xFFF1C27D,
            0xFFB02020, 0xFFE04040, 0xFFE07020, 0xFFF0C030, 0xFF40A040, 0xFF206030, 0xFF30A0C0, 0xFF2050B0, 0xFF6040A0, 0xFFC050A0};

    enum Tool { PENCIL("PENCIL", "B"), ERASER("ERASER", "E"), FILL("FILL", "G"), PICK("PICK", "I");
        final String label, key;
        Tool(String label, String key) { this.label = label; this.key = key; }
    }

    private record Btn(int x, int y, int w, int h, String label, boolean lit, Runnable action) {
        boolean over(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final String name;
    /** The outfit being painted, or null for a new one. */
    private Wardrobe.SavedSkin source;
    private final SkinCanvas canvas = new SkinCanvas();
    private final PaintFigure figure = new PaintFigure();
    private boolean slim;
    private boolean loaded;
    private String status = "Loading the skin";
    private int statusRgb = GOLD;
    private boolean busy = true;

    private Tool tool = Tool.PENCIL, beforePick = Tool.PENCIL;
    // the toggles start the same every time the painter opens
    private boolean outerLayer, showOuter = true, mirror = false, showHat = true;
    /** The outfit's hat: an id, "" for none, null while not known; or left alone. Kept with the outfit when it is saved. */
    private String hat;
    private boolean hatFree;
    private int colour = 0xFFE04040;
    private float hue, sat, val;
    private final ArrayDeque<Integer> recent = new ArrayDeque<>();

    private float yaw = 25f, pitch = 0f, zoom = 1f, panX, panY;
    private enum Drag { NONE, PAINT_FIGURE, PAINT_MAP, TURN, PAN, SV, HUE }
    private Drag drag = Drag.NONE;
    private double lastX, lastY;
    private int lastPx = -1, lastPy = -1;
    private long escAt;

    private EditBox hex, outfitName;
    private boolean settingHex;

    // layout, worked out every frame
    private int vx0, vy0, vx1, vy1, mapX, mapY, cell, svX, svY, svS, hueY, swatchY, colW, hatY;
    private List<PaintFigure.Quad> quads = List.of();
    private PaintFigure.View view;

    public PaintScreen(String name, Wardrobe.SavedSkin source) {
        super(Component.literal("Paint outfit"));
        this.name = Wardrobe.clean(name);
        this.source = source;
        this.slim = source != null && "slim".equals(source.model);
        this.hat = source == null ? null : source.hat;
        this.hatFree = source != null && source.hatFree;
        setColour(colour);
        load();
    }

    // ---------------------------------------------------------------- loading and saving

    private void load() {
        if (source == null) {
            try {
                canvas.read(SkinCanvas.defaultSkin(slim));
                ready();
            } catch (Exception e) {
                fail("Could not load the default skin: " + e.getMessage());
            }
            return;
        }
        SkinCanvas.fetch(source.url).whenComplete((png, err) -> Minecraft.getInstance().execute(() -> {
            if (err != null) {
                Throwable c = err.getCause() != null ? err.getCause() : err;
                fail("Could not fetch the skin: " + c.getMessage());
                return;
            }
            try {
                canvas.read(png);
                ready();
            } catch (Exception e) {
                fail(e.getMessage());
            }
        }));
    }

    private void ready() {
        loaded = true;
        busy = false;
        show("", GREY);
    }

    private void fail(String why) {
        busy = false;
        show(why, RED);
    }

    private void save(boolean asNew) {
        if (busy || !loaded) return;
        String label = outfitName.getValue().trim();
        if (label.isEmpty()) {
            show("Name the outfit first.", RED);
            setFocused(outfitName);
            outfitName.setFocused(true);
            return;
        }
        if (asNew && source != null && label.equalsIgnoreCase(source.label)) label = label + " (copy)";
        // nothing painted: no upload, just the hat (and name) kept with the outfit
        if (!asNew && source != null && !canvas.changed() && Wardrobe.character(name).skins.contains(source)) {
            source.label = label;
            keepHat(source);
            show("Saved.", 0x60E060);
            return;
        }
        Path file = WardrobeFeature.DIR.resolve("paint").resolve("outfit-" + System.currentTimeMillis() + ".png");
        try {
            canvas.write(file);
        } catch (Exception e) {
            show("Could not write the picture: " + e.getMessage(), RED);
            return;
        }
        busy = true;
        show("Uploading", GOLD);
        String finalLabel = label;
        MineSkin.fromFile(file, slim ? "slim" : "classic").whenComplete((skin, err) -> Minecraft.getInstance().execute(() -> {
            busy = false;
            if (err != null || skin == null) {
                Throwable c = err != null && err.getCause() != null ? err.getCause() : err;
                show(c == null ? "Upload failed." : c.getMessage(), RED);
                return;
            }
            SkinCanvas.remember(skin.url(), file);
            Wardrobe.Character c = Wardrobe.character(name);
            if (asNew || source == null || !c.skins.contains(source)) {
                source = Wardrobe.add(name, skin, finalLabel, "paint");
                keepHat(source);
            } else {
                boolean chosen = Wardrobe.replace(c, source, skin, finalLabel);
                source.hat = hat;
                source.hatFree = hatFree;
                Wardrobe.save();
                if (chosen) Applier.chosenFor(c); // the new skin and its hat go on
            }
            outfitName.setValue(source.label);
            canvas.markSaved();
            show(asNew ? "Saved as a new outfit." : "Saved.", 0x60E060);
        }));
    }

    private void show(String text, int rgb) {
        status = text;
        statusRgb = rgb;
    }

    // ---------------------------------------------------------------- colour

    private void setColour(int argb) {
        colour = 0xFF000000 | argb;
        int r = (colour >> 16) & 255, g = (colour >> 8) & 255, b = colour & 255;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        val = max / 255f;
        sat = max == 0 ? 0f : (max - min) / (float) max;
        if (max != min) {
            float d = max - min, h;
            if (max == r) h = (g - b) / d + (g < b ? 6f : 0f);
            else if (max == g) h = (b - r) / d + 2f;
            else h = (r - g) / d + 4f;
            hue = h / 6f;
        }
        syncHex();
    }

    private void setHsv(float h, float s, float v) {
        hue = Mth.clamp(h, 0f, 0.9999f);
        sat = Mth.clamp(s, 0f, 1f);
        val = Mth.clamp(v, 0f, 1f);
        colour = 0xFF000000 | Mth.hsvToRgb(hue, sat, val);
        syncHex();
    }

    private void syncHex() {
        if (hex == null || settingHex) return;
        settingHex = true;
        hex.setValue(String.format(Locale.ROOT, "#%06X", colour & 0xFFFFFF));
        settingHex = false;
    }

    private void used(int c) {
        recent.remove(c);
        recent.addFirst(c);
        while (recent.size() > 10) recent.removeLast();
    }

    // ---------------------------------------------------------------- layout

    private void layout() {
        // right column: the skin map, the hat panel under it, then the keys
        int mapRoom = Math.min((width - LEFT_W - 160) / 64, (height - HEADER - BAR - 30 - HAT_H) / 64);
        cell = Mth.clamp(mapRoom, 1, 4);
        int mapSize = 64 * cell;
        colW = Math.max(mapSize, COL_MIN);
        mapX = width - 10 - colW;
        mapY = HEADER + 16;
        hatY = mapY + mapSize + 16;
        vx0 = LEFT_W + 14;
        vx1 = mapX - 12;
        vy0 = HEADER + 4;
        vy1 = height - BAR - 4;
        float base = (vy1 - vy0) / 2.45f;
        view = PaintFigure.view((vx0 + vx1) / 2f + panX, (vy0 + vy1) / 2f + panY, base * zoom, yaw, pitch);
        // left column: tools (2 rows), 4 toggles, then the colour picker
        int y = HEADER + 6 + 2 * 16 + 4 * 15 + 4;
        int room = height - BAR - 8 - y - (10 + 4 + 16 + 4 + 12 + 24);
        svS = Mth.clamp(room, 30, LEFT_W - 12);
        svX = 8;
        svY = y;
        hueY = svY + svS + 4;
        swatchY = hueY + 10 + 4 + 16 + 4;
    }

    @Override
    protected void init() {
        layout();
        hex = new EditBox(font, svX + 18, hueY + 14, svS - 18, 14, Component.literal("Colour"));
        hex.setMaxLength(7);
        hex.setResponder(text -> {
            if (settingHex) return;
            String t = text.trim().replace("#", "");
            if (t.length() == 6) {
                try {
                    settingHex = true;
                    setColour(Integer.parseInt(t, 16));
                } catch (NumberFormatException ignored) {
                } finally {
                    settingHex = false;
                }
            }
        });
        addRenderableWidget(hex);
        syncHex();
        String label = outfitName == null ? (source == null ? "" : source.label) : outfitName.getValue();
        outfitName = new EditBox(font, 0, 0, 110, 16, Component.literal("Outfit name"));
        outfitName.setMaxLength(40);
        outfitName.setHint(Component.literal("outfit name...").withStyle(ChatFormatting.DARK_GRAY));
        outfitName.setValue(label);
        addRenderableWidget(outfitName);
        placeBar();
    }

    private List<Btn> leftButtons() {
        List<Btn> out = new ArrayList<>();
        int y = HEADER + 6, w = (LEFT_W - 12) / 2;
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            Tool t = tools[i];
            out.add(new Btn(8 + (i % 2) * (w + 2), y + (i / 2) * 16, w, 14, t.label, tool == t, () -> pickTool(t)));
        }
        y += 2 * 16 + 2;
        int full = LEFT_W - 10;
        out.add(new Btn(8, y, full, 13, outerLayer ? "LAYER: OUTER" : "LAYER: SKIN", outerLayer, this::toggleLayer));
        out.add(new Btn(8, y + 15, full, 13, (outerLayer || showOuter) ? "OUTER: SHOWN" : "OUTER: HIDDEN", false, () -> showOuter = !showOuter));
        out.add(new Btn(8, y + 30, full, 13, mirror ? "MIRROR: ON" : "MIRROR: OFF", mirror, () -> mirror = !mirror));
        out.add(new Btn(8, y + 45, full, 13, slim ? "ARMS: SLIM" : "ARMS: CLASSIC", false, () -> slim = !slim));
        return out;
    }

    private List<Btn> barButtons() {
        List<Btn> out = new ArrayList<>();
        int y = height - BAR + 4, h = 16, x = 8;
        for (String[] b : new String[][] {{"UNDO", "u"}, {"REDO", "r"}, {"RESET VIEW", "v"}}) {
            int w = font.width(b[0]) + 12;
            Runnable action = switch (b[1]) {
                case "u" -> canvas::undo;
                case "r" -> canvas::redo;
                default -> this::resetView;
            };
            out.add(new Btn(x, y, w, h, b[0], false, action));
            x += w + 4;
        }
        int right = width - 8;
        for (String[] b : new String[][] {{"BACK", "b"}, {"SAVE AS NEW", "n"}, {"SAVE", "s"}}) {
            if ("n".equals(b[1]) && source == null) continue;
            int w = font.width(b[0]) + 12;
            right -= w;
            Runnable action = switch (b[1]) {
                case "b" -> this::onClose;
                case "n" -> () -> save(true);
                default -> () -> save(false);
            };
            out.add(new Btn(right, y, w, h, b[0], "s".equals(b[1]) && (canvas.changed() || hatChanged()), action));
            right -= 4;
        }
        return out;
    }

    /** The outfit name box sits just left of the save buttons. */
    private void placeBar() {
        int left = 8;
        for (Btn b : barButtons()) if (b.x() < width / 2) left = Math.max(left, b.x() + b.w() + 4);
        int right = width - 8;
        for (Btn b : barButtons()) if (b.x() >= width / 2) right = Math.min(right, b.x() - 4);
        int w = Mth.clamp(right - left - 8, 50, 140);
        outfitName.setX(right - w);
        outfitName.setY(height - BAR + 4);
        outfitName.setWidth(w);
    }

    // ---------------------------------------------------------------- the hat

    /** The hat panel: shown/hidden, the arrows either side of the hat's name, and a refresh of the hat list. */
    private List<Btn> hatButtons() {
        if (!ModConfig.areWardrobeHatsEnabled) return List.of();
        List<Btn> out = new ArrayList<>();
        out.add(new Btn(mapX + colW - 52, hatY, 52, 12, showHat ? "SHOWN" : "HIDDEN", showHat, () -> showHat = !showHat));
        out.add(new Btn(mapX, hatY + 16, 16, 16, "<", false, () -> cycleHat(-1)));
        out.add(new Btn(mapX + colW - 16, hatY + 16, 16, 16, ">", false, () -> cycleHat(1)));
        out.add(new Btn(mapX, hatY + 36, colW, 10, "REFRESH HAT LIST", false, this::scanHats));
        return out;
    }

    /** Step the hat: leave alone, no hat, then every hat owned. Kept with the outfit when it is saved. */
    private void cycleHat(int dir) {
        if (!ModConfig.areWardrobeHatsEnabled || busy) return;
        if (HatPicker.needsScan()) {
            scanHats();
            return;
        }
        String next = HatPicker.next(hat, hatFree, dir);
        hatFree = HatPicker.FREE.equals(next);
        if (!hatFree) hat = next;
        showHat = true;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.4f, 0.25f));
    }

    /** Whether the hat picked here differs from the outfit's (unsaved). */
    private boolean hatChanged() {
        return source == null ? hat != null || hatFree : !java.util.Objects.equals(hat, source.hat) || hatFree != source.hatFree;
    }

    /** Give an outfit the hat picked here; if it's worn now, the hat goes on (or off) straight away. */
    private void keepHat(Wardrobe.SavedSkin outfit) {
        outfit.hat = hat;
        outfit.hatFree = hatFree;
        Wardrobe.save();
        Wardrobe.Character c = Wardrobe.character(name);
        boolean playing = Applier.ready() && Wardrobe.key(Applier.current()).equals(Wardrobe.key(name));
        if (playing && outfit.url.equals(c.chosenUrl)) Hats.wear(outfit);
    }

    /** Read the hat closet for the hats owned; it is worked behind the painter, which stays up. */
    private void scanHats() {
        if (!busy) Hats.scan();
    }

    private void drawHatPanel(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        List<Btn> buttons = hatButtons();
        if (buttons.isEmpty()) return;
        g.text(font, Component.literal("HAT").withStyle(ChatFormatting.BOLD), mapX, hatY + 2, GOLD, true);
        Btn toggle = buttons.get(0), left = buttons.get(1), right = buttons.get(2), refresh = buttons.get(3);
        button(g, toggle, mouseX, mouseY);
        g.fill(left.x() + left.w(), left.y(), right.x(), right.y() + right.h(), 0xD0000000);
        String label = font.plainSubstrByWidth(HatPicker.label(hat, hatFree), right.x() - left.x() - left.w() - 6);
        g.text(font, label, (left.x() + left.w() + right.x() - font.width(label)) / 2, left.y() + 4, hatFree || hat == null ? GREY : -1, true);
        button(g, left, mouseX, mouseY);
        button(g, right, mouseX, mouseY);
        MutableComponent r = Component.literal(refresh.label()).withStyle(refresh.over(mouseX, mouseY) ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY);
        g.text(font, r, refresh.x() + (refresh.w() - font.width(r)) / 2, refresh.y() + 1, -1, true);
    }

    private void pickTool(Tool t) {
        if (t == Tool.PICK && tool != Tool.PICK) beforePick = tool;
        tool = t;
    }

    private void toggleLayer() {
        outerLayer = !outerLayer;
    }

    private void resetView() {
        yaw = 25f;
        pitch = 0f;
        zoom = 1f;
        panX = panY = 0f;
    }

    // ---------------------------------------------------------------- painting

    private boolean overViewport(double mx, double my) {
        return mx >= vx0 && mx < vx1 && my >= vy0 && my < vy1;
    }

    private boolean overMap(double mx, double my) {
        return mx >= mapX && mx < mapX + 64 * cell && my >= mapY && my < mapY + 64 * cell;
    }

    private int mapPx(double mx) {
        return (int) Math.floor((mx - mapX) / cell);
    }

    private int mapPy(double my) {
        return (int) Math.floor((my - mapY) / cell);
    }

    /** Use the tool on one pixel (and its mirror twin). */
    private void apply(int px, int py) {
        if (!SkinCanvas.inside(px, py)) return;
        switch (tool) {
            case PICK -> {
                int c = canvas.get(px, py);
                if (ARGB.alpha(c) > 0) setColour(c);
                tool = beforePick;
            }
            case FILL -> {
                fill(px, py);
                if (mirror) {
                    int[] m = SkinLayout.mirror(px, py, slim);
                    if (m != null) fill(m[0], m[1]);
                }
            }
            default -> {
                dot(px, py);
                if (mirror) {
                    int[] m = SkinLayout.mirror(px, py, slim);
                    if (m != null) dot(m[0], m[1]);
                }
            }
        }
    }

    private void dot(int px, int py) {
        if (tool == Tool.ERASER) {
            if (!SkinLayout.isOuter(px, py, slim)) {
                show("Only the outer layer can be see-through (Tab switches layer).", GOLD);
                return;
            }
            canvas.set(px, py, 0);
        } else {
            canvas.set(px, py, colour);
        }
    }

    /** Flood the touching same-coloured pixels, staying inside the face that was clicked. */
    private void fill(int px, int py) {
        int[] r = SkinLayout.faceRect(px, py, slim);
        if (r == null) return;
        int target = canvas.get(px, py);
        if (target == colour) return;
        ArrayDeque<int[]> todo = new ArrayDeque<>();
        todo.add(new int[] {px, py});
        boolean[] seen = new boolean[SkinCanvas.SIZE * SkinCanvas.SIZE];
        while (!todo.isEmpty()) {
            int[] p = todo.poll();
            int x = p[0], y = p[1];
            if (x < r[0] || y < r[1] || x >= r[0] + r[2] || y >= r[1] + r[3]) continue;
            if (seen[y * 64 + x] || canvas.get(x, y) != target) continue;
            seen[y * 64 + x] = true;
            canvas.set(x, y, colour);
            todo.add(new int[] {x + 1, y});
            todo.add(new int[] {x - 1, y});
            todo.add(new int[] {x, y + 1});
            todo.add(new int[] {x, y - 1});
        }
    }

    /** Paint along the mouse's path over the figure, so a quick stroke leaves no gaps. */
    private void strokeFigure(double fromX, double fromY, double toX, double toY) {
        double dist = Math.hypot(toX - fromX, toY - fromY);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.5));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            PaintFigure.Hit hit = PaintFigure.pick(quads, fromX + (toX - fromX) * t, fromY + (toY - fromY) * t, outerLayer);
            if (hit == null || (hit.px() == lastPx && hit.py() == lastPy)) continue;
            lastPx = hit.px();
            lastPy = hit.py();
            apply(hit.px(), hit.py());
        }
    }

    /** Paint a straight line of pixels on the flat map. */
    private void strokeMap(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, err = dx + dy;
        while (true) {
            apply(x0, y0);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    private void endStroke() {
        if ((drag == Drag.PAINT_FIGURE || drag == Drag.PAINT_MAP) && (tool == Tool.PENCIL || tool == Tool.FILL)) used(colour);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        int button = event.button();
        lastX = mx;
        lastY = my;
        if (super.mouseClicked(event, doubleClick)) return true; // the text boxes
        hex.setFocused(hex.isMouseOver(mx, my));
        outfitName.setFocused(outfitName.isMouseOver(mx, my));
        if (button == 0) {
            for (Btn b : leftButtons()) if (b.over(mx, my)) { b.action().run(); return true; }
            for (Btn b : barButtons()) if (b.over(mx, my)) { b.action().run(); return true; }
            for (Btn b : hatButtons()) if (b.over(mx, my)) { b.action().run(); return true; }
            if (mx >= svX && mx < svX + svS && my >= svY && my < svY + svS) { drag = Drag.SV; dragColour(mx, my); return true; }
            if (mx >= svX && mx < svX + svS && my >= hueY && my < hueY + 10) { drag = Drag.HUE; dragColour(mx, my); return true; }
            int sw = swatchAt(mx, my);
            if (sw != 0) { setColour(sw); return true; }
        }
        if (!loaded) return true;
        if (overMap(mx, my) && button == 0) {
            Tool use = event.hasAltDown() ? Tool.PICK : tool;
            if (use == Tool.PICK && tool != Tool.PICK) pickTool(Tool.PICK);
            canvas.beginStroke();
            drag = Drag.PAINT_MAP;
            lastPx = mapPx(mx);
            lastPy = mapPy(my);
            apply(lastPx, lastPy);
            if (tool == Tool.FILL || use == Tool.PICK) drag = Drag.NONE;
            return true;
        }
        if (overViewport(mx, my)) {
            if (button == 2 || (button == 1 && event.hasShiftDown())) { drag = Drag.PAN; return true; }
            if (button == 1) { drag = Drag.TURN; return true; }
            if (button == 0) {
                PaintFigure.Hit hit = PaintFigure.pick(quads, mx, my, outerLayer);
                if (hit == null) { drag = Drag.TURN; return true; }
                if (event.hasAltDown() && tool != Tool.PICK) pickTool(Tool.PICK);
                canvas.beginStroke();
                drag = Drag.PAINT_FIGURE;
                lastPx = hit.px();
                lastPy = hit.py();
                Tool was = tool;
                apply(hit.px(), hit.py());
                if (was == Tool.FILL || was == Tool.PICK) drag = Drag.NONE;
                return true;
            }
        }
        return true;
    }

    private void dragColour(double mx, double my) {
        if (drag == Drag.SV) setHsv(hue, (float) ((mx - svX) / svS), 1f - (float) ((my - svY) / svS));
        else if (drag == Drag.HUE) setHsv((float) ((mx - svX) / svS), sat, val);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        double mx = event.x(), my = event.y();
        switch (drag) {
            case TURN -> {
                yaw += (float) dx * 1.2f;
                pitch = Mth.clamp(pitch - (float) dy * 1.2f, -60f, 60f);
            }
            case PAN -> {
                panX += (float) dx;
                panY += (float) dy;
            }
            case SV, HUE -> dragColour(mx, my);
            case PAINT_FIGURE -> strokeFigure(lastX, lastY, mx, my);
            case PAINT_MAP -> {
                int px = mapPx(mx), py = mapPy(my);
                if (px != lastPx || py != lastPy) {
                    strokeMap(lastPx, lastPy, px, py);
                    lastPx = px;
                    lastPy = py;
                }
            }
            default -> {
                return super.mouseDragged(event, dx, dy);
            }
        }
        lastX = mx;
        lastY = my;
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        endStroke();
        drag = Drag.NONE;
        lastPx = lastPy = -1;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (overViewport(mx, my) && dy != 0) {
            float before = zoom;
            zoom = Mth.clamp(zoom * (dy > 0 ? 1.15f : 1f / 1.15f), 0.5f, 3f);
            // keep the point under the mouse still
            float cx = (vx0 + vx1) / 2f + panX, cy = (vy0 + vy1) / 2f + panY;
            float k = zoom / before;
            panX += (float) ((mx - cx) * (1 - k));
            panY += (float) ((my - cy) * (1 - k));
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        boolean typing = hex.isFocused() || outfitName.isFocused();
        if (key == 256) { // Esc
            if (typing) {
                hex.setFocused(false);
                outfitName.setFocused(false);
                setFocused(null);
                return true;
            }
            onClose();
            return true;
        }
        if (typing) {
            if ((key == 257 || key == 335) && outfitName.isFocused()) { save(false); return true; }
            return super.keyPressed(event);
        }
        if (event.hasControlDown()) {
            if (key == 90) { if (event.hasShiftDown()) canvas.redo(); else canvas.undo(); return true; } // Z
            if (key == 89) { canvas.redo(); return true; } // Y
            if (key == 83) { save(false); return true; } // S
        }
        switch (key) {
            case 66 -> pickTool(Tool.PENCIL); // B
            case 69 -> pickTool(Tool.ERASER); // E
            case 71 -> pickTool(Tool.FILL); // G
            case 73 -> pickTool(Tool.PICK); // I
            case 258 -> toggleLayer(); // Tab
            case 79 -> showOuter = !showOuter; // O
            case 77 -> mirror = !mirror; // M
            case 72 -> showHat = !showHat; // H
            case 265 -> cycleHat(-1); // up arrow
            case 264 -> cycleHat(1); // down arrow
            case 82 -> resetView(); // R
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    @Override
    public void onClose() {
        long now = Util.getMillis();
        if ((canvas.changed() || hatChanged()) && now - escAt > 3000) {
            escAt = now;
            show("Unsaved changes. Press Esc (or BACK) again to leave without saving.", RED);
            return;
        }
        Minecraft.getInstance().gui.setScreen(new WardrobeScreen(name, source == null ? null : source.url));
    }

    @Override
    public void removed() {
        canvas.close();
        super.removed();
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
        layout();
        placeBar();
        canvas.upload();
        g.fillGradient(0, 0, width, height, 0xFF141019, 0xFF050508);
        drawViewport(g, mouseX, mouseY);
        drawMap(g, mouseX, mouseY);
        drawLeft(g, mouseX, mouseY);
        drawHeader(g);
        drawBar(g, mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    private void drawHeader(GuiGraphicsExtractor g) {
        g.fillGradient(0, 0, width, HEADER, 0xE0000000, 0x80000000);
        MutableComponent title = Component.literal("PAINT OUTFIT").withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
        int tw = font.width(title);
        SplashRenderer.skewFill(g, -20, 0, 8 + tw + 14, 18, 0.5f, RED, SplashRenderer.DARK_RED);
        SplashRenderer.skewFill(g, -20, 18, 8 + tw + 14, 20, 0.5f, GOLD, GOLD, 18);
        g.text(font, title, 8, 5, -1, true);
        String who = name.toUpperCase(Locale.ROOT) + (source == null ? "  ·  NEW OUTFIT" : "  ·  " + source.label.toUpperCase(Locale.ROOT));
        g.text(font, who, width - 10 - font.width(who), 6, GOLD, true);
    }

    private void drawViewport(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fillGradient(vx0, vy0, vx1, vy1, 0xFF221A2C, 0xFF0C0A10);
        g.outline(vx0 - 1, vy0 - 1, vx1 - vx0 + 2, vy1 - vy0 + 2, 0xFF000000);
        if (!loaded) {
            String s = busy ? status + ".".repeat((int) (Util.getMillis() / 300 % 4)) : status;
            g.text(font, s, (vx0 + vx1 - font.width(s)) / 2, (vy0 + vy1) / 2, statusRgb, true);
            quads = List.of();
            return;
        }
        figure.showOuter(slim, outerLayer || showOuter);
        quads = figure.project(slim, view);
        g.enableScissor(vx0, vy0, vx1, vy1);
        // with a hat, the whole figure is drawn wearing it (the same pose and view, so painting still lines up)
        ItemStack hatStack = showHat ? HatPicker.shown(name, hat, hatFree) : ItemStack.EMPTY;
        if (hatStack.isEmpty() || !WardrobeFigure.drawPainter(g, canvas.id, slim, outerLayer || showOuter, hatStack, view)) {
            figure.draw(g, slim, canvas.id, view);
        }
        g.disableScissor();
        // the pixel under the mouse, on the figure or on the map, shown on the figure
        g.nextStratum();
        g.enableScissor(vx0, vy0, vx1, vy1);
        int hx = -1, hy = -1;
        boolean busyDrag = drag == Drag.TURN || drag == Drag.PAN;
        if (!busyDrag && overViewport(mouseX, mouseY)) {
            PaintFigure.Hit hit = PaintFigure.pick(quads, mouseX, mouseY, outerLayer);
            if (hit != null) { hx = hit.px(); hy = hit.py(); }
        } else if (overMap(mouseX, mouseY)) {
            hx = mapPx(mouseX);
            hy = mapPy(mouseY);
        }
        if (hx >= 0) {
            int tint = hoverTint();
            PaintFigure.highlight(g, quads, hx, hy, tint);
            if (mirror) {
                int[] m = SkinLayout.mirror(hx, hy, slim);
                if (m != null) PaintFigure.highlight(g, quads, m[0], m[1], (tint & 0x00FFFFFF) | 0x60000000);
            }
        }
        g.disableScissor();
        String hint = hx >= 0 ? place(hx, hy) : "Right-drag to turn  ·  middle-drag to move  ·  wheel to zoom";
        g.text(font, hint, vx0 + 4, vy1 - 11, GREY, true);
    }

    private int hoverTint() {
        return switch (tool) {
            case ERASER -> 0xA0FFFFFF;
            case PICK -> 0x80FFD23F;
            default -> (colour & 0x00FFFFFF) | 0xC0000000;
        };
    }

    private String place(int px, int py) {
        SkinLayout.Spot s = SkinLayout.spot(px, py, slim);
        return (s == null ? "Unused" : s.describe()) + "  ·  " + px + ", " + py;
    }

    private void drawMap(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int size = 64 * cell;
        g.text(font, Component.literal("SKIN").withStyle(ChatFormatting.BOLD), mapX, mapY - 11, GOLD, true);
        g.fill(mapX - 1, mapY - 1, mapX + size + 1, mapY + size + 1, 0xFF000000);
        // a checkerboard under see-through pixels, 4 pixels to a square
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int c = ((x + y) & 1) == 0 ? 0xFF3A3A44 : 0xFF2A2A30;
            g.fill(mapX + x * 4 * cell, mapY + y * 4 * cell, mapX + (x + 1) * 4 * cell, mapY + (y + 1) * 4 * cell, c);
        }
        if (loaded) g.blit(canvas.id, mapX, mapY, mapX + size, mapY + size, 0f, 1f, 0f, 1f);
        // the parts' outlines; the layer being painted stands out
        for (SkinLayout.Part p : SkinLayout.parts(slim)) {
            int w = (2 * p.d() + 2 * p.w()) * cell, h = (p.d() + p.h()) * cell;
            int x = mapX + p.u() * cell, y = mapY + p.v() * cell;
            int c = p.outer() == outerLayer ? 0x90FFD23F : 0x30FFFFFF;
            g.outline(x + p.d() * cell, y, 2 * p.w() * cell, p.d() * cell, c);
            g.outline(x, y + p.d() * cell, w, p.h() * cell, c);
        }
        if (overMap(mouseX, mouseY) && loaded) {
            int px = mapPx(mouseX), py = mapPy(mouseY);
            g.outline(mapX + px * cell - 1, mapY + py * cell - 1, cell + 2, cell + 2, -1);
            if (mirror) {
                int[] m = SkinLayout.mirror(px, py, slim);
                if (m != null) g.outline(mapX + m[0] * cell - 1, mapY + m[1] * cell - 1, cell + 2, cell + 2, 0x80FFFFFF);
            }
            g.text(font, place(px, py), mapX, mapY + size + 4, GREY, true);
        }
        drawHatPanel(g, mouseX, mouseY);
        int ky = hatY + (hatButtons().isEmpty() ? 0 : HAT_H);
        String[] keys = {"B pencil · E eraser", "G fill · I pick colour", "Alt-click picks too", "Tab layer · O outer", "M mirror · H hat",
                "↑↓ change hat", "Ctrl+Z/Y undo/redo"};
        for (String k : keys) {
            if (ky + 9 > height - BAR - 2) break;
            g.text(font, k, mapX, ky, 0xFF707080, false);
            ky += 10;
        }
    }

    private void drawLeft(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, HEADER, LEFT_W, height - BAR, 0x60000000);
        for (Btn b : leftButtons()) button(g, b, mouseX, mouseY);
        // saturation (across) and brightness (down) for the current hue
        int hueRgb = Mth.hsvToRgb(hue, 1f, 1f);
        g.fill(svX - 1, svY - 1, svX + svS + 1, svY + svS + 1, 0xFF000000);
        SplashRenderer.horizontalGradient(g, svX, svY, svX + svS, svY + svS, 0xFFFFFFFF, ARGB.opaque(hueRgb));
        g.fillGradient(svX, svY, svX + svS, svY + svS, 0x00000000, 0xFF000000);
        int cx = svX + Math.round(sat * svS), cy = svY + Math.round((1f - val) * svS);
        g.outline(cx - 2, cy - 2, 5, 5, val > 0.5f ? 0xFF000000 : 0xFFFFFFFF);
        // the hue bar
        g.fill(svX - 1, hueY - 1, svX + svS + 1, hueY + 11, 0xFF000000);
        for (int i = 0; i < 6; i++) {
            int a = svX + svS * i / 6, b = svX + svS * (i + 1) / 6;
            SplashRenderer.horizontalGradient(g, a, hueY, b, hueY + 10, ARGB.opaque(Mth.hsvToRgb(i / 6f, 1f, 1f)), ARGB.opaque(Mth.hsvToRgb(((i + 1) % 6) / 6f, 1f, 1f)));
        }
        int hx = svX + Math.round(hue * svS);
        g.fill(hx - 1, hueY - 2, hx + 2, hueY + 12, 0xFFFFFFFF);
        // the colour itself, then the recent and fixed swatches
        g.fill(svX - 1, hueY + 13, svX + 15, hueY + 29, 0xFF000000);
        g.fill(svX, hueY + 14, svX + 14, hueY + 28, colour);
        int y = swatchY;
        int i = 0;
        for (int c : recent) swatch(g, svX + (i++) * 10, y, c);
        if (recent.isEmpty()) g.text(font, "recent colours", svX, y + 1, 0xFF606070, false);
        for (int j = 0; j < PALETTE.length; j++) swatch(g, svX + (j % 10) * 10, y + 12 + (j / 10) * 10, PALETTE[j]);
    }

    private void swatch(GuiGraphicsExtractor g, int x, int y, int c) {
        g.fill(x, y, x + 9, y + 9, 0xFF000000);
        g.fill(x + 1, y + 1, x + 8, y + 8, c);
        if (c == colour) g.outline(x - 1, y - 1, 11, 11, 0xFFFFFFFF);
    }

    /** The colour of the swatch under the mouse, or 0 for none. */
    private int swatchAt(double mx, double my) {
        int i = 0;
        for (int c : recent) {
            int x = svX + (i++) * 10;
            if (mx >= x && mx < x + 9 && my >= swatchY && my < swatchY + 9) return c;
        }
        for (int j = 0; j < PALETTE.length; j++) {
            int x = svX + (j % 10) * 10, y = swatchY + 12 + (j / 10) * 10;
            if (mx >= x && mx < x + 9 && my >= y && my < y + 9) return PALETTE[j];
        }
        return 0;
    }

    private void drawBar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int top = height - BAR;
        g.fill(0, top, width, height, 0xF0101014);
        g.fill(0, top, width, top + 1, RED);
        List<Btn> buttons = barButtons();
        for (Btn b : buttons) {
            boolean off = ("UNDO".equals(b.label()) && !canvas.canUndo()) || ("REDO".equals(b.label()) && !canvas.canRedo());
            if (off) g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), 0x80000000);
            button(g, b, off ? -1 : mouseX, mouseY);
        }
        if (!status.isEmpty() && loaded) {
            String s = busy ? status + ".".repeat((int) (Util.getMillis() / 300 % 4)) : status;
            int left = 8;
            for (Btn b : buttons) if (b.x() < width / 2) left = Math.max(left, b.x() + b.w() + 8);
            int right = outfitName.getX() - 8;
            while (font.width(s) > right - left && s.length() > 4) s = s.substring(0, s.length() - 4) + "...";
            g.text(font, s, left, top + 8, statusRgb, true);
        }
    }

    private void button(GuiGraphicsExtractor g, Btn b, int mouseX, int mouseY) {
        boolean over = b.over(mouseX, mouseY);
        g.fill(b.x() - 1, b.y() - 1, b.x() + b.w() + 1, b.y() + b.h() + 1, over ? GOLD : (b.lit() ? RED : 0xFF000000));
        g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), b.lit() ? 0xFF3A1414 : (over ? 0xFF2A1A10 : 0xD0000000));
        MutableComponent t = Component.literal(b.label()).withStyle(ChatFormatting.BOLD);
        int tw = font.width(t);
        g.text(font, t, b.x() + (b.w() - tw) / 2, b.y() + (b.h() - 8) / 2 + 1, over ? GOLD : -1, true);
    }
}
