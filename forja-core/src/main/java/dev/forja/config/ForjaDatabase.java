package dev.forja.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.sql.DataSource;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Forja keeps its own data (runs, memories, knowledge, Crivo results) in one SQLite file:
 * nothing to install, easy to back up, plenty for a single box.
 */
public class ForjaDatabase {

	private final DataSource dataSource;

	private final JdbcClient jdbc;

	public ForjaDatabase(Path dataDir) {
		try {
			Files.createDirectories(dataDir);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		SQLiteConfig config = new SQLiteConfig();
		config.setJournalMode(SQLiteConfig.JournalMode.WAL);
		config.setBusyTimeout(10_000);
		SQLiteDataSource sqlite = new SQLiteDataSource(config);
		sqlite.setUrl("jdbc:sqlite:" + dataDir.resolve("forja.db").toAbsolutePath());
		this.dataSource = sqlite;
		this.jdbc = JdbcClient.create(sqlite);
		createSchema();
	}

	public DataSource dataSource() {
		return this.dataSource;
	}

	public JdbcClient jdbc() {
		return this.jdbc;
	}

	private void createSchema() {
		try (InputStream in = ForjaDatabase.class.getResourceAsStream("/forja-schema.sql")) {
			String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			for (String statement : sql.split(";")) {
				if (!statement.isBlank()) {
					this.jdbc.sql(statement).update();
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
