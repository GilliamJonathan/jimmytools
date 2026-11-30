package com.duelco.ui.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.AbstractSkullBlock;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The wardrobe's fighter, wearing a hat. {@link SplashRenderer#fighter} draws the bare skin model, which can't wear
 * anything, so here the player's own render state is borrowed and dressed instead: the outfit's skin, the hat on the
 * head (drawn the way it is in the world, from the hat item's head model), nothing in the hands, and the same
 * fighting stance as {@link SplashRenderer#fighter}. It is placed to stand where that would.
 */
public final class WardrobeFigure {
    /** Marks the figure's render state (its entity id), so {@link #pose} knows it from any real player's. */
    private static final int MARK = 0x57415244;

    private WardrobeFigure() {}

    /** Draws the fighter; returns false (drawing nothing) when there is no player to borrow the render state from. */
    static boolean draw(GuiGraphicsExtractor context, ResolvableProfile profile, ItemStack hat, float x, float chestY, float size,
                        float maxSize, float yaw, long now) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return false;
        EntityRenderer<? super LocalPlayer, ?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
        EntityRenderState raw = renderer.createRenderState(player, 1f);
        if (!(raw instanceof AvatarRenderState state)) return false;

        state.skin = mc.playerSkinRenderCache().getOrDefault(profile).playerSkin();
        state.showHat = state.showJacket = state.showLeftPants = state.showRightPants = state.showLeftSleeve = state.showRightSleeve = true;
        state.showCape = false;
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

        // The fighting stance (see pose), breathing with the clock, turned as the stage asks
        state.walkAnimationPos = 0f;
        state.walkAnimationSpeed = 0f;
        state.id = MARK; // the fighting stance goes on in PlayerModelMixin
        state.ageInTicks = now / 50f;
        state.bodyRot = 180f - yaw;
        state.yRot = 0f;
        state.xRot = 0f;
        state.boundingBoxWidth /= state.scale;
        state.boundingBoxHeight /= state.scale;
        state.scale = 1f;

        // SplashRenderer stands the feet 1.2 blocks under the chest point; the entity is drawn about its middle
        float feet = chestY + 1.2f * size;
        float middle = feet - state.boundingBoxHeight / 2f * size;
        float halfHeight = 1.3f * maxSize;
        int x0 = Math.round(x - maxSize), x1 = Math.round(x + maxSize);
        int y0 = Math.round(middle - halfHeight), y1 = Math.round(middle + halfHeight);
        Vector3f translation = new Vector3f(0f, state.boundingBoxHeight / 2f, 0f);
        Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI);
        context.entity(state, size, translation, rotation, null, x0, y0, x1, y1);
        return true;
    }

    /**
     * Called after vanilla has posed a player model: for the wardrobe's figure only, swaps vanilla's pose for the
     * character select's fighting stance. The hat and any armour follow, as they are drawn on the posed parts.
     */
    public static void pose(PlayerModel model, AvatarRenderState state) {
        if (state.id != MARK) return;
        SplashRenderer.pose(model.root(), 0f, (long) (state.ageInTicks * 50f));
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
