package com.bankshield.cbs;

import com.bankshield.core.CbsClient;
import com.bankshield.core.PaymentRequest;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Sends cleared payments to core banking over HTTP. The paths and fields below are placeholders: map them to the
 * bank's own FLEXCUBE service. The rule that must not change: anything except a clear yes or no is UNKNOWN.
 */
public class HttpCbsClient implements CbsClient {
    record DebitRequest(String paymentId, String debitAccountToken, String beneficiaryToken, BigDecimal amount, String currency, String rail) { }
    public record DebitReply(String status, String reference) { }

    private final RestClient rest;

    public HttpCbsClient(String baseUrl, String token, Duration connectTimeout, Duration readTimeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        factory.setReadTimeout(readTimeout);
        rest = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).defaultHeader("Authorization", "Bearer " + token).build();
    }

    @Override public Result post(PaymentRequest p) {
        try {
            return read(rest.post().uri("/payments").header("Idempotency-Key", p.paymentId()).contentType(MediaType.APPLICATION_JSON)
                    .body(new DebitRequest(p.paymentId(), p.debitAccountToken(), p.beneficiaryToken(), p.amount(), p.currency(), p.rail()))
                    .retrieve().body(DebitReply.class));
        } catch (HttpClientErrorException e) {
            // Only these mean CBS looked at the payment and refused it. Others, such as 401, 408, 409 or 429, prove nothing.
            int s = e.getStatusCode().value();
            return s == 400 || s == 422 ? new Result(Outcome.REJECTED, "HTTP_" + s) : new Result(Outcome.UNKNOWN, null);
        } catch (RestClientException e) {
            return new Result(Outcome.UNKNOWN, null);
        }
    }

    @Override public Result inquire(String id) {
        try {
            return read(rest.get().uri("/payments/{id}", id).retrieve().body(DebitReply.class));
        } catch (HttpClientErrorException.NotFound e) {
            return new Result(Outcome.NOT_FOUND, null);
        } catch (RestClientException e) {
            return new Result(Outcome.UNKNOWN, null);
        }
    }

    private static Result read(DebitReply r) {
        if (r == null || r.status() == null) return new Result(Outcome.UNKNOWN, null);
        return switch (r.status()) {
            case "POSTED" -> new Result(Outcome.POSTED, r.reference());
            case "REJECTED" -> new Result(Outcome.REJECTED, r.reference());
            default -> new Result(Outcome.UNKNOWN, null);
        };
    }
}
