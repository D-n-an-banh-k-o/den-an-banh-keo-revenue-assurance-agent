package com.dabk.revenueassurance.export;

import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Runs Excel extraction and exits cleanly when launched with --extract.
 */
@Component
public class ExtractCliRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ExtractCliRunner.class);

    private final ExcelExtractService excelExtractService;
    private final ConfigurableApplicationContext context;

    public ExtractCliRunner(ExcelExtractService excelExtractService, ConfigurableApplicationContext context) {
        this.excelExtractService = excelExtractService;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!args.containsOption("extract")) {
            return;
        }
        Path outPath = excelExtractService.exportDefaultWorkbook();
        log.info("Successfully exported BA/PO workbook to: {}", outPath);
        int exitCode = SpringApplication.exit(context, () -> 0);
        System.exit(exitCode);
    }
}
