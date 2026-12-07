package dev.forja.memory;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Small helpers to store embeddings as text and to rank by similarity. Brute force is
 * fine for the few thousand items a personal agent keeps.
 */
public final class Vectors {

	private Vectors() {
	}

	public static String encode(float[] vector) {
		if (vector == null) {
			return null;
		}
		StringBuilder out = new StringBuilder(vector.length * 8);
		for (int i = 0; i < vector.length; i++) {
			if (i > 0) {
				out.append(',');
			}
			out.append(vector[i]);
		}
		return out.toString();
	}

	public static float[] decode(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		String[] parts = text.split(",");
		float[] vector = new float[parts.length];
		for (int i = 0; i < parts.length; i++) {
			vector[i] = Float.parseFloat(parts[i]);
		}
		return vector;
	}

	public static double cosine(float[] a, float[] b) {
		if (a == null || b == null || a.length != b.length) {
			return 0;
		}
		double dot = 0, na = 0, nb = 0;
		for (int i = 0; i < a.length; i++) {
			dot += a[i] * b[i];
			na += a[i] * a[i];
			nb += b[i] * b[i];
		}
		return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
	}

	/** Word overlap, the fallback when no embedding model is configured. */
	public static double keywords(String query, String text) {
		Set<String> q = words(query);
		if (q.isEmpty()) {
			return 0;
		}
		Set<String> t = words(text);
		long hits = q.stream().filter(t::contains).count();
		return (double) hits / q.size();
	}

	private static Set<String> words(String text) {
		return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
			.filter(w -> w.length() > 2)
			.collect(Collectors.toSet());
	}

}
