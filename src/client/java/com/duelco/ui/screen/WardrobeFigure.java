package com.duelco.ui.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.AbstractSkullBlock;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A fighter wearing a hat. {@link SplashRenderer#fighter} draws the bare skin model, which can't wear anything, so here
 * the player's own render state is borrowed and dressed instead: the outfit's skin, the hat on the head (drawn the way
 * it is in the world, from the hat item's head model) and nothing in the hands.
 *
 * <p>{@link #drawLikeSkin} draws it exactly where {@code GuiGraphicsExtractor.skin(...)} would draw the bare model with
 * the same arguments, so it can stand in for {@link SplashRenderer#fighter} (with its fighting stance, see
 * {@link #pose}), or for the painter's figure.
 */
public final class WardrobeFigure {
    /** Marks a render state (its entity id) that should take the fighting stance, see {@link #pose}. */
    private static final int FIGHTER = 0x57415244;
    /** Marks the painter's figure, which takes PaintFigure's pose. */
    private static final int PAINTER = 0x5041494E;
    /** The player renderer draws players at 15/16 size; the skin renderer doesn't. */
    private static final float AVATAR_SCALE = 0.9375f;

    private WardrobeFigure() {}

    /** The wardrobe's fighter, where {@link SplashRenderer#fighter} stands it; false (nothing drawn) without a player. */
    static boolean draw(GuiGraphicsExtractor context, ResolvableProfile profile, ItemStack hat, float x, float chestY, float size,
                        float maxSize, float yaw, long now) {
        Minecraft mc = Minecraft.getInstance();
        AvatarRenderState state = dress(mc.playerSkinRenderCache().getOrDefault(profile).playerSkin(), hat, now);
        if (state == null) return false;
        state.id = FIGHTER;
        // SplashRenderer.fighter's box and camera
        int x0 = Math.round(x - maxSize);
        int y1 = Math.round(chestY + 1.3f * size);
        drawLikeSkin(context, state, size, -4f, yaw, -1.0625f, x0, y1 - Math.round(2.6f * maxSize), x0 + Math.round(2f * maxSize), y1);
        return true;
    }

    /**
     * The painter's figure wearing a hat, in place of {@link PaintFigure#draw}: the canvas as its skin, the painter's
     * pose (see {@link #pose}) and the same view, so it lines up with the painter's picking. False (nothing drawn)
     * without a player.
     */
    static boolean drawPainter(GuiGraphicsExtractor context, Identifier texture, boolean slim, boolean outer, ItemStack hat,
                               PaintFigure.View view) {
        PlayerSkin skin = PlayerSkin.insecure(new ClientAsset.ResourceTexture(texture, texture), null, null,
                slim ? PlayerModelType.SLIM : PlayerModelType.WIDE);
        AvatarRenderState state = dress(skin, hat, 0L);
        if (state == null) return false;
        state.id = PAINTER;
        state.showHat = state.showJacket = state.showLeftPants = state.showRightPants = state.showLeftSleeve = state.showRightSleeve = outer;
        drawLikeSkin(context, state, view.scale(), view.pitch(), view.yaw(), view.pivotY(), view.x0(), view.y0(), view.x1(), view.y1());
        return true;
    }

    /**
     * Draws a render state where {@code context.skin(model, texture, scale, rotX, rotY, pivotY, x0, y0, x1, y1)} would
     * draw the skin model. The skin renderer stands the model on the box's bottom centre, turns it by -rotY, raises it
     * 1.601 blocks and tilts the view by rotX about a point pivotY up; the entity renderer stands the entity on the box's
     * middle, turns it by 180-bodyRot, flips it, shrinks it to 15/16 and raises it 1.501 blocks. Matching the two gives
     * the body turn, the scale, the rotation and the translation below.
     */
    private static void drawLikeSkin(GuiGraphicsExtractor context, AvatarRenderState state, float scale, float rotX, float rotY,
                                     float pivotY, int x0, int y0, int x1, int y1) {
        state.bodyRot = 180f - rotY;
        float a = (float) Math.toRadians(rotX), cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        float h = y1 - y0;
        float pivot = -scale * pivotY;              // the tilt's centre, down from the box's top
        float k = h - pivot - 1.601f * scale;       // from that centre to the skin model's origin
        float entityScale = scale / AVATAR_SCALE;
        Vector3f translation = new Vector3f(0f,
                (pivot + k * cos - h / 2f + 1.501f * scale * cos) / entityScale,
                -(k * sin + 1.501f * scale * sin) / entityScale);
        Quaternionf rotation = new Quaternionf().rotateX(-a).rotateZ((float) Math.PI);
        context.entity(state, entityScale, translation, rotation, null, x0, y0, x1, y1);
    }

    /** The player's render state, dressed in a skin and a hat and nothing else; null without a player. */
    private static AvatarRenderState dress(PlayerSkin skin, ItemStack hat, long now) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return null;
        EntityRenderer<? super LocalPlayer, ?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
        EntityRenderState raw = renderer.createRenderState(player, 1f);
        if (!(raw instanceof AvatarRenderState state)) return null;

        state.skin = skin;
        state.id = 0;
        state.showHat = state.showJacket = state.showLeftPants = state.showRightPants = state.showLeftSleeve = state.showRightSleeve = true;
        state.showCape = false;
        state.showExtraEars = false;
        state.parrotOnLeftShoulder = null;
        state.parrotOnRightShoulder = null;
        state.heldOnHead.clear();
        state.arrowCount = 0;
        state.stingerCount = 0;
        state.isSpectator = false;
        state.nameTag = null;
        state.scoreText = null;
        state.isInvisible = false;
        state.isInvisibleToPlayer = false;
        state.hasRedOverlay = false;
        state.displayFireAnimation = false;
        state.isFullyFrozen = false;
        state.deathTime = 0;
        state.outlineColor = 0;
        state.shadowPieces.clear();
        state.pose = Pose.STANDING;
        state.isCrouching = false;
        state.isFallFlying = false;
        state.isVisuallySwimming = false;
        state.swimAmount = 0;
        state.isPassenger = false;
        state.isUsingItem = false;
        state.attackTime = 0;
        state.rightHandItemState.clear();
        state.leftHandItemState.clear();
        state.rightHandItemStack = ItemStack.EMPTY;
        state.leftHandItemStack = ItemStack.EMPTY;
        state.rightArmPose = HumanoidModel.ArmPose.EMPTY;
        state.leftArmPose = HumanoidModel.ArmPose.EMPTY;
        state.chestEquipment = ItemStack.EMPTY;
        state.legsEquipment = ItemStack.EMPTY;
        state.feetEquipment = ItemStack.EMPTY;
        wearHat(mc, player, state, hat);

        state.walkAnimationPos = 0f;
        state.walkAnimationSpeed = 0f;
        state.ageInTicks = now / 50f;
        state.yRot = 0f;
        state.xRot = 0f;
        state.boundingBoxWidth /= state.scale;
        state.boundingBoxHeight /= state.scale;
        state.scale = 1f;
        return state;
    }

    /**
     * Called after vanilla has posed a player model: for the wardrobe's fighter only, swaps vanilla's pose for the
     * character select's fighting stance. The hat and any armour follow, as they are drawn on the posed parts.
     */
    public static void pose(PlayerModel model, AvatarRenderState state) {
        if (state.id == FIGHTER) {
            SplashRenderer.pose(model.root(), 0f, (long) (state.ageInTicks * 50f));
        } else if (state.id == PAINTER) {
            // PaintFigure's pose: upright, arms and legs a little apart
            ModelPart root = model.root();
            root.getChild("head").setRotation(0f, 0f, 0f);
            root.getChild("body").setRotation(0f, 0f, 0f);
            root.getChild("right_arm").setRotation(0f, 0f, 0.2f);
            root.getChild("left_arm").setRotation(0f, 0f, -0.2f);
            root.getChild("right_leg").setRotation(0f, 0f, 0.04f);
            root.getChild("left_leg").setRotation(0f, 0f, -0.04f);
        }
    }

    /** Puts a hat on the figure the way a worn helmet is drawn: armour, a head (skull), or the item's head model. */
    private static void wearHat(Minecraft mc, LocalPlayer player, AvatarRenderState state, ItemStack hat) {
        state.headEquipment = ItemStack.EMPTY;
        state.headItem.clear();
        state.wornHeadType = null;
        state.wornHeadProfile = null;
        if (hat == null || hat.isEmpty()) return;
        if (hat.getItem() instanceof BlockItem block && block.getBlock() instanceof AbstractSkullBlock skull) {
            state.wornHeadType = skull.getType();
            state.wornHeadProfile = hat.get(DataComponents.PROFILE);
        } else if (HumanoidArmorLayer.shouldRender(hat, EquipmentSlot.HEAD)) {
            state.headEquipment = hat;
        } else {
            mc.getItemModelResolver().updateForLiving(state.headItem, hat, ItemDisplayContext.HEAD, player);
        }
    }
}
