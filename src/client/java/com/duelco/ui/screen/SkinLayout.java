package com.duelco.ui.screen;

import com.duelco.wardrobe.WardrobeFeature;

import java.util.ArrayList;
import java.util.List;

/**
 * Where each body part sits on a 64x64 skin: every part is a box unfolded the standard way, so a pixel
 * can be named ("Head, front"), mirrored onto the other side of the body, or kept inside its own face
 * by the fill tool.
 *
 * <p>A box at (u, v) with width w, height h and depth d unfolds into six faces:
 * top (u+d, v), bottom (u+d+w, v), right (u, v+d), front (u+d, v+d), left (u+d+w, v+d), back (u+2d+w, v+d).
 */
public final class SkinLayout {
    public enum Face { TOP, BOTTOM, RIGHT, FRONT, LEFT, BACK }

    public record Part(String name, int u, int v, int w, int h, int d, boolean outer, String mirror) {
        int faceX(Face f) {
            return switch (f) {
                case TOP, FRONT -> u + d;
                case BOTTOM, LEFT -> u + d + w;
                case RIGHT -> u;
                case BACK -> u + d + w + d;
            };
        }

        int faceY(Face f) {
            return f == Face.TOP || f == Face.BOTTOM ? v : v + d;
        }

        int faceW(Face f) {
            return f == Face.RIGHT || f == Face.LEFT ? d : w;
        }

        int faceH(Face f) {
            return f == Face.TOP || f == Face.BOTTOM ? d : h;
        }
    }

    /** A pixel's place: which part, which face, and where in that face. */
    public record Spot(Part part, Face face, int x, int y) {
        public String describe() {
            return part.name() + ", " + face.name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final List<Part> CLASSIC = parts(4);
    private static final List<Part> SLIM = parts(3);

    private SkinLayout() {}

    private static List<Part> parts(int arm) {
        List<Part> p = new ArrayList<>();
        p.add(new Part("Head", 0, 0, 8, 8, 8, false, "Head"));
        p.add(new Part("Hat", 32, 0, 8, 8, 8, true, "Hat"));
        p.add(new Part("Body", 16, 16, 8, 12, 4, false, "Body"));
        p.add(new Part("Jacket", 16, 32, 8, 12, 4, true, "Jacket"));
        p.add(new Part("Right arm", 40, 16, arm, 12, 4, false, "Left arm"));
        p.add(new Part("Right sleeve", 40, 32, arm, 12, 4, true, "Left sleeve"));
        p.add(new Part("Left arm", 32, 48, arm, 12, 4, false, "Right arm"));
        p.add(new Part("Left sleeve", 48, 48, arm, 12, 4, true, "Right sleeve"));
        p.add(new Part("Right leg", 0, 16, 4, 12, 4, false, "Left leg"));
        p.add(new Part("Right trouser", 0, 32, 4, 12, 4, true, "Left trouser"));
        p.add(new Part("Left leg", 16, 48, 4, 12, 4, false, "Right leg"));
        p.add(new Part("Left trouser", 0, 48, 4, 12, 4, true, "Right trouser"));
        return List.copyOf(p);
    }

    public static List<Part> parts(boolean slim) {
        return slim ? SLIM : CLASSIC;
    }

    public static Spot spot(int px, int py, boolean slim) {
        for (Part p : parts(slim)) {
            for (Face f : Face.values()) {
                int x = p.faceX(f), y = p.faceY(f);
                if (px >= x && px < x + p.faceW(f) && py >= y && py < y + p.faceH(f)) return new Spot(p, f, px - x, py - y);
            }
        }
        return null;
    }

    /** Whether a pixel belongs to the outer layer (hat, jacket, sleeves, trousers). */
    public static boolean isOuter(int px, int py, boolean slim) {
        Spot s = spot(px, py, slim);
        return s != null && s.part().outer();
    }

    /** The same pixel on the other side of the body, as {x, y}, or null when it is not on any part. */
    public static int[] mirror(int px, int py, boolean slim) {
        Spot s = spot(px, py, slim);
        if (s == null) return null;
        Part target = null;
        for (Part p : parts(slim)) if (p.name().equals(s.part().mirror())) target = p;
        if (target == null) return null;
        Face f = switch (s.face()) {
            case RIGHT -> Face.LEFT;
            case LEFT -> Face.RIGHT;
            default -> s.face();
        };
        int x = target.faceX(f) + target.faceW(f) - 1 - s.x();
        int y = target.faceY(f) + s.y();
        return new int[] {x, y};
    }

    /** The rectangle {x, y, w, h} of the face a pixel is on, or null. */
    public static int[] faceRect(int px, int py, boolean slim) {
        Spot s = spot(px, py, slim);
        if (s == null) return null;
        Part p = s.part();
        return new int[] {p.faceX(s.face()), p.faceY(s.face()), p.faceW(s.face()), p.faceH(s.face())};
    }
}
