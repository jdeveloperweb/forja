package dev.forja.tool.http;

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

/** The tools made in the Studio: one YAML file each, next to the agents and flows. */
public class HttpToolStore {

	private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

	private static final Pattern PARAM = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,40}");

	private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

	private static final Set<String> TYPES = Set.of("string", "number", "integer", "boolean");

	private final Path dir;

	private final YAMLMapper yaml = YAMLMapper.builder()
		.disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
		.enable(YAMLWriteFeature.MINIMIZE_QUOTES)
		.enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
		.enable(YAMLWriteFeature.INDENT_ARRAYS_WITH_INDICATOR)
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	public HttpToolStore(Path dir) {
		this.dir = dir;
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public List<HttpToolSpec> list() {
		List<HttpToolSpec> tools = new ArrayList<>();
		try (Stream<Path> files = Files.list(this.dir)) {
			files.filter(f -> f.toString().endsWith(".yaml")).sorted().forEach(f -> {
				try {
					tools.add(parse(Files.readString(f, StandardCharsets.UTF_8)));
				}
				catch (RuntimeException | IOException ex) {
					// skip broken files
				}
			});
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return tools;
	}

	public Optional<HttpToolSpec> find(String name) {
		Path f = file(name);
		try {
			return Files.exists(f) ? Optional.of(parse(Files.readString(f, StandardCharsets.UTF_8))) : Optional.empty();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public HttpToolSpec save(HttpToolSpec tool) {
		validate(tool);
		try {
			Files.writeString(file(tool.name()), toYaml(tool), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return tool;
	}

	public void delete(String name) {
		try {
			Files.deleteIfExists(file(name));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public HttpToolSpec parse(String text) {
		HttpToolSpec tool = this.yaml.readValue(text, HttpToolSpec.class);
		validate(tool);
		return tool;
	}

	public String toYaml(HttpToolSpec tool) {
		return this.yaml.writeValueAsString(tool);
	}

	public void validate(HttpToolSpec tool) {
		if (tool == null || tool.name() == null || !VALID.matcher(tool.name()).matches()) {
			throw new IllegalArgumentException("A tool needs a name made of lowercase letters, digits and dashes");
		}
		if (tool.description() == null || tool.description().isBlank()) {
			throw new IllegalArgumentException("Say what the tool does: the model reads it to decide when to call it");
		}
		if (!METHODS.contains(tool.method())) {
			throw new IllegalArgumentException("Method must be one of " + METHODS);
		}
		if (tool.url() == null || !tool.url().strip().matches("(?i)https?://.+|\\{\\{.+")) {
			throw new IllegalArgumentException("The URL must start with http:// or https://");
		}
		Set<String> names = new HashSet<>();
		for (HttpToolSpec.Param p : tool.params()) {
			if (p.name() == null || !PARAM.matcher(p.name()).matches() || !names.add(p.name())) {
				throw new IllegalArgumentException("Each argument needs a unique name made of letters, digits and _");
			}
			if (!TYPES.contains(p.type())) {
				throw new IllegalArgumentException("Argument '" + p.name() + "' must be one of " + TYPES);
			}
		}
	}

	private Path file(String name) {
		if (!VALID.matcher(name).matches()) {
			throw new IllegalArgumentException("Invalid tool name: " + name);
		}
		return this.dir.resolve(name + ".yaml");
	}

}
