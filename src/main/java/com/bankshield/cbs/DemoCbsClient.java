package com.bankshield.cbs;

import com.bankshield.core.CbsClient;
import com.bankshield.core.PaymentRequest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stand-in for CBS in the demo and tests. Amounts ending in .01 are refused. Amounts ending in .02 are debited
 * but the answer is lost, which is the case that causes double debits in badly built gateways.
 */
public class DemoCbsClient implements CbsClient {
    private final Map<String, Result> posted = new ConcurrentHashMap<>();

    @Override public Result post(PaymentRequest p) {
        int paise = p.amount().movePointRight(2).intValue() % 100;
        if (paise == 1) return new Result(Outcome.REJECTED, "INSUFFICIENT_FUNDS");
        Result r = posted.computeIfAbsent(p.paymentId(), id -> new Result(Outcome.POSTED, "FCC" + String.format("%08d", posted.size() + 1)));
        return paise == 2 ? new Result(Outcome.UNKNOWN, null) : r;
    }

    @Override public Result inquire(String id) { return posted.getOrDefault(id, new Result(Outcome.NOT_FOUND, null)); }

    public int debits() { return posted.size(); }
}
