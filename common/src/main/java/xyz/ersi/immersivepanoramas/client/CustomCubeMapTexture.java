package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

public class CustomCubeMapTexture implements AutoCloseable {
    private static final int FACE_COUNT = 6;

    private final ResourceLocation id;
    private final TextureManager textureManager;
    private boolean loaded;

    public CustomCubeMapTexture(ResourceLocation id, TextureManager textureManager) {
        this.id = id;
        this.textureManager = textureManager;
    }

    public boolean isLoaded() {
        return this.loaded;
    }

    boolean uploadPackedFaces(ByteBuffer packedPixels, int faceSize) {
        int maxTextureSize = RenderSystem.maxSupportedTextureSize();
        if (faceSize <= 0 || faceSize > maxTextureSize) {
            ModLogger.error("Saved panorama face size {} exceeds max texture size {}", faceSize, maxTextureSize);
            return false;
        }

        FaceTexture[] textures = null;
        try {
            textures = allocateFaceTextures(faceSize);
            int faceBytes = faceSize * faceSize * Integer.BYTES;
            for (int i = 0; i < FACE_COUNT; i++) {
                textures[i].upload(packedPixels.slice(i * faceBytes, faceBytes), faceSize);
            }
            adoptFaces(textures);
            textures = null;
            return true;
        } catch (Exception e) {
            ModLogger.error("Failed to upload decoded panorama to GPU", e);
            return false;
        } finally {
            releaseAll(textures);
        }
    }

    static FaceTexture[] allocateFaceTextures(int faceSize) {
        FaceTexture[] textures = new FaceTexture[FACE_COUNT];
        boolean completed = false;
        try {
            for (int i = 0; i < FACE_COUNT; i++) {
                textures[i] = new FaceTexture();
                textures[i].prepare(faceSize);
            }
            completed = true;
            return textures;
        } finally {
            if (!completed) {
                releaseAll(textures);
            }
        }
    }

    static void blitFaceFromTarget(int drawFbo, RenderTarget source, FaceTexture destination, int faceSize) {
        if (drawFbo == 0 || source == null || destination == null) {
            return;
        }
        int prevReadFbo = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer prevClearColor = stack.mallocFloat(4);
            GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, prevClearColor);

            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, source.frameBufferId);
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, destination.getId(), 0);
            // flip vertically on GPU (bottom-up FBO -> top-down 2D texture)
            GL30C.glBlitFramebuffer(0, faceSize, faceSize, 0, 0, 0, faceSize, faceSize, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
            // shader packs can leave the world render target transparent
            GL11C.glColorMask(false, false, false, true);
            GL11C.glClearColor(0.0F, 0.0F, 0.0F, 1.0F);
            GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT);
            GL11C.glColorMask(true, true, true, true);
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);

            GL11C.glClearColor(prevClearColor.get(0), prevClearColor.get(1), prevClearColor.get(2), prevClearColor.get(3));
        } finally {
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, prevReadFbo);
        }
    }

    static void releaseAll(FaceTexture[] textures) {
        if (textures != null) {
            for (FaceTexture texture : textures) {
                if (texture != null) {
                    texture.releaseId();
                }
            }
        }
    }

    void adoptFaces(FaceTexture[] textures) {
        for (int i = 0; i < FACE_COUNT; i++) {
            this.textureManager.register(faceId(i), textures[i]);
            textures[i] = null;
        }
        this.loaded = true;
    }

    private ResourceLocation faceId(int index) {
        return this.id.withSuffix("_" + index + ".png");
    }

    @Override
    public void close() {
        for (int i = 0; i < FACE_COUNT; i++) {
            this.textureManager.release(faceId(i));
        }
        this.loaded = false;
    }

    static class FaceTexture extends AbstractTexture {
        private void prepare(int faceSize) {
            TextureUtil.prepareImage(getId(), faceSize, faceSize);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        }

        private void upload(ByteBuffer pixels, int faceSize) {
            this.bind();
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, faceSize, faceSize, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
        }

        @Override
        public void load(ResourceManager resourceManager) {}
    }
}
