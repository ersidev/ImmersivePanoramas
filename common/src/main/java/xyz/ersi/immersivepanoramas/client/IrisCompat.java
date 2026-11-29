package xyz.ersi.immersivepanoramas.client;

import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IrisCompat {
    private static final String CAPTURE_UNIFORM = "immersivePanoramasCapturing";
    private static final Pattern PHOTON_VIGNETTE_FUNCTION = Pattern.compile("(?m)^[ \\t]*float vignette\\(vec2 uv\\)");
    private static final Pattern PHOTON_VIGNETTE_APPLICATION = Pattern.compile("(?m)^(?![ \\t]*//)(.*?)(scene_color \\*= vignette\\(uv\\);)");
    private static final BooleanSupplier SHADER_PACK_IN_USE = resolveShaderPackQuery();

    private IrisCompat() {}

    private static Class<?> irisClass(String name) throws ClassNotFoundException {
        try {
            return Class.forName("net.irisshaders.iris." + name);
        } catch (ClassNotFoundException e) {
            return Class.forName("net.coderbot.iris." + name);
        }
    }

    static boolean isShaderPackInUse() {
        return SHADER_PACK_IN_USE.getAsBoolean();
    }

    private static BooleanSupplier resolveShaderPackQuery() {
        try {
            Class<?> irisApi = irisClass("api.v0.IrisApi");
            Object instance = irisApi.getMethod("getInstance").invoke(null);
            Method isShaderPackInUse = irisApi.getMethod("isShaderPackInUse");
            return () -> {
                try {
                    return (boolean) isShaderPackInUse.invoke(instance);
                } catch (ReflectiveOperationException | LinkageError e) {
                    ModLogger.warn("Could not query Iris shader pack state", e);
                    return false;
                }
            };
        } catch (ClassNotFoundException e) {
            return () -> false;
        } catch (ReflectiveOperationException | LinkageError e) {
            ModLogger.warn("Could not query Iris shader pack state", e);
            return () -> false;
        }
    }

    public static void registerCaptureUniform(Object uniformHolder) {
        try {
            Class<?> holderType = irisClass("gl.uniform.UniformHolder");
            Class<?> frequencyType = irisClass("gl.uniform.UniformUpdateFrequency");
            Method uniform1b = holderType.getMethod("uniform1b", frequencyType, String.class, BooleanSupplier.class);
            uniform1b.invoke(uniformHolder, frequencyType.getField("PER_FRAME").get(null), CAPTURE_UNIFORM,
                (BooleanSupplier) PanoramaCapture::isCapturing);
        } catch (ReflectiveOperationException | LinkageError e) {
            ModLogger.warn("Could not register the Iris panorama capture uniform", e);
        }
    }

    public static String patchPhotonVignette(String source) {
        if (source == null || source.contains(CAPTURE_UNIFORM)) {
            return source;
        }
        Matcher func = PHOTON_VIGNETTE_FUNCTION.matcher(source);
        if (!func.find() || !PHOTON_VIGNETTE_APPLICATION.matcher(source).find()) {
            return source;
        }
        String withUniform = new StringBuilder(source)
            .insert(func.start(), "uniform bool " + CAPTURE_UNIFORM + ";\n")
            .toString();
        return PHOTON_VIGNETTE_APPLICATION.matcher(withUniform)
            .replaceAll("$1{ if (!" + CAPTURE_UNIFORM + ") $2 }");
    }
}
