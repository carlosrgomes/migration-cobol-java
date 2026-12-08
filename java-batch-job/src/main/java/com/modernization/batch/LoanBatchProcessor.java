package com.modernization.batch;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Processador de fechamento noturno (EOD) equivalente ao programa COBOL-74 LOANBAT.
 *
 * <p>Le cartoes posicionais de 80 bytes (mesmo formato do GO.SYSIN do MVS 3.8j) e produz
 * linhas LOANRES| + trailer de consolidacao BATCHSUM| com paridade aritmetica absoluta.
 */
@Component
public class LoanBatchProcessor {

    private static final BigDecimal C_MIN_PRINCIPAL = new BigDecimal("1000.00");
    private static final BigDecimal C_MAX_PRINCIPAL = new BigDecimal("500000.00");
    private static final int C_MIN_TERM = 6;
    private static final int C_MAX_TERM = 360;
    private static final int C_MIN_SCORE = 500;
    private static final int C_TIER_A_SCORE = 750;
    private static final int C_TIER_B_SCORE = 650;

    private static final BigDecimal C_RATE_TIER_A = new BigDecimal("0.0850");
    private static final BigDecimal C_RATE_TIER_B = new BigDecimal("0.1250");
    private static final BigDecimal C_RATE_TIER_C = new BigDecimal("0.1850");
    private static final BigDecimal C_FEE_RATE = new BigDecimal("0.0150");
    private static final BigDecimal C_MAX_DTI_RATIO = new BigDecimal("0.30");

    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal ZERO_RATE = new BigDecimal("0.0000");
    private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");

    public BatchSummary processFile(Path inputFile, Path outputFile) throws IOException {
        List<String> rawLines = Files.readAllLines(inputFile, StandardCharsets.UTF_8);
        List<String> outputLines = new ArrayList<>();
        outputLines.add("LOANBAT-START");

        int totalRecords = 0;
        int totalApproved = 0;
        int totalReview = 0;
        int totalRejected = 0;
        BigDecimal sumPrincipal = ZERO_MONEY;
        BigDecimal sumPayable = ZERO_MONEY;

        for (String line : rawLines) {
            String padded = String.format("%-80s", line);
            String customerId = padded.substring(0, 10).trim();
            if (customerId.isEmpty() || "EOF".equals(customerId)) {
                break;
            }

            totalRecords++;
            BigDecimal principal = parseImpliedDecimal(padded.substring(10, 21));
            int termMonths = Integer.parseInt(padded.substring(21, 24).trim());
            int creditScore = Integer.parseInt(padded.substring(24, 27).trim());
            BigDecimal annualIncome = parseImpliedDecimal(padded.substring(27, 38));

            RecordResult res = evaluate(customerId, principal, termMonths, creditScore, annualIncome);
            outputLines.add(res.toLoanResLine());

            switch (res.status()) {
                case "APPROVED" -> {
                    totalApproved++;
                    sumPrincipal = sumPrincipal.add(principal).setScale(2, RoundingMode.HALF_UP);
                    sumPayable = sumPayable.add(res.totalPayable()).setScale(2, RoundingMode.HALF_UP);
                }
                case "MANUAL_REVIEW" -> totalReview++;
                default -> totalRejected++;
            }
        }

        BatchSummary summary = new BatchSummary(
                totalRecords,
                totalApproved,
                totalReview,
                totalRejected,
                sumPrincipal,
                sumPayable
        );
        outputLines.add(summary.toBatchSumLine());
        outputLines.add("LOANBAT-END");

        if (outputFile.getParent() != null) {
            Files.createDirectories(outputFile.getParent());
        }
        Files.write(outputFile, outputLines, StandardCharsets.UTF_8);
        return summary;
    }

    public RecordResult evaluate(
            String customerId,
            BigDecimal principal,
            int termMonths,
            int creditScore,
            BigDecimal annualIncome
    ) {
        if (principal.compareTo(C_MIN_PRINCIPAL) < 0 || principal.compareTo(C_MAX_PRINCIPAL) > 0) {
            return rejected(customerId, "INVALID_AMOUNT");
        }
        if (termMonths < C_MIN_TERM || termMonths > C_MAX_TERM) {
            return rejected(customerId, "INVALID_TERM");
        }
        if (creditScore < C_MIN_SCORE) {
            return rejected(customerId, "LOW_CREDIT_SCORE");
        }

        String riskTier;
        BigDecimal annualRate;
        if (creditScore >= C_TIER_A_SCORE) {
            riskTier = "A";
            annualRate = C_RATE_TIER_A;
        } else if (creditScore >= C_TIER_B_SCORE) {
            riskTier = "B";
            annualRate = C_RATE_TIER_B;
        } else {
            riskTier = "C";
            annualRate = C_RATE_TIER_C;
        }

        BigDecimal term = BigDecimal.valueOf(termMonths);
        BigDecimal feeAmount = principal.multiply(C_FEE_RATE).setScale(2, RoundingMode.HALF_UP);
        BigDecimal financedAmount = principal.add(feeAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal monthlyRate = annualRate.divide(TWELVE, 6, RoundingMode.HALF_UP);
        BigDecimal totalInterest = financedAmount
                .multiply(monthlyRate)
                .multiply(term)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPayable = financedAmount.add(totalInterest).setScale(2, RoundingMode.HALF_UP);
        BigDecimal monthlyPayment = totalPayable.divide(term, 2, RoundingMode.HALF_UP);

        BigDecimal monthlyIncome = annualIncome.divide(TWELVE, 2, RoundingMode.HALF_UP);
        BigDecimal maxPayment = monthlyIncome.multiply(C_MAX_DTI_RATIO).setScale(2, RoundingMode.HALF_UP);

        String status = monthlyPayment.compareTo(maxPayment) > 0 ? "MANUAL_REVIEW" : "APPROVED";
        String reason = monthlyPayment.compareTo(maxPayment) > 0 ? "HIGH_DTI_RATIO" : "OK";

        return new RecordResult(
                customerId,
                status,
                reason,
                riskTier,
                annualRate,
                feeAmount,
                totalInterest,
                totalPayable,
                monthlyPayment
        );
    }

    private static BigDecimal parseImpliedDecimal(String rawDigits) {
        return new BigDecimal(rawDigits.trim()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    private static RecordResult rejected(String customerId, String reason) {
        return new RecordResult(
                customerId,
                "REJECTED",
                reason,
                "-",
                ZERO_RATE,
                ZERO_MONEY,
                ZERO_MONEY,
                ZERO_MONEY,
                ZERO_MONEY
        );
    }

    public record RecordResult(
            String customerId,
            String status,
            String reason,
            String riskTier,
            BigDecimal annualInterestRate,
            BigDecimal originationFee,
            BigDecimal totalInterest,
            BigDecimal totalPayable,
            BigDecimal monthlyPayment
    ) {
        public String toLoanResLine() {
            return String.format(
                    Locale.US,
                    "LOANRES|%-10s|%-13s|%-16s|%s|%06.4f|%012.2f|%012.2f|%012.2f|%012.2f",
                    customerId,
                    status,
                    reason,
                    riskTier,
                    annualInterestRate,
                    originationFee,
                    totalInterest,
                    totalPayable,
                    monthlyPayment
            );
        }
    }

    public record BatchSummary(
            int totalRecords,
            int totalApproved,
            int totalReview,
            int totalRejected,
            BigDecimal sumApprovedPrincipal,
            BigDecimal sumApprovedPayable
    ) {
        public String toBatchSumLine() {
            return String.format(
                    Locale.US,
                    "BATCHSUM|%05d|%05d|%05d|%05d|%014.2f|%014.2f",
                    totalRecords,
                    totalApproved,
                    totalReview,
                    totalRejected,
                    sumApprovedPrincipal,
                    sumApprovedPayable
            );
        }
    }
}
