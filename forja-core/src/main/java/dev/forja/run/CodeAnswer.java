package dev.forja.run;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns an answer into code alone, for agents with {@code options.answer: code}: the fenced
 * blocks are kept and the words around them go, and so does the closing
 * {@code return [{ case, got, expected }]} that only served to prove the code in runCode.
 */
public final class CodeAnswer {

	private static final Pattern FENCE = Pattern.compile("```([\\w+#.-]*)[^\\n]*\\n(.*?)(?:```|\\z)", Pattern.DOTALL);

	/** A last statement that returns the list of checks. */
	private static final Pattern CHECKS = Pattern.compile("\\n?[ \\t]*return\\s*\\[(?:(?!\\breturn\\b).)*\\bexpected\\b(?:(?!\\breturn\\b).)*\\]\\s*;?\\s*\\z", Pattern.DOTALL);

	private CodeAnswer() {
	}

	/**
	 * The code in an answer, as one fenced block (several blocks are kept one after the other).
	 * An answer with no fence is taken as code when it has no prose line; otherwise it is left
	 * as it is, so nothing is lost.
	 */
	public static String of(String answer) {
		if (answer == null || answer.isBlank()) {
			return answer;
		}
		Matcher m = FENCE.matcher(answer);
		List<String> blocks = new ArrayList<>();
		String lang = "";
		while (m.find()) {
			String code = withoutChecks(m.group(2).stripTrailing());
			if (!code.isBlank()) {
				blocks.add(code);
				if (lang.isEmpty()) {
					lang = m.group(1);
				}
			}
		}
		if (blocks.isEmpty()) {
			// code sent without a fence still goes out as code; prose is left as it is
			String bare = withoutChecks(answer.strip());
			return !bare.isBlank() && bare.lines().filter(l -> !l.isBlank()).allMatch(CodeAnswer::codeLike)
					? "```\n" + bare + "\n```" : answer.strip();
		}
		return "```" + lang + "\n" + String.join("\n\n", blocks) + "\n```";
	}

	/**
	 * The code written in an answer, checks included, ready to run: its fenced blocks one after
	 * the other, or the whole answer when it is bare code. Null when the answer holds no code.
	 */
	public static String code(String answer) {
		if (answer == null || answer.isBlank()) {
			return null;
		}
		Matcher m = FENCE.matcher(answer);
		List<String> blocks = new ArrayList<>();
		while (m.find()) {
			if (!m.group(2).isBlank()) {
				blocks.add(m.group(2).stripTrailing());
			}
		}
		if (!blocks.isEmpty()) {
			return String.join("\n\n", blocks);
		}
		String bare = answer.strip();
		return bare.lines().filter(l -> !l.isBlank()).allMatch(CodeAnswer::codeLike) ? bare : null;
	}

	private static final Pattern CODE_LINE = Pattern.compile(
			"[;{}]\\s*$|^\\s*(//|/\\*|\\*|#|import |export |const |let |var |function |class |interface |type |return|if ?\\(|for ?\\(|while ?\\(|public |private |def |print\\(|console\\.)|^\\s*[)\\]}]");

	/** A line that reads as code, not as a sentence. */
	static boolean codeLike(String line) {
		return CODE_LINE.matcher(line).find();
	}

	/** The code without the {@code return [{ case, got, expected }]} at its end. */
	static String withoutChecks(String code) {
		return CHECKS.matcher(code).replaceFirst("").stripTrailing();
	}

}
