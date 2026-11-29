package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;

import java.nio.ByteBuffer;

public class CustomCubeMapTexture extends AbstractTexture {
    // maps captured face indices (0..5: front, right, back, left, up, down) to MC cubemap array layers
    private static final int[] FACE_TO_LAYER = {4, 0, 5, 1, 3, 2};

    private final Identifier id;

    public CustomCubeMapTexture(Identifier id) {
        this.id = id;
        this.sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
    }

    static int faceToLayer(int face) {
        return FACE_TO_LAYER[face];
    }

    public boolean isLoaded() {
        return this.textureView != null;
    }

    boolean uploadPackedFaces(ByteBuffer packedPixels, int faceSize) {
        GpuDevice device = RenderSystem.getDevice();
        int maxTextureSize = device.getMaxTextureSize();
        if (faceSize <= 0 || faceSize > maxTextureSize) {
            ModLogger.error("Saved panorama face size {} exceeds max texture size {}", faceSize, maxTextureSize);
            return false;
        }

        GpuTexture newTexture = null;
        GpuTextureView newView = null;
        try {
            newTexture = createCubemapTexture(device, this.id, faceSize);
            newView = device.createTextureView(newTexture);
            CommandEncoder encoder = device.createCommandEncoder();
            int faceBytes = faceSize * faceSize * Integer.BYTES;

            for (int i = 0; i < FACE_TO_LAYER.length; i++) {
                ByteBuffer faceSlice = packedPixels.slice(i * faceBytes, faceBytes);
                encoder.writeToTexture(newTexture, faceSlice, NativeImage.Format.RGBA, 0, FACE_TO_LAYER[i], 0, 0, faceSize, faceSize);
            }

            adoptTexture(newTexture, newView);
            newTexture = null;
            newView = null;
            return true;
        } catch (Exception e) {
            if (newView != null) {
                newView.close();
            }
            if (newTexture != null) {
                newTexture.close();
            }
            ModLogger.error("Failed to upload decoded panorama to GPU", e);
            return false;
        }
    }

    static void copyFaceOnGpu(int readFbo, GpuTexture colorTexture, GpuTexture cubemapTexture, int layer, int faceSize) {
        if (readFbo == 0 || !(colorTexture instanceof GlTexture glColor) || !(cubemapTexture instanceof GlTexture glCubemap)) {
            return;
        }
        int prevReadFbo = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int prevCubeMap = GL11C.glGetInteger(GL13C.GL_TEXTURE_BINDING_CUBE_MAP);
        try {
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, glColor.glId(), 0);
            GL11C.glBindTexture(GL13C.GL_TEXTURE_CUBE_MAP, glCubemap.glId());
            GL11C.glCopyTexSubImage2D(GL13C.GL_TEXTURE_CUBE_MAP_POSITIVE_X + layer, 0, 0, 0, 0, 0, faceSize, faceSize);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
        } finally {
            GL11C.glBindTexture(GL13C.GL_TEXTURE_CUBE_MAP, prevCubeMap);
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, prevReadFbo);
        }
    }

    static GpuTexture createCubemapTexture(GpuDevice device, Identifier id, int faceSize) {
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_CUBEMAP_COMPATIBLE;
        return device.createTexture(id::toString, usage, TextureFormat.RGBA8, faceSize, faceSize, FACE_TO_LAYER.length, 1);
    }

    void adoptTexture(GpuTexture newTexture, GpuTextureView newView) {
        super.close();
        this.texture = newTexture;
        this.textureView = newView;
    }
}
