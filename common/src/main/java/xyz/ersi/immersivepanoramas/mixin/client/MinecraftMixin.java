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
import org.spongepowered.asm.mixin.Shadow;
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

    @Shadow
    private float pausePartialTick;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void onInit(GameConfig gameConfig, CallbackInfo ci) {
        CustomPanoramaManager.init((Minecraft) (Object) this);
    }

    @Inject(method = "onGameLoadFinished", at = @At("TAIL"))
    private void onGameLoadFinished(@Coerce Object cookie, CallbackInfo ci) {
        if (ModConfig.isDisabledByConflict()) {
            Minecraft client = (Minecraft) (Object) this;
            SystemToast.add(
                client.getToasts(),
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
        CustomPanoramaManager.close();
    }

    @WrapMethod(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;Z)V")
    private void duringDisconnect(Screen screen, boolean transferring, Operation<Void> original) {
        if (ModConfig.isDisabledByConflict()) {
            original.call(screen, transferring);
            return;
        }
        Minecraft client = (Minecraft) (Object) this;
        if (!ModConfig.getInstance().isAllowed(client)) {
            PanoramaCapture.clearLiveCamera();
            original.call(screen, transferring);
            return;
        }
        boolean captured = false;
        try (DisconnectWatchdog watchdog = DisconnectWatchdog.start(client)) {
            try {
                float partialTick = client.isPaused() ? this.pausePartialTick : client.getFrameTime();
                captured = PanoramaCapture.captureOnDisconnect(client, partialTick);
            } catch (RuntimeException e) {
                ModLogger.error("Could not start panorama capture", e);
            }
            if (watchdog != null) {
                watchdog.finishingDisconnect();
            }
            CustomPanoramaManager.beginDisconnect();
            try {
                original.call(screen, transferring);
            } finally {
                CustomPanoramaManager.endDisconnect();
            }
        } finally {
            PanoramaCapture.clearLiveCamera();
            if (captured) {
                CustomPanoramaManager.startSpin();
            }
        }
    }

    @WrapWithCondition(
        method = "updateScreenAndTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;runTick(Z)V")
    )
    private boolean renderDisconnectProgressScreen(Minecraft instance, boolean renderLevel) {
        return !shouldSkipDisconnectFrame(instance.screen);
    }

    private static boolean shouldSkipDisconnectFrame(Screen screen) {
        if (!CustomPanoramaManager.isDisconnecting() || !(screen instanceof ProgressScreen progress)) {
            return false;
        }
        ProgressScreenAccessor accessor = (ProgressScreenAccessor) progress;
        return accessor.getHeader() == null && accessor.getStage() == null;
    }
}
