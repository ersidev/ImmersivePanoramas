package xyz.ersi.immersivepanoramas.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Accessor("renderBlockOutline")
    boolean isRenderBlockOutline();

    @Invoker("getFov")
    double captureFov(Camera camera, float partialTick, boolean useConfiguredFov);

    @Invoker("bobHurt")
    void invokeBobHurt(PoseStack poseStack, float partialTick);

    @Invoker("bobView")
    void invokeBobView(PoseStack poseStack, float partialTick);
}
