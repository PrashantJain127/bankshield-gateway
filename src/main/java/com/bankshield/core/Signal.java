package com.bankshield.core;

/** One reason behind a decision. Points are 0 for a fixed rule. */
public record Signal(String code, int points, String reason) { }
