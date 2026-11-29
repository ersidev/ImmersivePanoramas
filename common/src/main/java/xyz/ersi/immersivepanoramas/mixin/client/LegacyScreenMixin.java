package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.ersi.immersivepanoramas.client.LegacyMenuBackground;

@Mixin(Screen.class)
public class LegacyScreenMixin {
    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void replaceBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (!LegacyMenuBackground.usesVanillaBackground((Screen) (Object) this)) {
            LegacyMenuBackground.render((Screen) (Object) this, graphics, partialTick);
            ci.cancel();
        }
    }

    @Inject(method = "renderDirtBackground", at = @At("HEAD"), cancellable = true)
    private void replaceDirtBackground(GuiGraphics graphics, CallbackInfo ci) {
        if (!LegacyMenuBackground.usesVanillaBackground((Screen) (Object) this)) {
            LegacyMenuBackground.render((Screen) (Object) this, graphics, Minecraft.getInstance().getFrameTime());
            ci.cancel();
        }
    }
}
