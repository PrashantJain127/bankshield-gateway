package com.bankshield.web;

import com.bankshield.core.PaymentException;
import com.bankshield.jdbc.JdbcPaymentStore;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(PaymentException.class) ProblemDetail payment(PaymentException e) {
        HttpStatus s = switch (e.kind()) { case INVALID -> HttpStatus.BAD_REQUEST; case NOT_FOUND -> HttpStatus.NOT_FOUND; case CONFLICT -> HttpStatus.CONFLICT; case FORBIDDEN -> HttpStatus.FORBIDDEN; };
        return ProblemDetail.forStatusAndDetail(s, e.getMessage());
    }

    @ExceptionHandler(JdbcPaymentStore.StoreException.class) ProblemDetail store(JdbcPaymentStore.StoreException e) {
        System.getLogger(ApiErrors.class.getName()).log(System.Logger.Level.ERROR, "Database error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Try again with the same payment ID, or check its status first");
    }
}
