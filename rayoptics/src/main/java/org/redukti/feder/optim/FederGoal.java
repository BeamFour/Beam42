// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import java.util.List;

/** Image-plane goals. Lengths use optical system units and MTF is a fraction. */
public sealed interface FederGoal permits FederGoal.SpotRms, FederGoal.RayAberration,
        FederGoal.GeometricMtf {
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

    /** Direct weighted geometric MTF at a frequency in cycles per system unit. */
    record GeometricMtf(List<SpotSample> samples, Axis axis, double frequency,
                        double target, double weight) implements FederGoal {
        public GeometricMtf {
            samples = List.copyOf(samples);
            if (samples.isEmpty() || axis == null || !(frequency > 0.0)
                    || !Double.isFinite(2 * Math.PI * frequency) || target < 0.0 || target > 1.0)
                throw new IllegalArgumentException("invalid geometric MTF goal");
            validateGoal(target, weight);
        }
    }

    private static void validateGoal(double target, double weight) {
        if (!Double.isFinite(target) || !(weight > 0.0) || !Double.isFinite(weight))
            throw new IllegalArgumentException("goal requires a finite target and positive finite weight");
    }
}
