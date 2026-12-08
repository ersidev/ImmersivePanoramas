package xyz.ersi.immersivepanoramas.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;

public class CustomCubeMapTexture implements TextureHandle, AutoCloseable {
    // maps captured face indices (0..5: front, right, back, left, up, down) to MC cubemap array layers
    private static final int[] FACE_TO_LAYER = {4, 0, 5, 1, 3, 2};

    private final Identifier id;
    private final GpuSampler sampler;
    private GpuTexture texture;
    private GpuTextureView textureView;

    public CustomCubeMapTexture(Identifier id) {
        this.id = id;
        this.sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
    }

    @Override
    public GpuTextureView textureView() {
        return this.textureView;
    }

    @Override
    public GpuSampler sampler() {
        return this.sampler;
    }

    static int faceToLayer(int face) {
        return FACE_TO_LAYER[face];
    }

    public boolean isLoaded() {
        return this.textureView != null;
    }

    boolean uploadPackedFaces(ByteBuffer packedPixels, int faceSize) {
        GpuDevice device = RenderSystem.getDevice();
        int maxTextureSize = device.getDeviceInfo().limits().maxTextureSize();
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
                GpuBufferSlice staging = encoder.transientMemory().uploadStaging(faceSlice, 1L, 16);
                encoder.copyBufferToTexture(staging, 0, 0, faceSize, faceSize, newTexture, 0, 0, faceSize, faceSize, 0, FACE_TO_LAYER[i]);
            }
            encoder.submit();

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

    static GpuTexture createCubemapTexture(GpuDevice device, Identifier id, int faceSize) {
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_CUBEMAP_COMPATIBLE;
        return device.createTexture(id::toString, usage, GpuFormat.RGBA8_UNORM, faceSize, faceSize, FACE_TO_LAYER.length, 1);
    }

    void adoptTexture(GpuTexture newTexture, GpuTextureView newView) {
        this.releaseTextures();
        this.texture = newTexture;
        this.textureView = newView;
    }

    private void releaseTextures() {
        if (this.textureView != null) {
            this.textureView.close();
            this.textureView = null;
        }
        if (this.texture != null) {
            this.texture.close();
            this.texture = null;
        }
    }

    @Override
    public void close() {
        this.releaseTextures();
    }
}
