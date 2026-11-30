package com.duelco.mixin.client;

import com.duelco.ui.screen.WardrobeFigure;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gives the wardrobe's figure the character select's fighting stance, after vanilla has posed it. */
@Mixin(PlayerModel.class)
public class PlayerModelMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"))
    private void jimmytools$wardrobePose(AvatarRenderState state, CallbackInfo ci) {
        WardrobeFigure.pose((PlayerModel) (Object) this, state);
    }
}
