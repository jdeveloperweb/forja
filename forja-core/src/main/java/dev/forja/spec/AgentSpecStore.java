package dev.forja.spec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/**
 * Agents are plain YAML files in a folder: easy to read, diff, review and version.
 */
public class AgentSpecStore {

	private static final Pattern VALID_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

	private final Path dir;

	private final YAMLMapper yaml = YAMLMapper.builder()
		.disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
		.enable(YAMLWriteFeature.MINIMIZE_QUOTES)
		.enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
		.enable(YAMLWriteFeature.INDENT_ARRAYS_WITH_INDICATOR)
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	public AgentSpecStore(Path dir) {
		this.dir = dir;
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public List<AgentSpec> list() {
		List<AgentSpec> specs = new ArrayList<>();
		try (Stream<Path> files = Files.list(this.dir)) {
			files.filter(f -> f.toString().endsWith(".yaml")).sorted().forEach(f -> {
				try {
					specs.add(parse(Files.readString(f, StandardCharsets.UTF_8)));
				}
				catch (RuntimeException | IOException ex) {
					// A broken file must not hide the other agents: it shows up as missing.
				}
			});
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return specs;
	}

	public Optional<AgentSpec> find(String name) {
		Path file = file(name);
		if (!Files.exists(file)) {
			return Optional.empty();
		}
		try {
			return Optional.of(parse(Files.readString(file, StandardCharsets.UTF_8)));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public AgentSpec get(String name) {
		return find(name).orElseThrow(() -> new IllegalArgumentException("No agent named '" + name + "'"));
	}

	public AgentSpec save(AgentSpec spec) {
		validate(spec);
		String text = toYaml(spec);
		try {
			Files.writeString(file(spec.name()), text, StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		for (java.util.function.BiConsumer<String, String> listener : this.listeners) {
			try {
				listener.accept(spec.name(), text);
			}
			catch (RuntimeException ex) {
				// the file is saved: a listener failing (history, for one) must not undo it
			}
		}
		return spec;
	}

	private final List<java.util.function.BiConsumer<String, String>> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

	/** Called with the agent's name and YAML after each save (the version history listens). */
	public void onSave(java.util.function.BiConsumer<String, String> listener) {
		this.listeners.add(listener);
	}

	public void delete(String name) {
		try {
			Files.deleteIfExists(file(name));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public AgentSpec parse(String text) {
		AgentSpec spec = this.yaml.readValue(text, AgentSpec.class);
		validate(spec);
		return spec;
	}

	/** Writes only what differs from the defaults, so the file stays as short as the agent. */
	public String toYaml(AgentSpec spec) {
		ObjectNode tree = this.yaml.valueToTree(spec);
		if (AgentSpec.Memory.DEFAULT.equals(spec.memory())) {
			tree.remove("memory");
		}
		if (AgentSpec.Options.DEFAULT.equals(spec.options())) {
			tree.remove("options");
		}
		return this.yaml.writeValueAsString(tree);
	}

	private void validate(AgentSpec spec) {
		if (spec == null || spec.name() == null || !VALID_NAME.matcher(spec.name()).matches()) {
			throw new IllegalArgumentException("An agent needs a name made of lowercase letters, digits and dashes");
		}
		if (spec.models() == null || spec.models().chat() == null || spec.models().chat().isBlank()) {
			throw new IllegalArgumentException("An agent needs a chat model: models.chat");
		}
	}

	private Path file(String name) {
		if (!VALID_NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("Invalid agent name: " + name);
		}
		return this.dir.resolve(name + ".yaml");
	}

}
