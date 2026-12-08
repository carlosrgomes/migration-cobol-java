package com.modernization.batch;

import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Aplicacao batch sem servidor HTTP (Cloud Run Job) migrada do job COBOL LOANBAT (MVS 3.8j).
 *
 * <p>Executa uma vez ate a conclusao, grava o arquivo de saida (local ou bucket Cloud Storage
 * montado via volume GCS FUSE no Cloud Run Jobs), imprime o resumo estruturado no stdout
 * (Cloud Logging) e encerra com codigo 0.
 */
@SpringBootApplication
public class LoanBatchJobApplication implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(LoanBatchJobApplication.class);

    private final LoanBatchProcessor processor;

    @Value("${batch.input-file:/data/input/loans_eod.dat}")
    private String inputFile;

    @Value("${batch.output-file:/data/output/loans_eod_out.txt}")
    private String outputFile;

    @Value("${CLOUD_RUN_TASK_INDEX:0}")
    private String taskIndex;

    @Value("${CLOUD_RUN_TASK_COUNT:1}")
    private String taskCount;

    public LoanBatchJobApplication(LoanBatchProcessor processor) {
        this.processor = processor;
    }

    public static void main(String[] args) {
        int exitCode = SpringApplication.exit(SpringApplication.run(LoanBatchJobApplication.class, args));
        System.exit(exitCode);
    }

    @Override
    public void run(String... args) throws Exception {
        log.info(
                "Iniciando Cloud Run Job LOANBAT (task {}/{}) | input={} | output={}",
                taskIndex,
                taskCount,
                inputFile,
                outputFile
        );
        LoanBatchProcessor.BatchSummary summary = processor.processFile(Path.of(inputFile), Path.of(outputFile));
        log.info("LOANBAT concluido com sucesso: {}", summary.toBatchSumLine());
    }
}
