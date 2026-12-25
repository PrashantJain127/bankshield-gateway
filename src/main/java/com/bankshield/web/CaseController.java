package com.bankshield.web;

import com.bankshield.core.PaymentRecord;
import com.bankshield.core.PaymentService;
import com.bankshield.core.PaymentStatus;
import com.bankshield.core.PaymentException;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For fraud staff. Shows the full evidence. */
@RestController
@RequestMapping("/api/v1")
public class CaseController {
    public record CaseDecision(String action, String reason) { }
    public record Approval(Boolean approve) { }

    private final PaymentService service;

    public CaseController(PaymentService service) { this.service = service; }

    @GetMapping("/cases") public List<PaymentRecord> list(@RequestParam(name = "status", defaultValue = "HELD") PaymentStatus status) { return service.list(status); }

    @GetMapping("/cases/{id}") public PaymentRecord one(@PathVariable("id") String id) { return service.get(id); }

    @PostMapping("/cases/{id}/decision") public PaymentRecord decide(@PathVariable("id") String id, @RequestBody CaseDecision b, Principal user) {
        if (!"RELEASE".equals(b.action()) && !"REFUSE".equals(b.action())) throw new PaymentException(PaymentException.Kind.INVALID, "action must be RELEASE or REFUSE");
        return service.decideCase(id, "RELEASE".equals(b.action()), b.reason(), user.getName());
    }

    @PostMapping("/cases/{id}/approval") public PaymentRecord approve(@PathVariable("id") String id, @RequestBody Approval b, Principal user) {
        if (b.approve() == null) throw new PaymentException(PaymentException.Kind.INVALID, "approve must be true or false");
        return service.approveCase(id, b.approve(), user.getName());
    }

    @GetMapping("/audit/verify") public Map<String, Object> verify() {
        long broken = service.firstBrokenAuditEntry();
        return Map.of("intact", broken == 0, "firstBrokenEntry", broken);
    }
}
