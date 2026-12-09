package dev.forja.studio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Brings agents, tools, flows and test cases in from a link: a GitHub repository (or one of its
 * folders), a zip, or a single raw YAML/TypeScript file. What comes in goes through the same
 * checks as a bundle import, so a dry run first says what it would do.
 */
final class UrlImport {

	private static final int MAX_BYTES = 30 * 1024 * 1024;

	private static final Pattern GITHUB_REPO = Pattern
		.compile("^https://github\\.com/([\\w.-]+)/([\\w.-]+?)(?:\\.git)?(?:/tree/([^/]+)(?:/(.*?))?)?/?$");

	private static final Pattern GITHUB_BLOB = Pattern.compile("^https://github\\.com/([\\w.-]+)/([\\w.-]+)/blob/(.+)$");

	private static final HttpClient HTTP = HttpClient.newBuilder()
		.followRedirects(HttpClient.Redirect.NORMAL)
		.connectTimeout(Duration.ofSeconds(10))
		.build();

	private UrlImport() {
	}

	/** What to import: the zip bytes, and the folder inside it to read (null for all of it). */
	record Fetched(byte[] zip, String prefix, String source) {
	}

	static Fetched fetch(String url) {
		if (url == null || url.isBlank()) {
			throw new IllegalArgumentException("Give a link: a GitHub repository or folder, a .zip, or a raw .yaml/.ts file");
		}
		String u = url.strip();
		if (!u.startsWith("https://")) {
			throw new IllegalArgumentException("Only https links");
		}
		Matcher blob = GITHUB_BLOB.matcher(u);
		if (blob.matches()) {
			u = "https://raw.githubusercontent.com/" + blob.group(1) + "/" + blob.group(2) + "/" + blob.group(3);
		}
		Matcher repo = GITHUB_REPO.matcher(u);
		if (repo.matches()) {
			String owner = repo.group(1);
			String name = repo.group(2);
			String branch = repo.group(3);
			String folder = repo.group(4);
			for (String b : branch != null ? new String[] { branch } : new String[] { "main", "master" }) {
				byte[] zip = getOrNull("https://codeload.github.com/" + owner + "/" + name + "/zip/refs/heads/" + b);
				if (zip != null) {
					// codeload puts everything in <repo>-<branch>/
					String prefix = folder == null || folder.isBlank() ? null
							: name + "-" + b.replace('/', '-') + "/" + folder.replaceAll("/+$", "") + "/";
					return new Fetched(zip, prefix, owner + "/" + name + "@" + b + (folder == null ? "" : "/" + folder));
				}
			}
			throw new IllegalArgumentException("Could not download " + owner + "/" + name
					+ (branch == null ? " (tried the main and master branches)" : " at " + branch) + ": is it public?");
		}
		byte[] body = get(u);
		String path = URI.create(u).getPath();
		if (path.endsWith(".zip")) {
			return new Fetched(body, null, u);
		}
		if (path.endsWith(".yaml") || path.endsWith(".yml") || path.endsWith(".ts")) {
			String file = path.substring(path.lastIndexOf('/') + 1).replaceFirst("\\.yml$", ".yaml");
			String text = new String(body, StandardCharsets.UTF_8);
			return new Fetched(oneFileZip(folderFor(file, text) + "/" + file, text), null, u);
		}
		throw new IllegalArgumentException("That link is not a GitHub repository, a .zip, or a .yaml/.ts file");
	}

	/** Which folder a single file belongs in, from what it holds. */
	static String folderFor(String file, String text) {
		if (file.endsWith(".ts")) {
			return "tools";
		}
		if (Pattern.compile("(?m)^cases:").matcher(text).find()) {
			return "crivo";
		}
		if (Pattern.compile("(?m)^steps:").matcher(text).find()) {
			return "flows";
		}
		if (Pattern.compile("(?m)^models:").matcher(text).find()) {
			return "agents";
		}
		return "tools";
	}

	private static byte[] oneFileZip(String path, String text) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
			zip.putNextEntry(new ZipEntry(path));
			zip.write(text.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return bytes.toByteArray();
	}

	private static byte[] getOrNull(String url) {
		try {
			return get(url);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	static byte[] get(String url) {
		URI uri = URI.create(url);
		refusePrivate(uri.getHost());
		try {
			HttpResponse<InputStream> res = HTTP.send(HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(60))
				.header("User-Agent", "forja-import")
				.GET()
				.build(), HttpResponse.BodyHandlers.ofInputStream());
			if (res.statusCode() != 200) {
				res.body().close();
				throw new IllegalArgumentException("The link answered " + res.statusCode());
			}
			try (InputStream in = res.body()) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buf = new byte[16384];
				int n;
				while ((n = in.read(buf)) > 0) {
					out.write(buf, 0, n);
					if (out.size() > MAX_BYTES) {
						throw new IllegalArgumentException("Too big to import (more than 30 MB)");
					}
				}
				return out.toByteArray();
			}
		}
		catch (IOException ex) {
			throw new IllegalArgumentException("Could not download it: " + ex.getMessage());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalArgumentException("Interrupted");
		}
	}

	/** Links go out to the internet only: never to this machine or the local network. */
	static void refusePrivate(String host) {
		if (host == null) {
			throw new IllegalArgumentException("The link has no host");
		}
		try {
			for (InetAddress a : InetAddress.getAllByName(host)) {
				if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
						|| a.isMulticastAddress() || a.getHostAddress().startsWith("fc") || a.getHostAddress().startsWith("fd")) {
					throw new IllegalArgumentException("Links to this machine or the local network are not allowed");
				}
			}
		}
		catch (UnknownHostException ex) {
			throw new IllegalArgumentException("Unknown host: " + host);
		}
	}

}
