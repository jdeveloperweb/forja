package dev.forja.spec;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Tells which language a message is written in, from its common words. It only has to be good
 * enough to tell a small model "the user writes in Portuguese": a rule that names the language
 * works far better on a 7B model than "answer in the user's language", above all when the
 * instructions are in English.
 */
public final class Languages {

	private static final Map<String, Set<String>> WORDS = new LinkedHashMap<>();

	static {
		WORDS.put("Brazilian Portuguese", Set.of("nao", "voce", "voces", "um", "uma", "uns", "umas", "em", "no", "na", "nos",
				"nas", "do", "da", "dos", "das", "ao", "aos", "com", "para", "pra", "pelo", "pela", "isso", "isto", "esse",
				"essa", "este", "esta", "meu", "minha", "seu", "sua", "eu", "ele", "ela", "eles", "elas", "tem", "ter", "faz",
				"faca", "fazer", "escreve", "escreva", "crie", "cria", "mostra", "mostre", "qual", "quais", "quanto", "quantos",
				"quantas", "onde", "quando", "porque", "por", "que", "como", "sim", "tambem", "mais", "muito", "obrigado",
				"ola", "oi", "bom", "dia", "hoje", "agora", "codigo", "funcao", "lista", "preciso", "quero", "pode", "consegue",
				"ajuda", "me", "e", "o", "os", "as", "de", "se", "ja", "so", "entao", "assim", "valida", "calcula", "converte"));
		WORDS.put("Spanish", Set.of("el", "la", "los", "las", "un", "una", "en", "con", "para", "por", "que", "como", "es",
				"esta", "este", "eso", "esto", "mi", "tu", "su", "yo", "usted", "hola", "gracias", "escribe", "escriba", "haz",
				"hacer", "cual", "cuanto", "cuantos", "donde", "cuando", "porque", "si", "tambien", "mas", "muy", "hoy", "ahora",
				"codigo", "funcion", "necesito", "quiero", "puedes", "ayuda", "me", "y", "de", "del", "al", "se", "ya", "solo"));
		WORDS.put("English", Set.of("the", "a", "an", "is", "are", "was", "be", "what", "how", "why", "where", "when", "which",
				"write", "make", "create", "show", "give", "tell", "please", "can", "could", "would", "you", "your", "i", "my",
				"me", "to", "of", "and", "in", "on", "for", "with", "this", "that", "it", "do", "does", "today", "now", "code",
				"function", "need", "want", "help", "hello", "thanks", "much", "many", "from", "about", "list"));
	}

	private Languages() {
	}

	/** The language of the text, by the name a model understands; null when it cannot tell. */
	public static String detect(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		String lower = text.toLowerCase(Locale.ROOT);
		// letters only Portuguese or Spanish use settle it on their own
		boolean pt = lower.matches("(?s).*[ãõç].*") || lower.matches("(?s).*\\b(você|não|está|é)\\b.*");
		boolean es = lower.matches("(?s).*[ñ¿¡].*");
		String plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
		String[] words = plain.split("[^a-z]+");
		String best = null;
		int bestScore = 0;
		boolean tie = false;
		for (var entry : WORDS.entrySet()) {
			int score = 0;
			for (String w : words) {
				if (!w.isEmpty() && entry.getValue().contains(w)) {
					score++;
				}
			}
			if (entry.getKey().startsWith("Brazilian") && pt) {
				score += 3;
			}
			if (entry.getKey().equals("Spanish") && es) {
				score += 3;
			}
			if (score > bestScore) {
				best = entry.getKey();
				bestScore = score;
				tie = false;
			}
			else if (score == bestScore && score > 0) {
				tie = true;
			}
		}
		return bestScore == 0 || tie ? null : best;
	}

}
