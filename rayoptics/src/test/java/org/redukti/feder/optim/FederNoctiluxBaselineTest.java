// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.analysis.SpotAnalysis;
import org.redukti.analysis.SpotOptions;
import org.redukti.analysis.SpotAnalysisResult;
import org.redukti.analysis.SpotIntercepts;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.raytr.TraceGridByWvl;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.VigType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class FederNoctiluxBaselineTest {
    private static final String LENS = "Examples/jfotoptix/leica-m-noctilux-50mm-f1.2/"
            + "US003459468_Example01.txt";
    private static final String HISTORICAL = LENS.replace(".txt", "-trial3.txt");
    private static final double START = 10.0;
    private static final double[] FIELDS = {0, 0.2, 0.4, 0.6, 0.8, 1};
    private static final double[] RMS_TARGETS = {10, 10, 20, 30, 45, 50};
    // Trial 3, sagittal and tangential at 10, then at 20 cycles/mm.
    private static final int[][] MTF_TARGETS = {
            {81, 80, 75, 75, 60, 40}, {81, 60, 55, 65, 60, 40},
            {52, 40, 40, 40, 45, 25}, {52, 30, 25, 10, 34, 20}
    };

    private record Baseline(OpticalModel model, Prescription prescription,
                            SpotAnalysisResult analysis, double[][] coefficients) {
    }

    private static Baseline baseline() throws Exception {
        return baseline(6, 12);
    }

    private static Baseline baseline(int rings, int spokes) throws Exception {
        return baseline(prescription(), rings, spokes);
    }

    private static Baseline baseline(Prescription prescription, int rings, int spokes) {
        var model = model(prescription);
        assertEquals(0.0, model.optical_spec.defocus().get_focus());
        var analysis = SpotAnalysis.eval(model, new SpotOptions().use_gaussian_quadrature()
                .num_rings(rings).num_spokes(spokes).append_failed_rays(true).check_apertures(true));
        double[][] coefficients = new double[model.seq_model.get_num_surfaces()][];
        for (int i = 0; i < prescription._surface_list.size(); i++) {
            var surface = prescription._surface_list.get(i);
            if (surface.is_aspheric())
                coefficients[i + 1] = surface.get_aspheric_coeffs();
        }
        return new Baseline(model, prescription, analysis, coefficients);
    }

    private static Prescription prescription() throws Exception {
        return readPrescription(examplePath(LENS));
    }

    private static Path examplePath(String file) {
        Path root = Path.of(System.getProperty("maven.multiModuleProjectDirectory",
                System.getProperty("user.dir")));
        if (!root.resolve(LENS).toFile().isFile())
            root = root.resolve("..");
        return root.resolve(file);
    }

    private static Prescription readPrescription(Path path) throws Exception {
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(path.toString());
        return Prescription.build_prescription(specs, true);
    }

    private static OpticalModel model(Prescription prescription) {
        return new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, FIELDS, false, VigType.SetPupil, true, 0);
    }

    /** Runs the dense sampling assessment outside the routine test suite. */
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && List.of("trial3-round-trip", "trial3-mtf-only").contains(args[0])) {
            boolean mtfOnly = args[0].equals("trial3-mtf-only");
            var output = Path.of(args[1]);
            if (Files.exists(output))
                throw new IllegalArgumentException("Output already exists: " + output);
            var result = solveTrialThreeWithClearance(!mtfOnly);
            validateRoundTrip(result, output, mtfOnly);
            return;
        }
        if (args.length > 1 || (args.length == 1
                && !List.of("accepted", "mtf-solve", "trial3-solve", "trial3-clearance").contains(args[0])))
            throw new IllegalArgumentException("expected no arguments, accepted, mtf-solve, trial3-solve, trial3-clearance, trial3-round-trip <output>, or trial3-mtf-only <output>");
        if (args.length == 1 && args[0].equals("trial3-clearance")) {
            solveTrialThreeWithClearance(true);
            return;
        }
        if (args.length == 1 && args[0].equals("trial3-solve")) {
            solveFullTrialThree();
            return;
        }
        var model = model(prescription());
        var accepted = args.length == 0 ? null : solveMonochromaticSpotGoals().system();
        if (args.length == 1 && args[0].equals("mtf-solve")) {
            solveMtf(model, accepted);
            return;
        }
        var options = new TraceOptions();
        options.check_apertures = true;
        double[] previous = null;
        for (int rings : new int[]{6, 12, 24, 36, 48, 64, 96, 128, 192, 256}) {
            double[] values = new double[4 * FIELDS.length];
            for (int field = 0; field < FIELDS.length; field++) {
                var grid = SpotAnalysis.eval_gaussian_quadrature(
                        model, field, model.optical_spec.wvls.reference_wvl,
                        rings, 2 * rings, 0.0, false, options).get(0);
                if (accepted == null) {
                    for (int i = 0; i < 4; i++)
                        values[4 * field + i] = directMtf(grid, i < 2 ? 10 : 20, i % 2 == 0);
                } else {
                    replayMtf(accepted, grid, field, values);
                }
            }
            if (previous != null) {
                int worst = 0;
                double max = 0;
                for (int i = 0; i < values.length; i++) {
                    double difference = Math.abs(values[i] - previous[i]);
                    if (difference > max) {
                        max = difference;
                        worst = i;
                    }
                }
                System.out.printf(Locale.ROOT,
                        "%dx%d max change %.8f at field %.1f, %d cycles/mm %s%n",
                        rings, 2 * rings, max, FIELDS[worst / 4],
                        worst % 4 < 2 ? 10 : 20, worst % 2 == 0 ? "sag" : "tan");
            }
            previous = values;
        }
    }

    private static void solveMtf(OpticalModel model, FederSystem start) {
        var options = new TraceOptions();
        options.check_apertures = true;
        var launches = new ArrayList<RayLaunch>();
        var goals = new ArrayList<FederGoal>();
        for (int field = 0; field < FIELDS.length; field++) {
            var grid = SpotAnalysis.eval_gaussian_quadrature(model, field,
                    model.optical_spec.wvls.reference_wvl, 36, 72, 0.0, false, options).get(0);
            var samples = new ArrayList<FederGoal.SpotSample>();
            for (var item : grid.grid) {
                if (!item.valid) continue;
                samples.add(new FederGoal.SpotSample(launches.size(), item.weight));
                launches.add(RayLaunch.fromRayOptics(item.ray_pkg, START));
            }
            for (int i = 0; i < 4; i++)
                goals.add(new FederGoal.GeometricMtf(samples,
                        i % 2 == 0 ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                        i < 2 ? 10 : 20, MTF_TARGETS[i][field] / 100.0, 1.0));
        }
        var optimizer = new FederOptimizer(start, launches, trialVariables(), goals);
        var initial = optimizer.evaluate(optimizer.initialCoordinates());
        long started = System.nanoTime();
        var result = optimizer.solve(1e-8);
        double seconds = (System.nanoTime() - started) / 1e9;
        System.out.printf(Locale.ROOT,
                "MTF solve rays=%d status=%d seconds=%.3f merit=%.8f -> %.8f coordinates=%s%n",
                launches.size(), result.status(), seconds, squaredNorm(initial.residuals()),
                squaredNorm(result.residuals()), Arrays.toString(result.coordinates()));
        assertTrue(result.status() >= 1 && result.status() <= 4, "MINPACK status " + result.status());
        assertTrue(squaredNorm(result.residuals()) < squaredNorm(initial.residuals()));
        double jacobianError = checkJacobian(optimizer, result.coordinates(), 1e-7, 2e-6);
        System.out.printf(Locale.ROOT, "accepted Jacobian max error=%g%n", jacobianError);

        double[] before = new double[goals.size()], after = new double[goals.size()];
        double[] finest = new double[goals.size()];
        for (int field = 0; field < FIELDS.length; field++) {
            var dense = SpotAnalysis.eval_gaussian_quadrature(model, field,
                    model.optical_spec.wvls.reference_wvl, 96, 192, 0.0, false, options).get(0);
            replayMtf(start, dense, field, before);
            replayMtf(result.system(), dense, field, after);
            var finer = SpotAnalysis.eval_gaussian_quadrature(model, field,
                    model.optical_spec.wvls.reference_wvl, 128, 256, 0.0, false, options).get(0);
            replayMtf(result.system(), finer, field, finest);
        }
        double maxChange = 0.0, maxSolveGridError = 0.0, fineMerit = 0.0;
        for (int row = 0; row < goals.size(); row++) {
            double target = goals.get(row).target();
            maxChange = Math.max(maxChange, Math.abs(finest[row] - after[row]));
            maxSolveGridError = Math.max(maxSolveGridError,
                    Math.abs(result.residuals()[row] + target - finest[row]));
            before[row] -= target;
            after[row] -= target;
            fineMerit += Math.pow(finest[row] - target, 2);
        }
        System.out.printf(Locale.ROOT, "96x192 merit=%.8f -> %.8f; 128x256 final merit=%.8f;"
                        + " max 96x192 to 128x256 change=%g; max solve-grid error=%g%n",
                squaredNorm(before), squaredNorm(after), fineMerit, maxChange, maxSolveGridError);
        assertTrue(squaredNorm(after) < squaredNorm(before), "dense-grid merit did not improve");
        for (int field = 0; field < FIELDS.length; field++)
            System.out.printf(Locale.ROOT, "field %.1f accepted 128x256 MTF=%s%n",
                    FIELDS[field], Arrays.toString(Arrays.copyOfRange(finest, 4 * field, 4 * field + 4)));
    }

    private static void replayMtf(FederSystem system, TraceGridByWvl grid, int field, double[] values) {
        var samples = grid.grid.stream().filter(item -> item.valid).toList();
        var rays = new FederRays(samples.size());
        for (int i = 0; i < rays.size; i++)
            RayLaunch.fromRayOptics(samples.get(i).ray_pkg, START).place(rays, i);
        for (int s = 1; s < system.surfaces.length; s++)
            FederTrace.advance(rays, system.surfaces[s - 1], system.surfaces[s], null);
        assertEquals(rays.size, rays.validCount(), "Replay at field " + FIELDS[field]);
        double[] weights = samples.stream().mapToDouble(item -> item.weight).toArray();
        for (int i = 0; i < 4; i++) {
            double[] coordinate = i % 2 == 0 ? rays.z : rays.y;
            double frequency = i < 2 ? 10 : 20;
            double cosine = 0, sine = 0, weight = 0;
            for (int k = 0; k < rays.size; k++) {
                double phase = 2 * Math.PI * frequency * coordinate[k];
                cosine += weights[k] * Math.cos(phase);
                sine += weights[k] * Math.sin(phase);
                weight += weights[k];
            }
            values[4 * field + i] = Math.hypot(cosine, sine) / weight;
        }
    }

    @Test
    void captureTrialThreeBaseline() throws Exception {
        var baseline = baseline();
        var model = baseline.model();
        var prescription = baseline.prescription();
        var analysis = baseline.analysis();
        var mtf = analysis.computeMTFs(new int[]{10, 20});
        var fod = model.optical_spec.parax_data.fod;
        System.out.printf(Locale.ROOT, "wavelengths=%s weights=%s pupil=%s EFL=%.9f f/#=%.9f%n",
                Arrays.toString(prescription._wvls), Arrays.toString(prescription._wts),
                model.optical_spec.pupil.value, fod.efl, fod.fno);

        double maxError = 0.0;
        for (int field = 0; field < FIELDS.length; field++) {
            var spot = analysis.spot_results.get(field);
            int[] counts = new int[spot.trace_results.size()];
            for (int w = 0; w < counts.length; w++) {
                var grid = spot.trace_results.get(w);
                assertEquals(72, grid.grid.size());
                var samples = grid.grid.stream().filter(item -> item.valid).toList();
                counts[w] = samples.size();
                assertTrue(!samples.isEmpty());
                var launches = samples.stream()
                        .map(item -> RayLaunch.fromRayOptics(item.ray_pkg, START)).toList();
                var rays = new FederRays(launches.size());
                for (int i = 0; i < launches.size(); i++) {
                    assertTrue(samples.get(i).weight > 0.0);
                    launches.get(i).place(rays, i);
                }
                FederSystem.fromModel(model, grid.wvl, START, baseline.coefficients()).trace(rays);
                assertEquals(rays.size, rays.validCount());
                for (int i = 0; i < rays.size; i++) {
                    var segments = samples.get(i).ray_pkg.ray;
                    var point = segments.get(segments.size() - 1).p;
                    double error = Math.hypot(point.y - rays.y[i], point.x - rays.z[i]);
                    assertTrue(error < 1e-9, "field " + field + ", wavelength " + grid.wvl
                            + ", sample " + i + ": " + error);
                    maxError = Math.max(maxError, error);
                }
            }
            double rms = spot.get_mean_radius();
            double[] mtfResiduals = {mtf[0].sag_mtf_by_field[field], mtf[0].tan_mtf_by_field[field],
                    mtf[1].sag_mtf_by_field[field], mtf[1].tan_mtf_by_field[field]};
            for (int i = 0; i < mtfResiduals.length; i++) {
                assertTrue(Double.isFinite(mtfResiduals[i]));
                mtfResiduals[i] -= MTF_TARGETS[i][field] / 100.0;
            }
            assertTrue(Double.isFinite(rms));
            System.out.printf(Locale.ROOT, "field=%.1f counts=%s RMS=%.5f residual=%+.5f MTF residuals=%s%n",
                    FIELDS[field], Arrays.toString(counts), rms, rms - RMS_TARGETS[field],
                    Arrays.toString(mtfResiduals));
        }
        System.out.printf(Locale.ROOT, "max intercept error=%.6g mm%n", maxError);
    }

    @Test
    void solveTrialThreeMonochromaticSpotGoals() throws Exception {
        solveMonochromaticSpotGoals();
    }

    private static FederOptimizer.Result solveMonochromaticSpotGoals() throws Exception {
        var baseline = baseline();
        var model = baseline.model();
        double wavelength = model.seq_model.central_wavelength();
        double micrometre = model.nm_to_sys_units(1000.0);
        var launches = new ArrayList<RayLaunch>();
        var goals = new ArrayList<FederGoal>();
        double[] rayOpticsRms = new double[FIELDS.length];
        for (int field = 0; field < FIELDS.length; field++) {
            var grid = baseline.analysis().spot_results.get(field).trace_results.stream()
                    .filter(candidate -> candidate.wvl == wavelength).findFirst().orElseThrow();
            var samples = new ArrayList<FederGoal.SpotSample>();
            for (var item : grid.grid) {
                if (!item.valid) continue;
                samples.add(new FederGoal.SpotSample(launches.size(), item.weight));
                launches.add(RayLaunch.fromRayOptics(item.ray_pkg, START));
            }
            goals.add(new FederGoal.SpotRms(samples, RMS_TARGETS[field] * micrometre, 1));
            var intercepts = new SpotIntercepts(grid);
            var centroid = intercepts.compute_centroid();
            double sum = 0.0, weight = 0.0;
            for (int i = 0; i < intercepts.valid.length; i++) {
                if (!intercepts.valid[i]) continue;
                double x = intercepts.x[i] - centroid.x;
                double y = intercepts.y[i] - centroid.y;
                sum += intercepts.weights[i] * (x * x + y * y);
                weight += intercepts.weights[i];
            }
            rayOpticsRms[field] = Math.sqrt(sum / weight);
        }

        var system = FederSystem.fromModel(model, wavelength, START, baseline.coefficients());
        var optimizer = new FederOptimizer(system, launches, trialVariables(), goals);
        double[] start = optimizer.initialCoordinates();
        var initial = optimizer.evaluate(start);
        for (int i = 0; i < FIELDS.length; i++)
            assertEquals(rayOpticsRms[i], initial.residuals()[i] + RMS_TARGETS[i] * micrometre,
                    1e-10, "baseline RMS at field " + FIELDS[i]);

        double initialError = checkJacobian(optimizer, start);
        var result = optimizer.solve(1e-8);
        assertTrue(result.status() >= 1 && result.status() <= 4, "MINPACK status " + result.status());
        double finalError = checkJacobian(optimizer, result.coordinates());
        assertTrue(squaredNorm(result.residuals()) < 0.25 * squaredNorm(initial.residuals()));
        System.out.printf(Locale.ROOT, "rays=%d status=%d coordinates=%s Jacobian errors=%g / %g merit=%g / %g%n",
                launches.size(), result.status(), Arrays.toString(result.coordinates()),
                initialError, finalError, squaredNorm(initial.residuals()),
                squaredNorm(result.residuals()));
        for (int field = 0; field < FIELDS.length; field++)
            System.out.printf(Locale.ROOT, "field=%.1f RMS um %.5f -> %.5f%n", FIELDS[field],
                    rayOpticsRms[field] / micrometre,
                    result.residuals()[field] / micrometre + RMS_TARGETS[field]);
        return result;
    }

    @Test
    void anchorsMatchNoctiluxBaselineAndFiniteDifferences() throws Exception {
        var baseline = baseline();
        var model = baseline.model();
        double wavelength = model.seq_model.central_wavelength();
        var system = FederSystem.fromModel(model, wavelength, START, baseline.coefficients());
        var path = model.seq_model.path(wavelength, null, null, 1);
        var goals = new ArrayList<FederGoal>();
        var variables = new ArrayList<>(trialVariables());
        // Include every supported parameter kind and the final image separation.
        variables.add(new FederVariable(new FederPerturbation.Conic(1), 0.1));
        variables.add(new FederVariable(new FederPerturbation.Separation(10), 0.1));
        variables.add(new FederVariable(new FederPerturbation.Index(1), 0.01));
        variables.add(new FederVariable(new FederPerturbation.Separation(11), 0.1));
        for (int surface : new int[]{1, 10}) {
            var prescriptionSurfaces = baseline.prescription()._surfaces;
            double height = 0.5 * Math.min(
                    prescriptionSurfaces[surface - 1].get_diameter_by_scenario(0),
                    prescriptionSurfaces[surface].get_diameter_by_scenario(0));
            double expected = prescriptionSurfaces[surface - 1].get_thickness_by_scenario(0)
                    + path.get(surface + 1).ifc.profile.sag(0.0, height)
                    - path.get(surface).ifc.profile.sag(0.0, height);
            var goal = FederGoal.EdgeGap.anchored(system, surface, height, 1.0);
            assertEquals(expected, goal.target(), 1e-12);
            assertEquals(1.0 / (expected * expected), goal.weight(), 1e-12);
            System.out.printf(Locale.ROOT, "edge gap after %d height=%.8f target=%.8f weight=%.8f%n",
                    surface, height, goal.target(), goal.weight());
            goals.add(goal);
        }
        var parax = model.optical_spec.parax_data;
        int stop = model.seq_model.stop_surface;
        double stopHeight = Math.abs(parax.ax_ray.get(stop).ht);
        double focalTarget = baseline.prescription()._focal_length;
        double fNumberTarget = baseline.prescription()._fno;
        goals.add(new FederGoal.EffectiveFocalLength(focalTarget, 1.0));
        goals.add(new FederGoal.FNumber(stop, stopHeight, fNumberTarget, 1.0));
        var grid = baseline.analysis().spot_results.get(0).trace_results.stream()
                .filter(candidate -> candidate.wvl == wavelength).findFirst().orElseThrow();
        var launches = grid.grid.stream().filter(item -> item.valid)
                .map(item -> RayLaunch.fromRayOptics(item.ray_pkg, START)).toList();
        var samples = new ArrayList<FederGoal.SpotSample>();
        int ray = 0;
        for (var item : grid.grid)
            if (item.valid)
                samples.add(new FederGoal.SpotSample(ray++, item.weight));
        for (int i = 0; i < 4; i++)
            goals.add(new FederGoal.GeometricMtf(samples,
                    i % 2 == 0 ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                    i < 2 ? 10 : 20, MTF_TARGETS[i][0] / 100.0, 1.0));
        var optimizer = new FederOptimizer(system, launches, variables, goals);
        var zero = optimizer.evaluate(optimizer.initialCoordinates()).residuals();
        assertEquals(0.0, zero[0]);
        assertEquals(0.0, zero[1]);
        assertEquals(parax.fod.efl - focalTarget, zero[2], 1e-10);
        // RayOptics represents infinity by a large finite object distance.
        assertEquals(parax.fod.fno - fNumberTarget, zero[3], 1e-8);
        System.out.printf(Locale.ROOT, "anchors EFL %.9f -> %.9f, f/# %.9f -> %.9f, stop %d height %.9f%n",
                zero[2] + focalTarget, focalTarget, zero[3] + fNumberTarget, fNumberTarget,
                stop, stopHeight);
        double[] point = {0.4, -0.2, -0.3, 2.2, 0.2, 0.3, 0.1, -0.2};
        double error = checkJacobian(optimizer, point, 1e-7, 2e-6);
        var jacobian = optimizer.evaluate(point).jacobian();
        for (int column : new int[]{2, 3, 4, 7}) {
            assertEquals(0.0, jacobian[2 + column * goals.size()]);
            assertEquals(0.0, jacobian[3 + column * goals.size()]);
        }
        System.out.printf(Locale.ROOT, "paraxial/edge/MTF mixed Jacobian max error=%g%n", error);
    }

    private static List<FederVariable> trialVariables() {
        return List.of(
                new FederVariable(new FederPerturbation.Curvature(1), 1e-3),
                new FederVariable(new FederPerturbation.Curvature(11), 1e-3),
                new FederVariable(new FederPerturbation.Deformation(1, 2), 1e-6),
                new FederVariable(new FederPerturbation.Deformation(11, 2), 1e-6));
    }

    @Test
    void assessDirectGeometricMtf() throws Exception {
        double[] coarse = assessMtf(baseline(), true);
        double[] dense = assessMtf(baseline(24, 48), false);
        double[] finer = assessMtf(baseline(36, 72), false);
        for (int field = 0; field < FIELDS.length; field++) {
            int offset = 4 * field;
            System.out.printf(Locale.ROOT, "field %.1f MTF 6x12=%s 24x48=%s 36x72=%s%n",
                    FIELDS[field], Arrays.toString(Arrays.copyOfRange(coarse, offset, offset + 4)),
                    Arrays.toString(Arrays.copyOfRange(dense, offset, offset + 4)),
                    Arrays.toString(Arrays.copyOfRange(finer, offset, offset + 4)));
        }
    }

    private static double[] assessMtf(Baseline baseline, boolean compareHistogram) {
        var model = baseline.model();
        double wavelength = model.seq_model.central_wavelength();
        var system = FederSystem.fromModel(model, wavelength, START, baseline.coefficients());
        var launches = new ArrayList<RayLaunch>();
        var goals = new ArrayList<FederGoal>();
        var monochromatic = new SpotAnalysisResult(true);
        double[] directRayOptics = new double[4 * FIELDS.length];
        for (int field = 0; field < FIELDS.length; field++) {
            var grid = baseline.analysis().spot_results.get(field).trace_results.stream()
                    .filter(candidate -> candidate.wvl == wavelength).findFirst().orElseThrow();
            var samples = new ArrayList<FederGoal.SpotSample>();
            for (var item : grid.grid) {
                if (!item.valid) continue;
                samples.add(new FederGoal.SpotSample(launches.size(), item.weight));
                launches.add(RayLaunch.fromRayOptics(item.ray_pkg, START));
            }
            if (compareHistogram)
                monochromatic.add(model.optical_spec.fov.fields[field], List.of(grid), wavelength);
            for (int index = 0; index < 4; index++) {
                double frequency = index < 2 ? 10 : 20;
                boolean sagittal = index % 2 == 0;
                directRayOptics[goals.size()] = directMtf(grid, frequency, sagittal);
                goals.add(new FederGoal.GeometricMtf(samples,
                        sagittal ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                        frequency, MTF_TARGETS[index][field] / 100.0, 1.0));
            }
        }
        var optimizer = new FederOptimizer(system, launches, trialVariables(), goals);
        var start = optimizer.initialCoordinates();
        double[] values = optimizer.evaluate(start).residuals();
        for (int row = 0; row < values.length; row++) {
            values[row] += goals.get(row).target();
            assertEquals(directRayOptics[row], values[row], 1e-10, "direct MTF row " + row);
        }
        if (compareHistogram) {
            var histogram = monochromatic.computeMTFs(new int[]{10, 20});
            double maxDifference = 0.0;
            for (int field = 0; field < FIELDS.length; field++) {
                for (int index = 0; index < 4; index++) {
                    var curve = histogram[index / 2];
                    double value = index % 2 == 0 ? curve.sag_mtf_by_field[field]
                            : curve.tan_mtf_by_field[field];
                    assertTrue(Double.isFinite(value));
                    maxDifference = Math.max(maxDifference, Math.abs(value - values[4 * field + index]));
                }
            }
            double jacobianError = checkJacobian(optimizer, start, 1e-7, 2e-6);
            System.out.printf(Locale.ROOT, "MTF histogram max difference=%g, Jacobian max error=%g%n",
                    maxDifference, jacobianError);
        }
        return values;
    }

    private static double directMtf(TraceGridByWvl grid,
                                    double frequency, boolean sagittal) {
        double cosine = 0, sine = 0, weight = 0;
        for (var item : grid.grid) {
            if (!item.valid) continue;
            double phase = 2 * Math.PI * frequency * (sagittal ? item.pupil.x : item.pupil.y);
            cosine += item.weight * Math.cos(phase);
            sine += item.weight * Math.sin(phase);
            weight += item.weight;
        }
        return Math.hypot(cosine, sine) / weight;
    }

    private record PolyTrial(List<FederOptimizer.Wavelength> bands, List<FederGoal> goals) {
    }

    private record FullTrial(FederOptimizer optimizer, List<FederGoal> goals) {
    }

    private static FullTrial fullTrial(Baseline baseline) {
        return fullTrial(baseline, 0);
    }

    private static FullTrial fullTrial(Baseline baseline, double minimumClearance) {
        return fullTrial(baseline, minimumClearance, true);
    }

    private static FullTrial fullTrial(Baseline baseline, double minimumClearance, boolean includeRms) {
        var prescription = baseline.prescription();
        // The old merit uses micrometres for RMS and fractions for MTF.
        var poly = polyTrial(baseline, 1e6);
        var system = poly.bands().get(0).system();
        var variables = new ArrayList<FederVariable>();
        for (int i = 0; i < prescription._surfaces.length; i++) {
            var surface = prescription._surfaces[i];
            if (!surface.is_aperture_stop() && !surface.is_field_stop() && surface._radius != 0.0)
                variables.add(new FederVariable(new FederPerturbation.Curvature(i + 1), 1e-3));
        }
        for (int surface : new int[]{1, 11}) {
            assertTrue(prescription._surfaces[surface - 1].is_aspheric());
            variables.add(new FederVariable(new FederPerturbation.Conic(surface), 1.0));
            double[] scales = {1e-6, 1e-9, 1e-11, 1e-14};
            for (int i = 0; i < scales.length; i++)
                variables.add(new FederVariable(new FederPerturbation.Deformation(surface, i + 2), scales[i]));
        }
        assertEquals(20, variables.size());

        var goals = new ArrayList<>(poly.goals());
        if (!includeRms)
            goals.removeIf(FederGoal.SpotRms.class::isInstance);
        var clearances = new ArrayList<FederRadialClearance>();
        var parax = baseline.model().optical_spec.parax_data;
        int stop = baseline.model().seq_model.stop_surface;
        goals.add(new FederGoal.EffectiveFocalLength(prescription._focal_length, 1.0));
        goals.add(new FederGoal.FNumber(stop, Math.abs(parax.ax_ray.get(stop).ht), prescription._fno, 1.0));
        for (int i = 1; i < prescription._surfaces.length; i++) {
            double height = 0.5 * Math.min(prescription._surfaces[i - 1].get_diameter_by_scenario(0),
                    prescription._surfaces[i].get_diameter_by_scenario(0));
            double gap = FederGoal.EdgeGap.gapAt(system, i, height);
            if (height > 0.0 && Double.isFinite(gap) && gap > 0.0)
                goals.add(FederGoal.EdgeGap.anchored(system, i, height, 1.0));
            if (minimumClearance > 0)
                clearances.add(new FederRadialClearance(i, height, minimumClearance));
        }
        return new FullTrial(new FederOptimizer(poly.bands(), variables, goals, clearances), List.copyOf(goals));
    }

    private static FederOptimizer.Result solveTrialThreeWithClearance(boolean includeRms) throws Exception {
        // Both dense solves start from the same feasible restart for a controlled comparison.
        var coarse = fullTrial(baseline());
        var warm = solveFullTrial(coarse, 6, coarse.optimizer().initialCoordinates(), 1e-5);
        double[] restart = Arrays.stream(warm.coordinates()).map(value -> 0.9 * value).toArray();
        double minimum = 0.05;
        var dense = fullTrial(baseline(24, 48), minimum, includeRms);
        var result = solveFullTrial(dense, 24, restart, 1e-4);
        var replay = fullTrial(baseline(48, 96), minimum, includeRms);
        var start = replay.optimizer().evaluate(replay.optimizer().initialCoordinates()).residuals();
        var backedOff = replay.optimizer().evaluate(restart).residuals();
        var accepted = replay.optimizer().evaluate(result.coordinates()).residuals();
        assertTrue(squaredNorm(accepted) < squaredNorm(backedOff));
        System.out.printf(Locale.ROOT,
                "clearance replay merit original=%.8f restart=%.8f accepted=%.8f, min edge gap=%.8f mm%n",
                squaredNorm(start), squaredNorm(backedOff), squaredNorm(accepted),
                minimumEdgeGap(replay.goals(), accepted));
        return result;
    }

    private static void validateRoundTrip(FederOptimizer.Result result, Path output, boolean mtfOnly) throws Exception {
        var original = baseline(48, 96);
        var copy = prescription();
        for (int i = 0; i < copy._surfaces.length; i++) {
            var surface = copy._surfaces[i];
            var solved = result.system().surfaces[i + 1];
            if (!surface.is_aperture_stop() && !surface.is_field_stop())
                surface._radius = solved.c == 0.0 ? 0.0 : 1.0 / solved.c;
            if (surface.is_aspheric()) {
                surface._k = solved.k - 1.0;
                surface._coeffs = new double[surface._coeffs.length];
                System.arraycopy(solved.a, 0, surface._coeffs, 1, solved.a.length);
            }
        }
        Files.writeString(output, copy.to_opt_bench_str(new StringBuilder()).toString(),
                StandardOpenOption.CREATE_NEW);
        var rebuilt = baseline(readPrescription(output), 48, 96);

        var frozen = polyTrial(original, 1e6);
        var bands = new ArrayList<FederOptimizer.Wavelength>();
        var wavelengths = original.analysis().spot_results.get(0).trace_results.stream()
                .map(grid -> grid.wvl)
                .sorted(java.util.Comparator.comparingDouble(
                        w -> Math.abs(w - original.model().seq_model.central_wavelength()))).toList();
        for (int w = 0; w < wavelengths.size(); w++) {
            var system = FederSystem.fromModel(rebuilt.model(), wavelengths.get(w), START, rebuilt.coefficients());
            var oldBand = frozen.bands().get(w);
            for (int i = 0; i < system.surfaces.length; i++) {
                var expected = result.system().surfaces[i];
                var actual = system.surfaces[i];
                assertEquals(expected.c, actual.c, 1e-16, "curvature at " + i);
                assertEquals(expected.k, actual.k, 1e-16, "conic at " + i);
                assertArrayEquals(expected.a, actual.a, 0.0, "deformation at " + i);
                assertEquals(expected.t, actual.t, 0.0, "separation after " + i);
                assertEquals(oldBand.system().surfaces[i].n, actual.n, 0.0, "index after " + i);
            }
            bands.add(new FederOptimizer.Wavelength(system, oldBand.launches()));
        }
        var replay = fullTrial(original, 0.05);
        var expected = replay.optimizer().evaluate(result.coordinates()).residuals();
        var roundTrip = new FederOptimizer(bands, trialVariables(), replay.goals());
        var actual = roundTrip.evaluate(roundTrip.initialCoordinates()).residuals();
        assertArrayEquals(expected, actual, 1e-8);
        printTrialMetrics("Frozen patent", original, replay,
                replay.optimizer().evaluate(replay.optimizer().initialCoordinates()).residuals(), false);
        printTrialMetrics("Frozen Feder round-trip", original, replay, actual, false);
        var historical = baseline(readPrescription(examplePath(HISTORICAL)), 48, 96);
        printFreshTrialMetrics("Fresh patent", original, replay);
        printFreshTrialMetrics("Fresh historical Trial 3", historical, replay);
        printFreshTrialMetrics(mtfOnly ? "Fresh Feder MTF only" : "Fresh Feder round-trip", rebuilt, replay);
    }

    private static void printFreshTrialMetrics(String label, Baseline baseline, FullTrial replay) {
        double[] residuals = new double[replay.goals().size()];
        for (int field = 0; field < FIELDS.length; field++) {
            var spot = baseline.analysis().spot_results.get(field);
            int row = 5 * field;
            residuals[row] = 1000 * spot.mean_radius - RMS_TARGETS[field];
            for (int i = 0; i < 4; i++)
                residuals[row + i + 1] = directPolyMtf(spot.intercepts, i < 2 ? 10 : 20, i % 2 == 0)
                        - MTF_TARGETS[i][field] / 100.0;
        }
        var system = FederSystem.fromModel(baseline.model(),
                baseline.model().seq_model.central_wavelength(), START, baseline.coefficients());
        for (int row = 5 * FIELDS.length + 2; row < residuals.length; row++) {
            var gap = (FederGoal.EdgeGap) replay.goals().get(row);
            residuals[row] = (FederGoal.EdgeGap.gapAt(system, gap.surface(), gap.height()) - gap.target())
                    * Math.sqrt(gap.weight());
        }
        printTrialMetrics(label, baseline, replay, residuals, true);
    }

    private static void printTrialMetrics(String label, Baseline baseline, FullTrial replay,
                                          double[] residuals, boolean fresh) {
        var fod = baseline.model().optical_spec.parax_data.fod;
        int opticalRows = 5 * FIELDS.length;
        double efl = fresh ? fod.efl : replay.goals().get(opticalRows).target() + residuals[opticalRows];
        double fno = fresh ? fod.fno : replay.goals().get(opticalRows + 1).target() + residuals[opticalRows + 1];
        double mtfSse = 0.0;
        for (int row = 0; row < opticalRows; row++)
            if (replay.goals().get(row) instanceof FederGoal.GeometricMtf)
                mtfSse += residuals[row] * residuals[row];
        System.out.printf(Locale.ROOT,
                "%s: MTF target SSE=%.8f spot/MTF target SSE=%.8f EFL=%.8f mm f/%.8f min edge gap=%.8f mm%n",
                label, mtfSse, squaredNorm(Arrays.copyOf(residuals, opticalRows)), efl, fno,
                minimumEdgeGap(replay.goals(), residuals));
        for (int row = opticalRows + 2; row < residuals.length; row++) {
            var gap = (FederGoal.EdgeGap) replay.goals().get(row);
            System.out.printf(Locale.ROOT, "gap after surface %d at %.5f mm: %.8f mm%n",
                    gap.surface(), gap.height(), gap.target() + residuals[row] / Math.sqrt(gap.weight()));
        }
        for (int field = 0; field < FIELDS.length; field++) {
            int row = field * 5;
            double rms = RMS_TARGETS[field] + residuals[row];
            double[] mtf = new double[4];
            for (int i = 0; i < mtf.length; i++)
                mtf[i] = MTF_TARGETS[i][field] / 100.0 + residuals[row + i + 1];
            System.out.printf(Locale.ROOT, "field %.1f RMS %.6f um MTF %s",
                    FIELDS[field], rms, Arrays.toString(mtf));
            var counts = baseline.analysis().spot_results.get(field).trace_results.stream()
                    .map(grid -> grid.grid.stream().filter(item -> item.valid).count()).toList();
            System.out.println(" transmitted " + counts);
        }
    }

    private static void solveFullTrialThree() throws Exception {
        var seed = fullTrial(baseline());
        var warm = solveFullTrial(seed, 6, seed.optimizer().initialCoordinates(), 1e-5);
        // Give the denser solves some room to step from the coarse geometry.
        double[] restart = Arrays.stream(warm.coordinates()).map(value -> 0.98 * value).toArray();
        var coarse = fullTrial(baseline(24, 48));
        var first = solveFullTrial(coarse, 24, restart, 1e-3);
        var dense = fullTrial(baseline(36, 72));
        var second = solveFullTrial(dense, 36, restart, 1e-3);
        var replay = fullTrial(baseline(48, 96));
        var optimizer = replay.optimizer();
        var start = optimizer.evaluate(optimizer.initialCoordinates()).residuals();
        var warmReplay = optimizer.evaluate(warm.coordinates()).residuals();
        var firstReplay = optimizer.evaluate(first.coordinates()).residuals();
        var secondReplay = optimizer.evaluate(second.coordinates()).residuals();
        System.out.printf(Locale.ROOT, "48x96 merit start=%.8f, 6x12 solution=%.8f, 24x48 solution=%.8f, 36x72 solution=%.8f%n",
                squaredNorm(start), squaredNorm(warmReplay), squaredNorm(firstReplay), squaredNorm(secondReplay));
        assertTrue(squaredNorm(firstReplay) < squaredNorm(start));
        assertTrue(squaredNorm(secondReplay) < squaredNorm(start));
        System.out.printf(Locale.ROOT, "48x96 minimum edge gaps: 6x12=%.8f, 24x48=%.8f, 36x72=%.8f mm%n",
                minimumEdgeGap(replay.goals(), warmReplay), minimumEdgeGap(replay.goals(), firstReplay),
                minimumEdgeGap(replay.goals(), secondReplay));
        for (double fraction : new double[]{0.80, 0.85, 0.90, 0.95}) {
            double[] point = Arrays.stream(warm.coordinates()).map(value -> fraction * value).toArray();
            double[] residuals = optimizer.evaluate(point).residuals();
            System.out.printf(Locale.ROOT, "48x96 coarse step fraction %.2f merit=%.8f min edge gap=%.8f mm%n",
                    fraction, squaredNorm(residuals), minimumEdgeGap(replay.goals(), residuals));
        }
        double mtfDifference = 0.0;
        for (int row = 0; row < replay.goals().size(); row++) {
            var goal = replay.goals().get(row);
            double value = goal.target() + secondReplay[row] / Math.sqrt(goal.weight());
            if (goal instanceof FederGoal.GeometricMtf) {
                mtfDifference = Math.max(mtfDifference, Math.abs(secondReplay[row] - firstReplay[row]));
            }
            System.out.printf(Locale.ROOT, "row %d accepted=%.8f target=%.8f%n", row, value, goal.target());
        }
        System.out.printf(Locale.ROOT, "48x96 replay maximum MTF difference between solutions=%g%n", mtfDifference);
    }

    private static double minimumEdgeGap(List<FederGoal> goals, double[] residuals) {
        double minimum = Double.POSITIVE_INFINITY;
        for (int row = 0; row < goals.size(); row++) {
            if (goals.get(row) instanceof FederGoal.EdgeGap gap)
                minimum = Math.min(minimum, gap.target() + residuals[row] / Math.sqrt(gap.weight()));
        }
        return minimum;
    }

    private static FederOptimizer.Result solveFullTrial(FullTrial trial, int rings,
                                                        double[] start, double tolerance) {
        var optimizer = trial.optimizer();
        var before = optimizer.evaluate(start).residuals();
        System.out.printf(Locale.ROOT, "Starting %dx%d full solve, initial merit=%.8f%n",
                rings, 2 * rings, squaredNorm(before));
        long started = System.nanoTime();
        var result = optimizer.solve(start, tolerance);
        System.out.printf(Locale.ROOT, "%dx%d full solve rows=%d status=%d seconds=%.3f merit=%.8f -> %.8f%n",
                rings, 2 * rings, before.length, result.status(), (System.nanoTime() - started) / 1e9,
                squaredNorm(before), squaredNorm(result.residuals()));
        System.out.println("coordinates=" + Arrays.toString(result.coordinates()));
        assertTrue(result.status() >= 1 && result.status() <= 5, "MINPACK status " + result.status());
        // Status 2 can report a step below tolerance even when no point was accepted.
        assertTrue(squaredNorm(result.residuals()) <= squaredNorm(before));
        double initialError = checkJacobian(optimizer, start, 1e-6, 5e-4);
        double acceptedError = checkJacobian(optimizer, result.coordinates(), 1e-6, 5e-4);
        System.out.printf(Locale.ROOT, "Jacobian max errors start=%g accepted=%g%n", initialError, acceptedError);
        return result;
    }

    private static PolyTrial polyTrial(Baseline baseline, double rmsWeight) {
        var model = baseline.model();
        var analysis = baseline.analysis();
        double reference = model.seq_model.central_wavelength();
        var bandOrder = analysis.spot_results.get(0).trace_results.stream().map(grid -> grid.wvl)
                .sorted(java.util.Comparator.comparingDouble(w -> Math.abs(w - reference))).toList();
        var rmsSamples = new ArrayList<List<FederGoal.SpotSample>>();
        var centroidSamples = new ArrayList<List<FederGoal.SpotSample>>();
        var mtfSamples = new ArrayList<List<FederGoal.SpotSample>>();
        for (int field = 0; field < FIELDS.length; field++) {
            rmsSamples.add(new ArrayList<>());
            centroidSamples.add(new ArrayList<>());
            mtfSamples.add(new ArrayList<>());
        }
        var bands = new ArrayList<FederOptimizer.Wavelength>();
        int ray = 0;
        for (double wavelength : bandOrder) {
            var launches = new ArrayList<RayLaunch>();
            for (int field = 0; field < FIELDS.length; field++) {
                var grid = analysis.spot_results.get(field).trace_results.stream()
                        .filter(candidate -> candidate.wvl == wavelength).findFirst().orElseThrow();
                double total = grid.grid.stream().filter(item -> item.valid)
                        .mapToDouble(item -> item.weight).sum();
                for (var item : grid.grid) {
                    if (!item.valid) continue;
                    var sample = new FederGoal.SpotSample(ray, item.weight);
                    rmsSamples.get(field).add(sample);
                    if (wavelength == reference)
                        centroidSamples.get(field).add(sample);
                    mtfSamples.get(field).add(new FederGoal.SpotSample(ray++, item.weight / total));
                    launches.add(RayLaunch.fromRayOptics(item.ray_pkg, START));
                }
            }
            bands.add(new FederOptimizer.Wavelength(
                    FederSystem.fromModel(model, wavelength, START, baseline.coefficients()), launches));
        }
        var goals = new ArrayList<FederGoal>();
        for (int field = 0; field < FIELDS.length; field++) {
            goals.add(new FederGoal.SpotRms(rmsSamples.get(field), centroidSamples.get(field),
                    RMS_TARGETS[field] / 1000.0, rmsWeight));
            for (int i = 0; i < 4; i++)
                goals.add(new FederGoal.GeometricMtf(mtfSamples.get(field),
                        i % 2 == 0 ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                        i < 2 ? 10 : 20, MTF_TARGETS[i][field] / 100.0, 1.0));
        }
        return new PolyTrial(bands, goals);
    }

    @Test
    void polychromaticTrialThreeGoalsMatchRayOpticsIntercepts() throws Exception {
        var baseline = baseline();
        var analysis = baseline.analysis();
        var trial = polyTrial(baseline, 1.0);
        var goals = trial.goals();
        var optimizer = new FederOptimizer(trial.bands(), trialVariables(), goals);
        var start = optimizer.initialCoordinates();
        var values = optimizer.evaluate(start).residuals();
        var histogram = analysis.computeMTFs(new int[]{10, 20});
        var dense = baseline(24, 48).analysis();
        var finer = baseline(36, 72).analysis();
        double maxRmsError = 0, maxDirectError = 0, maxHistogramError = 0;
        double maxCoarseChange = 0, maxDenseChange = 0;
        for (int field = 0; field < FIELDS.length; field++) {
            var spot = analysis.spot_results.get(field);
            int row = field * 5;
            double rms = values[row] + goals.get(row).target();
            maxRmsError = Math.max(maxRmsError, Math.abs(spot.mean_radius - rms));
            for (int i = 0; i < 4; i++) {
                boolean sagittal = i % 2 == 0;
                double frequency = i < 2 ? 10 : 20;
                var curve = histogram[i / 2];
                double fft = sagittal ? curve.sag_mtf_by_field[field] : curve.tan_mtf_by_field[field];
                double value = values[row + i + 1] + goals.get(row + i + 1).target();
                double direct = directPolyMtf(spot.intercepts, frequency, sagittal);
                double denseMtf = directPolyMtf(dense.spot_results.get(field).intercepts, frequency, sagittal);
                double finerMtf = directPolyMtf(finer.spot_results.get(field).intercepts, frequency, sagittal);
                maxDirectError = Math.max(maxDirectError, Math.abs(direct - value));
                maxHistogramError = Math.max(maxHistogramError, Math.abs(fft - value));
                maxCoarseChange = Math.max(maxCoarseChange, Math.abs(direct - denseMtf));
                maxDenseChange = Math.max(maxDenseChange, Math.abs(denseMtf - finerMtf));
            }
        }
        assertTrue(maxRmsError < 1e-10, "RMS error " + maxRmsError);
        assertTrue(maxDirectError < 1e-10, "direct MTF error " + maxDirectError);
        assertTrue(Double.isFinite(maxHistogramError));
        assertTrue(Double.isFinite(maxDenseChange) && maxDenseChange < maxCoarseChange);
        double initialError = checkJacobian(optimizer, start, 1e-7, 2e-6);
        double movedError = checkJacobian(optimizer, new double[]{0.4, -0.2, -0.3, 2.2}, 1e-7, 2e-6);
        System.out.printf(Locale.ROOT,
                "poly RMS error=%g mm, direct MTF error=%g, FFT difference=%g, Jacobian errors=%g / %g%n",
                maxRmsError, maxDirectError, maxHistogramError, initialError, movedError);
        System.out.printf(Locale.ROOT, "poly MTF sampling changes 6x12 to 24x48=%g, 24x48 to 36x72=%g%n",
                maxCoarseChange, maxDenseChange);
    }

    static double directPolyMtf(List<SpotIntercepts> bands, double frequency, boolean sagittal) {
        return directPolyMtf(bands, frequency, sagittal, wavelength -> 1.0);
    }

    static double directPolyMtf(List<SpotIntercepts> bands, double frequency, boolean sagittal,
                                java.util.function.DoubleUnaryOperator wavelengthWeight) {
        double cosine = 0, sine = 0, weightSum = 0;
        for (var band : bands) {
            double weight = wavelengthWeight.applyAsDouble(band.wvl);
            if (weight == 0.0) continue;
            double real = 0, imaginary = 0, total = 0;
            double[] coordinates = sagittal ? band.x : band.y;
            for (int i = 0; i < coordinates.length; i++) {
                if (!band.valid[i]) continue;
                double phase = 2 * Math.PI * frequency * coordinates[i];
                real += band.weights[i] * Math.cos(phase);
                imaginary += band.weights[i] * Math.sin(phase);
                total += band.weights[i];
            }
            cosine += weight * real / total;
            sine += weight * imaginary / total;
            weightSum += weight;
        }
        return Math.hypot(cosine, sine) / weightSum;
    }

    private static double checkJacobian(FederOptimizer optimizer, double[] coordinates) {
        return checkJacobian(optimizer, coordinates, 1e-6, 2e-8);
    }

    private static double checkJacobian(FederOptimizer optimizer, double[] coordinates,
                                        double step, double tolerance) {
        var evaluation = optimizer.evaluate(coordinates);
        int rows = evaluation.residuals().length;
        double maxError = 0.0;
        for (int column = 0; column < coordinates.length; column++) {
            double[] plus = coordinates.clone(), minus = coordinates.clone();
            plus[column] += step;
            minus[column] -= step;
            double[] fPlus = optimizer.evaluate(plus).residuals();
            double[] fMinus = optimizer.evaluate(minus).residuals();
            for (int row = 0; row < rows; row++) {
                double finiteDifference = (fPlus[row] - fMinus[row]) / (2 * step);
                double analytic = evaluation.jacobian()[row + column * rows];
                assertEquals(finiteDifference, analytic, tolerance,
                        "Jacobian row " + row + ", column " + column);
                maxError = Math.max(maxError, Math.abs(finiteDifference - analytic));
            }
        }
        return maxError;
    }

    private static double squaredNorm(double[] values) {
        return Arrays.stream(values).map(value -> value * value).sum();
    }
}
