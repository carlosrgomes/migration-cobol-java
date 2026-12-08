package com.modernization.loan;

import com.modernization.loan.controller.LoanSimulationController;
import com.modernization.loan.exception.GlobalExceptionHandler;
import com.modernization.loan.service.LoanCalculationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = LoanSimulationController.class)
@Import({LoanCalculationService.class, GlobalExceptionHandler.class})
class LoanSimulationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("POST /api/v1/loans/simulate retorna 200 com todos os campos exatos")
    void shouldSimulateSingleLoan() throws Exception {
        String body = """
                {
                  "customerId": "CUST000001",
                  "principal": 10000.00,
                  "termMonths": 24,
                  "creditScore": 780,
                  "annualIncome": 120000.00
                }
                """;

        mockMvc.perform(post("/api/v1/loans/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value("CUST000001"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.reason").value("OK"))
                .andExpect(jsonPath("$.riskTier").value("A"))
                .andExpect(jsonPath("$.annualInterestRate").value(0.0850))
                .andExpect(jsonPath("$.originationFee").value(150.00))
                .andExpect(jsonPath("$.totalInterest").value(1725.42))
                .andExpect(jsonPath("$.totalPayable").value(11875.42))
                .andExpect(jsonPath("$.monthlyPayment").value(494.81));
    }

    @Test
    @DisplayName("POST /api/v1/loans/simulate/batch retorna 200 com lista de simulacoes")
    void shouldSimulateBatchLoans() throws Exception {
        String body = """
                [
                  {
                    "customerId": "CUST000001",
                    "principal": 10000.00,
                    "termMonths": 24,
                    "creditScore": 780,
                    "annualIncome": 120000.00
                  },
                  {
                    "customerId": "CUST000005",
                    "principal": 500.00,
                    "termMonths": 12,
                    "creditScore": 800,
                    "annualIncome": 100000.00
                  }
                ]
                """;

        mockMvc.perform(post("/api/v1/loans/simulate/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("APPROVED"))
                .andExpect(jsonPath("$[1].status").value("REJECTED"))
                .andExpect(jsonPath("$[1].reason").value("INVALID_AMOUNT"));
    }

    @Test
    @DisplayName("POST /api/v1/loans/simulate retorna HTTP 400 ProblemDetail RFC 7807 quando campos obrigatorios faltam")
    void shouldReturnProblemDetailOnValidationError() throws Exception {
        String invalidBody = """
                {
                  "customerId": "",
                  "principal": null,
                  "termMonths": 24,
                  "creditScore": 780,
                  "annualIncome": 120000.00
                }
                """;

        mockMvc.perform(post("/api/v1/loans/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Validation Error"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.customerId").exists())
                .andExpect(jsonPath("$.errors.principal").exists());
    }
}
