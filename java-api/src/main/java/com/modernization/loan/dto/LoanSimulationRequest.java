package com.modernization.loan.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

@Schema(description = "Dados de entrada para simulacao de emprestimo (equivalente ao layout SYSIN de LOANCALC.cbl)")
public record LoanSimulationRequest(
        @Schema(description = "Identificador do cliente (COBOL IN-CUSTOMER-ID PIC X(10))", example = "CUST000001")
        @NotBlank(message = "customerId e obrigatorio")
        String customerId,

        @Schema(description = "Valor principal solicitado (COBOL IN-PRINCIPAL PIC 9(09)V99)", example = "10000.00")
        @NotNull(message = "principal e obrigatorio")
        BigDecimal principal,

        @Schema(description = "Prazo em meses (COBOL IN-TERM-MONTHS PIC 9(03))", example = "24")
        @NotNull(message = "termMonths e obrigatorio")
        Integer termMonths,

        @Schema(description = "Score de credito do cliente (COBOL IN-CREDIT-SCORE PIC 9(03))", example = "780")
        @NotNull(message = "creditScore e obrigatorio")
        Integer creditScore,

        @Schema(description = "Renda anual bruta do cliente (COBOL IN-ANNUAL-INCOME PIC 9(09)V99)", example = "120000.00")
        @NotNull(message = "annualIncome e obrigatorio")
        BigDecimal annualIncome
) {
}
