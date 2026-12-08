//LOANBAT  JOB (ACCT),'LOAN EOD BATCH',
//             CLASS=A,MSGCLASS=A,MSGLEVEL=(1,1),
//             USER=HERC01,PASSWORD=CUL8TR
//*=====================================================================
//* JOB: LOANBAT - PROCESSAMENTO BATCH NOTURNO (EOD) COM TOTALIZADORES
//* PROC: COBUCLG (OS/VS COBOL IKFCBL00 + LINKAGE EDITOR + GO)
//*=====================================================================
//STEP1    EXEC COBUCLG,PARM.COB='LOAD,NODECK'
//COB.SYSIN DD *
       IDENTIFICATION DIVISION.
       PROGRAM-ID. LOANBAT.
       AUTHOR. LEGACY-BANKING-BATCH.
      ******************************************************************
      * PROGRAMA: LOANBAT - FECHAMENTO NOTURNO (EOD) DE LOTE DE CREDITO
      * AMBIENTE: IBM OS/VS COBOL (ANSI-74) - MVS 3.8J (HERCULES TK5)
      * ENTRADA : SYSIN (CARTOES DE 80 BYTES - LAYOUT FIXO)
      * SAIDA   : SYSOUT (DETALHE LOANRES| + TRAILER BATCHSUM|)
      ******************************************************************
       ENVIRONMENT DIVISION.
       CONFIGURATION SECTION.
       SOURCE-COMPUTER. IBM-370.
       OBJECT-COMPUTER. IBM-370.

       DATA DIVISION.
       WORKING-STORAGE SECTION.
       01  WS-EOF-FLAG                 PIC X(01) VALUE 'N'.
           88  END-OF-INPUT            VALUE 'Y'.

       01  WS-IN-RECORD.
           05  IN-CUSTOMER-ID          PIC X(10).
           05  IN-PRINCIPAL            PIC 9(09)V99.
           05  IN-TERM-MONTHS          PIC 9(03).
           05  IN-CREDIT-SCORE         PIC 9(03).
           05  IN-ANNUAL-INCOME        PIC 9(09)V99.
           05  IN-FILLER               PIC X(42).

       01  WS-CONSTANTS.
           05  C-MIN-PRINCIPAL         PIC 9(09)V99 VALUE 1000.00.
           05  C-MAX-PRINCIPAL         PIC 9(09)V99 VALUE 500000.00.
           05  C-MIN-TERM              PIC 9(03)    VALUE 006.
           05  C-MAX-TERM              PIC 9(03)    VALUE 360.
           05  C-MIN-SCORE             PIC 9(03)    VALUE 500.
           05  C-TIER-A-SCORE          PIC 9(03)    VALUE 750.
           05  C-TIER-B-SCORE          PIC 9(03)    VALUE 650.
           05  C-RATE-TIER-A           PIC 9V9(04)  VALUE 0.0850.
           05  C-RATE-TIER-B           PIC 9V9(04)  VALUE 0.1250.
           05  C-RATE-TIER-C           PIC 9V9(04)  VALUE 0.1850.
           05  C-FEE-RATE              PIC 9V9(04)  VALUE 0.0150.
           05  C-MAX-DTI-RATIO         PIC 9V9(02)  VALUE 0.30.

       01  WS-WORK-FIELDS.
           05  WS-STATUS               PIC X(13)    VALUE SPACES.
           05  WS-REASON               PIC X(16)    VALUE SPACES.
           05  WS-RISK-TIER            PIC X(01)    VALUE SPACE.
           05  WS-ANNUAL-RATE          PIC 9V9(04)  VALUE ZERO.
           05  WS-MONTHLY-RATE         PIC 9V9(06)  VALUE ZERO.
           05  WS-FEE-AMOUNT           PIC 9(09)V99 VALUE ZERO.
           05  WS-FINANCED-AMOUNT      PIC 9(09)V99 VALUE ZERO.
           05  WS-TOTAL-INTEREST       PIC 9(09)V99 VALUE ZERO.
           05  WS-TOTAL-PAYABLE        PIC 9(09)V99 VALUE ZERO.
           05  WS-MONTHLY-PAYMENT      PIC 9(09)V99 VALUE ZERO.
           05  WS-MONTHLY-INCOME       PIC 9(09)V99 VALUE ZERO.
           05  WS-MAX-PAYMENT          PIC 9(09)V99 VALUE ZERO.

       01  WS-TOTALS.
           05  WS-TOT-RECORDS          PIC 9(05)    VALUE ZERO.
           05  WS-TOT-APPROVED         PIC 9(05)    VALUE ZERO.
           05  WS-TOT-REVIEW           PIC 9(05)    VALUE ZERO.
           05  WS-TOT-REJECTED         PIC 9(05)    VALUE ZERO.
           05  WS-SUM-PRINCIPAL        PIC 9(11)V99 VALUE ZERO.
           05  WS-SUM-PAYABLE          PIC 9(11)V99 VALUE ZERO.

       01  WS-OUT-LINE.
           05  FILLER                  PIC X(08)    VALUE 'LOANRES|'.
           05  OUT-CUSTOMER-ID         PIC X(10).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-STATUS              PIC X(13).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-REASON              PIC X(16).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-RISK-TIER           PIC X(01).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-ANNUAL-RATE         PIC 9.9999.
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-FEE-AMOUNT          PIC 9(09).99.
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-TOTAL-INTEREST      PIC 9(09).99.
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-TOTAL-PAYABLE       PIC 9(09).99.
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  OUT-MONTHLY-PAYMENT     PIC 9(09).99.

       01  WS-SUM-LINE.
           05  FILLER                  PIC X(09)    VALUE 'BATCHSUM|'.
           05  SUM-RECORDS             PIC 9(05).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  SUM-APPROVED            PIC 9(05).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  SUM-REVIEW              PIC 9(05).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  SUM-REJECTED            PIC 9(05).
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  SUM-PRINCIPAL           PIC 9(11).99.
           05  FILLER                  PIC X(01)    VALUE '|'.
           05  SUM-PAYABLE             PIC 9(11).99.

       PROCEDURE DIVISION.
       0000-MAIN.
           DISPLAY 'LOANBAT-START'.
           PERFORM 1000-READ-INPUT.
           PERFORM 2000-PROCESS-RECORD UNTIL END-OF-INPUT.
           PERFORM 3000-WRITE-SUMMARY.
           DISPLAY 'LOANBAT-END'.
           STOP RUN.

       1000-READ-INPUT.
           MOVE SPACES TO WS-IN-RECORD.
           ACCEPT WS-IN-RECORD FROM SYSIN.
           IF IN-CUSTOMER-ID = 'EOF       '
              OR IN-CUSTOMER-ID = SPACES
               MOVE 'Y' TO WS-EOF-FLAG.

       2000-PROCESS-RECORD.
           ADD 1 TO WS-TOT-RECORDS.
           PERFORM 2100-RESET-WORK-FIELDS.
           PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.
           PERFORM 2800-ACCUMULATE-TOTALS.
           PERFORM 2900-WRITE-OUTPUT.
           PERFORM 1000-READ-INPUT.

       2100-RESET-WORK-FIELDS.
           MOVE SPACES TO WS-STATUS WS-REASON.
           MOVE '-'    TO WS-RISK-TIER.
           MOVE ZERO   TO WS-ANNUAL-RATE
                          WS-MONTHLY-RATE
                          WS-FEE-AMOUNT
                          WS-FINANCED-AMOUNT
                          WS-TOTAL-INTEREST
                          WS-TOTAL-PAYABLE
                          WS-MONTHLY-PAYMENT
                          WS-MONTHLY-INCOME
                          WS-MAX-PAYMENT.

       2200-VALIDATE-AND-CALCULATE.
           IF IN-PRINCIPAL < C-MIN-PRINCIPAL
              OR IN-PRINCIPAL > C-MAX-PRINCIPAL
               MOVE 'REJECTED'       TO WS-STATUS
               MOVE 'INVALID_AMOUNT' TO WS-REASON
               GO TO 2200-EXIT.

           IF IN-TERM-MONTHS < C-MIN-TERM
              OR IN-TERM-MONTHS > C-MAX-TERM
               MOVE 'REJECTED'       TO WS-STATUS
               MOVE 'INVALID_TERM'   TO WS-REASON
               GO TO 2200-EXIT.

           IF IN-CREDIT-SCORE < C-MIN-SCORE
               MOVE 'REJECTED'         TO WS-STATUS
               MOVE 'LOW_CREDIT_SCORE' TO WS-REASON
               GO TO 2200-EXIT.

           PERFORM 2300-ASSIGN-RISK-TIER.
           PERFORM 2400-COMPUTE-LOAN.
           PERFORM 2500-EVALUATE-DTI.
       2200-EXIT.
           EXIT.

       2300-ASSIGN-RISK-TIER.
           IF IN-CREDIT-SCORE NOT < C-TIER-A-SCORE
               MOVE 'A'           TO WS-RISK-TIER
               MOVE C-RATE-TIER-A TO WS-ANNUAL-RATE
           ELSE
               IF IN-CREDIT-SCORE NOT < C-TIER-B-SCORE
                   MOVE 'B'           TO WS-RISK-TIER
                   MOVE C-RATE-TIER-B TO WS-ANNUAL-RATE
               ELSE
                   MOVE 'C'           TO WS-RISK-TIER
                   MOVE C-RATE-TIER-C TO WS-ANNUAL-RATE.

       2400-COMPUTE-LOAN.
           COMPUTE WS-FEE-AMOUNT ROUNDED =
               IN-PRINCIPAL * C-FEE-RATE.
           COMPUTE WS-FINANCED-AMOUNT =
               IN-PRINCIPAL + WS-FEE-AMOUNT.
           COMPUTE WS-MONTHLY-RATE ROUNDED =
               WS-ANNUAL-RATE / 12.
           COMPUTE WS-TOTAL-INTEREST ROUNDED =
               WS-FINANCED-AMOUNT * WS-MONTHLY-RATE * IN-TERM-MONTHS.
           COMPUTE WS-TOTAL-PAYABLE =
               WS-FINANCED-AMOUNT + WS-TOTAL-INTEREST.
           COMPUTE WS-MONTHLY-PAYMENT ROUNDED =
               WS-TOTAL-PAYABLE / IN-TERM-MONTHS.

       2500-EVALUATE-DTI.
           COMPUTE WS-MONTHLY-INCOME ROUNDED =
               IN-ANNUAL-INCOME / 12.
           COMPUTE WS-MAX-PAYMENT ROUNDED =
               WS-MONTHLY-INCOME * C-MAX-DTI-RATIO.
           IF WS-MONTHLY-PAYMENT > WS-MAX-PAYMENT
               MOVE 'MANUAL_REVIEW'  TO WS-STATUS
               MOVE 'HIGH_DTI_RATIO' TO WS-REASON
           ELSE
               MOVE 'APPROVED'       TO WS-STATUS
               MOVE 'OK'             TO WS-REASON.

       2800-ACCUMULATE-TOTALS.
           IF WS-STATUS = 'APPROVED     '
               ADD 1               TO WS-TOT-APPROVED
               ADD IN-PRINCIPAL    TO WS-SUM-PRINCIPAL
               ADD WS-TOTAL-PAYABLE TO WS-SUM-PAYABLE
           ELSE
               IF WS-STATUS = 'MANUAL_REVIEW'
                   ADD 1           TO WS-TOT-REVIEW
               ELSE
                   ADD 1           TO WS-TOT-REJECTED.

       2900-WRITE-OUTPUT.
           MOVE IN-CUSTOMER-ID      TO OUT-CUSTOMER-ID.
           MOVE WS-STATUS           TO OUT-STATUS.
           MOVE WS-REASON           TO OUT-REASON.
           MOVE WS-RISK-TIER        TO OUT-RISK-TIER.
           MOVE WS-ANNUAL-RATE      TO OUT-ANNUAL-RATE.
           MOVE WS-FEE-AMOUNT       TO OUT-FEE-AMOUNT.
           MOVE WS-TOTAL-INTEREST   TO OUT-TOTAL-INTEREST.
           MOVE WS-TOTAL-PAYABLE    TO OUT-TOTAL-PAYABLE.
           MOVE WS-MONTHLY-PAYMENT  TO OUT-MONTHLY-PAYMENT.
           DISPLAY WS-OUT-LINE.

       3000-WRITE-SUMMARY.
           MOVE WS-TOT-RECORDS      TO SUM-RECORDS.
           MOVE WS-TOT-APPROVED     TO SUM-APPROVED.
           MOVE WS-TOT-REVIEW       TO SUM-REVIEW.
           MOVE WS-TOT-REJECTED     TO SUM-REJECTED.
           MOVE WS-SUM-PRINCIPAL    TO SUM-PRINCIPAL.
           MOVE WS-SUM-PAYABLE      TO SUM-PAYABLE.
           DISPLAY WS-SUM-LINE.
/*
//GO.SYSOUT DD SYSOUT=A
//GO.SYSIN  DD *
CUST0000010000100000002478000012000000
CUST0000020000500000003670000018000000
CUST0000030000250000004855000006000000
CUST0000040000800000001276000004800000
CUST0000050000005000001280000010000000
CUST0000060000150000000375000012000000
CUST0000070000150000002445000012000000
EOF
/*
//
