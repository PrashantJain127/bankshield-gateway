package com.bankshield.web;

import com.bankshield.core.RuleSet;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("bankshield")
public record BankShieldProperties(ZoneId zone, BigDecimal secondApprovalFrom, Duration stepUpValidFor, Duration maxClockSkew,
                                   RuleSet rules, Cbs cbs, List<Login> users) {
    public record Cbs(String baseUrl, String token, Duration connectTimeout, Duration readTimeout, boolean resendWhenNoRecord) { }

    /** Password is an encoded value such as {bcrypt}..., never clear text outside the demo profile. */
    public record Login(String name, String password, List<String> roles) { }
}
