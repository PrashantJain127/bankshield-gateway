package com.bankshield;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Starts the whole application in the demo profile and calls it over HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class ApplicationTest {
    @Value("${local.server.port}") int port;

    HttpResponse<String> call(String user, String method, String path, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (user != null) b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((user + ":" + user).getBytes()));
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String payment(String id, String amount, String ben, String device, String time) {
        String day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString();
        return """
            {"paymentId":"%s","customerId":"CUST1","channel":"MOBILE","rail":"IMPS","amount":%s,"currency":"INR","debitAccountToken":"acc_1",
             "beneficiaryToken":"%s","deviceId":"%s","city":"Kochi","requestedAt":"%sT%s:00+05:30"}""".formatted(id, amount, ben, device, day, time);
    }

    @Test void usualPaymentIsPostedAndReasonsStayPrivate() throws Exception {
        var r = call("channel", "POST", "/api/v1/payments", payment("H1", "9000", "ben_landlord", "dev_usual", "11:00"));
        assertEquals(200, r.statusCode(), r.body()); assertTrue(r.body().contains("\"POSTED\"")); assertFalse(r.body().contains("score"));
    }

    @Test void heldPaymentNeedsTwoPeople() throws Exception {
        assertEquals(202, call("channel", "POST", "/api/v1/payments", payment("H2", "480000", "ben_h2", "dev_h2", "02:10")).statusCode());
        assertTrue(call("asha", "GET", "/api/v1/cases", null).body().contains("NEW_BENEFICIARY"));
        assertEquals(200, call("asha", "POST", "/api/v1/cases/H2/decision", "{\"action\":\"RELEASE\",\"reason\":\"Customer confirmed by phone\"}").statusCode());
        assertEquals(403, call("asha", "POST", "/api/v1/cases/H2/approval", "{\"approve\":true}").statusCode());
        assertTrue(call("vikram", "POST", "/api/v1/cases/H2/approval", "{\"approve\":true}").body().contains("\"POSTED\""));
        assertTrue(call("vikram", "GET", "/api/v1/audit/verify", null).body().contains("\"intact\":true"));
    }

    @Test void accessAndInputAreChecked() throws Exception {
        assertEquals(401, call(null, "GET", "/api/v1/cases", null).statusCode());
        assertEquals(403, call("channel", "GET", "/api/v1/cases", null).statusCode());
        assertEquals(403, call("asha", "POST", "/api/v1/payments", "{}").statusCode());
        assertEquals(400, call("channel", "POST", "/api/v1/payments", "not json").statusCode());
        assertEquals(400, call("channel", "POST", "/api/v1/payments", "{}").statusCode());
        assertEquals(404, call("channel", "GET", "/api/v1/payments/NONE", null).statusCode());
    }
}
