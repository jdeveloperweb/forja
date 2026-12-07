package dev.forja.run;

import org.springframework.ai.agent.AgentEvent;

/** A tool marked {@code confirm} is waiting for a human answer. */
public record ConfirmationEvent(String path, String id, String tool, String arguments) implements AgentEvent {
}
