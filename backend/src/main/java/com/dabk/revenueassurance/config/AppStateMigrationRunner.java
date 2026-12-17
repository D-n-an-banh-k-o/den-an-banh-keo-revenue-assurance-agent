package com.dabk.revenueassurance.config;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Applies idempotent DDL statements to app_state.sqlite on startup.
 * Never touches sourceDataSource (revenue_assurance.sqlite mode=ro).
 */
@Component
@Order(1)
public class AppStateMigrationRunner implements ApplicationRunner {

    private final JdbcClient appJdbc;

    public AppStateMigrationRunner(@Qualifier("appJdbcClient") JdbcClient appJdbc) {
        this.appJdbc = appJdbc;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V1__init_app_state.sql");
        String sql = resource.getContentAsString(StandardCharsets.UTF_8);
        for (String stmt : splitStatements(sql)) {
            appJdbc.sql(stmt).update();
        }
    }

    private java.util.List<String> splitStatements(String sql) {
        // Handle triggers containing internal semicolons before END;
        java.util.List<String> statements = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean insideTrigger = false;
        for (String rawLine : sql.split("\\R")) {
            String trimmed = rawLine.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            if (trimmed.toUpperCase().startsWith("CREATE TRIGGER")) {
                insideTrigger = true;
            }
            current.append(rawLine).append('\n');
            if (insideTrigger) {
                if (trimmed.equalsIgnoreCase("END;")) {
                    statements.add(current.toString().strip());
                    current.setLength(0);
                    insideTrigger = false;
                }
            } else if (trimmed.endsWith(";")) {
                statements.add(current.toString().strip());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            statements.add(current.toString().strip());
        }
        return statements;
    }
}
