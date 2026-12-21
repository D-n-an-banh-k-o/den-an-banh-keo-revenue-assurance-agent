package com.dabk.revenueassurance.config;

import com.dabk.revenueassurance.repository.AuthRepository;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.PasswordHashService;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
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
    private final AuthRepository authRepository;
    private final PasswordHashService passwordHashService;
    private final String demoPassword;

    public AppStateMigrationRunner(
            @Qualifier("appJdbcClient") JdbcClient appJdbc,
            AuthRepository authRepository,
            PasswordHashService passwordHashService,
            @Value("${app.auth.demo-password:DabkDemo@2026}") String demoPassword) {
        this.appJdbc = appJdbc;
        this.authRepository = authRepository;
        this.passwordHashService = passwordHashService;
        this.demoPassword = demoPassword;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        applySqlResource("db/migration/V1__init_app_state.sql");
        applyV2Idempotently("db/migration/V2__extend_app_state.sql");
        applySqlResource("db/migration/V3__auth_jwt.sql");
        seedDemoUsers();
    }

    private void seedDemoUsers() {
        String now = OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String hashed = passwordHashService.hashPassword(demoPassword);
        record DemoSeed(String id, String username, String displayName, String merchantId, String role) {}
        List<DemoSeed> seeds = List.of(
                new DemoSeed("USR-DEMO-018A", "mch018_owner", "Chủ shop Góc Bếp", "MCH-018", "OWNER"),
                new DemoSeed("USR-DEMO-018B", "mch018_acc", "Kế toán Góc Bếp", "MCH-018", "ACCOUNTANT"),
                new DemoSeed("USR-DEMO-011A", "mch011_owner", "Chủ shop Denim Dust", "MCH-011", "OWNER"),
                new DemoSeed("USR-DEMO-011B", "mch011_maker", "Nguyễn Minh A", "MCH-011", "ACCOUNTANT"),
                new DemoSeed("USR-DEMO-011C", "mch011_checker", "Trần Thị B", "MCH-011", "CHECKER"),
                new DemoSeed("USR-DEMO-002A", "mch002_owner", "Chủ hộ Cô Ba", "MCH-002", "OWNER"),
                new DemoSeed("USR-DEMO-002B", "mch002_checker", "Kế toán dịch vụ D", "MCH-002", "CHECKER")
        );
        for (DemoSeed seed : seeds) {
            if (!authRepository.existsByUsername(seed.username())) {
                authRepository.insertUser(
                        seed.id(), seed.username(), hashed, seed.displayName(), seed.merchantId(), seed.role(), now);
            }
        }
    }

    private void applySqlResource(String path) throws Exception {
        ClassPathResource resource = new ClassPathResource(path);
        String sql = resource.getContentAsString(StandardCharsets.UTF_8);
        for (String stmt : splitStatements(sql)) {
            appJdbc.sql(stmt).update();
        }
    }

    private void applyV2Idempotently(String path) throws Exception {
        Set<String> approvalCols = loadTableColumns("approval_requests");
        Set<String> auditCols = loadTableColumns("audit_logs");
        ClassPathResource resource = new ClassPathResource(path);
        String sql = resource.getContentAsString(StandardCharsets.UTF_8);
        for (String stmt : splitStatements(sql)) {
            String upper = stmt.toUpperCase();
            if (upper.startsWith("ALTER TABLE APPROVAL_REQUESTS ADD COLUMN ")) {
                String col = extractAddedColumnName(stmt);
                if (approvalCols.contains(col)) {
                    continue;
                }
            } else if (upper.startsWith("ALTER TABLE AUDIT_LOGS ADD COLUMN ")) {
                String col = extractAddedColumnName(stmt);
                if (auditCols.contains(col)) {
                    continue;
                }
            }
            appJdbc.sql(stmt).update();
        }
    }

    private Set<String> loadTableColumns(String tableName) {
        return new HashSet<>(appJdbc.sql("SELECT name FROM pragma_table_info(?)")
                .param(tableName)
                .query(String.class)
                .list());
    }

    private String extractAddedColumnName(String alterStmt) {
        String[] parts = alterStmt.replace(";", "").trim().split("\\s+");
        return parts.length >= 6 ? parts[5].trim() : "";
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
