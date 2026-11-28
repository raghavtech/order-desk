package com.orderdesk.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The shop's SQLite database, one file in the data folder. WAL mode lets the screens read while a call writes, and
 * the busy timeout makes concurrent writers wait their turn instead of failing.
 */
@Configuration
public class Database {
    public static final String FILE = "orderdesk.db";

    @Bean
    public DataSource dataSource(@Value("${orderdesk.data-dir}") String dataDir) throws IOException {
        Path dir = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(dir);
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl("jdbc:sqlite:" + dir.resolve(FILE) + "?journal_mode=WAL&foreign_keys=true&busy_timeout=5000&synchronous=NORMAL");
        cfg.setMaximumPoolSize(4);
        cfg.setPoolName("orderdesk-db");
        return new HikariDataSource(cfg);
    }
}
