// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import java.util.List;

/** Image-plane goals. Positions, targets and residuals use optical system units. */
public sealed interface FederGoal permits FederGoal.SpotRms, FederGoal.RayAberration {
    double target();
    double weight();

    enum Axis { Y, Z }

    record SpotSample(int ray, double weight) {
        public SpotSample {
            if (ray < 0 || !(weight > 0.0) || !Double.isFinite(weight))
                throw new IllegalArgumentException("invalid spot sample");
        }
    }

    /**
     * Weighted RMS about the spot centroid. Each sample identifies a fixed launch
     * in the same field. The centroid is recomputed at every trial.
     */
    record SpotRms(List<SpotSample> samples, double target, double weight) implements FederGoal {
        public SpotRms {
            samples = List.copyOf(samples);
            if (samples.size() < 2 || target < 0.0)
                throw new IllegalArgumentException("spot RMS requires at least two samples and a nonnegative target");
            validateGoal(target, weight);
        }
    }

    /** Signed intercept difference along the given axis, relative to the reference ray. */
    record RayAberration(int ray, int referenceRay, Axis axis,
                         double target, double weight) implements FederGoal {
        public RayAberration {
            if (ray < 0 || referenceRay < 0 || axis == null)
                throw new IllegalArgumentException("invalid ray aberration goal");
            validateGoal(target, weight);
        }
    }

    private static void validateGoal(double target, double weight) {
        if (!Double.isFinite(target) || !(weight > 0.0) || !Double.isFinite(weight))
            throw new IllegalArgumentException("goal requires a finite target and positive finite weight");
    }
}
