package com.dabk.revenueassurance.config;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * Configures Dual-SQLite DataSources:
 * 1) sourceDataSource: BTC's revenue_assurance.sqlite opened strictly in read-only mode (mode=ro).
 * 2) appDataSource: Application operational state DB (app_state.sqlite) in read-write mode.
 */
@Configuration
public class DataSourceConfig {

    @Bean(name = "sourceDataSource")
    @Primary
    public DataSource sourceDataSource(@Value("${app.source-db-path}") String sourceDbPath) {
        Path resolvedPath = Path.of(sourceDbPath).toAbsolutePath().normalize();
        if (!Files.exists(resolvedPath)) {
            throw new IllegalStateException(
                    "Source SQLite database not found at: " + resolvedPath
                            + ". Configure SOURCE_DB_PATH in .env or environment variables.");
        }
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);

        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + resolvedPath);
        return dataSource;
    }

    @Bean(name = "sourceJdbcClient")
    @Primary
    public JdbcClient sourceJdbcClient(@Qualifier("sourceDataSource") DataSource sourceDataSource) {
        return JdbcClient.create(sourceDataSource);
    }

    @Bean(name = "appDataSource")
    public DataSource appDataSource(@Value("${app.app-state-db-path}") String appStateDbPath) {
        Path resolvedPath = Path.of(appStateDbPath).toAbsolutePath().normalize();
        try {
            if (resolvedPath.getParent() != null) {
                Files.createDirectories(resolvedPath.getParent());
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to create directory for app_state.sqlite: " + resolvedPath, ex);
        }
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);

        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + resolvedPath);
        return dataSource;
    }

    @Bean(name = "appJdbcClient")
    public JdbcClient appJdbcClient(@Qualifier("appDataSource") DataSource appDataSource) {
        return JdbcClient.create(appDataSource);
    }
}
