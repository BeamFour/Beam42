// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.junit.jupiter.api.Test;
import org.redukti.feder.FederSurface;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.optim.OptimizationBuilder;
import org.redukti.spec.Prescription;
import org.redukti.spec.SurfaceType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RADIAL aspheres through the Feder backend, on a patent lens with odd and even terms.
 *
 * <p>The perturbation tests check the odd-power equations on a synthetic surface. This
 * checks the path from a prescription: which coefficient each variable reads, how it is
 * scaled, the contrast goals' chain rule, and where the solve writes each term back.
 *
 * <p>JP2018-189733 Example 1, configuration 0. Its surfaces 1, 5, 6, 28 and 29 are RADIAL.
 * Surfaces 5 and 6 carry A3 through A16; surface 1 has even powers only.
 */
class FederRadialAsphereTest {
    private static final Path LENS = Path.of(
            "Examples/jfotoptix/sigma-14-24mm-f2.8-art/JP2018-189733_Example01P.txt");

    /** Varied terms as {surface index, coefficient index}; coefficient index n is A(n+1). */
    private static final int[][] TERMS = {
            {4, 2}, {4, 3}, {4, 4},     // surface 5: A3, A4, A5
            {5, 2},                     // surface 6: A3
            {0, 2}, {0, 3},             // surface 1: A3, which starts at zero, and A4
            {28, 5}};                   // surface 29: A6

    private static Prescription prescription() throws Exception {
        var path = Files.isRegularFile(LENS) ? LENS : Path.of("..").resolve(LENS);
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(path.toString());
        return Prescription.build_prescription(specs, false);
    }

    private static OptimizationBuilder builder(Prescription prescription) {
        var builder = OptimizationBuilder.builder(prescription)
                .fields(0.0, 0.7)
                .contrastSampling(3, 6)
                .contrastGoals(OptimizationBuilder.contrast(20, new double[]{1.0, 1.0}));
        for (int[] term : TERMS)
            builder.varyAsphericCoefficient(term[0], term[1]);
        return builder;
    }

    @Test
    void lensHasRadialTermsFromA3() throws Exception {
        var prescription = prescription();
        for (int surface : new int[]{0, 4, 5, 27, 28}) {
            var s = prescription._surfaces[surface];
            assertEquals(SurfaceType.ASPH_RADIAL, s._asph_type, "surface " + (surface + 1));
            assertEquals(0.0, s._coeffs[0]);
            assertEquals(0.0, s._coeffs[1]);
        }
        assertNotEquals(0.0, prescription._surfaces[4]._coeffs[2]);
        assertNotEquals(0.0, prescription._surfaces[5]._coeffs[2]);
    }

    /**
     * Surfaces 5 and 6 have strongly cancelling terms, so the intersection iteration can
     * stall on rounding a little above its regular tolerance. Before the stall was
     * accepted, about 1% of small steps were rejected as failed traces, including the
     * first two listed here.
     */
    @Test
    void radialStepsNearIntersectionToleranceStillTrace() throws Exception {
        var optimizer = builder(prescription()).buildFeder().optimizer();
        double[] x = optimizer.initialCoordinates();
        int rows = optimizer.residuals(x).length;

        List<double[]> steps = new ArrayList<>();
        steps.add(new double[]{1, -1e-7});          // surface 5 A4
        steps.add(new double[]{2, -1e-4});          // surface 5 A5
        for (int column = 0; column < x.length; column++)
            for (int k = 0; k < 20; k++) {
                double h = Math.pow(10.0, -9.0 + 6.0 * k / 19.0);
                steps.add(new double[]{column, h});
                steps.add(new double[]{column, -h});
            }
        for (double[] step : steps) {
            int column = (int) step[0];
            x[column] = step[1];
            String where = "column " + column + " at " + step[1];
            double[] residuals = assertDoesNotThrow(() -> optimizer.residuals(x), where);
            assertEquals(rows, residuals.length, where);
            for (double residual : residuals)
                assertTrue(Double.isFinite(residual), where);
            x[column] = 0.0;
        }
    }

    @Test
    void radialJacobianMatchesCentralDifferences() throws Exception {
        var setup = builder(prescription()).buildFeder();
        assertEquals(TERMS.length, setup.variableCount());
        var optimizer = setup.optimizer();
        double[] x = optimizer.initialCoordinates();
        var evaluation = optimizer.evaluate(x);
        int rows = evaluation.residuals().length;
        // On this lens the differences are rounding-limited below about 1e-4; at 1e-3 every
        // column agrees to about 2e-7 of its largest entry.
        double step = 1e-3;
        int compared = 0;
        for (int col = 0; col < x.length; col++) {
            x[col] = step;
            double[] plus = optimizer.residuals(x);
            x[col] = -step;
            double[] minus = optimizer.residuals(x);
            x[col] = 0.0;
            double largest = 0.0;
            for (int row = 0; row < rows; row++)
                largest = Math.max(largest, Math.abs(evaluation.jacobian()[row + col * rows]));
            assertTrue(largest > 1e-6, "column " + col + " has no sensitivity");
            for (int row = 0; row < rows; row++) {
                double difference = (plus[row] - minus[row]) / (2 * step);
                double analytic = evaluation.jacobian()[row + col * rows];
                assertEquals(difference, analytic, 2e-6 * largest,
                        "row " + row + ", column " + col);
                compared++;
            }
        }
        assertEquals(rows * x.length, compared);
    }

    @Test
    void solveWritesEachRadialTermToItsOwnCoefficient() throws Exception {
        var prescription = prescription();
        var before = new double[prescription._surfaces.length][];
        for (int i = 0; i < before.length; i++)
            if (prescription._surfaces[i]._coeffs != null)
                before[i] = prescription._surfaces[i]._coeffs.clone();
        var result = builder(prescription).buildFeder().solveAndApply(1e-2);

        for (int i = 0; i < before.length; i++) {
            if (before[i] == null)
                continue;
            double[] after = prescription._surfaces[i]._coeffs;
            var solved = result.system().surfaces[i + 1];
            for (int index = 0; index < before[i].length; index++) {
                boolean varied = false;
                for (int[] term : TERMS)
                    varied |= term[0] == i && term[1] == index;
                String where = "surface " + (i + 1) + " A" + (index + 1);
                if (!varied) {
                    assertEquals(before[i][index], after[index], 0.0, where + " must not change");
                    continue;
                }
                assertNotEquals(before[i][index], after[index], where + " should have moved");
                // The power of r decides the Feder slot, independently of the backend.
                int power = index + 1;
                double expected = power % 2 != 0
                        ? slot(solved.odd, (power - 3) / 2)
                        : slot(solved.a, power / 2 - 2);
                assertEquals(expected, after[index], 0.0, where);
            }
        }
    }

    @Test
    void radialA1AndA2CannotBeVaried() throws Exception {
        for (int index : new int[]{0, 1}) {
            var builder = OptimizationBuilder.builder(prescription());
            var error = assertThrows(IllegalArgumentException.class,
                    () -> builder.varyAsphericCoefficient(4, index));
            assertTrue(error.getMessage().contains("radial asphere"), error.getMessage());
        }
    }

    /** The builder accepts A2 on an EVEN_A2 surface; Feder has no r^2 term to vary. */
    @Test
    void evenA2IsRejectedByTheFederBackend() throws Exception {
        var prescription = prescription();
        var surface = prescription._surfaces[28];
        surface._asph_type = SurfaceType.ASPH_EVEN_A2;
        surface._coeffs = new double[]{0.0, 1.29160e-05};
        var builder = OptimizationBuilder.builder(prescription)
                .fields(0.0, 0.7)
                .contrastSampling(3, 6)
                .contrastGoals(OptimizationBuilder.contrast(20, new double[]{1.0, 1.0}))
                .varyAsphericCoefficient(28, 0);
        var error = assertThrows(IllegalArgumentException.class, builder::buildFeder);
        assertTrue(error.getMessage().contains("EVEN A2"), error.getMessage());
    }

    /** The rounding scale of the sag sum adds the terms without letting them cancel. */
    @Test
    void deformationMagnitudeSumsTheTermsWithoutCancelling() {
        var surface = FederSurface.ofRadialPolynomial(0.0, 1.0,
                new double[]{0, 0, 2e-4, -3e-5, 5e-6}, 0.0, 1.0);
        double u = 4.0, r = 2.0;
        double[] terms = {2e-4 * r * r * r, -3e-5 * u * u, 5e-6 * u * u * r};
        assertEquals(terms[0] + terms[1] + terms[2], surface.deformation(u), 1e-18);
        assertEquals(Math.abs(terms[0]) + Math.abs(terms[1]) + Math.abs(terms[2]),
                surface.deformationMagnitude(u), 1e-18);
    }

    private static double slot(double[] coefficients, int slot) {
        return slot < coefficients.length ? coefficients[slot] : 0.0;
    }
}
