package com.duelco.mixin.client;

import com.duelco.ui.screen.CharacterSelectScreen;
import com.duelco.wardrobe.Hats;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public class GuiMixin {

    /** Swaps the server's plain "<name>'s Characters" chest for the roster screen, keeping the same menu underneath. */
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen swapCharacterScreen(Screen screen) {
        return CharacterSelectScreen.wrapIfCharacterMenu(screen);
    }

    /** Keeps the wardrobe up while the hat closet is worked behind it (its screen and its closing aren't shown). */
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void keepWardrobeUp(Screen screen, CallbackInfo ci) {
        if (Hats.keepsScreen(screen)) ci.cancel();
    }
}
