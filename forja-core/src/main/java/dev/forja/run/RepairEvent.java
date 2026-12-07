package dev.forja.run;

import org.springframework.ai.agent.AgentEvent;

/**
 * Published when the reliability layer fixed something a model got wrong, so the fix is
 * visible instead of silent.
 *
 * @param kind what was repaired: {@code tool-name}, {@code arguments}, {@code text-tool-call},
 * {@code unknown-tool}, {@code loop}, {@code step-budget}
 * @param detail a human readable description
 */
public record RepairEvent(String path, String kind, String detail) implements AgentEvent {
}
