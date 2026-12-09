package dev.forja.studio;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import dev.forja.config.ForjaProperties;
import dev.forja.crivo.Crivo;
import dev.forja.flow.FlowStore;
import dev.forja.spec.AgentSpecStore;
import dev.forja.tool.http.HttpTools;
import dev.forja.tool.script.ScriptTools;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything you built, in one zip: agents, flows, tools (HTTP and TypeScript) and Crivo cases.
 * Made to carry work from your machine to a server, or from one server to another. Keys,
 * conversations, memories and run history stay where they are: they belong to that place.
 *
 * <p>Importing reads the zip first and says, item by item, what is new, what changes and what is
 * already the same, then writes only when asked to. Every file is checked before anything is
 * written, and only the known folders and names are read, so a zip cannot write anywhere else.
 */
final class Bundle {

	static final String MANIFEST = "forja-bundle.json";

	private static final Pattern ENTRY = Pattern
		.compile("^(agents|flows|crivo)/([a-z0-9][a-z0-9-]{0,60})\\.yaml$|^tools/([a-z0-9][a-z0-9-]{0,60})\\.(yaml|ts)$");

	private static final int MAX_FILES = 1000;

	private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;

	private static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ForjaProperties props;

	private final AgentSpecStore agents;

	private final FlowStore flows;

	private final Crivo crivo;

	private final HttpTools http;

	private final ScriptTools scripts;

	Bundle(ForjaProperties props, AgentSpecStore agents, FlowStore flows, Crivo crivo, HttpTools http,
			ScriptTools scripts) {
		this.props = props;
		this.agents = agents;
		this.flows = flows;
		this.crivo = crivo;
		this.http = http;
		this.scripts = scripts;
	}

	/** One file of a bundle, and what importing it does: new, changed, same, or why it cannot. */
	/** Parser messages run for lines; the first one and where it happened are what a person needs. */
	static String shortError(Exception ex) {
		String msg = ex.getMessage();
		if (msg == null || msg.isBlank()) {
			return ex.getClass().getSimpleName();
		}
		String first = msg.strip().lines().findFirst().orElse(msg).strip();
		java.util.regex.Matcher at = java.util.regex.Pattern.compile("line (\\d+), column (\\d+)").matcher(msg);
		return at.find() && !first.contains("line " + at.group(1)) ? first + " (line " + at.group(1) + ")" : first;
	}

	record Item(String path, String kind, String name, String status, String error) {
	}

	// ---------------------------------------------------------------- export

	byte[] export() {
		Map<String, String> files = new TreeMap<>();
		collect(files, "agents", dir(this.props.agentsDir()), ".yaml");
		collect(files, "flows", dir(this.props.flowsDir()), ".yaml");
		collect(files, "tools", dir(this.props.toolsDir()), ".yaml");
		collect(files, "tools", dir(this.props.toolsDir()), ".ts");
		collect(files, "crivo", dir(this.props.crivoDir()), ".yaml");

		Map<String, Object> manifest = new LinkedHashMap<>();
		manifest.put("format", "forja-bundle");
		manifest.put("version", 1);
		manifest.put("exportedAt", Instant.now().toString());
		Map<String, Long> counts = new LinkedHashMap<>();
		for (String kind : List.of("agents", "flows", "tools", "crivo")) {
			counts.put(kind, files.keySet().stream().filter(p -> p.startsWith(kind + "/")).count());
		}
		manifest.put("counts", counts);
		manifest.put("notIncluded", "keys, conversations, memories, knowledge and run history");

		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
			put(zip, MANIFEST, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest));
			for (Map.Entry<String, String> f : files.entrySet()) {
				put(zip, f.getKey(), f.getValue());
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return bytes.toByteArray();
	}

	private static void collect(Map<String, String> files, String folder, Path dir, String ext) {
		if (!Files.isDirectory(dir)) {
			return;
		}
		try (Stream<Path> list = Files.list(dir)) {
			list.filter(f -> f.getFileName().toString().endsWith(ext)).forEach(f -> {
				String path = folder + "/" + f.getFileName();
				if (ENTRY.matcher(path).matches()) {
					try {
						files.put(path, Files.readString(f, StandardCharsets.UTF_8));
					}
					catch (IOException ex) {
						throw new UncheckedIOException(ex);
					}
				}
			});
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static void put(ZipOutputStream zip, String name, String text) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(text.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}

	// ---------------------------------------------------------------- import

	/**
	 * Reads a bundle and says what importing it does. With {@code apply}, writes it: only when
	 * every file is valid, so an import is all or nothing. Files that are the same are left alone.
	 */
	List<Item> importZip(byte[] zip, boolean apply) {
		return importZip(zip, apply, null);
	}

	/** The same, reading only the files under {@code prefix} (a folder inside the zip, e.g. a repository's examples/x/). */
	List<Item> importZip(byte[] zip, boolean apply, String prefix) {
		Map<String, String> files = read(zip, prefix);
		List<Item> items = new ArrayList<>();
		for (Map.Entry<String, String> f : files.entrySet()) {
			items.add(check(f.getKey(), f.getValue()));
		}
		boolean valid = items.stream().noneMatch(i -> i.error() != null);
		if (!apply || !valid) {
			return items;
		}
		// TypeScript tools before the agents that use them; Crivo cases last
		List<Item> ordered = new ArrayList<>(items);
		ordered.sort(java.util.Comparator.comparingInt(i -> List.of("tools", "agents", "flows", "crivo").indexOf(i.kind())));
		for (Item i : ordered) {
			if (!"same".equals(i.status())) {
				write(i, files.get(i.path()));
			}
		}
		return items;
	}

	private Map<String, String> read(byte[] zip, String prefix) {
		if (zip == null || zip.length == 0) {
			throw new IllegalArgumentException("The file is empty");
		}
		Map<String, String> files = new TreeMap<>();
		boolean sawManifest = false;
		long total = 0;
		try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
			ZipEntry e;
			while ((e = in.getNextEntry()) != null) {
				if (e.isDirectory()) {
					continue;
				}
				String name = e.getName().replace('\\', '/');
				if (prefix != null && !prefix.isBlank() && !name.startsWith(prefix)) {
					continue;
				}
				// a zip made by hand, or a whole repository, has the folders deeper down: look past them
				name = name.replaceFirst("^(?:.*/)?(?=(agents|flows|tools|crivo)/[^/]+$|forja-bundle\\.json$)", "");
				if (name.equals(MANIFEST)) {
					sawManifest = true;
					continue;
				}
				if (!ENTRY.matcher(name).matches()) {
					continue;
				}
				if (files.size() >= MAX_FILES) {
					throw new IllegalArgumentException("Too many files in the zip (more than " + MAX_FILES + ")");
				}
				byte[] content = readAtMost(in, MAX_FILE_BYTES, name);
				total += content.length;
				if (total > MAX_TOTAL_BYTES) {
					throw new IllegalArgumentException("The zip is too big once unpacked");
				}
				files.put(name, new String(content, StandardCharsets.UTF_8));
			}
		}
		catch (IOException ex) {
			throw new IllegalArgumentException("Not a zip that can be read: " + ex.getMessage());
		}
		if (files.isEmpty()) {
			throw new IllegalArgumentException(sawManifest ? "The bundle has nothing in it"
					: "This zip has no agents/, flows/, tools/ or crivo/ folder: is it a Forja export?");
		}
		return files;
	}

	private static byte[] readAtMost(InputStream in, int max, String name) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[8192];
		int n;
		while ((n = in.read(buf)) > 0) {
			out.write(buf, 0, n);
			if (out.size() > max) {
				throw new IllegalArgumentException(name + " is too big (more than 2 MB)");
			}
		}
		return out.toByteArray();
	}

	private Item check(String path, String text) {
		Matcher m = ENTRY.matcher(path);
		m.matches();
		String kind = m.group(1) != null ? m.group(1) : "tools";
		String name = m.group(2) != null ? m.group(2) : m.group(3);
		String error = null;
		try {
			switch (kind) {
				case "agents" -> {
					var spec = this.agents.parse(text);
					if (!name.equals(spec.name())) {
						error = "the file is " + name + ".yaml but the agent is named " + spec.name();
					}
					else if (spec.models() == null || spec.models().chat() == null || spec.models().chat().isBlank()) {
						error = "no chat model (models.chat)";
					}
				}
				case "flows" -> {
					var flow = this.flows.parse(text);
					if (!name.equals(flow.name())) {
						error = "the file is " + name + ".yaml but the flow is named " + flow.name();
					}
				}
				case "crivo" -> this.crivo.parse(text);
				default -> {
					if (path.endsWith(".ts")) {
						this.scripts.check(name, text);
					}
					else {
						var tool = this.http.store().parse(text);
						if (!name.equals(tool.name())) {
							error = "the file is " + name + ".yaml but the tool is named " + tool.name();
						}
						else {
							this.http.store().validate(tool);
						}
					}
				}
			}
		}
		catch (RuntimeException ex) {
			error = shortError(ex);
		}
		Path target = target(kind, path);
		String status;
		try {
			status = !Files.exists(target) ? "new"
					: same(Files.readString(target, StandardCharsets.UTF_8), text) ? "same" : "changed";
		}
		catch (IOException ex) {
			status = "changed";
		}
		return new Item(path, kind, name, status, error);
	}

	private void write(Item i, String text) {
		try {
			switch (i.kind()) {
				case "tools" -> {
					if (i.path().endsWith(".ts")) {
						this.scripts.save(i.name(), text); // registers its functions right away
					}
					else {
						this.http.save(this.http.store().parse(text));
					}
				}
				default -> {
					// agents, flows and cases are read from disk on each use: the file is enough,
					// written as it came so its comments stay
					Path target = target(i.kind(), i.path());
					Files.createDirectories(target.getParent());
					Files.writeString(target, text, StandardCharsets.UTF_8);
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private Path target(String kind, String path) {
		String file = path.substring(path.indexOf('/') + 1);
		return switch (kind) {
			case "agents" -> dir(this.props.agentsDir()).resolve(file);
			case "flows" -> dir(this.props.flowsDir()).resolve(file);
			case "crivo" -> dir(this.props.crivoDir()).resolve(file);
			default -> dir(this.props.toolsDir()).resolve(file);
		};
	}

	private static Path dir(String d) {
		return Path.of(d);
	}

	private static boolean same(String a, String b) {
		return a.replace("\r\n", "\n").strip().equals(b.replace("\r\n", "\n").strip());
	}

}
