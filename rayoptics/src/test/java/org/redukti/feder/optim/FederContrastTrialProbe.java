// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.analysis.ContrastAnalysis;
import org.redukti.analysis.ContrastOptions;
import org.redukti.feder.FederCumulative;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederPathDerivatives;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.feder.FederWaveAberration;
import org.redukti.optim.Goal;
import org.redukti.optim.GoalContrast;
import org.redukti.optim.OptimizationBuilder;
import org.redukti.optim.OptimizationTrial;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Compares Trial 1 contrast samples and checks fixed-launch, fixed-radius derivatives. */
public final class FederContrastTrialProbe {
    private static final double START = 10.0;

    private record BlockKey(double field, double wavelength) {}
    private record Pair(int reference, int partner, double rayOpticsOpd) {}
    private record Triplet(int sample, RayLaunch reference, RayLaunch sagittal, RayLaunch tangential) {}
    private record Capture(RayLaunch chief, double radius, double imageY, double imageZ, List<Triplet> triplets) {}
    private record Perturbation(FederVariable variable, double step) {}

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args.length > 3)
            throw new IllegalArgumentException("expected prescription path, optional frozen flag and optional solve flag");
        var text = Files.readString(Path.of(args[0]));
        var flags = List.of(args).subList(1, args.length);
        if (flags.stream().anyMatch(flag -> !flag.equals("frozen") && !flag.equals("solve")))
            throw new IllegalArgumentException("expected frozen or solve");
        if (flags.contains("frozen")) {
            text = text.replaceFirst("(?m)^vignetting[ \\t]+set-pupil[ \\t]*$", "vignetting set-vig frozen");
        }
        var builder = OptimizationTrial.read(text, 1, true);
        if (flags.contains("solve")) {
            solve(builder);
            return;
        }
        var setup = builder.build();
        var analysis = setup.analysis();
        analysis.compute();
        var model = analysis._opt_model;
        var prescription = analysis._prescription;
        var coefficients = new double[model.seq_model.get_num_surfaces()][];
        for (int i = 0; i < prescription._surfaces.length; i++)
            coefficients[i + 1] = prescription._surfaces[i].get_aspheric_coeffs();

        for (int frequency : analysis._contrast_freqs) {
            var blocks = new LinkedHashMap<BlockKey, Capture>();
            var options = new ContrastOptions(frequency).num_rings(analysis._contrast_num_rings)
                    .num_spokes(analysis._contrast_num_spokes)
                    .calibrate_frequency(analysis._contrast_calibrate_frequency);
            var contrast = ContrastAnalysis.eval(model, options, (rays, field, wavelength, focus) -> {
                var capture = blocks.computeIfAbsent(new BlockKey(field.y, wavelength), key ->
                        new Capture(RayLaunch.fromRayOptics(field.chief_ray.chief_ray, START),
                                field.ref_sphere.ref_sphere_radius, field.ref_sphere.image_pt.y,
                                field.ref_sphere.image_pt.x, new ArrayList<>()));
                int index = capture.triplets().size();
                capture.triplets().add(rays.reference() == null || rays.sagittal() == null || rays.tangential() == null
                        ? new Triplet(index, null, null, null)
                        : new Triplet(index, RayLaunch.fromRayOptics(rays.reference(), START),
                                RayLaunch.fromRayOptics(rays.sagittal(), START),
                                RayLaunch.fromRayOptics(rays.tangential(), START)));
                return null;
            });

            int pairs = 0;
            double maxOpdError = 0, maxReferenceBandError = 0, maxDerivativeError = 0;
            double maxSharedCentreError = 0;
            for (var field : contrast.fields) {
                for (var wavelength : field.wavelengths()) {
                    var capture = blocks.get(new BlockKey(field.field().y, wavelength.wavelength()));
                    var launches = new ArrayList<RayLaunch>();
                    launches.add(capture.chief());
                    var observations = new ArrayList<Pair>();
                    for (var triplet : capture.triplets()) {
                        var sample = wavelength.samples().get(triplet.sample());
                        if (!sample.valid()) continue;
                        int reference = launches.size();
                        launches.add(triplet.reference());
                        launches.add(triplet.sagittal());
                        launches.add(triplet.tangential());
                        observations.add(new Pair(reference, reference + 1, sample.sagittalOpdDifference()));
                        observations.add(new Pair(reference, reference + 2, sample.tangentialOpdDifference()));
                    }
                    double lambda = model.nm_to_sys_units(wavelength.wavelength());
                    var system = FederSystem.fromModel(model, wavelength.wavelength(), START, coefficients);
                    var traced = trace(system, launches);
                    double[] opd = opd(system, traced, capture.radius(), lambda, null);
                    double[] sharedCentre = opd(system, traced, capture.radius(), lambda, capture);
                    for (var pair : observations) {
                        double error = Math.abs(opd[pair.partner()] - opd[pair.reference()] - pair.rayOpticsOpd());
                        maxOpdError = Math.max(maxOpdError, error);
                        maxSharedCentreError = Math.max(maxSharedCentreError, Math.abs(
                                sharedCentre[pair.partner()] - sharedCentre[pair.reference()] - pair.rayOpticsOpd()));
                        if (wavelength.wavelength() == model.seq_model.central_wavelength())
                            maxReferenceBandError = Math.max(maxReferenceBandError, error);
                    }
                    maxDerivativeError = Math.max(maxDerivativeError, derivativeError(
                            system, launches, traced, observations, capture, lambda));
                    pairs += observations.size();
                }
            }
            System.out.printf(Locale.ROOT, "%d cycles/mm: %d pairs, d-line OPD delta %.6g waves,"
                            + " all-band OPD delta %.6g waves, shared-centre delta %.6g waves,"
                            + " derivative error %.6g waves/coordinate%n",
                    frequency, pairs, maxReferenceBandError, maxOpdError, maxSharedCentreError, maxDerivativeError);
            assertTrue(pairs == 1728, "unexpected number of valid pairs");
            assertTrue(maxSharedCentreError < 1e-5, "shared-centre OPD error: " + maxSharedCentreError);
            assertTrue(maxDerivativeError < 1e-4, "fixed-sphere derivative error: " + maxDerivativeError);
        }
    }

    private static void solve(OptimizationBuilder builder) {
        var rayOptics = builder.build();
        rayOptics.analysis().compute();
        double freshBefore = contrastSse(rayOptics.goals());
        var feder = builder.buildFeder();
        var optimizer = feder.optimizer();
        double[] x = optimizer.initialCoordinates();
        double[] initial = optimizer.residuals(x);
        int pairs = 0;
        double contrastBefore = 0.0;
        for (int i = 0; i < initial.length; i++) {
            if (feder.goals().get(i) instanceof FederGoal.ContrastPair) {
                contrastBefore += initial[i] * initial[i];
                pairs++;
            }
        }
        System.out.printf(Locale.ROOT, "Trial 1: %d variables, %d contrast pairs, frozen %.8f, RayOptics %.8f%n",
                x.length, pairs, contrastBefore, freshBefore);
        assertTrue(Math.abs(contrastBefore - freshBefore) < 1e-6 * freshBefore, "baseline contrast merit disagrees");

        long start = System.nanoTime();
        var accepted = feder.solveAndApply(1e-5);
        double contrastAfter = 0.0;
        for (int i = 0; i < initial.length; i++)
            if (feder.goals().get(i) instanceof FederGoal.ContrastPair)
                contrastAfter += accepted.residuals()[i] * accepted.residuals()[i];
        System.out.printf(Locale.ROOT, "Feder status %d, frozen contrast %.8f -> %.8f, %.3f s%n",
                accepted.status(), contrastBefore, contrastAfter, (System.nanoTime() - start) / 1e9);
        rayOptics.analysis().compute();
        System.out.printf(Locale.ROOT, "RayOptics recalibrated contrast %.8f -> %.8f%n",
                freshBefore, contrastSse(rayOptics.goals()));
        assertTrue(contrastAfter < contrastBefore);
    }

    private static double contrastSse(Goal[] goals) {
        double sum = 0.0;
        for (var goal : goals) {
            if (!(goal instanceof GoalContrast) || goal._weight == 0.0) continue;
            double value = goal.value();
            if (!Double.isFinite(value) || value >= org.redukti.optim.LMDerMeritFunction.BIGVAL)
                return Double.POSITIVE_INFINITY;
            sum += goal._weight * value * value;
        }
        return sum;
    }

    private record Trace(FederRays rays, List<FederTrace.Surface> records, double[] starts) {}

    private static Trace trace(FederSystem system, List<RayLaunch> launches) {
        var rays = new FederRays(launches.size());
        for (int i = 0; i < rays.size; i++)
            launches.get(i).place(rays, i);
        var starts = FederWaveAberration.startTerms(rays);
        var records = system.trace(rays);
        assertTrue(rays.validCount() == rays.size, "a captured ray failed in Feder");
        return new Trace(rays, records, starts);
    }

    private static double[] opd(FederSystem system, Trace trace, double radius, double lambda, Capture centre) {
        var chief = FederWaveAberration.atImage(trace.rays(), system, trace.records(), 0, trace.starts()[0]);
        double[] values = new double[trace.rays().size];
        for (int i = 1; i < values.length; i++) {
            var image = FederWaveAberration.atImage(trace.rays(), system, trace.records(), i, trace.starts()[i]);
            double index = FederWaveAberration.imageIndex(system);
            if (centre == null) {
                values[i] = FederWaveAberration.finiteSphereOpd(chief, image, index, radius) / lambda;
            } else {
                // A common reference image point need not coincide with this band's chief intercept.
                double y = image.y() - centre.imageY(), z = image.z() - centre.imageZ();
                double along = y * image.dirY() + z * image.dirZ();
                double q = y * y + z * z - along * along;
                double correction = q / (radius + Math.sqrt(radius * radius - q));
                values[i] = (chief.sigma() - image.sigma() + index * (along - correction)) / lambda;
            }
        }
        return values;
    }

    private static double derivativeError(FederSystem system, List<RayLaunch> launches, Trace trace,
                                          List<Pair> pairs, Capture centre, double lambda) {
        var cumulative = new FederCumulative[launches.size()];
        for (int i = 1; i < cumulative.length; i++)
            cumulative[i] = FederCumulative.of(system, trace.records(), i);
        var image = trace.records().get(system.surfaces.length - 1);
        double index = FederWaveAberration.imageIndex(system);
        double radius = centre.radius();
        double maximum = 0.0;
        for (var variable : List.of(
                new FederVariable(new FederPerturbation.Curvature(1), 1e-3),
                new FederVariable(new FederPerturbation.Separation(2), 1.0),
                new FederVariable(new FederPerturbation.Conic(2), 1.0),
                new FederVariable(new FederPerturbation.Deformation(1, 2), 1e-6))) {
            double step = 1e-4;
            var plusSystem = perturbed(system, variable, step);
            var minusSystem = perturbed(system, variable, -step);
            double[] plus = opd(plusSystem, trace(plusSystem, launches), radius, lambda, centre);
            double[] minus = opd(minusSystem, trace(minusSystem, launches), radius, lambda, centre);
            double[] analytic = new double[launches.size()];
            for (int i = 1; i < analytic.length; i++) {
                var parameter = variable.parameter();
                double[] d = cumulative[i].derivative(parameter);
                double y = image.y[i] - centre.imageY(), z = image.z[i] - centre.imageZ();
                double along = y * image.dirY[i] + z * image.dirZ[i];
                double dDirection = y * d[2] + z * d[3];
                double dAlong = d[0] * image.dirY[i] + d[1] * image.dirZ[i] + dDirection;
                double q = y * y + z * z - along * along;
                double dCorrection = (y * d[0] + z * d[1] - along * dAlong) /
                        Math.sqrt(radius * radius - q);
                // The direction-projected intercept motion cancels the image term in dSigma.
                // The chief ray's path derivative is shared and cancels in each pair.
                double local = FederPathDerivatives.local(system, trace.records(), parameter, i);
                analytic[i] = (-local + index * (dDirection - dCorrection)) * variable.scale() / lambda;
            }
            for (var pair : pairs) {
                int a = pair.reference(), b = pair.partner();
                double difference = ((plus[b] - plus[a]) - (minus[b] - minus[a])) / (2.0 * step);
                maximum = Math.max(maximum, Math.abs(difference - (analytic[b] - analytic[a])));
            }
        }
        return maximum;
    }

    private static FederSystem perturbed(FederSystem system, FederVariable variable, double coordinate) {
        var surfaces = system.surfaces.clone();
        int i = variable.parameter().surface();
        surfaces[i] = variable.withValue(surfaces[i], variable.value(surfaces[i]) + coordinate * variable.scale());
        return new FederSystem(surfaces);
    }
}
