// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.analysis.SpotAnalysis;
import org.redukti.analysis.SpotOptions;
import org.redukti.analysis.SpotAnalysisResult;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSystem;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.optim.Analysis;
import org.redukti.optim.ConstraintCurvature;
import org.redukti.optim.ConstraintEdgeThickness;
import org.redukti.optim.ConstraintThickness;
import org.redukti.optim.GoalGeoMTF;
import org.redukti.optim.GoalParax;
import org.redukti.optim.OptimizationBuilder;
import org.redukti.optim.OptimizationTrial;
import org.redukti.optim.ParaxHelper;
import org.redukti.optim.Var;
import org.redukti.optim.VarAsphCoeff;
import org.redukti.optim.VarAsphK;
import org.redukti.optim.VarRadius;
import org.redukti.optim.VarThickness;
import org.redukti.rayoptics.util.Orientation;
import org.redukti.spec.Prescription;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class FederNoctNikkorTrialTest {
    private static final Path LENS = Path.of("Examples/jfotoptix/nikkor-58mm-f1.2/version5/Noct-Nikkor-58mmf1.2.txt");
    private static final double LAUNCH_DISTANCE = 10.0;

    private static OptimizationBuilder.OptimizationSetup setup() throws Exception {
        var path = Files.isRegularFile(LENS) ? LENS : Path.of("..").resolve(LENS);
        return OptimizationTrial.read(Files.readString(path), 6, true).build();
    }

    private record Trial(FederOptimizer optimizer, List<FederGoal> goals, SpotAnalysisResult spots,
                         double[] baselineParaxial) {}

    private static Trial capture(int rings) throws Exception {
        var setup = setup();
        var analysis = setup.analysis();
        analysis.using_gauss_quadrature_pattern(rings, 2 * rings).compute();
        var spots = spots(analysis, rings);
        var model = analysis._opt_model;
        var prescription = analysis._prescription;
        var coefficients = new double[model.seq_model.get_num_surfaces()][];
        for (int s = 0; s < prescription._surfaces.length; s++)
            coefficients[s + 1] = prescription._surfaces[s].get_aspheric_coeffs();

        var samples = new ArrayList<List<FederGoal.SpotSample>>();
        for (int field = 0; field < analysis._fields.length; field++)
            samples.add(new ArrayList<>());
        var bands = new ArrayList<FederOptimizer.Wavelength>();
        int ray = 0;
        for (int w = 0; w < prescription._wvls.length; w++) {
            var launches = new ArrayList<RayLaunch>();
            for (int f = 0; f < samples.size(); f++) {
                var grid = spots.spot_results.get(f).trace_results.get(w);
                double total = grid.grid.stream().filter(item -> item.valid)
                        .mapToDouble(item -> item.weight).sum();
                assertTrue(total > 0.0, "empty field " + f + " at wavelength " + grid.wvl);
                assertEquals(prescription._wvls[w], grid.wvl);
                for (var item : grid.grid) {
                    if (!item.valid) continue;
                    samples.get(f).add(new FederGoal.SpotSample(ray++, item.weight / total));
                    launches.add(RayLaunch.fromRayOptics(item.ray_pkg, LAUNCH_DISTANCE));
                }
            }
            bands.add(new FederOptimizer.Wavelength(
                    FederSystem.fromModel(model, prescription._wvls[w], LAUNCH_DISTANCE, coefficients), launches));
        }

        var variables = Arrays.stream(setup.variables()).map(FederNoctNikkorTrialTest::variable).toList();
        var goals = new ArrayList<FederGoal>();
        for (var goal : setup.goals()) {
            double target = goal._target, weight = goal._weight;
            if (goal instanceof GoalGeoMTF mtf) {
                goals.add(new FederGoal.GeometricMtf(samples.get(mtf._field - 1),
                        mtf._orientation == Orientation.SAGITTAL ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                        mtf._freq, target, weight));
            } else if (goal instanceof ConstraintEdgeThickness edge) {
                goals.add(new FederGoal.EdgeGap(edge._surface_id + 1, edge._height, target, weight));
            } else if (goal instanceof ConstraintCurvature c) {
                goals.add(new FederGoal.ParameterAnchor(new FederPerturbation.Curvature(c._surface_id + 1),
                        target, weight));
            } else if (goal instanceof ConstraintThickness t) {
                goals.add(new FederGoal.ParameterAnchor(new FederPerturbation.Separation(t._surface_id + 1),
                        target, weight));
            } else if (goal instanceof GoalParax parax && parax._parax_id == ParaxHelper.Effective_focal_length) {
                goals.add(new FederGoal.EffectiveFocalLength(target, weight));
            } else if (goal instanceof GoalParax parax && parax._parax_id == ParaxHelper.Fno) {
                int stop = model.seq_model.stop_surface;
                double height = Math.abs(model.optical_spec.parax_data.ax_ray.get(stop).ht);
                goals.add(new FederGoal.FNumber(stop, height, target, weight));
            } else {
                throw new IllegalArgumentException("unsupported Trial 6 goal " + goal);
            }
        }
        return new Trial(new FederOptimizer(bands, variables, goals), goals, spots, analysis._pfo);
    }

    private static FederVariable variable(Var var) {
        if (var instanceof VarRadius c)
            return new FederVariable(new FederPerturbation.Curvature(c._surface_id + 1), 1e-3);
        if (var instanceof VarThickness t)
            return new FederVariable(new FederPerturbation.Separation(t._surface_id + 1), 1.0);
        if (var instanceof VarAsphK k)
            return new FederVariable(new FederPerturbation.Conic(k._surface_id + 1), 1.0);
        if (var instanceof VarAsphCoeff a)
            return new FederVariable(new FederPerturbation.Deformation(a._surface_id + 1, a._index + 1),
                    1.0 / a.get_scaling_factor());
        throw new IllegalArgumentException("unsupported Trial 6 variable " + var);
    }

    private static SpotAnalysisResult spots(Analysis analysis, int rings) {
        return SpotAnalysis.eval(analysis._opt_model, new SpotOptions().use_gaussian_quadrature()
                .num_rings(rings).num_spokes(2 * rings).check_apertures(analysis._check_spot_apertures));
    }

    @Test
    void trialSixJacobianMatchesCentralDifferences() throws Exception {
        var trial = capture(4);
        var optimizer = trial.optimizer();
        var x = optimizer.initialCoordinates();
        var evaluation = optimizer.evaluate(x);
        assertEquals(66, trial.goals().stream().filter(FederGoal.GeometricMtf.class::isInstance).count());
        int rows = trial.goals().size();
        for (int row = 0; row < rows; row++) {
            var goal = trial.goals().get(row);
            double expected = 0.0;
            if (goal instanceof FederGoal.GeometricMtf mtf)
                expected = directResidual(trial.spots(), mtf, mtfField(trial, row));
            else if (goal instanceof FederGoal.EffectiveFocalLength)
                expected = (trial.baselineParaxial()[ParaxHelper.Effective_focal_length] - goal.target())
                        * Math.sqrt(goal.weight());
            else if (goal instanceof FederGoal.FNumber)
                expected = (trial.baselineParaxial()[ParaxHelper.Fno] - goal.target()) * Math.sqrt(goal.weight());
            assertEquals(expected, evaluation.residuals()[row], 1e-7, "baseline row " + row);
        }
        double step = 2e-7;
        for (int col = 0; col < x.length; col++) {
            x[col] = step;
            var plus = optimizer.evaluate(x).residuals();
            x[col] = -step;
            var minus = optimizer.evaluate(x).residuals();
            x[col] = 0.0;
            for (int row = 0; row < rows; row++)
                assertEquals((plus[row] - minus[row]) / (2 * step),
                        evaluation.jacobian()[row + col * rows], 2e-5, "row " + row + ", column " + col);
        }
    }

    /** Trial setup emits sagittal and tangential goals in field order for each frequency. */
    private static int mtfField(Trial trial, int row) {
        int first = 0;
        while (!(trial.goals().get(first) instanceof FederGoal.GeometricMtf)) first++;
        return (row - first) / 2 % trial.spots().spot_results.size();
    }

    private static double directResidual(SpotAnalysisResult spots, FederGoal.GeometricMtf mtf, int field) {
        double value = FederNoctiluxBaselineTest.directPolyMtf(spots.spot_results.get(field).intercepts,
                mtf.frequency(), mtf.axis() == FederGoal.Axis.Z);
        return (value - mtf.target()) * Math.sqrt(mtf.weight());
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2)
            throw new IllegalArgumentException("expected output path and optional solve ring count");
        var output = Path.of(args[0]);
        if (Files.exists(output))
            throw new IllegalArgumentException("output already exists: " + output);

        int rings = args.length == 2 ? Integer.parseInt(args[1]) : 12;
        var trial = capture(rings);
        var optimizer = trial.optimizer();
        var initial = optimizer.evaluate(optimizer.initialCoordinates()).residuals();
        var result = optimizer.solve(1e-5);
        String grid = rings + "x" + 2 * rings;
        report("Frozen " + grid + " start", trial.goals(), initial);
        report("Frozen " + grid + " solution, MINPACK " + result.status(), trial.goals(), result.residuals());
        assertTrue(squaredNorm(result.residuals()) < squaredNorm(initial));

        var replay = capture(20);
        report("Frozen 20x40 start", replay.goals(),
                replay.optimizer().evaluate(replay.optimizer().initialCoordinates()).residuals());
        report("Frozen 20x40 solution", replay.goals(),
                replay.optimizer().evaluate(result.coordinates()).residuals());

        var setup = setup();
        var analysis = setup.analysis().freezing_vignetting(false);
        analysis.compute();
        reportFresh("Fresh start", analysis, trial);
        var prescription = analysis._prescription;
        for (int i = 0; i < prescription._surfaces.length; i++) {
            var surface = prescription._surfaces[i];
            var solved = result.system().surfaces[i + 1];
            surface._thickness = solved.t;
            if (!surface.is_aperture_stop() && !surface.is_field_stop())
                surface._radius = solved.c == 0.0 ? 0.0 : 1.0 / solved.c;
            if (surface.is_aspheric()) {
                surface._k = solved.k - 1.0;
                Arrays.fill(surface._coeffs, 0.0);
                System.arraycopy(solved.a, 0, surface._coeffs, 1, solved.a.length);
            }
        }
        var text = prescription.to_opt_bench_str(new StringBuilder()).toString();
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_buffer(text);
        var rebuilt = Prescription.build_prescription(specs, true, prescription._wvls, prescription._wts);
        analysis._prescription = rebuilt;
        analysis.compute();
        reportFresh("Fresh reloaded solution", analysis, trial);
        Files.writeString(output, text, StandardOpenOption.CREATE_NEW);
    }

    private static void report(String label, List<FederGoal> goals, double[] residuals) {
        double mtf = 0.0, minimumEdge = Double.POSITIVE_INFINITY;
        for (int i = 0; i < goals.size(); i++) {
            var goal = goals.get(i);
            if (goal instanceof FederGoal.GeometricMtf)
                mtf += residuals[i] * residuals[i];
            else if (goal instanceof FederGoal.EdgeGap)
                minimumEdge = Math.min(minimumEdge, goal.target() + residuals[i] / Math.sqrt(goal.weight()));
        }
        System.out.printf(Locale.ROOT, "%s: MTF SSE %.8f, total SSE %.8f, minimum anchored edge %.6f mm%n",
                label, mtf, squaredNorm(residuals), minimumEdge);
    }

    private static void reportFresh(String label, Analysis analysis, Trial trial) {
        var spots = spots(analysis, 32);
        var goals = trial.goals();
        double sum = 0.0;
        double fftSum = 0.0;
        for (int i = 0; i < goals.size(); i++) {
            if (goals.get(i) instanceof FederGoal.GeometricMtf mtf) {
                int field = mtfField(trial, i);
                double residual = directResidual(spots, mtf, field);
                sum += residual * residual;
                var fft = analysis._mtfs[Arrays.binarySearch(analysis._freqs, (int) mtf.frequency())];
                double value = mtf.axis() == FederGoal.Axis.Z
                        ? fft.sag_mtf_by_field[field] : fft.tan_mtf_by_field[field];
                fftSum += mtf.weight() * Math.pow(value - mtf.target(), 2);
            }
        }
        var fod = analysis._opt_model.optical_spec.parax_data.fod;
        System.out.printf(Locale.ROOT, "%s: 32x64 direct MTF SSE %.8f, trial FFT MTF SSE %.8f, EFL %.6f mm, f/%.6f%n",
                label, sum, fftSum, fod.efl, fod.fno);
    }

    private static double squaredNorm(double[] values) {
        return Arrays.stream(values).map(value -> value * value).sum();
    }
}
