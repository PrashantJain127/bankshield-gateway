package com.bankshield.web;

import com.bankshield.core.Decision;
import com.bankshield.core.PaymentRecord;
import com.bankshield.core.PaymentRequest;
import com.bankshield.core.PaymentService;
import com.bankshield.core.PaymentStatus;
import java.security.Principal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For channels and the API gateway. Never returns the score or reasons: they would teach a fraudster what to avoid. */
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    public record PaymentReply(String paymentId, Decision decision, PaymentStatus status, String cbsReference, String message) {
        static PaymentReply of(PaymentRecord p) {
            return new PaymentReply(p.request().paymentId(), p.risk().decision(), p.status(), p.status() == PaymentStatus.POSTED ? p.cbsReference() : null, switch (p.status()) {
                case POSTED -> "Payment completed";
                case STEP_UP_REQUIRED -> "Extra customer check needed";
                case HELD, AWAITING_APPROVAL -> "Payment is under review; nothing has been debited";
                case APPROVED, SENDING, CBS_UNKNOWN -> "Payment is being processed; check its status and do not send it again with a new ID";
                case REJECTED, REFUSED, CBS_REJECTED -> "Payment was not made; nothing has been debited";
                case EXPIRED -> "The extra check expired; nothing has been debited";
            });
        }
    }

    public record StepUp(Boolean passed) { }

    private final PaymentService service;

    public PaymentController(PaymentService service) { this.service = service; }

    @PostMapping public ResponseEntity<PaymentReply> submit(@RequestBody PaymentRequest body, Principal user) { return reply(service.submit(body, user.getName())); }

    @GetMapping("/{id}") public ResponseEntity<PaymentReply> status(@PathVariable("id") String id) { return reply(service.get(id)); }

    @PostMapping("/{id}/step-up") public ResponseEntity<PaymentReply> stepUp(@PathVariable("id") String id, @RequestBody StepUp body, Principal user) {
        return reply(service.stepUpResult(id, Boolean.TRUE.equals(body.passed()), user.getName()));
    }

    /** 200 when finished, 202 while anything is still pending. */
    private static ResponseEntity<PaymentReply> reply(PaymentRecord p) {
        boolean done = switch (p.status()) { case POSTED, REJECTED, REFUSED, CBS_REJECTED, EXPIRED -> true; default -> false; };
        return ResponseEntity.status(done ? 200 : 202).body(PaymentReply.of(p));
    }
}
