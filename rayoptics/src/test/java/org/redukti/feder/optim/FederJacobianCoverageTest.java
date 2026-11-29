// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every goal type and every variable kind, analytic Jacobian against finite differences.
 *
 * <p>`FederOptimizerTest` checks two of the seven goals, over three of the five variable
 * kinds. Each goal carries its own chain rule from the ray derivatives to the residual, and
 * the focal length and f-number go through a separate paraxial derivative entirely, so an
 * error in any one of them would be confined to that goal and invisible to the others.
 *
 * <p>The residuals here differ by orders of magnitude — microns of spot radius against an
 * MTF fraction against millimetres of focal length — so the comparison is relative, with an
 * absolute floor for entries that are zero by construction.
 */
class FederJacobianCoverageTest {

    /** Step in solver coordinates. The variable scales turn it into a physical change. */
    private static final double STEP = 1.0e-5;
    private static final double RELATIVE = 2.0e-5;
    private static final double FLOOR = 1.0e-9;

    private static FederSystem lens() {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),                       // launch plane
                new FederSurface(1.0 / 55.0, 0.85, new double[]{2.0e-7, -3.0e-11},
                        6.0, 1.5168),                                      // conic asphere
                FederSurface.sphere(-1.0 / 48.0, 3.0, 1.0),
                FederSurface.sphere(1.0 / 70.0, 52.0, 1.0),
                FederSurface.sphere(0.0, 0.0, 1.0)});                      // focal plane
    }

    private static final List<RayLaunch> RAYS = List.of(
            new RayLaunch(0.0, 0.0, Math.sqrt(0.9975), 0.05, 0.0),         // reference
            new RayLaunch(7.0, 0.0, Math.sqrt(0.9975), 0.05, 0.0),         // meridional
            new RayLaunch(-10.0, 0.0, Math.sqrt(0.9975), 0.05, 0.0),
            new RayLaunch(5.0, 6.0, Math.sqrt(0.9975), 0.05, 0.0),         // skew
            new RayLaunch(-4.0, -8.0, Math.sqrt(0.9975), 0.05, 0.0));

    private static List<FederVariable> variables() {
        return List.of(
                new FederVariable(new FederPerturbation.Curvature(1), 0.002),
                new FederVariable(new FederPerturbation.Conic(1), 0.05),
                new FederVariable(new FederPerturbation.Deformation(1, 2), 1.0e-7),
                new FederVariable(new FederPerturbation.Deformation(1, 3), 1.0e-11),
                new FederVariable(new FederPerturbation.Curvature(2), 0.002),
                new FederVariable(new FederPerturbation.Separation(2), 0.5),
                new FederVariable(new FederPerturbation.Separation(3), 2.0),
                new FederVariable(new FederPerturbation.Index(1), 0.01));
    }

    private static List<FederGoal.SpotSample> spotSamples() {
        return List.of(new FederGoal.SpotSample(1, 1.0), new FederGoal.SpotSample(2, 1.0),
                new FederGoal.SpotSample(3, 1.0), new FederGoal.SpotSample(4, 1.0));
    }

    /** One of every goal the optimizer accepts. */
    private static List<FederGoal> goals(FederSystem system) {
        List<FederGoal> goals = new ArrayList<>();
        goals.add(new FederGoal.SpotRms(spotSamples(), 0.01, 4.0));
        // A centroid taken from a subset, which is the polychromatic arrangement.
        goals.add(new FederGoal.SpotRms(spotSamples(),
                List.of(new FederGoal.SpotSample(1, 1.0), new FederGoal.SpotSample(2, 1.0)),
                0.01, 2.0));
        goals.add(new FederGoal.RayAberration(1, 0, FederGoal.Axis.Y, 0.0, 2.0));
        goals.add(new FederGoal.RayAberration(3, 0, FederGoal.Axis.Z, 0.0, 1.0));
        goals.add(new FederGoal.GeometricMtf(spotSamples(), FederGoal.Axis.Y, 20.0, 0.8, 3.0));
        goals.add(new FederGoal.GeometricMtf(spotSamples(), FederGoal.Axis.Z, 35.0, 0.6, 1.0));
        goals.add(FederGoal.EdgeGap.anchored(system, 1, 9.0, 1.0));
        goals.add(FederGoal.EdgeGap.anchored(system, 2, 7.0, 1.0));
        goals.add(new FederGoal.EffectiveFocalLength(55.0, 1.0e-3));
        goals.add(new FederGoal.FNumber(2, 9.0, 2.6, 1.0e-2));
        goals.add(new FederGoal.ParameterAnchor(new FederPerturbation.Curvature(1),
                1.0 / 55.0, 1.0));
        goals.add(new FederGoal.ParameterAnchor(new FederPerturbation.Separation(2),
                3.0, 1.0));
        return goals;
    }

    @Test
    void everyGoalAndVariableMatchesFiniteDifferences() {
        FederSystem system = lens();
        List<FederVariable> variables = variables();
        List<FederGoal> goals = goals(system);
        var optimizer = new FederOptimizer(system, RAYS, variables, goals);

        double[] x = new double[variables.size()];
        for (int j = 0; j < x.length; j++)
            x[j] = 0.15 - 0.07 * j;             // away from the starting point
        var evaluation = optimizer.evaluate(x);
        assertEquals(goals.size(), evaluation.residuals().length);

        int compared = 0;
        for (int j = 0; j < x.length; j++) {
            double[] plus = x.clone(), minus = x.clone();
            plus[j] += STEP;
            minus[j] -= STEP;
            double[] fPlus = optimizer.evaluate(plus).residuals();
            double[] fMinus = optimizer.evaluate(minus).residuals();
            for (int i = 0; i < fPlus.length; i++) {
                double difference = (fPlus[i] - fMinus[i]) / (2.0 * STEP);
                double analytic = evaluation.jacobian()[i + j * fPlus.length];
                double scale = Math.max(Math.abs(analytic), Math.abs(difference));
                String where = goals.get(i).getClass().getSimpleName() + "[" + i
                        + "] by " + variables.get(j).parameter();
                if (scale < FLOOR) {
                    assertEquals(0.0, analytic, FLOOR, where + " should be zero");
                    continue;
                }
                assertEquals(difference, analytic, RELATIVE * scale + FLOOR, where);
                compared++;
            }
        }
        assertTrue(compared >= goals.size() * variables.size() / 2,
                "expected most entries to be non-zero, compared " + compared);
    }

    /**
     * The derivatives of goals that do not involve rays at all must be zero for variables
     * they do not touch, and non-zero for the one they do. A chain rule that accidentally
     * reached every variable would still pass a finite-difference check at a single point
     * if the difference were computed the same wrong way; this does not depend on that.
     */
    @Test
    void parameterAnchorsSeeOnlyTheirOwnVariable() {
        FederSystem system = lens();
        // The optimizer requires at least as many goals as variables, so the anchor is
        // padded with ray goals whose rows are not examined here.
        List<FederVariable> variables = List.of(
                new FederVariable(new FederPerturbation.Curvature(1), 0.002),
                new FederVariable(new FederPerturbation.Separation(2), 0.5),
                new FederVariable(new FederPerturbation.Index(1), 0.01));
        var anchor = new FederGoal.ParameterAnchor(new FederPerturbation.Separation(2),
                3.0, 1.0);
        var optimizer = new FederOptimizer(system, RAYS, variables, List.of(anchor,
                new FederGoal.RayAberration(1, 0, FederGoal.Axis.Y, 0.0, 1.0),
                new FederGoal.RayAberration(2, 0, FederGoal.Axis.Y, 0.0, 1.0)));
        double[] jacobian = optimizer.evaluate(new double[variables.size()]).jacobian();
        int stride = 3;

        for (int j = 0; j < variables.size(); j++) {
            boolean own = variables.get(j).parameter().equals(anchor.parameter());
            double entry = jacobian[j * stride];        // the anchor is row 0
            if (own)
                assertTrue(Math.abs(entry) > 0.0,
                        "the anchored separation must move its own residual");
            else
                assertEquals(0.0, entry, 0.0,
                        variables.get(j).parameter() + " must not move the anchor");
        }
    }
}
