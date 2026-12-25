package com.bankshield.core;

import java.util.List;
import java.util.Random;

/**
 * Unsupervised anomaly model. Each tree splits the customer's past payments at random; an unusual payment is
 * separated from the rest in fewer splits. Needs no labelled fraud. Score is 0 to 1, about 0.5 for normal.
 */
public final class IsolationForest {
    private static final int TREES = 120, SAMPLE = 64, MAX_DEPTH = 8;
    private final Node[] trees = new Node[TREES];
    private final double norm;

    private record Node(int feature, double split, Node left, Node right, int size) { }

    public IsolationForest(List<double[]> rows, long seed) {
        Random r = new Random(seed);
        int n = Math.min(SAMPLE, rows.size());
        norm = averagePath(n);
        for (int t = 0; t < TREES; t++) {
            double[][] s = new double[n][];
            for (int i = 0; i < n; i++) s[i] = rows.get(r.nextInt(rows.size()));
            trees[t] = grow(s, 0, r);
        }
    }

    private static Node grow(double[][] d, int depth, Random r) {
        if (depth >= MAX_DEPTH || d.length <= 1) return new Node(-1, 0, null, null, d.length);
        int f = r.nextInt(d[0].length);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double[] x : d) { lo = Math.min(lo, x[f]); hi = Math.max(hi, x[f]); }
        if (hi <= lo) return new Node(-1, 0, null, null, d.length);
        double split = lo + r.nextDouble() * (hi - lo);
        double[][] left = java.util.Arrays.stream(d).filter(x -> x[f] < split).toArray(double[][]::new);
        double[][] right = java.util.Arrays.stream(d).filter(x -> x[f] >= split).toArray(double[][]::new);
        return new Node(f, split, grow(left, depth + 1, r), grow(right, depth + 1, r), d.length);
    }

    public double score(double... x) {
        double total = 0;
        for (Node t : trees) {
            Node n = t; int depth = 0;
            while (n.feature >= 0) { n = x[n.feature] < n.split ? n.left : n.right; depth++; }
            total += depth + averagePath(n.size);
        }
        return Math.pow(2, -(total / TREES) / norm);
    }

    private static double averagePath(int n) {
        return n <= 1 ? 0 : 2 * (Math.log(n - 1) + 0.5772156649) - 2.0 * (n - 1) / n;
    }
}
