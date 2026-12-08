package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;

@Mixin(Screen.class)
public class ScreenMixin {
    @ModifyExpressionValue(
        method = {
            "renderBackground(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            "renderMenuBackground(Lnet/minecraft/client/gui/GuiGraphics;IIII)V"
        },
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/Minecraft;level:Lnet/minecraft/client/multiplayer/ClientLevel;"
        )
    )
    private ClientLevel treatDisconnectAsMenuBackground(ClientLevel level) {
        return CustomPanoramaManager.isDisconnecting() ? null : level;
    }
}
