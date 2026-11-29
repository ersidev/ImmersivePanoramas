package xyz.ersi.immersivepanoramas.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.ersi.immersivepanoramas.client.LegacyMenuBackground;

@Mixin(ClientPacketListener.class)
public class LegacyClientPacketListenerMixin {
    @Inject(method = "handleLogin", at = @At("HEAD"))
    private void resetLevelLoadingReasonOnLogin(ClientboundLoginPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread()) {
            LegacyMenuBackground.setReceivingLevelReason(LegacyMenuBackground.ReceivingLevelReason.OTHER);
        }
    }

    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void trackLevelLoadingReasonOnRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || client.player == null) {
            return;
        }
        ResourceKey<Level> to = packet.commonPlayerSpawnInfo().dimension();
        ResourceKey<Level> from = client.player.level().dimension();
        LegacyMenuBackground.ReceivingLevelReason reason = LegacyMenuBackground.ReceivingLevelReason.OTHER;
        if (!client.player.isDeadOrDying()) {
            if (to == Level.NETHER || from == Level.NETHER) {
                reason = LegacyMenuBackground.ReceivingLevelReason.NETHER_PORTAL;
            } else if (to == Level.END || from == Level.END) {
                reason = LegacyMenuBackground.ReceivingLevelReason.END_PORTAL;
            }
        }
        LegacyMenuBackground.setReceivingLevelReason(reason);
    }

    @Inject(method = "handleGameEvent", at = @At("HEAD"))
    private void trackLevelLoadingReasonOnEndExit(ClientboundGameEventPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread()
            && packet.getEvent() == ClientboundGameEventPacket.WIN_GAME
            && Mth.floor(packet.getParam() + 0.5F) == 0) {
            LegacyMenuBackground.setReceivingLevelReason(LegacyMenuBackground.ReceivingLevelReason.END_PORTAL);
        }
    }
}
