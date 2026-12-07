package dev.forja.flow;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/** Flows are YAML files too, next to the agents. */
public class FlowStore {

	private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

	private final Path dir;

	private final YAMLMapper yaml = YAMLMapper.builder()
		.disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
		.enable(YAMLWriteFeature.MINIMIZE_QUOTES)
		.enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
		.enable(YAMLWriteFeature.INDENT_ARRAYS_WITH_INDICATOR)
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	public FlowStore(Path dir) {
		this.dir = dir;
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public List<FlowSpec> list() {
		List<FlowSpec> flows = new ArrayList<>();
		try (Stream<Path> files = Files.list(this.dir)) {
			files.filter(f -> f.toString().endsWith(".yaml")).sorted().forEach(f -> {
				try {
					flows.add(parse(Files.readString(f, StandardCharsets.UTF_8)));
				}
				catch (RuntimeException | IOException ex) {
					// skip broken files
				}
			});
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return flows;
	}

	public Optional<FlowSpec> find(String name) {
		Path f = file(name);
		try {
			return Files.exists(f) ? Optional.of(parse(Files.readString(f, StandardCharsets.UTF_8)))
					: Optional.empty();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public FlowSpec save(FlowSpec flow) {
		validate(flow);
		try {
			Files.writeString(file(flow.name()), toYaml(flow), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return flow;
	}

	public void delete(String name) {
		try {
			Files.deleteIfExists(file(name));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public FlowSpec parse(String text) {
		FlowSpec flow = this.yaml.readValue(text, FlowSpec.class);
		validate(flow);
		return flow;
	}

	public String toYaml(FlowSpec flow) {
		return this.yaml.writeValueAsString(flow);
	}

	private void validate(FlowSpec flow) {
		if (flow == null || flow.name() == null || !VALID.matcher(flow.name()).matches()) {
			throw new IllegalArgumentException("A flow needs a name made of lowercase letters, digits and dashes");
		}
		Set<String> ids = new HashSet<>();
		for (FlowSpec.Step step : flow.steps()) {
			if (step.id() == null || !VALID.matcher(step.id()).matches() || !ids.add(step.id())) {
				throw new IllegalArgumentException("Each step needs a unique id made of lowercase letters, digits and dashes");
			}
			switch (step.kind()) {
				case "agent" -> {
					if (step.agent() == null || step.agent().isBlank()) {
						throw new IllegalArgumentException("Step '" + step.id() + "' needs an agent");
					}
				}
				case "parallel" -> {
					if (step.agents() == null || step.agents().size() < 2) {
						throw new IllegalArgumentException("Parallel step '" + step.id() + "' needs at least two agents");
					}
				}
				case "approve" -> {
				}
				default -> throw new IllegalArgumentException("Unknown step type: " + step.type());
			}
		}
	}

	private Path file(String name) {
		if (!VALID.matcher(name).matches()) {
			throw new IllegalArgumentException("Invalid flow name: " + name);
		}
		return this.dir.resolve(name + ".yaml");
	}

}
