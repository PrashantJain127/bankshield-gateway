package com.bankshield.web;

import com.bankshield.DemoData;
import com.bankshield.cbs.DemoCbsClient;
import com.bankshield.cbs.HttpCbsClient;
import com.bankshield.core.CbsClient;
import com.bankshield.core.PaymentService;
import com.bankshield.core.PaymentStore;
import com.bankshield.jdbc.JdbcPaymentStore;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
public class AppConfig {
    @Bean PaymentStore paymentStore(DataSource ds) { return new JdbcPaymentStore(ds); }

    @Bean @Profile("demo") CbsClient demoCbs() { return new DemoCbsClient(); }

    @Bean @Profile("!demo") CbsClient httpCbs(BankShieldProperties p) {
        var c = p.cbs();
        boolean local = c.baseUrl().startsWith("http://localhost");
        if (!c.baseUrl().startsWith("https://") && !local) throw new IllegalStateException("BANKSHIELD_CBS_URL must be set to an https address");
        if (c.token().isBlank() || c.token().contains("${")) throw new IllegalStateException("BANKSHIELD_CBS_TOKEN is not set");
        return new HttpCbsClient(c.baseUrl(), c.token(), c.connectTimeout(), c.readTimeout());
    }

    @Bean PaymentService paymentService(PaymentStore store, CbsClient cbs, BankShieldProperties p) {
        return new PaymentService(store, cbs, new PaymentService.Settings(p.rules(), p.zone(), p.secondApprovalFrom(), p.stepUpValidFor(),
                p.maxClockSkew(), p.cbs().resendWhenNoRecord()), Clock.systemUTC());
    }

    @Bean @Profile("demo") ApplicationRunner demoData(DataSource ds, PaymentStore store) { return args -> DemoData.load(ds, store); }

    @Bean UnfinishedPayments unfinishedPayments(PaymentService service) { return new UnfinishedPayments(service); }

    static class UnfinishedPayments {
        private final PaymentService service;
        UnfinishedPayments(PaymentService service) { this.service = service; }

        @Scheduled(fixedDelayString = "${bankshield.resolve-every:PT1M}")
        void run() { service.resolveUnfinished(); }
    }
}
