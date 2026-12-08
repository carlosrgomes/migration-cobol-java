package com.modernization.loan.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Resultado da simulacao de emprestimo (equivalente a linha LOANRES| de LOANCALC.cbl)")
public record LoanSimulationResponse(
        @Schema(description = "Identificador do cliente", example = "CUST000001")
        String customerId,

        @Schema(description = "Status da decisao: APPROVED, MANUAL_REVIEW ou REJECTED", example = "APPROVED")
        String status,

        @Schema(description = "Motivo da decisao: OK, HIGH_DTI_RATIO, INVALID_AMOUNT, INVALID_TERM ou LOW_CREDIT_SCORE", example = "OK")
        String reason,

        @Schema(description = "Faixa de risco atribuida: A, B, C ou - (quando rejeitado)", example = "A")
        String riskTier,

        @Schema(description = "Taxa de juros anual (escala 4, PIC 9V9(04))", example = "0.0850")
        BigDecimal annualInterestRate,

        @Schema(description = "Taxa de originacao de 1,5% (escala 2, PIC 9(09)V99)", example = "150.00")
        BigDecimal originationFee,

        @Schema(description = "Total de juros calculado (escala 2, PIC 9(09)V99)", example = "1725.42")
        BigDecimal totalInterest,

        @Schema(description = "Valor total a pagar (escala 2, PIC 9(09)V99)", example = "11875.42")
        BigDecimal totalPayable,

        @Schema(description = "Valor da parcela mensal (escala 2, PIC 9(09)V99)", example = "494.81")
        BigDecimal monthlyPayment
) {
}
