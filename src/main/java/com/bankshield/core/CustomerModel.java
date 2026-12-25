package com.bankshield.core;

import java.util.List;

/** What is normal for one customer, learned from posted payments. Each history row is {amount, hour of day}. */
public final class CustomerModel {
    final int payments;
    final double medianAmount, hourFrom, hourTo;
    private final IsolationForest forest;

    public CustomerModel(String customerId, List<double[]> history, int minHistory) {
        payments = history.size();
        if (payments < minHistory) { medianAmount = 0; hourFrom = 0; hourTo = 24; forest = null; return; }
        double[] a = history.stream().mapToDouble(h -> h[0]).sorted().toArray();
        double[] h = history.stream().mapToDouble(x -> x[1]).sorted().toArray();
        medianAmount = a[a.length / 2];
        hourFrom = Math.floor(h[(int) (h.length * 0.02)]);
        hourTo = Math.ceil(h[Math.min(h.length - 1, (int) (h.length * 0.98))]);
        forest = new IsolationForest(history.stream().map(x -> new double[] {Math.log(x[0]), x[1]}).toList(), customerId.hashCode());
    }

    boolean ready() { return forest != null; }

    double anomaly(double amount, double hour) { return forest.score(Math.log(amount), hour); }
}
