// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import java.util.List;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSystem;

/** Optimization goals. Lengths use optical system units and MTF is a fraction. */
public sealed interface FederGoal permits FederGoal.SpotRms, FederGoal.RayAberration,
        FederGoal.GeometricMtf, FederGoal.EdgeGap, FederGoal.EffectiveFocalLength,
        FederGoal.FNumber, FederGoal.ParameterAnchor, FederGoal.ContrastPair, FederGoal.ContrastBalance {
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
     * Weighted RMS about a centroid recomputed at every trial. All samples identify
     * fixed launches in one field. For a polychromatic spot, the centroid samples
     * can be the reference-wavelength subset.
     */
    record SpotRms(List<SpotSample> samples, List<SpotSample> centroidSamples,
                   double target, double weight) implements FederGoal {
        public SpotRms(List<SpotSample> samples, double target, double weight) {
            this(samples, samples, target, weight);
        }

        public SpotRms {
            samples = List.copyOf(samples);
            centroidSamples = List.copyOf(centroidSamples);
            if (samples.size() < 2 || centroidSamples.isEmpty() || target < 0.0)
                throw new IllegalArgumentException("spot RMS requires spot samples, centroid samples and a nonnegative target");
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

    /**
     * Direct weighted geometric MTF at a frequency in cycles per system unit.
     * Samples may span wavelengths. For a weighted blend of normalized monochromatic
     * OTFs, divide the pupil weights by their sum in each band and multiply by the
     * desired spectral weight. One common origin preserves relative wavelength shifts.
     */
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

    /** Paired OPD in waves, with both ray indices local to one wavelength block. */
    record ContrastPair(int band, int reference, int partner, double imageY, double imageZ,
                        double radius, double wavelength, double weight) implements FederGoal {
        public ContrastPair {
            if (band < 0 || reference < 0 || partner < 0 || reference == partner
                    || !Double.isFinite(imageY) || !Double.isFinite(imageZ)
                    || !(radius > 0.0) || !Double.isFinite(radius * radius)
                    || !(wavelength > 0.0) || !Double.isFinite(wavelength))
                throw new IllegalArgumentException("invalid fixed-sphere contrast pair");
            validateGoal(0.0, weight);
        }

        @Override
        public double target() { return 0.0; }
    }

    /** Difference between the squared weighted contrast rows of two orientations. */
    record ContrastBalance(List<Integer> sagittal, List<Integer> tangential,
                           double weight) implements FederGoal {
        public ContrastBalance {
            sagittal = List.copyOf(sagittal);
            tangential = List.copyOf(tangential);
            validateGoal(0.0, weight);
        }

        @Override
        public double target() { return 0.0; }
    }

    /** Anchors a gap between optical surfaces at a fixed radial height. */
    record EdgeGap(int surface, double height, double target, double weight) implements FederGoal {
        public EdgeGap {
            if (surface < 1 || !(height > 0.0) || !Double.isFinite(height * height)
                    || !(target > 0.0))
                throw new IllegalArgumentException("invalid edge gap anchor");
            validateGoal(target, weight);
        }

        /** Captures the starting gap and converts the caller's weight to fractional weighting. */
        public static EdgeGap anchored(FederSystem system, int surface, double height, double weight) {
            if (surface < 1 || surface >= system.surfaces.length - 2)
                throw new IllegalArgumentException("edge gap must lie between optical surfaces");
            double gap = gapAt(system, surface, height);
            return new EdgeGap(surface, height, gap, weight / (gap * gap));
        }

        public static double gapAt(FederSystem system, int surface, double height) {
            double u = height * height;
            return system.surfaces[surface].t + system.surfaces[surface + 1].sag(u)
                    - system.surfaces[surface].sag(u);
        }
    }

    /** Signed paraxial image-space effective focal length. */
    record EffectiveFocalLength(double target, double weight) implements FederGoal {
        public EffectiveFocalLength {
            validateGoal(target, weight);
        }
    }

    /** Paraxial working f-number at infinity for a fixed axial ray height at the stop. */
    record FNumber(int stopSurface, double stopHeight, double target, double weight) implements FederGoal {
        public FNumber {
            if (stopSurface < 1 || !(stopHeight > 0.0) || !Double.isFinite(stopHeight)
                    || !(target > 0.0))
                throw new IllegalArgumentException("invalid f-number anchor");
            validateGoal(target, weight);
        }
    }

    /**
     * Anchors curvature or axial separation. Supply the penalty weight divided by
     * the squared starting value to penalize fractional changes.
     */
    record ParameterAnchor(FederPerturbation.Parameter parameter, double target,
                           double weight) implements FederGoal {
        public ParameterAnchor {
            if (!(parameter instanceof FederPerturbation.Curvature
                    || parameter instanceof FederPerturbation.Separation)
                    || parameter.surface() < 1 || target == 0.0)
                throw new IllegalArgumentException("invalid curvature or separation anchor");
            validateGoal(target, weight);
        }

        double value(FederSystem system) {
            var surface = system.surfaces[parameter.surface()];
            return parameter instanceof FederPerturbation.Curvature ? surface.c : surface.t;
        }
    }

    private static void validateGoal(double target, double weight) {
        if (!Double.isFinite(target) || !(weight > 0.0) || !Double.isFinite(weight))
            throw new IllegalArgumentException("goal requires a finite target and positive finite weight");
    }
}
