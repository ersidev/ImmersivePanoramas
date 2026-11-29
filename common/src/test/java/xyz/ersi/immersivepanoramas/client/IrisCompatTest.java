package xyz.ersi.immersivepanoramas.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrisCompatTest {

    @Test
    void patchesStandardPhotonVignetteOnce() {
        String source = """
            float vignette(vec2 uv) {
                return 0.5;
            }
            void main() {
                vec3 scene_color = vec3(1.0);
                scene_color *= vignette(uv);
            }
            """;

        String patched = IrisCompat.patchPhotonVignette(source);
        assertTrue(patched.contains("uniform bool immersivePanoramasCapturing;\nfloat vignette(vec2 uv)"));
        assertTrue(patched.contains("{ if (!immersivePanoramasCapturing) scene_color *= vignette(uv); }"));
        // idempotent on second call
        assertEquals(patched, IrisCompat.patchPhotonVignette(patched));
    }

    @Test
    void forwardDeclarationAndDefinitionDeclaresUniformOnlyOnce() {
        String source = """
            float vignette(vec2 uv);
            void main() {
                scene_color *= vignette(uv);
            }
            float vignette(vec2 uv) {
                return 1.0;
            }
            """;

        String patched = IrisCompat.patchPhotonVignette(source);
        int first = patched.indexOf("uniform bool immersivePanoramasCapturing;");
        int second = patched.indexOf("uniform bool immersivePanoramasCapturing;", first + 1);
        assertTrue(first >= 0);
        assertEquals(-1, second);
    }

    @Test
    void handlesUnbracedIfElseWithoutDanglingElse() {
        String source = """
            float vignette(vec2 uv) { return 1.0; }
            void main() {
                if (applyVignette)
                    scene_color *= vignette(uv);
                else
                    scene_color *= 1.0;
            }
            """;

        String patched = IrisCompat.patchPhotonVignette(source);
        assertTrue(patched.contains("{ if (!immersivePanoramasCapturing) scene_color *= vignette(uv); }"));
    }

    @Test
    void ignoresCommentedOutVignetteCallsAndUnrelatedShaders() {
        String commented = """
            // float vignette(vec2 uv)
            void main() {
                // scene_color *= vignette(uv);
            }
            """;
        assertEquals(commented, IrisCompat.patchPhotonVignette(commented));

        String onlyCommentedCall = """
            float vignette(vec2 uv) { return 1.0; }
            void main() {
                // scene_color *= vignette(uv);
            }
            """;
        String patchedOnlyComment = IrisCompat.patchPhotonVignette(onlyCommentedCall);
        assertEquals(onlyCommentedCall, patchedOnlyComment);
        assertFalse(patchedOnlyComment.contains("immersivePanoramasCapturing"));

        String unrelated = "void main() { gl_FragColor = vec4(1.0); }";
        assertEquals(unrelated, IrisCompat.patchPhotonVignette(unrelated));
    }
}
