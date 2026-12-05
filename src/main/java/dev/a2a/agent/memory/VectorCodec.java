package dev.a2a.agent.memory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Codec and math helpers for little-endian float32 embeddings, cosine similarity,
 * and SHA-256 normalization hashes.
 */
public final class VectorCodec {

    private VectorCodec() {
    }

    public static byte[] encode(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("Embedding vector must not be empty.");
        }
        ByteBuffer buf = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            if (!Float.isFinite(v)) {
                throw new IllegalArgumentException("Embedding vector contains non-finite values.");
            }
            buf.putFloat(v);
        }
        return buf.array();
    }

    public static float[] decode(byte[] bytes, int dimensions) {
        if (dimensions <= 0 || bytes == null || bytes.length != dimensions * Float.BYTES) {
            throw new IllegalStateException("Corrupted embedding byte length for dimensions=" + dimensions);
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            float v = buf.getFloat();
            if (!Float.isFinite(v)) {
                throw new IllegalStateException("Decoded embedding contains non-finite values.");
            }
            vector[i] = v;
        }
        return vector;
    }

    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            if (!Float.isFinite(a[i]) || !Float.isFinite(b[i])) {
                return 0.0;
            }
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        double score = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        return Double.isFinite(score) ? score : 0.0;
    }

    public static float[] l2Normalize(float[] vector) {
        if (vector == null || vector.length == 0) {
            return vector;
        }
        double sumSq = 0.0;
        for (float v : vector) {
            if (!Float.isFinite(v)) {
                throw new IllegalArgumentException("Embedding vector contains non-finite values.");
            }
            sumSq += (double) v * v;
        }
        if (sumSq == 0.0) {
            return vector.clone();
        }
        double invNorm = 1.0 / Math.sqrt(sumSq);
        float[] normalized = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            normalized[i] = (float) (vector[i] * invNorm);
        }
        return normalized;
    }

    public static String normalizeText(String raw) {
        if (raw == null) {
            return "";
        }
        String collapsed = raw.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String nfd = Normalizer.normalize(collapsed, Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    public static String sha256Hex(String rawContent) {
        String normalized = normalizeText(rawContent);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
