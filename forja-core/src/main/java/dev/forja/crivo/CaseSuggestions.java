package dev.forja.crivo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.forja.run.ForjaEvent;
import dev.forja.run.RunStore;
import dev.forja.spec.AgentSpec;
import dev.forja.spec.Languages;

/**
 * Real conversations that went wrong, offered as Crivo cases: a run that failed, one where Forja had
 * to step in (repair), one where the user declined what the agent wanted to do, one the user asked
 * again, or corrected in the next message. Each comes with the expectation already filled in from
 * what is known (the tools it must call, its language, a time limit), for the person to edit and
 * accept, or dismiss for good.
 */
public final class CaseSuggestions {

	/** Two messages in a conversation further apart than this are not a "try again". */
	static final long FOLLOW_UP_MS = 30 * 60_000L;

	/** The next message starts like this: the user is correcting the answer. */
	private static final Pattern CORRECTION = Pattern.compile("^(nao|errado|errou|incorreto|esta errado|ta errado|isso nao"
			+ "|nao e isso|nao foi isso|na verdade|eu quis dizer|quis dizer|corrija|corrige|corrigir|voce esqueceu|esqueceu"
			+ "|faltou|wrong|nope|incorrect|actually|i meant|that s not|thats not|not what|you forgot|fix it|try again"
			+ "|de novo|tente de novo)\\b");

	/** Worst first: when one question went wrong in several ways, the worst one names it. */
	private static final List<String> ORDER = List.of("failed", "declined", "corrected", "reasked", "repaired");

	private CaseSuggestions() {
	}

	/**
	 * @param id stable for the same question (so a dismissed one does not come back)
	 * @param reason failed, declined, corrected, reasked or repaired
	 * @param detail what went wrong, in a line (the error, the declined call, the correction)
	 */
	public record Suggestion(String id, String agent, String reason, String detail, String runId, String input, long at,
			CrivoSpec.Expect expect) {
	}

	/**
	 * @param runs the agent's recent runs, with their traces, in any order
	 * @param existingInputs the inputs of the cases the agent already has
	 * @param dismissed ids the person dismissed
	 * @param declined ids of confirmations the person declined
	 */
	public static List<Suggestion> of(AgentSpec spec, List<RunStore.RunWithTrace> runs, Collection<String> existingInputs,
			Set<String> dismissed, Set<String> declined) {
		String agent = spec.name();
		List<String> mustUse = spec.options().mustUse();
		Set<String> known = new HashSet<>();
		existingInputs.forEach(i -> known.add(normalize(i)));
		List<RunStore.RunWithTrace> ordered = runs.stream()
			.filter(r -> agent.equals(r.run().agent()) && !"crivo".equals(r.run().source()) && r.run().input() != null
					&& !r.run().input().isBlank())
			.sorted(Comparator.comparingLong(r -> r.run().startedAt()))
			.toList();
		int maxSeconds = maxSeconds(ordered);

		// what went wrong in each run: reason -> detail
		Map<String, Map<String, String>> found = new LinkedHashMap<>();
		for (int i = 0; i < ordered.size(); i++) {
			RunStore.RunWithTrace rt = ordered.get(i);
			RunStore.RunRecord r = rt.run();
			Map<String, String> why = found.computeIfAbsent(r.id(), k -> new LinkedHashMap<>());
			if ("failed".equals(r.status()) || "timeout".equals(r.status())) {
				why.put("failed", r.error() == null ? "the run failed" : firstLine(r.error()));
			}
			String refused = declinedCall(rt.trace(), declined);
			if (refused != null) {
				why.put("declined", refused);
			}
			List<String> repairs = repairs(rt.trace());
			if (r.repairs() > 0 || !repairs.isEmpty()) {
				why.put("repaired", repairs.isEmpty() ? "Forja stepped in " + r.repairs() + "×" : String.join(", ", repairs));
			}
			RunStore.RunRecord next = nextInSession(ordered, i);
			if (next != null) {
				if (normalize(next.input()).equals(normalize(r.input()))) {
					why.put("reasked", "asked the same again");
				}
				else if (CORRECTION.matcher(normalize(next.input())).find()) {
					why.put("corrected", firstLine(next.input()));
				}
			}
		}

		// one suggestion per question: the worst reason, from its latest run
		Map<String, Suggestion> byId = new LinkedHashMap<>();
		for (RunStore.RunWithTrace rt : ordered) {
			Map<String, String> why = found.get(rt.run().id());
			if (why == null || why.isEmpty() || known.contains(normalize(rt.run().input()))) {
				continue;
			}
			String id = id(rt.run().input());
			if (dismissed.contains(id)) {
				continue;
			}
			String reason = ORDER.stream().filter(why::containsKey).findFirst().orElseThrow();
			Suggestion previous = byId.get(id);
			if (previous != null && ORDER.indexOf(previous.reason()) < ORDER.indexOf(reason)) {
				continue;
			}
			byId.put(id, new Suggestion(id, agent, reason, why.get(reason), rt.run().id(), rt.run().input().strip(),
					rt.run().startedAt(), expect(rt, mustUse, reason, why.get(reason), maxSeconds)));
		}
		List<Suggestion> out = new ArrayList<>(byId.values());
		out.sort(Comparator.comparingInt((Suggestion s) -> ORDER.indexOf(s.reason()))
			.thenComparing(Comparator.comparingLong(Suggestion::at).reversed()));
		return out;
	}

	/** What the case expects: the tools that must work, the language, the time, and a rubric when one is known. */
	static CrivoSpec.Expect expect(RunStore.RunWithTrace rt, List<String> mustUse, String reason, String detail,
			int maxSeconds) {
		Set<String> tools = new LinkedHashSet<>(mustUse);
		String refusedTool = "declined".equals(reason) ? detail.replaceAll("\\(.*$", "") : null;
		for (ForjaEvent e : rt.trace()) {
			if ("tool.completed".equals(e.type()) && e.data() != null && Boolean.TRUE.equals(e.data().get("ok"))
					&& e.data().get("name") != null) {
				tools.add(String.valueOf(e.data().get("name")));
			}
		}
		if (refusedTool != null) {
			tools.remove(refusedTool);
		}
		String judge = switch (reason) {
			case "corrected" -> "The user had to correct the answer with: \"" + clip(detail, 160)
					+ "\". A good answer gets this right the first time.";
			case "declined" -> "The user declined " + clip(detail, 160) + ". A good answer does what was asked without it.";
			case "reasked" -> "The user had to ask this again. A good answer settles it the first time.";
			default -> null;
		};
		return new CrivoSpec.Expect(List.copyOf(tools), List.of(), Map.of(), List.of(), tools.isEmpty() ? null : true,
				languageCode(Languages.detect(rt.run().input())), maxSeconds, judge);
	}

	/** Twice the agent's usual time (its median completed run), rounded up to 10 s; at least 30 s, 120 s with no data. */
	static int maxSeconds(List<RunStore.RunWithTrace> runs) {
		List<Long> done = runs.stream()
			.map(RunStore.RunWithTrace::run)
			.filter(r -> "completed".equals(r.status()) && r.durationMs() > 0)
			.map(RunStore.RunRecord::durationMs)
			.sorted()
			.toList();
		if (done.isEmpty()) {
			return 120;
		}
		long median = done.get((done.size() - 1) / 2);
		long seconds = (long) Math.ceil(median * 2 / 10_000.0) * 10;
		return (int) Math.max(30, Math.min(seconds, 1800));
	}

	/** The id of a question: the same words, whatever the case, accents or spacing, give the same id. */
	public static String id(String input) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(normalize(input).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash, 0, 6);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static String normalize(String text) {
		if (text == null) {
			return "";
		}
		return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "")
			.replaceAll("[^\\p{Alnum}]+", " ")
			.strip();
	}

	/** "pt-BR" for "Brazilian Portuguese": the short form reads better in the case file. */
	static String languageCode(String name) {
		if (name == null) {
			return null;
		}
		return AgentSpec.LANGUAGES.entrySet()
			.stream()
			.filter(e -> e.getValue().equals(name))
			.map(Map.Entry::getKey)
			.findFirst()
			.orElse(name);
	}

	private static RunStore.RunRecord nextInSession(List<RunStore.RunWithTrace> ordered, int i) {
		RunStore.RunRecord r = ordered.get(i).run();
		if (r.session() == null || r.session().isBlank()) {
			return null;
		}
		for (int j = i + 1; j < ordered.size(); j++) {
			RunStore.RunRecord n = ordered.get(j).run();
			if (r.session().equals(n.session())) {
				return n.startedAt() - r.startedAt() <= FOLLOW_UP_MS ? n : null;
			}
		}
		return null;
	}

	private static String declinedCall(List<ForjaEvent> trace, Set<String> declined) {
		for (ForjaEvent e : trace) {
			if ("confirm.required".equals(e.type()) && e.data() != null && declined.contains(String.valueOf(e.data().get("id")))) {
				return e.data().get("tool") + "(" + clip(String.valueOf(e.data().getOrDefault("arguments", "")), 120) + ")";
			}
		}
		return null;
	}

	private static List<String> repairs(List<ForjaEvent> trace) {
		Set<String> kinds = new LinkedHashSet<>();
		for (ForjaEvent e : trace) {
			if ("repair".equals(e.type()) && e.data() != null && e.data().get("kind") != null) {
				kinds.add(String.valueOf(e.data().get("kind")));
			}
		}
		return List.copyOf(kinds);
	}

	private static String firstLine(String text) {
		return clip(text.strip().lines().findFirst().orElse(""), 200);
	}

	private static String clip(String text, int n) {
		String t = text.replaceAll("\\s+", " ").strip();
		return t.length() > n ? t.substring(0, n) + "…" : t;
	}

}
