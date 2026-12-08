package com.modernization.loan;

import com.modernization.loan.dto.LoanSimulationRequest;
import com.modernization.loan.dto.LoanSimulationResponse;
import com.modernization.loan.service.LoanCalculationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LoanCalculationServiceTest {

    private LoanCalculationService service;

    @BeforeEach
    void setUp() {
        service = new LoanCalculationService();
    }

    // -------------------------------------------------------------------------
    // 7 cenarios oficiais do GO.SYSIN de LOANCALC.jcl
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("CUST000001 - Tier A aprovado (principal 10000, 24m, score 780, renda 120000)")
    void shouldApproveTierACust000001() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000001", new BigDecimal("10000.00"), 24, 780, new BigDecimal("120000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000001", "APPROVED", "OK", "A",
                "0.0850", "150.00", "1725.42", "11875.42", "494.81");
    }

    @Test
    @DisplayName("CUST000002 - Tier B aprovado com arredondamento HALF_UP na parcela (1938.385 -> 1938.39)")
    void shouldApproveTierBCust000002() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000002", new BigDecimal("50000.00"), 36, 700, new BigDecimal("180000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000002", "APPROVED", "OK", "B",
                "0.1250", "750.00", "19031.86", "69781.86", "1938.39");
    }

    @Test
    @DisplayName("CUST000003 - Tier C aprovado (principal 25000, 48m, score 550, renda 60000)")
    void shouldApproveTierCCust000003() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000003", new BigDecimal("25000.00"), 48, 550, new BigDecimal("60000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000003", "APPROVED", "OK", "C",
                "0.1850", "375.00", "18777.91", "44152.91", "919.85");
    }

    @Test
    @DisplayName("CUST000004 - Tier A revisao manual por DTI acima de 30%")
    void shouldFlagManualReviewHighDtiCust000004() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000004", new BigDecimal("80000.00"), 12, 760, new BigDecimal("48000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000004", "MANUAL_REVIEW", "HIGH_DTI_RATIO", "A",
                "0.0850", "1200.00", "6901.68", "88101.68", "7341.81");
    }

    @Test
    @DisplayName("CUST000005 - Rejeitado por valor abaixo do minimo (500.00 < 1000.00)")
    void shouldRejectInvalidAmountCust000005() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000005", new BigDecimal("500.00"), 12, 800, new BigDecimal("100000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000005", "REJECTED", "INVALID_AMOUNT", "-",
                "0.0000", "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    @DisplayName("CUST000006 - Rejeitado por prazo abaixo do minimo (3 < 6)")
    void shouldRejectInvalidTermCust000006() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000006", new BigDecimal("15000.00"), 3, 750, new BigDecimal("120000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000006", "REJECTED", "INVALID_TERM", "-",
                "0.0000", "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    @DisplayName("CUST000007 - Rejeitado por score abaixo do minimo (450 < 500)")
    void shouldRejectLowCreditScoreCust000007() {
        LoanSimulationRequest req = new LoanSimulationRequest(
                "CUST000007", new BigDecimal("15000.00"), 24, 450, new BigDecimal("120000.00"));

        LoanSimulationResponse res = service.simulate(req);

        assertResponse(res, "CUST000007", "REJECTED", "LOW_CREDIT_SCORE", "-",
                "0.0000", "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    @DisplayName("Simulacao em lote processa os 7 cenarios preservando a ordem")
    void shouldProcessBatchOfAllSevenJclScenarios() {
        List<LoanSimulationRequest> batch = List.of(
                new LoanSimulationRequest("CUST000001", new BigDecimal("10000.00"), 24, 780, new BigDecimal("120000.00")),
                new LoanSimulationRequest("CUST000002", new BigDecimal("50000.00"), 36, 700, new BigDecimal("180000.00")),
                new LoanSimulationRequest("CUST000003", new BigDecimal("25000.00"), 48, 550, new BigDecimal("60000.00")),
                new LoanSimulationRequest("CUST000004", new BigDecimal("80000.00"), 12, 760, new BigDecimal("48000.00")),
                new LoanSimulationRequest("CUST000005", new BigDecimal("500.00"), 12, 800, new BigDecimal("100000.00")),
                new LoanSimulationRequest("CUST000006", new BigDecimal("15000.00"), 3, 750, new BigDecimal("120000.00")),
                new LoanSimulationRequest("CUST000007", new BigDecimal("15000.00"), 24, 450, new BigDecimal("120000.00"))
        );

        List<LoanSimulationResponse> results = service.simulateBatch(batch);

        assertThat(results).hasSize(7);
        assertThat(results).extracting(LoanSimulationResponse::status)
                .containsExactly("APPROVED", "APPROVED", "APPROVED", "MANUAL_REVIEW", "REJECTED", "REJECTED", "REJECTED");
    }

    // -------------------------------------------------------------------------
    // Testes de borda (limites exatos e precedencia de validacao)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Bordas de principal: 1000.00 e 500000.00 validos; 999.99 e 500000.01 rejeitados")
    void shouldRespectPrincipalBoundaries() {
        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000001", new BigDecimal("1000.00"), 6, 750, new BigDecimal("120000.00"))).status())
                .isEqualTo("APPROVED");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000002", new BigDecimal("500000.00"), 360, 750, new BigDecimal("500000.00"))).status())
                .isEqualTo("APPROVED");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000003", new BigDecimal("999.99"), 12, 750, new BigDecimal("120000.00"))).reason())
                .isEqualTo("INVALID_AMOUNT");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000004", new BigDecimal("500000.01"), 12, 750, new BigDecimal("120000.00"))).reason())
                .isEqualTo("INVALID_AMOUNT");
    }

    @Test
    @DisplayName("Bordas de prazo: 6 e 360 validos; 5 e 361 rejeitados")
    void shouldRespectTermBoundaries() {
        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000005", new BigDecimal("1000.00"), 6, 750, new BigDecimal("120000.00"))).status())
                .isEqualTo("APPROVED");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000006", new BigDecimal("1000.00"), 360, 750, new BigDecimal("120000.00"))).status())
                .isEqualTo("APPROVED");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000007", new BigDecimal("1000.00"), 5, 750, new BigDecimal("120000.00"))).reason())
                .isEqualTo("INVALID_TERM");

        assertThat(service.simulate(new LoanSimulationRequest(
                "EDGE000008", new BigDecimal("1000.00"), 361, 750, new BigDecimal("120000.00"))).reason())
                .isEqualTo("INVALID_TERM");
    }

    @Test
    @DisplayName("Bordas de score de credito: 499 rejeitado, 500/649 Tier C, 650/749 Tier B, 750 Tier A")
    void shouldRespectCreditScoreBoundaries() {
        assertThat(service.simulate(new LoanSimulationRequest(
                "SCORE499", new BigDecimal("10000.00"), 24, 499, new BigDecimal("120000.00"))).reason())
                .isEqualTo("LOW_CREDIT_SCORE");

        LoanSimulationResponse s500 = service.simulate(new LoanSimulationRequest(
                "SCORE500", new BigDecimal("10000.00"), 24, 500, new BigDecimal("120000.00")));
        assertThat(s500.riskTier()).isEqualTo("C");
        assertThat(s500.annualInterestRate()).isEqualByComparingTo("0.1850");

        LoanSimulationResponse s649 = service.simulate(new LoanSimulationRequest(
                "SCORE649", new BigDecimal("10000.00"), 24, 649, new BigDecimal("120000.00")));
        assertThat(s649.riskTier()).isEqualTo("C");

        LoanSimulationResponse s650 = service.simulate(new LoanSimulationRequest(
                "SCORE650", new BigDecimal("10000.00"), 24, 650, new BigDecimal("120000.00")));
        assertThat(s650.riskTier()).isEqualTo("B");
        assertThat(s650.annualInterestRate()).isEqualByComparingTo("0.1250");

        LoanSimulationResponse s749 = service.simulate(new LoanSimulationRequest(
                "SCORE749", new BigDecimal("10000.00"), 24, 749, new BigDecimal("120000.00")));
        assertThat(s749.riskTier()).isEqualTo("B");

        LoanSimulationResponse s750 = service.simulate(new LoanSimulationRequest(
                "SCORE750", new BigDecimal("10000.00"), 24, 750, new BigDecimal("120000.00")));
        assertThat(s750.riskTier()).isEqualTo("A");
        assertThat(s750.annualInterestRate()).isEqualByComparingTo("0.0850");
    }

    @Test
    @DisplayName("Precedencia de validacao identica ao 2200-VALIDATE-AND-CALCULATE")
    void shouldFollowCobolValidationOrder() {
        // Principal invalido + prazo invalido + score baixo -> INVALID_AMOUNT primeiro
        LoanSimulationResponse res1 = service.simulate(new LoanSimulationRequest(
                "PREC000001", new BigDecimal("100.00"), 2, 300, new BigDecimal("120000.00")));
        assertThat(res1.status()).isEqualTo("REJECTED");
        assertThat(res1.reason()).isEqualTo("INVALID_AMOUNT");

        // Principal valido + prazo invalido + score baixo -> INVALID_TERM antes de LOW_CREDIT_SCORE
        LoanSimulationResponse res2 = service.simulate(new LoanSimulationRequest(
                "PREC000002", new BigDecimal("10000.00"), 2, 300, new BigDecimal("120000.00")));
        assertThat(res2.status()).isEqualTo("REJECTED");
        assertThat(res2.reason()).isEqualTo("INVALID_TERM");
    }

    @Test
    @DisplayName("Borda exata de DTI: parcela igual ao limite de 30% aprova; acima vai para MANUAL_REVIEW")
    void shouldRespectExactDtiBoundary() {
        // Para CUST000001, monthlyPayment = 494.81.
        // Para maxPayment = 494.81: monthlyIncome = 1649.37 -> 1649.37 * 0.30 = 494.811 -> 494.81.
        // annualIncome = 1649.37 * 12 = 19792.44 -> monthlyIncome = 1649.37 -> maxPayment = 494.81 (APPROVED).
        LoanSimulationResponse exact = service.simulate(new LoanSimulationRequest(
                "DTI_EXACT", new BigDecimal("10000.00"), 24, 780, new BigDecimal("19792.44")));
        assertThat(exact.monthlyPayment()).isEqualByComparingTo("494.81");
        assertThat(exact.status()).isEqualTo("APPROVED");
        assertThat(exact.reason()).isEqualTo("OK");

        // annualIncome = 19791.96 -> monthlyIncome = 1649.33 -> maxPayment = 494.799 -> 494.80 < 494.81 (MANUAL_REVIEW).
        LoanSimulationResponse over = service.simulate(new LoanSimulationRequest(
                "DTI_OVER", new BigDecimal("10000.00"), 24, 780, new BigDecimal("19791.96")));
        assertThat(over.monthlyPayment()).isEqualByComparingTo("494.81");
        assertThat(over.status()).isEqualTo("MANUAL_REVIEW");
        assertThat(over.reason()).isEqualTo("HIGH_DTI_RATIO");
    }

    private void assertResponse(
            LoanSimulationResponse actual,
            String customerId,
            String status,
            String reason,
            String riskTier,
            String annualInterestRate,
            String originationFee,
            String totalInterest,
            String totalPayable,
            String monthlyPayment
    ) {
        assertThat(actual.customerId()).isEqualTo(customerId);
        assertThat(actual.status()).isEqualTo(status);
        assertThat(actual.reason()).isEqualTo(reason);
        assertThat(actual.riskTier()).isEqualTo(riskTier);
        assertThat(actual.annualInterestRate()).isEqualTo(new BigDecimal(annualInterestRate));
        assertThat(actual.originationFee()).isEqualTo(new BigDecimal(originationFee));
        assertThat(actual.totalInterest()).isEqualTo(new BigDecimal(totalInterest));
        assertThat(actual.totalPayable()).isEqualTo(new BigDecimal(totalPayable));
        assertThat(actual.monthlyPayment()).isEqualTo(new BigDecimal(monthlyPayment));
    }
}
