package com.modernization.loan.service;

import com.modernization.loan.dto.LoanSimulationRequest;
import com.modernization.loan.dto.LoanSimulationResponse;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Motor de calculo e aprovacao de emprestimo migrado do programa COBOL LOANCALC (MVS 3.8j).
 * Replica exatamente as escalas PIC e arredondamentos COMPUTE ... ROUNDED (RoundingMode.HALF_UP).
 */
@Service
public class LoanCalculationService {

    // WS-CONSTANTS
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
    private static final BigDecimal ZERO_RATE = new BigDecimal("0.0000");
    private static final BigDecimal ZERO_AMOUNT = new BigDecimal("0.00");

    private static final int MONEY_SCALE = 2;
    private static final int MONTHLY_RATE_SCALE = 6;

    /**
     * Executa a simulacao para um unico registro (2000-PROCESS-RECORD).
     */
    public LoanSimulationResponse simulate(LoanSimulationRequest request) {
        String customerId = request.customerId().trim();
        BigDecimal principal = request.principal().setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        int termMonths = request.termMonths();
        int creditScore = request.creditScore();
        BigDecimal annualIncome = request.annualIncome().setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        // 2200-VALIDATE-AND-CALCULATE
        if (principal.compareTo(C_MIN_PRINCIPAL) < 0 || principal.compareTo(C_MAX_PRINCIPAL) > 0) {
            return rejected(customerId, "INVALID_AMOUNT");
        }

        if (termMonths < C_MIN_TERM || termMonths > C_MAX_TERM) {
            return rejected(customerId, "INVALID_TERM");
        }

        if (creditScore < C_MIN_SCORE) {
            return rejected(customerId, "LOW_CREDIT_SCORE");
        }

        // 2300-ASSIGN-RISK-TIER
        RiskAssignment risk = assignRiskTier(creditScore);

        // 2400-COMPUTE-LOAN
        BigDecimal feeAmount = principal
                .multiply(C_FEE_RATE)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal financedAmount = principal
                .add(feeAmount)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal monthlyRate = risk.annualRate()
                .divide(TWELVE, MONTHLY_RATE_SCALE, RoundingMode.HALF_UP);

        BigDecimal totalInterest = financedAmount
                .multiply(monthlyRate)
                .multiply(BigDecimal.valueOf(termMonths))
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal totalPayable = financedAmount
                .add(totalInterest)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal monthlyPayment = totalPayable
                .divide(BigDecimal.valueOf(termMonths), MONEY_SCALE, RoundingMode.HALF_UP);

        // 2500-EVALUATE-DTI
        BigDecimal monthlyIncome = annualIncome
                .divide(TWELVE, MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal maxPayment = monthlyIncome
                .multiply(C_MAX_DTI_RATIO)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        String status;
        String reason;
        if (monthlyPayment.compareTo(maxPayment) > 0) {
            status = "MANUAL_REVIEW";
            reason = "HIGH_DTI_RATIO";
        } else {
            status = "APPROVED";
            reason = "OK";
        }

        // 2900-WRITE-OUTPUT
        return new LoanSimulationResponse(
                customerId,
                status,
                reason,
                risk.tier(),
                risk.annualRate(),
                feeAmount,
                totalInterest,
                totalPayable,
                monthlyPayment
        );
    }

    /**
     * Executa a simulacao em lote (0000-MAIN / 2000-PROCESS-RECORD UNTIL END-OF-INPUT).
     */
    public List<LoanSimulationResponse> simulateBatch(List<LoanSimulationRequest> requests) {
        return requests.stream()
                .map(this::simulate)
                .toList();
    }

    private RiskAssignment assignRiskTier(int creditScore) {
        if (creditScore >= C_TIER_A_SCORE) {
            return new RiskAssignment("A", C_RATE_TIER_A);
        }
        if (creditScore >= C_TIER_B_SCORE) {
            return new RiskAssignment("B", C_RATE_TIER_B);
        }
        return new RiskAssignment("C", C_RATE_TIER_C);
    }

    private LoanSimulationResponse rejected(String customerId, String reason) {
        return new LoanSimulationResponse(
                customerId,
                "REJECTED",
                reason,
                "-",
                ZERO_RATE,
                ZERO_AMOUNT,
                ZERO_AMOUNT,
                ZERO_AMOUNT,
                ZERO_AMOUNT
        );
    }

    private record RiskAssignment(String tier, BigDecimal annualRate) {
    }
}
