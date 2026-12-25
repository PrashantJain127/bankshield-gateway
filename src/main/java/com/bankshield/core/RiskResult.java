package com.bankshield.core;

import java.util.List;

/** Score is null when a fixed rule or the fallback decided. */
public record RiskResult(Decision decision, Integer score, List<Signal> signals, String ruleVersion) { }
