package com.bankshield.core;

import java.math.BigDecimal;
import java.util.Set;

public record Customer(String id, BigDecimal paymentLimit, Set<String> disabledChannels, String usualCity) { }
