package xyz.ersi.immersivepanoramas.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Accessor("renderBlockOutline")
    boolean isRenderBlockOutline();

    @Accessor("gameRenderState")
    GameRenderState immersivepanoramas$getGameRenderState();

    @Invoker("bobHurt")
    void invokeBobHurt(CameraRenderState cameraState, PoseStack poseStack);

    @Invoker("bobView")
    void invokeBobView(CameraRenderState cameraState, PoseStack poseStack);
}
