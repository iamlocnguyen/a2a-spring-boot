package dev.a2a.agent.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class VectorCodecTest {

    @Test
    void encodeDecodeRoundTripAndCosineSimilarity() {
        float[] a = {1.0f, 0.0f, -0.5f, 0.25f};
        byte[] bytes = VectorCodec.encode(a);
        float[] decoded = VectorCodec.decode(bytes, 4);

        assertThat(decoded).containsExactly(a);
        assertThat(VectorCodec.cosine(a, decoded)).isCloseTo(1.0, within(1e-6));

        float[] ortho = {0.0f, 1.0f, 0.0f, 0.0f};
        assertThat(VectorCodec.cosine(a, ortho)).isCloseTo(0.0, within(1e-6));
    }

    @Test
    void rejectsNonFiniteValuesAndCorruptedDimensions() {
        assertThatThrownBy(() -> VectorCodec.encode(new float[]{}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VectorCodec.encode(new float[]{1.0f, Float.NaN}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VectorCodec.encode(new float[]{Float.POSITIVE_INFINITY}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VectorCodec.decode(new byte[]{1, 2, 3}, 1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void normalizeTextHandlesVietnameseDiacriticsAndHashDeterminism() {
        String h1 = VectorCodec.sha256Hex("  Tôi   thích   Đà Nẵng  ");
        String h2 = VectorCodec.sha256Hex("tôi thích đà nẵng");
        assertThat(h1).isEqualTo(h2);
        assertThat(VectorCodec.normalizeText("Đường phố Hà Nội")).isEqualTo("duong pho ha noi");
    }
}
