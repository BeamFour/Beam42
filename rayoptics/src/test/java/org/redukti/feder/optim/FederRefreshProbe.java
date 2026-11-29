// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.optim.FederOptimizationBackend;
import org.redukti.optim.OptimizationTrial;
import org.redukti.optim.ParaxHelper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Standalone comparison of one-shot and re-aimed geometric MTF solves. */
public final class FederRefreshProbe {
    private static final int MAX_REFRESHES = 12;
    private static final int INNER_EVALUATIONS = 16;
    private static final int BACKTRACKS = 7;

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !List.of("nikkor", "noctilux").contains(args[0]))
            throw new IllegalArgumentException("expected nikkor or noctilux");
        boolean noctilux = args[0].equals("noctilux");
        String lens = noctilux ? "leica-m-noctilux-50mm-f1.2/US003459468_Example01.txt"
                : "nikkor-58mm-f1.2/version5/Noct-Nikkor-58mmf1.2.txt";
        String text = Files.readString(Path.of("Examples/jfotoptix", lens));
        int trial = noctilux ? 3 : 6;
        int rings = noctilux ? 24 : 12;
        if (noctilux) {
            // Reproduce the earlier MTF-only goal set and equal-weight d/F/C bands.
            text = text.replaceFirst("(?m)^\\[trial 3\\]\\s*$", "[trial 3]\nwavelengths d F C")
                    .replaceAll("(?m)^goal spot-rms[^\\r\\n]*\\R", "");
        }
        var builder = OptimizationTrial.read(text, trial, true).gaussianQuadratureSampling(rings, 2 * rings);
        var initial = builder.buildFeder();
        var clearances = new ArrayList<FederRadialClearance>();
        if (noctilux) {
            var surfaces = builder.prescription()._surfaces;
            for (int s = 1; s < surfaces.length; s++)
                clearances.add(new FederRadialClearance(s, 0.5 * Math.min(
                        surfaces[s - 1].get_diameter(), surfaces[s].get_diameter()), 0.05));
        }
        initial = initial.refresh(rings, 2 * rings, clearances);
        double[] startCoordinates = noctilux ? FederNoctiluxBaselineTest.clearanceRestart()
                : initial.optimizer().initialCoordinates();
        var start = initial.optimizer().systemAt(startCoordinates);
        initial.apply(start);
        report("Start", initial.refresh(32, 64, clearances));

        long time = System.nanoTime();
        var result = initial.optimizer().solve(startCoordinates, noctilux ? 1e-4 : 1e-5);
        initial.apply(result.system());
        System.out.printf(Locale.ROOT, "One-shot time %.3fs, status %d%n", elapsed(time), result.status());
        report("One-shot", initial.refresh(32, 64, clearances));

        initial.apply(start);
        time = System.nanoTime();
        int accepted = refresh(initial.refresh(rings, 2 * rings, clearances), rings, clearances);
        System.out.printf(Locale.ROOT, "Refresh time %.3fs, accepted %d%n", elapsed(time), accepted);
        report("Refreshed", initial.refresh(32, 64, clearances));
    }

    private static int refresh(FederOptimizationBackend.Setup initial, int rings,
                               List<FederRadialClearance> clearances) {
        var current = initial;
        double merit = sse(atOrigin(current));
        int accepted = 0;
        System.out.printf(Locale.ROOT, "Fresh solve-grid start %.8f%n", merit);
        for (int iteration = 0; iteration < MAX_REFRESHES; iteration++) {
            var optimizer = current.optimizer();
            var origin = optimizer.initialCoordinates();
            var base = optimizer.systemAt(origin);
            var proposal = optimizer.solve(origin, 1e-5, INNER_EVALUATIONS);
            if (proposal.status() <= 0)
                break;
            boolean improved = false;
            for (int retry = 0; retry < BACKTRACKS; retry++) {
                double scale = Math.scalb(1.0, -retry);
                double[] step = Arrays.stream(proposal.coordinates()).map(x -> x * scale).toArray();
                try {
                    current.apply(optimizer.systemAt(step));
                    var candidate = initial.refresh(rings, 2 * rings, clearances);
                    double fresh = sse(atOrigin(candidate));
                    if (fresh < merit - 1e-8) {
                        System.out.printf(Locale.ROOT, "Accepted %d scale %.5f: %.8f -> %.8f%n",
                                accepted + 1, scale, merit, fresh);
                        merit = fresh;
                        current = candidate;
                        improved = true;
                        accepted++;
                        break;
                    }
                } catch (IllegalArgumentException | IllegalStateException rejected) {
                    System.out.println("Candidate rejected: " + rejected.getMessage());
                }
                current.apply(base);
            }
            if (!improved)
                break;
        }
        assertTrue(accepted > 0, "no fresh-merit improvement");
        return accepted;
    }

    private static double[] atOrigin(FederOptimizationBackend.Setup setup) {
        var optimizer = setup.optimizer();
        return optimizer.residuals(optimizer.initialCoordinates());
    }

    private static void report(String label, FederOptimizationBackend.Setup setup) {
        double[] residuals = atOrigin(setup);
        double mtf = 0.0;
        double edge = Double.POSITIVE_INFINITY;
        for (int i = 0; i < residuals.length; i++) {
            var goal = setup.goals().get(i);
            if (goal instanceof FederGoal.GeometricMtf)
                mtf += residuals[i] * residuals[i];
            else if (goal instanceof FederGoal.EdgeGap)
                edge = Math.min(edge, goal.target() + residuals[i] / Math.sqrt(goal.weight()));
        }
        double[] paraxial = setup.baselineParaxial();
        System.out.printf(Locale.ROOT, "%s fresh 32x64: MTF SSE %.8f, total SSE %.8f,"
                        + " EFL %.6f mm, f/%.6f, minimum anchored edge %.6f mm%n",
                label, mtf, sse(residuals), paraxial[ParaxHelper.Effective_focal_length],
                paraxial[ParaxHelper.Fno], edge);
    }

    private static double sse(double[] residuals) {
        return Arrays.stream(residuals).map(x -> x * x).sum();
    }

    private static double elapsed(long start) {
        return (System.nanoTime() - start) / 1e9;
    }
}
