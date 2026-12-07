package dev.forja.run;

import java.util.Map;

/**
 * One step of a run, as the Studio shows it: {@code t} is the time since the run started.
 *
 * <ul>
 * <li>{@code run.started}, {@code route}, {@code memory.recalled}</li>
 * <li>{@code model.started}, {@code text}, {@code reasoning}, {@code model.completed}, {@code model.failed}</li>
 * <li>{@code tool.started}, {@code tool.completed}, {@code tool.failed}</li>
 * <li>{@code repair}, {@code confirm.required}</li>
 * <li>{@code run.completed}, {@code run.failed}</li>
 * </ul>
 */
public record ForjaEvent(String type, long t, Map<String, Object> data) {
}
