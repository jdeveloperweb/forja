package dev.forja.studio;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * What a person may do in the Studio, each one including the ones before it: a viewer only
 * looks; an approver also answers the actions waiting for a "yes"; an editor also builds and runs
 * (agents, flows, tools, triggers, the Crivo); an admin also publishes, manages keys, people and
 * imports, and reads the audit trail.
 */
public enum Role {

	VIEWER("viewer"), APPROVER("approver"), EDITOR("editor"), ADMIN("admin");

	private final String id;

	Role(String id) {
		this.id = id;
	}

	@JsonValue
	public String id() {
		return this.id;
	}

	public boolean atLeast(Role other) {
		return ordinal() >= other.ordinal();
	}

	/** Reads a role by its id, also in Portuguese ({@code leitor}, {@code aprovador}). */
	public static Role parse(String value) {
		String v = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
		return switch (v) {
			case "viewer", "leitor", "reader" -> VIEWER;
			case "approver", "aprovador" -> APPROVER;
			case "editor" -> EDITOR;
			case "admin", "administrador" -> ADMIN;
			default -> throw new IllegalArgumentException("Unknown role '" + value + "': use admin, editor, approver or viewer");
		};
	}

}
