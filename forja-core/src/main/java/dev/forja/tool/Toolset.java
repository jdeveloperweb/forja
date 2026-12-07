package dev.forja.tool;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.stereotype.Component;

/**
 * Marks a bean whose {@code @Tool} methods form a toolset an agent can plug in by name.
 *
 * <pre>
 * &#64;Toolset(name = "notes", description = "Write down and find notes")
 * class NotesTools {
 *     &#64;Tool(description = "Save a note")
 *     String saveNote(String text) { ... }
 * }
 * </pre>
 *
 * Then, in the agent: {@code tools: [notes]}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Component
public @interface Toolset {

	/** The name used in the agent's {@code tools} list. */
	String name();

	/** What this toolset is for, shown in the Studio. */
	String description() default "";

}
