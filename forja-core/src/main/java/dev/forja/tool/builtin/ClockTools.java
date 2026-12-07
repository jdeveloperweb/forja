package dev.forja.tool.builtin;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Small models are bad at dates. These tools do the calendar math for them.
 */
public class ClockTools {

	private final ZoneId zone;

	public ClockTools(ZoneId zone) {
		this.zone = zone;
	}

	@Tool(description = "Current date, time, weekday and timezone")
	public String now() {
		ZonedDateTime now = ZonedDateTime.now(this.zone);
		return "%s, %s %s (%s)".formatted(now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH),
				now.toLocalDate(), now.toLocalTime().withNano(0), this.zone);
	}

	@Tool(description = "Resolve a relative day like 'today', 'tomorrow', 'in 3 days' or 'next friday' to an ISO date (yyyy-MM-dd)")
	public String resolveDate(@ToolParam(description = "the relative day, in English") String when) {
		LocalDate today = LocalDate.now(this.zone);
		LocalDate date = parse(when, today);
		if (date == null) {
			return "Could not understand '" + when + "'. Today is " + today + " ("
					+ today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ").";
		}
		return date.format(DateTimeFormatter.ISO_LOCAL_DATE) + " ("
				+ date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ")";
	}

	/**
	 * Turns 'tomorrow', 'next friday', 'in 3 days' or an ISO date into a date, or null. Use it
	 * inside your own tools: a small model will often pass 'next friday' where you asked
	 * for yyyy-MM-dd, and a forgiving tool is cheaper than a perfect prompt.
	 */
	public static LocalDate parse(String when, LocalDate today) {
		if (when == null || when.isBlank()) {
			return null;
		}
		String w = when.trim().toLowerCase(Locale.ROOT).replaceAll("^(on|by|due|until) ", "");
		if (w.matches("\\d{4}-\\d{2}-\\d{2}")) {
			return LocalDate.parse(w);
		}
		if (w.equals("today")) {
			return today;
		}
		if (w.equals("tomorrow")) {
			return today.plusDays(1);
		}
		if (w.equals("yesterday")) {
			return today.minusDays(1);
		}
		if (w.matches("in \\d+ days?")) {
			return today.plusDays(Long.parseLong(w.replaceAll("\\D", "")));
		}
		if (w.matches("in \\d+ weeks?")) {
			return today.plusWeeks(Long.parseLong(w.replaceAll("\\D", "")));
		}
		if (w.matches("(next |this )?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)")) {
			DayOfWeek day = DayOfWeek.valueOf(w.replaceAll("^(next|this) ", "").toUpperCase(Locale.ROOT));
			return today.with(TemporalAdjusters.next(day));
		}
		return null;
	}

}
