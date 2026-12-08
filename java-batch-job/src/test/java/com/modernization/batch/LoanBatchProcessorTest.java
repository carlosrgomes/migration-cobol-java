package com.modernization.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LoanBatchProcessorTest {

    private final LoanBatchProcessor processor = new LoanBatchProcessor();

    @Test
    void shouldProcessFixedWidthFileAndMatchCobolLoanbatTotals(@TempDir Path tempDir) throws Exception {
        Path input = tempDir.resolve("loans_eod.dat");
        Path output = tempDir.resolve("loans_eod_out.txt");

        Files.writeString(input, String.join("\n",
                "CUST0000010000100000002478000012000000",
                "CUST0000020000500000003670000018000000",
                "CUST0000030000250000004855000006000000",
                "CUST0000040000800000001276000004800000",
                "CUST0000050000005000001280000010000000",
                "CUST0000060000150000000375000012000000",
                "CUST0000070000150000002445000012000000",
                "EOF"
        ));

        LoanBatchProcessor.BatchSummary summary = processor.processFile(input, output);

        assertThat(summary.totalRecords()).isEqualTo(7);
        assertThat(summary.totalApproved()).isEqualTo(3);
        assertThat(summary.totalReview()).isEqualTo(1);
        assertThat(summary.totalRejected()).isEqualTo(3);
        assertThat(summary.sumApprovedPrincipal()).isEqualByComparingTo("85000.00");
        assertThat(summary.sumApprovedPayable()).isEqualByComparingTo("125810.19");

        List<String> lines = Files.readAllLines(output);
        assertThat(lines.getFirst()).isEqualTo("LOANBAT-START");
        assertThat(lines.getLast()).isEqualTo("LOANBAT-END");
        assertThat(lines).anyMatch(l -> l.equals("BATCHSUM|00007|00003|00001|00003|00000085000.00|00000125810.19"));
    }
}
