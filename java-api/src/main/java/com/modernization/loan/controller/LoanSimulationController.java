package com.modernization.loan.controller;

import com.modernization.loan.dto.LoanSimulationRequest;
import com.modernization.loan.dto.LoanSimulationResponse;
import com.modernization.loan.service.LoanCalculationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/loans")
@Validated
@Tag(name = "Loan Simulation", description = "Simulacao e aprovacao de emprestimos (modernizacao de LOANCALC.cbl)")
public class LoanSimulationController {

    private final LoanCalculationService loanCalculationService;

    public LoanSimulationController(LoanCalculationService loanCalculationService) {
        this.loanCalculationService = loanCalculationService;
    }

    @PostMapping("/simulate")
    @Operation(summary = "Simula um emprestimo individual")
    public ResponseEntity<LoanSimulationResponse> simulate(@Valid @RequestBody LoanSimulationRequest request) {
        return ResponseEntity.ok(loanCalculationService.simulate(request));
    }

    @PostMapping("/simulate/batch")
    @Operation(summary = "Simula um lote de emprestimos (equivalente ao processamento SYSIN em lote)")
    public ResponseEntity<List<LoanSimulationResponse>> simulateBatch(
            @NotEmpty(message = "A lista de simulacoes nao pode ser vazia")
            @RequestBody List<@Valid LoanSimulationRequest> requests) {
        return ResponseEntity.ok(loanCalculationService.simulateBatch(requests));
    }
}
