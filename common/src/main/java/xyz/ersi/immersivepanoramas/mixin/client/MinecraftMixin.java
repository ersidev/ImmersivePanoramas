package xyz.ersi.immersivepanoramas.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.main.GameConfig;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.ersi.immersivepanoramas.client.CustomPanoramaManager;
import xyz.ersi.immersivepanoramas.client.DisconnectWatchdog;
import xyz.ersi.immersivepanoramas.client.ModLogger;
import xyz.ersi.immersivepanoramas.client.PanoramaCapture;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;

@Mixin(Minecraft.class)
public class MinecraftMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void onInit(GameConfig gameConfig, CallbackInfo ci) {
        CustomPanoramaManager.init((Minecraft) (Object) this);
    }

    @Inject(method = "onGameLoadFinished", at = @At("TAIL"))
    private void onGameLoadFinished(@Coerce Object cookie, CallbackInfo ci) {
        if (ModConfig.isDisabledByConflict()) {
            Minecraft client = (Minecraft) (Object) this;
            SystemToast.add(
                client.gui.toastManager(),
                new SystemToast.SystemToastId(8000L),
                Component.translatable("immersivepanoramas.toast.disabled.title"),
                Component.translatable("immersivepanoramas.toast.disabled.description", ModConfig.getConflictingModName())
            );
        } else {
            CustomPanoramaManager.finishInitialLoad();
        }
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void onRunTick(boolean advanceGameTime, CallbackInfo ci) {
        if (advanceGameTime) {
            PanoramaCapture.processPendingCapture();
        }
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void onClose(CallbackInfo ci) {
        CustomPanoramaManager.cancelPendingLoad();
        if (!ModConfig.isDisabledByConflict()) {
            PanoramaCapture.finishOnShutdown();
        }
    }

    @WrapMethod(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V")
    private void duringDisconnect(Screen screen, boolean keepResourcePacks, boolean stopSound, Operation<Void> original) {
        if (ModConfig.isDisabledByConflict()) {
            original.call(screen, keepResourcePacks, stopSound);
            return;
        }
        Minecraft client = (Minecraft) (Object) this;
        if (!ModConfig.getInstance().isAllowed(client)) {
            PanoramaCapture.clearLiveCamera();
            original.call(screen, keepResourcePacks, stopSound);
            return;
        }
        boolean captured = false;
        try (DisconnectWatchdog watchdog = DisconnectWatchdog.start(client)) {
            try {
                captured = PanoramaCapture.captureOnDisconnect(client);
            } catch (RuntimeException e) {
                ModLogger.error("Could not start panorama capture", e);
            }
            if (watchdog != null) {
                watchdog.finishingDisconnect();
            }
            CustomPanoramaManager.beginDisconnect();
            try {
                original.call(screen, keepResourcePacks, stopSound);
            } finally {
                CustomPanoramaManager.endDisconnect();
            }
        } finally {
            PanoramaCapture.clearLiveCamera();
            if (captured) {
                if (client.gameRenderer != null && client.gameRenderer.panorama() != null) {
                    client.gameRenderer.panorama().startSpin();
                }
                CustomPanoramaManager.startSpin();
            }
        }
    }

    @WrapWithCondition(
        method = "setScreenAndShow",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V")
    )
    private boolean renderDisconnectProgressScreen(Minecraft instance, boolean advanceGameTime) {
        return !shouldSkipDisconnectFrame(instance.gui.screen());
    }

    private static boolean shouldSkipDisconnectFrame(Screen screen) {
        if (!CustomPanoramaManager.isDisconnecting() || !(screen instanceof ProgressScreen progress)) {
            return false;
        }
        ProgressScreenAccessor accessor = (ProgressScreenAccessor) progress;
        return accessor.getHeader() == null && accessor.getStage() == null;
    }
}
