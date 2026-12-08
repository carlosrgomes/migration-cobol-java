package com.modernization.loan;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@OpenAPIDefinition(
        info = @Info(
                title = "Loan Calculation API",
                version = "1.0.0",
                description = "Modernized Java 21 REST API migrated from legacy IBM OS/VS COBOL LOANCALC (MVS 3.8j)"
        )
)
public class LoanApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(LoanApiApplication.class, args);
    }
}
