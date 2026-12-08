package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractCommandBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.JigsawBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.StructureBlockEditScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.PanoramaRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import xyz.ersi.immersivepanoramas.client.config.ModConfig;

import java.lang.reflect.Field;

public final class LegacyMenuBackground {
    private static final Field SPATIAL_SCREEN_EXTRACTION = findSpatialScreenExtraction();

    private static PanoramaRenderer fallbackPanorama;
    private static PostChain blur;
    private static boolean blurFailed;
    private static int blurWidth;
    private static int blurHeight;
    private static ReceivingLevelReason receivingLevelReason = ReceivingLevelReason.OTHER;

    public enum ReceivingLevelReason {
        NETHER_PORTAL,
        END_PORTAL,
        OTHER
    }

    private LegacyMenuBackground() {}

    public static void setReceivingLevelReason(ReceivingLevelReason reason) {
        receivingLevelReason = reason != null ? reason : ReceivingLevelReason.OTHER;
    }

    public static boolean usesVanillaBackground(Screen screen) {
        return ModConfig.isDisabledByConflict() || (screen != null
            && (screen.getClass().getName().startsWith("com.terraformersmc.modmenu.")
                || isTransparentInWorldScreen(screen)
                || isSpatialScreenExtraction()));
    }

    private static boolean isTransparentInWorldScreen(Screen screen) {
        return screen instanceof AbstractContainerScreen<?>
            || screen instanceof BookViewScreen
            || screen instanceof BookEditScreen
            || screen instanceof AbstractSignEditScreen
            || screen instanceof AbstractCommandBlockEditScreen
            || screen instanceof JigsawBlockEditScreen
            || screen instanceof StructureBlockEditScreen;
    }

    private static Field findSpatialScreenExtraction() {
        try {
            Class<?> renderer = Class.forName("org.tastytrash.spatialGUI.render.SpatialGUIRenderer", false,
                LegacyMenuBackground.class.getClassLoader());
            return renderer.getField("isExtractingScreen");
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private static boolean isSpatialScreenExtraction() {
        try {
            // let spatial gui finish drawing into its own framebuffer
            return SPATIAL_SCREEN_EXTRACTION != null && SPATIAL_SCREEN_EXTRACTION.getBoolean(null);
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    private static boolean usesPanoramaBackground(Minecraft client, Screen screen) {
        return client.level == null
            || CustomPanoramaManager.isDisconnecting()
            || screen instanceof ProgressScreen
            || screen instanceof ReceivingLevelScreen
            || screen instanceof GenericDirtMessageScreen;
    }

    public static void render(Screen screen, GuiGraphics graphics, float partialTick) {
        graphics.flush();
        Minecraft client = Minecraft.getInstance();
        boolean panoramaBackground = usesPanoramaBackground(client, screen);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        if (screen instanceof ReceivingLevelScreen) {
            if (receivingLevelReason == ReceivingLevelReason.NETHER_PORTAL) {
                TextureAtlasSprite sprite = client.getBlockRenderer().getBlockModelShaper()
                    .getParticleIcon(Blocks.NETHER_PORTAL.defaultBlockState());
                graphics.blit(0, 0, -90, graphics.guiWidth(), graphics.guiHeight(), sprite);
                graphics.flush();
                return;
            }
            if (receivingLevelReason == ReceivingLevelReason.END_PORTAL) {
                Matrix4f pose = graphics.pose().last().pose();
                VertexConsumer consumer = graphics.bufferSource().getBuffer(RenderType.endPortal());
                consumer.vertex(pose, 0.0F, 0.0F, 0.0F).endVertex();
                consumer.vertex(pose, 0.0F, screen.height, 0.0F).endVertex();
                consumer.vertex(pose, screen.width, screen.height, 0.0F).endVertex();
                consumer.vertex(pose, screen.width, 0.0F, 0.0F).endVertex();
                graphics.flush();
                return;
            }
        }
        if (panoramaBackground) {
            PanoramaRenderer panorama = CustomPanoramaManager.getActivePanorama();
            if (panorama == null) {
                if (fallbackPanorama == null) {
                    fallbackPanorama = new PanoramaRenderer(new CubeMap(new ResourceLocation("textures/gui/title/background/panorama")));
                }
                panorama = fallbackPanorama;
            }
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            panorama.render(client.getDeltaFrameTime(), 1.0F);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            graphics.blit(new ResourceLocation("textures/gui/title/background/panorama_overlay.png"),
                0, 0, screen.width, screen.height, 0, 0, 16, 128, 16, 128);
            graphics.flush();
        }

        renderBlur(client, partialTick);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        int headerHeight = screen instanceof CreateWorldScreen ? 24 : 0;
        if (headerHeight > 0) {
            graphics.blit(new ResourceLocation("immersivepanoramas", "textures/gui/tab_header_background.png"),
                0, 0, 0, 0, screen.width, headerHeight, 16, 16);
        }
        renderTexture(graphics, "menu_background", !panoramaBackground, 0, headerHeight, screen.width, screen.height - headerHeight, 0, 0, 32, 32);
        graphics.flush();
    }

    public static void renderTexture(GuiGraphics graphics, String texture, int x, int y, int width, int height,
                                     float u, float v, int textureWidth, int textureHeight) {
        Minecraft client = Minecraft.getInstance();
        renderTexture(graphics, texture, !usesPanoramaBackground(client, client.screen),
            x, y, width, height, u, v, textureWidth, textureHeight);
    }

    private static void renderTexture(GuiGraphics graphics, String texture, boolean inWorld, int x, int y, int width, int height,
                                      float u, float v, int textureWidth, int textureHeight) {
        String prefix = inWorld ? "inworld_" : "";
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        graphics.blit(new ResourceLocation("immersivepanoramas", "textures/gui/" + prefix + texture + ".png"),
            x, y, u, v, width, height, textureWidth, textureHeight);
        RenderSystem.disableBlend();
    }

    private static void renderBlur(Minecraft client, float partialTick) {
        if (blurFailed) {
            return;
        }
        var target = client.getMainRenderTarget();
        try {
            if (blur == null) {
                blur = new PostChain(client.getTextureManager(), client.getResourceManager(), target,
                    new ResourceLocation("shaders/post/immersivepanoramas_menu_blur.json"));
                blurWidth = blurHeight = 0;
            }
            if (blurWidth != target.width || blurHeight != target.height) {
                blur.resize(target.width, target.height);
                blurWidth = target.width;
                blurHeight = target.height;
            }
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            target.setFilterMode(GL11C.GL_LINEAR);
            blur.getTempTarget("swap").setFilterMode(GL11C.GL_LINEAR);
            RenderSystem.disableBlend();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            // keep the blur quad out of the depth buffer so widgets can draw over it
            RenderSystem.disableDepthTest();
            blur.process(partialTick);
        } catch (Exception e) {
            closeBlur();
            blurFailed = true;
            ModLogger.error("Failed to render menu blur", e);
        } finally {
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            target.setFilterMode(GL11C.GL_NEAREST);
            target.bindWrite(false);
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    public static void closeBlur() {
        if (blur != null) {
            blur.close();
            blur = null;
        }
        blurFailed = false;
    }
}
