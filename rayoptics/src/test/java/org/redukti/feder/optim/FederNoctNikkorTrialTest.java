// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.analysis.SpotAnalysis;
import org.redukti.analysis.SpotOptions;
import org.redukti.analysis.SpotAnalysisResult;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.optim.Analysis;
import org.redukti.optim.FederOptimizationBackend;
import org.redukti.optim.OptimizationBuilder;
import org.redukti.optim.OptimizationTrial;
import org.redukti.optim.ParaxHelper;
import org.redukti.spec.Prescription;
import org.redukti.spec.SurfaceType;
import org.redukti.spec.WavelengthSet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class FederNoctNikkorTrialTest {
    private static final Path LENS = Path.of("Examples/jfotoptix/nikkor-58mm-f1.2/version5/Noct-Nikkor-58mmf1.2.txt");

    private static OptimizationBuilder builder() throws Exception {
        return builder(6);
    }

    private static OptimizationBuilder builder(int trial) throws Exception {
        var path = Files.isRegularFile(LENS) ? LENS : Path.of("..").resolve(LENS);
        return OptimizationTrial.read(Files.readString(path), trial, true);
    }

    private static FederOptimizationBackend.Setup capture(int rings) throws Exception {
        return builder().gaussianQuadratureSampling(rings, 2 * rings).buildFeder();
    }

    private static SpotAnalysisResult spots(Analysis analysis, int rings) {
        return SpotAnalysis.eval(analysis._opt_model, new SpotOptions().use_gaussian_quadrature()
                .num_rings(rings).num_spokes(2 * rings).check_apertures(analysis._check_spot_apertures));
    }

    @Test
    void rejectsUnsupportedOpticalGoals() throws Exception {
        var builder = builder().rayAberrationGoals();
        var error = assertThrows(IllegalArgumentException.class, builder::buildFeder);
        assertTrue(error.getMessage().contains("geometric MTF"));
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
        double step = 1e-7;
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

    @Test
    void radialTermsRoundTripThroughTheFederBackend() throws Exception {
        var prescription = builder().prescription();
        var front = prescription._surfaces[0];
        front._asph_type = SurfaceType.ASPH_RADIAL;
        double a3 = 1e-7, a4 = 1e-8;
        front._coeffs = new double[]{0.0, 0.0, a3, a4};
        var setup = OptimizationBuilder.builder(prescription)
                .fields(0.0, 0.7)
                .gaussianQuadratureSampling(4, 8)
                .varyAsphericCoefficient(0, 2, 1e7)
                .varyAsphericCoefficient(0, 3, 1e8)
                .mtfGoals(OptimizationBuilder.mtf(10, new double[]{65, 55}, new double[]{65, 55}))
                .buildFeder();
        var optimizer = setup.optimizer();
        var initial = optimizer.evaluate(optimizer.initialCoordinates());
        var solved = setup.solveAndApply();
        var surface = solved.system().surfaces[1];
        assertEquals(surface.odd.length == 0 ? 0.0 : surface.odd[0], front._coeffs[2]);
        assertEquals(surface.a.length == 0 ? 0.0 : surface.a[0], front._coeffs[3]);
        assertNotEquals(a3, front._coeffs[2]);
        assertNotEquals(a4, front._coeffs[3]);
        assertTrue(squaredNorm(solved.residuals()) < squaredNorm(initial.residuals()));
    }

    /**
     * Trial 7 solved as {@code LensTool2 --optimize 7 --optimize-backend feder} solves it,
     * to the design that run produced. A regression test for the whole Feder path: trial
     * setup, trace, MTF goals, Jacobian and the MINPACK solve. It takes several seconds.
     * <p>
     * The solve is deterministic, so a change that leaves the arithmetic as it was keeps
     * these values to the last bit. A change that only regroups the arithmetic moves them
     * in the last bits at the start, and the solve can carry that further; check that the
     * final SSE is no worse before recapturing.
     */
    @Test
    void trialSevenSolvesToTheRecordedDesign() throws Exception {
        var builder = builder(7);
        var setup = builder.buildFeder();
        var optimizer = setup.optimizer();
        assertEquals(30, setup.variableCount());
        assertEquals(105, setup.goals().size());
        double before = squaredNorm(optimizer.residuals(optimizer.initialCoordinates()));
        assertEquals(4.1566148415028765, before, 1e-12 * before, "starting SSE");

        var result = setup.solveAndApply();
        assertEquals(1, result.status(), "MINPACK status");
        double after = squaredNorm(result.residuals());
        assertEquals(0.1843589733624081, after, 1e-9 * after, "final SSE");

        double[] radius = {85.33825939559385, 0.0, 34.35655532941347, 73.22540582838549,
                126.12739098373478, 23.314307613828483, 0.0, -23.59542850159417,
                301.43113454837544, -38.022011676571545, -404.26628536526863,
                -54.52212455467882, 206.36940637611028, -100.72230908995145};
        double[] thickness = {6.6288121835165805, 0.10001489596838839, 9.672381257764545,
                1.5510533822817905, 2.9383592714293276, 8.054996786075789, 7.721312193740477,
                1.5760732273527784, 8.071103331102645, 0.14920467733318893, 5.9462370420944035,
                0.0, 3.953138941671847, 37.96735467958088};
        var surfaces = builder.prescription()._surfaces;
        assertEquals(radius.length, surfaces.length);
        for (int i = 0; i < surfaces.length; i++) {
            assertClose(radius[i], surfaces[i]._radius, "radius of surface " + (i + 1));
            assertClose(thickness[i], surfaces[i]._thickness, "thickness after surface " + (i + 1));
        }
        assertClose(-1.5701857123988074, surfaces[0]._k, "conic of surface 1");
        double[] coefficients = {0.0, 3.9786328736096415E-7, -6.863424532603982E-10,
                1.6390159435414466E-12, -1.1542058933368195E-15};
        for (int j = 0; j < coefficients.length; j++)
            assertClose(coefficients[j], surfaces[0]._coeffs[j], "coefficient " + j + " of surface 1");
    }

    private static void assertClose(double expected, double actual, String message) {
        assertEquals(expected, actual, 1e-9 * Math.abs(expected), message);
    }

    /** Trial setup emits sagittal and tangential goals in field order for each frequency. */
    private static int mtfField(FederOptimizationBackend.Setup trial, int row) {
        int first = 0;
        while (!(trial.goals().get(first) instanceof FederGoal.GeometricMtf)) first++;
        return (row - first) / 2 % trial.spots().spot_results.size();
    }

    private static double directResidual(SpotAnalysisResult spots, FederGoal.GeometricMtf mtf, int field) {
        var spectrum = WavelengthSet.standardFiveColor();
        double[] wavelengths = spectrum.wavelengths();
        double[] weights = spectrum.weights();
        double value = FederNoctiluxBaselineTest.directPolyMtf(spots.spot_results.get(field).intercepts,
                mtf.frequency(), mtf.axis() == FederGoal.Axis.Z, wavelength -> {
                    for (int i = 0; i < wavelengths.length; i++) {
                        if (wavelengths[i] == wavelength) return weights[i];
                    }
                    throw new AssertionError("Unexpected wavelength: " + wavelength);
                });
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

        var setup = builder().build();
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

    private static void reportFresh(String label, Analysis analysis, FederOptimizationBackend.Setup trial) {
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
