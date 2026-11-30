package com.duelco.ui.screen;

import com.duelco.wardrobe.WardrobeFeature;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The figure on the painting screen, and the maths to find which skin pixel is under the mouse.
 *
 * <p>The figure is drawn by vanilla's GUI skin renderer ({@code g.skin}), which renders the model into
 * a box with an orthographic camera. Picking repeats that renderer's exact transforms on the same
 * model's cubes (decompiled from {@code GuiSkinRenderer} and {@code PictureInPictureRenderer}):
 * translate (w/2, h), scale (s, s, -s), turn by -yaw about Y, lift by 1.601, then each part's own pose,
 * and the camera tilt as a turn about X around (0, -s * pivotY). Every face of every cube is projected
 * to the screen and the front-most one under the mouse gives the texture coordinate.
 */
final class PaintFigure {
    private static final Set<String> OUTER = Set.of("hat", "jacket", "left_sleeve", "right_sleeve", "left_pants", "right_pants");

    /** One projected face: its four corners on screen, depth, texture coordinates and layer. */
    record Quad(float[] x, float[] y, float[] z, float[] u, float[] v, boolean outer, boolean front) {
        float minU() { return Math.min(Math.min(u[0], u[1]), Math.min(u[2], u[3])); }
        float maxU() { return Math.max(Math.max(u[0], u[1]), Math.max(u[2], u[3])); }
        float minV() { return Math.min(Math.min(v[0], v[1]), Math.min(v[2], v[3])); }
        float maxV() { return Math.max(Math.max(v[0], v[1]), Math.max(v[2], v[3])); }

        boolean holds(int px, int py) {
            float cu = (px + 0.5f) / 64f, cv = (py + 0.5f) / 64f;
            return cu > minU() && cu < maxU() && cv > minV() && cv < maxV();
        }
    }

    record Hit(int px, int py, Quad quad) {}

    /** Where the figure is drawn this frame. */
    record View(int x0, int y0, int x1, int y1, float scale, float yaw, float pitch, float pivotY) {}

    private final Model.Simple wide, slim;
    private final Function<String, ModelPart> wideParts, slimParts;
    /** +1 or -1: which way bigger depth faces, and which winding faces the viewer; worked out once from the head. */
    private float depthSign = 0f, windSign = 1f;

    PaintFigure() {
        EntityModelSet models = Minecraft.getInstance().getEntityModels();
        wide = new Model.Simple(models.bakeLayer(ModelLayers.PLAYER), RenderTypes::entityTranslucent);
        slim = new Model.Simple(models.bakeLayer(ModelLayers.PLAYER_SLIM), RenderTypes::entityTranslucent);
        wideParts = wide.root().createPartLookup();
        slimParts = slim.root().createPartLookup();
        pose(wideParts);
        pose(slimParts);
    }

    /** Arms a little away from the body and legs apart, so every side can be reached. */
    private static void pose(Function<String, ModelPart> parts) {
        parts.apply("head").setRotation(0f, 0f, 0f);
        parts.apply("right_arm").setRotation(0f, 0f, 0.2f);
        parts.apply("left_arm").setRotation(0f, 0f, -0.2f);
        parts.apply("right_leg").setRotation(0f, 0f, 0.04f);
        parts.apply("left_leg").setRotation(0f, 0f, -0.04f);
    }

    Model.Simple model(boolean slimArms) {
        return slimArms ? slim : wide;
    }

    void showOuter(boolean slimArms, boolean show) {
        Function<String, ModelPart> parts = slimArms ? slimParts : wideParts;
        for (String name : OUTER) {
            ModelPart p = parts.apply(name);
            if (p != null) p.visible = show;
        }
    }

    /** Lay the figure out centred on (cx, cy) at the given size. */
    static View view(float cx, float cy, float scale, float yaw, float pitch) {
        int w = Math.round(3.2f * scale), h = Math.round(3f * scale);
        int x0 = Math.round(cx - w / 2f), y0 = Math.round(cy - (h - 1.116f * scale));
        // turn about the figure's middle: the renderer tilts about (0, -scale * pivotY) from the box's top
        float pivotY = 1.116f - h / scale;
        return new View(x0, y0, x0 + w, y0 + h, scale, yaw, pitch, pivotY);
    }

    void draw(GuiGraphicsExtractor g, boolean slimArms, Identifier texture, View v) {
        g.skin(model(slimArms), texture, v.scale(), v.pitch(), v.yaw(), v.pivotY(), v.x0(), v.y0(), v.x1(), v.y1());
    }

    /** Every visible face, projected the way the renderer will draw it. */
    List<Quad> project(boolean slimArms, View v) {
        calibrate(slimArms);
        return projectRaw(slimArms, v, depthSign, windSign);
    }

    private List<Quad> projectRaw(boolean slimArms, View v, float dSign, float wSign) {
        Model.Simple model = model(slimArms);
        Function<String, ModelPart> parts = slimArms ? slimParts : wideParts;
        int w = v.x1() - v.x0(), h = v.y1() - v.y0();
        float s = v.scale();
        PoseStack stack = new PoseStack();
        stack.translate(w / 2f, (float) h, 0f);
        stack.scale(s, s, -s);
        stack.mulPose(Axis.YP.rotationDegrees(-v.yaw()));
        stack.translate(0f, -1.6010001f, 0f);
        Matrix4f view = new Matrix4f().rotateAround(Axis.XP.rotationDegrees(v.pitch()), 0f, s * -v.pivotY(), 0f);
        List<Quad> out = new ArrayList<>();
        model.root().visit(stack, (pose, path, index, cube) -> {
            String leaf = path.substring(path.lastIndexOf('/') + 1);
            if (!visible(parts, path)) return;
            boolean outer = OUTER.contains(leaf);
            Matrix4f m = new Matrix4f(view).mul(pose.pose());
            for (ModelPart.Polygon poly : cube.polygons) {
                ModelPart.Vertex[] vs = poly.vertices();
                if (vs.length != 4) continue;
                float[] x = new float[4], y = new float[4], z = new float[4], u = new float[4], t = new float[4];
                Vector3f p = new Vector3f();
                for (int i = 0; i < 4; i++) {
                    m.transformPosition(vs[i].worldX(), vs[i].worldY(), vs[i].worldZ(), p);
                    x[i] = v.x0() + p.x;
                    y[i] = v.y0() + p.y;
                    z[i] = p.z * dSign;
                    u[i] = vs[i].u();
                    t[i] = vs[i].v();
                }
                float cross = (x[1] - x[0]) * (y[2] - y[0]) - (y[1] - y[0]) * (x[2] - x[0]);
                out.add(new Quad(x, y, z, u, t, outer, cross * wSign > 0f));
            }
        });
        return out;
    }

    private static boolean visible(Function<String, ModelPart> parts, String path) {
        for (String name : path.split("/")) {
            if (name.isEmpty()) continue;
            ModelPart p = parts.apply(name);
            if (p != null && !p.visible) return false;
        }
        return true;
    }

    /**
     * Which way is towards the viewer. The figure faces the viewer at yaw 0 (the character select relies
     * on it), so the head's front face (pixels 8..16, 8..16) must come out nearer than its back (24..32).
     */
    private void calibrate(boolean slimArms) {
        if (depthSign != 0f) return;
        View v = view(0f, 0f, 100f, 0f, 0f);
        Quad front = null, back = null;
        for (Quad q : projectRaw(slimArms, v, 1f, 1f)) {
            if (q.outer()) continue;
            if (q.holds(11, 11)) front = q;
            if (q.holds(27, 11)) back = q;
        }
        if (front == null || back == null) {
            depthSign = 1f;
            return;
        }
        depthSign = avg(front.z()) >= avg(back.z()) ? 1f : -1f;
        float cross = (front.x()[1] - front.x()[0]) * (front.y()[2] - front.y()[0]) - (front.y()[1] - front.y()[0]) * (front.x()[2] - front.x()[0]);
        windSign = cross >= 0f ? 1f : -1f;
        WardrobeFeature.LOGGER.info("[Wardrobe] paint picking calibrated: depth {}, winding {}", depthSign, windSign);
    }

    private static float avg(float[] a) {
        return (a[0] + a[1] + a[2] + a[3]) / 4f;
    }

    /** The front-most face under (mx, my) on the chosen layer, and the pixel there. */
    static Hit pick(List<Quad> quads, double mx, double my, boolean outerLayer) {
        Hit best = null;
        float bestZ = -Float.MAX_VALUE;
        for (Quad q : quads) {
            if (!q.front() || q.outer() != outerLayer) continue;
            for (int t = 0; t < 2; t++) {
                int a = 0, b = t == 0 ? 1 : 2, c = t == 0 ? 2 : 3;
                float[] w = bary(q, a, b, c, (float) mx, (float) my);
                if (w == null) continue;
                float z = w[0] * q.z()[a] + w[1] * q.z()[b] + w[2] * q.z()[c];
                if (z <= bestZ) continue;
                float u = w[0] * q.u()[a] + w[1] * q.u()[b] + w[2] * q.u()[c];
                float v = w[0] * q.v()[a] + w[1] * q.v()[b] + w[2] * q.v()[c];
                int px = clamp((int) Math.floor(u * 64f), Math.round(q.minU() * 64f), Math.round(q.maxU() * 64f) - 1);
                int py = clamp((int) Math.floor(v * 64f), Math.round(q.minV() * 64f), Math.round(q.maxV() * 64f) - 1);
                bestZ = z;
                best = new Hit(px, py, q);
            }
        }
        return best;
    }

    private static int clamp(int x, int lo, int hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    private static float[] bary(Quad q, int a, int b, int c, float px, float py) {
        float x0 = q.x()[a], y0 = q.y()[a], x1 = q.x()[b], y1 = q.y()[b], x2 = q.x()[c], y2 = q.y()[c];
        float det = (y1 - y2) * (x0 - x2) + (x2 - x1) * (y0 - y2);
        if (Math.abs(det) < 1e-4f) return null;
        float l0 = ((y1 - y2) * (px - x2) + (x2 - x1) * (py - y2)) / det;
        float l1 = ((y2 - y0) * (px - x2) + (x0 - x2) * (py - y2)) / det;
        float l2 = 1f - l0 - l1;
        if (l0 < -1e-4f || l1 < -1e-4f || l2 < -1e-4f) return null;
        return new float[] {l0, l1, l2};
    }

    /** Paint a tint over one skin pixel wherever it shows on the figure (front faces only). */
    static void highlight(GuiGraphicsExtractor g, List<Quad> quads, int px, int py, int colour) {
        for (Quad q : quads) {
            if (!q.front() || !q.holds(px, py)) continue;
            Matrix3x2f m = texelMatrix(q, px, py);
            if (m == null) continue;
            g.pose().pushMatrix();
            g.pose().mul(m);
            g.fill(0, 0, 1, 1, colour);
            g.pose().popMatrix();
        }
    }

    /** The affine map taking the unit square onto pixel (px, py) as it lies on this face. */
    private static Matrix3x2f texelMatrix(Quad q, int px, int py) {
        float u0 = q.u()[0], v0 = q.v()[0];
        float du1 = q.u()[1] - u0, dv1 = q.v()[1] - v0, du2 = q.u()[2] - u0, dv2 = q.v()[2] - v0;
        float det = du1 * dv2 - du2 * dv1;
        if (Math.abs(det) < 1e-9f) return null;
        float ex1 = q.x()[1] - q.x()[0], ey1 = q.y()[1] - q.y()[0], ex2 = q.x()[2] - q.x()[0], ey2 = q.y()[2] - q.y()[0];
        // screen = P0 + a * E1 + b * E2, with a = ((u-u0) dv2 - (v-v0) du2) / det, b = ((v-v0) du1 - (u-u0) dv1) / det
        float au = dv2 / det, av = -du2 / det, bu = -dv1 / det, bv = du1 / det;
        float xu = au * ex1 + bu * ex2, xv = av * ex1 + bv * ex2; // screen x per unit u / v
        float yu = au * ey1 + bu * ey2, yv = av * ey1 + bv * ey2;
        float u = px / 64f - u0, v = py / 64f - v0;
        float ox = q.x()[0] + xu * u + xv * v, oy = q.y()[0] + yu * u + yv * v;
        float k = 1f / 64f;
        return new Matrix3x2f(xu * k, yu * k, xv * k, yv * k, ox, oy);
    }
}
