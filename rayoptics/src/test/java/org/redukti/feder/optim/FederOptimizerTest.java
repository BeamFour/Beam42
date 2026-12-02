// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FederOptimizerTest {
    @Test
    void radialClearanceRejectsInteriorOverlapWithPositiveEndpoints() {
        var system = new FederSystem(new FederSurface[]{
                FederSurface.sphere(0, 1, 1),
                FederSurface.sphere(0, 1, 1),
                new FederSurface(0, 1, new double[]{-30, 30}, 1, 1),
                FederSurface.sphere(0, 0, 1)});
        var guard = new FederRadialClearance(1, 1, 0.05);
        assertEquals(1, FederGoal.EdgeGap.gapAt(system, 1, 1));
        assertFalse(guard.allows(system));
        var optimizer = new FederOptimizer(
                List.of(new FederOptimizer.Wavelength(system, List.of(new RayLaunch(0, 0, 1, 0, 0)))),
                List.of(new FederVariable(new FederPerturbation.Separation(1), 1)),
                List.of(new FederGoal.EdgeGap(1, 1, 1, 1)), List.of(guard));
        assertThrows(IllegalArgumentException.class, () -> optimizer.evaluate(new double[]{0}));
        assertEquals(4, optimizer.evaluate(new double[]{4}).residuals()[0]);
    }

    private static final List<RayLaunch> RAYS = List.of(
            new RayLaunch(0, 0, Math.sqrt(0.9975), 0.05, 0),
            new RayLaunch(6, 4, Math.sqrt(0.9975), 0.05, 0),
            new RayLaunch(-9, 2, Math.sqrt(0.9975), 0.05, 0),
            new RayLaunch(2, -7, Math.sqrt(0.9975), 0.05, 0));

    private static FederSystem lens() {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0, 10, 1),
                FederSurface.sphere(1.0 / 50, 5, 1.5),
                FederSurface.sphere(-1.0 / 50, 58, 1),
                FederSurface.sphere(0, 0, 1)});
    }

    @Test
    void analyticJacobianMatchesFixedLaunchDifferences() {
        var optimizer = new FederOptimizer(lens(), RAYS, List.of(
                new FederVariable(new FederPerturbation.Curvature(1), 0.002),
                new FederVariable(new FederPerturbation.Separation(2), 2.0),
                new FederVariable(new FederPerturbation.Deformation(1, 2), 1e-6)), List.of(
                new FederGoal.SpotRms(List.of(new FederGoal.SpotSample(1, 1),
                        new FederGoal.SpotSample(2, 2), new FederGoal.SpotSample(3, 3)), 0.1, 3),
                new FederGoal.RayAberration(1, 0, FederGoal.Axis.Y, 0, 2),
                new FederGoal.RayAberration(2, 0, FederGoal.Axis.Z, 0, 1)));
        double[] x = {0.2, -0.1, 0.3};
        var evaluation = optimizer.evaluate(x);
        double step = 1e-5;
        for (int j = 0; j < x.length; j++) {
            double[] plus = x.clone(), minus = x.clone();
            plus[j] += step;
            minus[j] -= step;
            double[] fPlus = optimizer.evaluate(plus).residuals();
            double[] fMinus = optimizer.evaluate(minus).residuals();
            for (int i = 0; i < fPlus.length; i++)
                assertEquals((fPlus[i] - fMinus[i]) / (2 * step),
                        evaluation.jacobian()[i + j * fPlus.length], 2e-8);
        }
    }

    @Test
    void contrastUsesCapturedLaunchPaths() {
        var system = lens();
        var launches = RAYS.subList(0, 2);
        double lambda = 0.0005876;
        var goal = new FederGoal.ContrastPair(0, 0, 1, 2.3, 0, 63, lambda, 1.0);
        var variables = List.of(new FederVariable(new FederPerturbation.Curvature(1), 1e-3));
        var baseline = new FederOptimizer(system, launches, variables, List.of(goal));
        double shift = 0.001;
        var starts = List.of(launches.get(0).startTerm(launches.get(0), Double.POSITIVE_INFINITY),
                launches.get(1).startTerm(launches.get(0), Double.POSITIVE_INFINITY) + shift);
        var corrected = new FederOptimizer(List.of(new FederOptimizer.Wavelength(system, launches, starts)),
                variables, List.of(goal));
        double[] x = {0.1};
        var original = baseline.evaluate(x);
        var actual = corrected.evaluate(x);
        assertEquals(original.residuals()[0] - system.surfaces[0].n * shift / lambda,
                actual.residuals()[0], 1e-10);
        assertEquals(original.jacobian()[0], actual.jacobian()[0], 0.0);
    }

    @Test
    void weightedContrastJacobianMatchesDifferencesInBothBands() {
        var system = lens();
        var optimizer = new FederOptimizer(List.of(
                new FederOptimizer.Wavelength(system, RAYS),
                new FederOptimizer.Wavelength(system, RAYS.subList(1, RAYS.size()))),
                List.of(new FederVariable(new FederPerturbation.Curvature(1), 1e-3),
                        new FederVariable(new FederPerturbation.Separation(2), 1.0)),
                List.of(new FederGoal.ContrastPair(0, 0, 1, 2.3, 0, 63, 0.0005876, 0.25),
                        new FederGoal.ContrastPair(1, 1, 2, 2.3, 0, 62, 0.0004861, 0.75),
                        new FederGoal.ContrastBalance(List.of(0), List.of(1), 0.36)));
        double[] x = {0.1, -0.2};
        var evaluation = optimizer.evaluate(x);
        double[] values = evaluation.residuals();
        assertEquals(0.6 * (values[0] * values[0] - values[1] * values[1]), values[2], 1e-12);
        double step = 1e-4;
        for (int column = 0; column < x.length; column++) {
            double[] plus = x.clone(), minus = x.clone();
            plus[column] += step;
            minus[column] -= step;
            double[] upper = optimizer.residuals(plus), lower = optimizer.residuals(minus);
            for (int row = 0; row < upper.length; row++) {
                double difference = (upper[row] - lower[row]) / (2 * step);
                assertEquals(difference, evaluation.jacobian()[row + column * upper.length],
                        1e-6 + 2e-8 * Math.abs(difference));
            }
        }
    }

    @Test
    void contrastCenteringUsesTheReferenceMeanEvenWithoutReferenceMeritRows() {
        var system = lens();
        var bands = List.of(new FederOptimizer.Wavelength(system, RAYS),
                new FederOptimizer.Wavelength(system, RAYS));
        var variables = List.of(new FederVariable(new FederPerturbation.Curvature(1), 1e-3));
        var first = new FederGoal.ContrastPair(0, 0, 1, 2.3, 0, 63, 0.0005876, 1);
        var second = new FederGoal.ContrastPair(0, 0, 2, 2.3, 0, 63, 0.0005876, 3);
        var blue = new FederGoal.ContrastPair(1, 0, 1, 2.3, 0, 62, 0.0004861, 4);
        var x = new double[]{0.2};
        var raw = new FederOptimizer(bands, variables, List.of(first, second, blue)).residuals(x);
        var optimizer = new FederOptimizer(bands, variables, List.of(blue,
                new FederGoal.ContrastBalance(List.of(0), List.of(), 0.25)), List.of(),
                List.of(new FederOptimizer.ContrastCentering(List.of(first, second), List.of(0))));
        var centered = optimizer.evaluate(x);
        double offset = (raw[0] + Math.sqrt(3) * raw[1]) / 4;
        double expected = raw[2] - 2 * offset;
        assertEquals(expected, centered.residuals()[0], 1e-12);
        assertEquals(0.5 * expected * expected, centered.residuals()[1], 1e-12 * expected * expected);
        double step = 1e-4;
        var upper = optimizer.residuals(new double[]{x[0] + step});
        var lower = optimizer.residuals(new double[]{x[0] - step});
        double difference = (upper[0] - lower[0]) / (2 * step);
        assertEquals(difference, centered.jacobian()[0], 1e-6);
        assertEquals(centered.residuals()[0] * centered.jacobian()[0], centered.jacobian()[1], 1e-12);
    }

    @Test
    void optimizerReducesSpotRmsByVaryingBackFocus() {
        FederSystem initial = lens();
        var goal = new FederGoal.SpotRms(List.of(new FederGoal.SpotSample(0, 1),
                new FederGoal.SpotSample(1, 1), new FederGoal.SpotSample(2, 1),
                new FederGoal.SpotSample(3, 1)), 0, 1);
        var optimizer = new FederOptimizer(initial, RAYS, List.of(
                new FederVariable(new FederPerturbation.Separation(2), 1.0)), List.of(goal));
        double before = optimizer.evaluate(optimizer.initialCoordinates()).residuals()[0];
        var result = optimizer.solve(1e-10);
        assertTrue(result.status() > 0);
        assertTrue(result.residuals()[0] < 0.25 * before);
        assertEquals(58 + result.coordinates()[0], result.system().surfaces[2].t);
        assertEquals(58, initial.surfaces[2].t);
    }

    @Test
    void monitorStopsTheSolveAtTheAcceptedDesign() {
        var goal = new FederGoal.SpotRms(List.of(new FederGoal.SpotSample(0, 1),
                new FederGoal.SpotSample(1, 1), new FederGoal.SpotSample(2, 1),
                new FederGoal.SpotSample(3, 1)), 0, 1);
        var optimizer = new FederOptimizer(lens(), RAYS, List.of(
                new FederVariable(new FederPerturbation.Separation(2), 1.0)), List.of(goal));
        double before = optimizer.residuals(optimizer.initialCoordinates())[0];
        int[] calls = {0};
        // Stop at the start of the second iteration, after one accepted step.
        var result = optimizer.solve(new FederOptimizer.Settings(1e-10, 1e-10, 0.0, 300,
                (evaluations, residuals) -> ++calls[0] < 2));
        assertEquals(FederOptimizer.STOPPED, result.status());
        assertTrue(result.residuals()[0] < before);
        // The result is the accepted design, re-traced, not the last trial step.
        assertEquals(optimizer.residuals(result.coordinates())[0], result.residuals()[0]);

        var unstopped = optimizer.solve(new FederOptimizer.Settings(1e-10, 1e-10, 0.0, 300,
                (evaluations, residuals) -> true));
        var plain = optimizer.solve(1e-10);
        assertEquals(plain.status(), unstopped.status());
        assertEquals(plain.coordinates()[0], unstopped.coordinates()[0]);
    }
}
