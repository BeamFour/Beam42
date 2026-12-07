// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The perturbation recursion of 1968 §IV and §VI against finite differences.
 *
 * <p>Every element of Tables I and II is reached: all five parameter kinds on both surfaces
 * of a conic-plus-deformation singlet, over a meridional and two skew rays, comparing all
 * four components of {@code (D_p y, D_p z, D_p Y, D_p Z)} at the focal plane.
 *
 * <p><b>Skew rays are not optional here.</b> A meridional ray leaves {@code z} and {@code Z}
 * identically zero, and with them half of Table I, so a transposition in those elements
 * passes unnoticed. The first version of this recursion had exactly that, and only a skew
 * ray revealed it.
 *
 * <p>The system's deformation coefficients are deliberately of a size a finite difference
 * can resolve. `FederRecursionProbe` runs the same comparison on a real lens, where the
 * highest-order coefficients are too small to difference and the measurement has to be read
 * as a step sweep.
 */
public class FederPerturbationTest {

    /** The image displacement each step is sized to produce, in mm. */
    private static final double TARGET_SHIFT = 1.0e-7;
    /** And in direction cosines, for a parameter that moves the intercept hardly at all. */
    private static final double TARGET_TILT = 1.0e-9;
    private static final double TOLERANCE = 1.0e-6;
    /** Below this the quantity is zero by symmetry and a relative error is meaningless. */
    private static final double NEGLIGIBLE = 1.0e-12;

    private static FederSystem system() {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),
                new FederSurface(1.0 / 60.0, 0.8, new double[]{1.0e-7, -2.0e-11},
                        6.0, 1.5168),
                FederSurface.sphere(-1.0 / 65.0, 57.0, 1.0),
                FederSurface.sphere(0.0, 0.0, 1.0)});
    }

    private record Launch(String name, double y, double z,
                          double dirX, double dirY, double dirZ) {
        FederRays rays() {
            return FederRays.of(0.0, y, z, dirX, dirY, dirZ);
        }
    }

    private static List<Launch> launches() {
        double tilt = 0.12;
        return List.of(
                new Launch("meridional", 12.0, 0.0, 1.0, 0.0, 0.0),
                new Launch("skew", 9.0, 7.0, 1.0, 0.0, 0.0),
                new Launch("skew tilted", 8.0, -6.0, Math.cos(tilt), Math.sin(tilt), 0.0));
    }

    @Test
    public void everyPerturbationMatchesAFiniteDifference() {
        FederSystem system = system();
        int compared = 0;
        for (Launch launch : launches())
            for (int s = 1; s <= 2; s++)
                for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s))
                    compared += check(system, s, launch, p);
        // Three rays, two surfaces, six parameters, up to four components each, less the
        // meridional ray's out-of-plane components, which are zero by symmetry. That the
        // skew ones are genuinely non-zero is asserted separately below.
        assertTrue(compared >= 90,
                "expected the whole of Tables I and II to be reached, compared " + compared);
    }

    /**
     * The skew rays must actually produce non-zero z and Z derivatives, or the test above
     * would be asserting nothing about half of Table I.
     */
    @Test
    public void skewRaysExerciseTheOutOfPlaneElements() {
        FederSystem system = system();
        Launch skew = launches().get(1);
        FederRays rays = skew.rays();
        List<FederTrace.Surface> records = system.trace(rays);
        double[] v = FederPerturbation.propagate(system, records, 0,
                new FederPerturbation.Curvature(1));
        assertTrue(Math.abs(v[1]) > NEGLIGIBLE, "D_p z must be non-zero for a skew ray");
        assertTrue(Math.abs(v[3]) > NEGLIGIBLE, "D_p Z must be non-zero for a skew ray");
    }

    /**
     * Table I's refraction block needs {@code F = 2*A' + c/l} at every surface. The
     * spherical specialisation of Eqs. (1.22)-(1.23) skips Eq. (1.15), so the trace has to
     * compute it anyway; leaving it zero silently broke the recursion at every spherical
     * surface, which is most of them.
     */
    @Test
    public void theTraceRecordsTheSurfaceSlopeOnTheSphericalPath() {
        FederSystem system = system();
        FederRays rays = launches().get(0).rays();
        List<FederTrace.Surface> records = system.trace(rays);
        FederSurface sphere = system.surfaces[2];
        assertTrue(sphere.spherical, "surface 2 is the spherical one here");
        FederTrace.Surface at = records.get(2);
        double expected = sphere.c / sphere.l(at.u[0]);
        assertEquals(expected, at.slope[0], 1.0e-15 + Math.abs(expected) * 1.0e-12,
                "F on a spherical surface is c/l");
        assertTrue(Math.abs(at.slope[0]) > 0.0, "and it must not be left at zero");
    }

    /**
     * Table II's {@code S_p} is the same quantity Eq. (6.13) multiplies by {@code W01}, so
     * the two must not drift apart.
     */
    @Test
    public void theShapeSensitivityAgreesWithThePathDerivative() {
        FederSystem system = system();
        FederRays rays = launches().get(1).rays();
        List<FederTrace.Surface> records = system.trace(rays);
        double w01 = FederPathDerivatives.pathFactor(system, records, 1, 0);
        FederSurface at = system.surfaces[1];
        FederTrace.Surface record = records.get(1);

        assertEquals(FederPathDerivatives.wrtCurvature(system, records, 1, 0),
                w01 * FederPerturbation.sagSensitivity(at, record, 0,
                        new FederPerturbation.Curvature(1)), 1.0e-15);
        assertEquals(FederPathDerivatives.wrtConic(system, records, 1, 0),
                w01 * FederPerturbation.sagSensitivity(at, record, 0,
                        new FederPerturbation.Conic(1)), 1.0e-15);
        assertEquals(FederPathDerivatives.wrtDeformation(system, records, 1, 0, 2),
                w01 * FederPerturbation.sagSensitivity(at, record, 0,
                        new FederPerturbation.Deformation(1, 2)), 1.0e-15);
    }

    /**
     * The cumulative form of Eqs. (6.8)-(6.9) must give exactly what the forward recursion
     * gives. Both share the direct terms of Table II, so this compares the matrices and the
     * order they are assembled in, which is where (6.8) and (6.9) can be mis-transcribed
     * without any single expression looking wrong. No finite difference is involved.
     */
    @Test
    public void theCumulativeFormAgreesWithTheForwardRecursion() {
        FederSystem system = system();
        int compared = 0;
        for (Launch launch : launches()) {
            FederRays rays = launch.rays();
            List<FederTrace.Surface> records = system.trace(rays);
            assertTrue(rays.valid[0]);
            FederCumulative cumulative = FederCumulative.of(system, records, 0);

            for (int s = 1; s <= 2; s++)
                for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s)) {
                    double[] forward = FederPerturbation.propagate(system, records, 0, p);
                    double[] assembled = cumulative.derivative(p);
                    for (int i = 0; i < 4; i++) {
                        double scale = Math.max(1.0, Math.abs(forward[i]));
                        assertEquals(forward[i], assembled[i], 1.0e-11 * scale,
                                p + " component " + i + " on the " + launch.name() + " ray");
                    }
                    compared++;
                }
        }
        assertTrue(compared >= 30, "compared " + compared + " parameters");
    }

    /** And the agreement must not be vacuous: the derivatives are not all zero. */
    @Test
    public void theCumulativeFormProducesNonZeroDerivatives() {
        FederSystem system = system();
        FederRays rays = launches().get(1).rays();
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative cumulative = FederCumulative.of(system, records, 0);
        double worst = 0.0;
        for (int s = 1; s <= 2; s++)
            for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s))
                for (double v : cumulative.derivative(p))
                    worst = Math.max(worst, Math.abs(v));
        assertTrue(worst > 1.0e-6, "expected a measurable sensitivity, got " + worst);
    }

    @Test
    void radialDerivativesMatchFiniteDifferences() {
        FederSystem system = system();
        var surface = system.surfaces[1];
        system.surfaces[1] = FederSurface.ofRadialPolynomial(surface.c, surface.k,
                new double[]{0.0, 0.0, 2e-5, surface.a[0], -3e-8, surface.a[1]}, surface.t, surface.n);
        for (Launch launch : launches()) {
            for (var p : List.of(new FederPerturbation.Curvature(1),
                    new FederPerturbation.OddDeformation(1, 3),
                    new FederPerturbation.OddDeformation(1, 5),
                    new FederPerturbation.Deformation(1, 2)))
                assertTrue(check(system, 1, launch, p) > 0);
        }
        // Perturb the launch gap so the intercept moves on the radial surface.
        assertTrue(check(system, 0, launches().get(2), new FederPerturbation.Separation(0)) > 0);
        var axial = new Launch("axial", 0.0, 0.0, 1.0, 0.0, 0.0);
        var records = system.trace(axial.rays());
        for (var p : parameters(system.surfaces[1], 1))
            for (double derivative : FederPerturbation.propagate(system, records, 0, p))
                assertEquals(0.0, derivative, 0.0);
    }

    @Test
    void evenOnlyRadialSurfaceReproducesTheEvenTraceAndJacobian() {
        FederSystem even = system();
        FederSurface surface = even.surfaces[1];
        FederSurface[] surfaces = even.surfaces.clone();
        surfaces[1] = FederSurface.ofRadialPolynomial(surface.c, surface.k,
                new double[]{0, 0, 0, surface.a[0], 0, surface.a[1]}, surface.t, surface.n);
        var radial = new FederSystem(surfaces);
        for (var launch : launches()) {
            var evenRays = launch.rays();
            var radialRays = launch.rays();
            var evenTrace = even.trace(evenRays);
            var radialTrace = radial.trace(radialRays);
            assertTrue(evenRays.valid[0] && radialRays.valid[0]);
            assertEquals(evenRays.y[0], radialRays.y[0]);
            assertEquals(evenRays.z[0], radialRays.z[0]);
            for (var p : parameters(surface, 1)) {
                double[] expected = FederPerturbation.propagate(even, evenTrace, 0, p);
                double[] actual = FederPerturbation.propagate(radial, radialTrace, 0, p);
                for (int i = 0; i < actual.length; i++)
                    assertEquals(expected[i], actual[i]);
            }
        }
        assertThrows(IllegalArgumentException.class,
                () -> FederSurface.ofRadialPolynomial(0.0, 1.0, new double[]{1e-4}, 0.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> FederSurface.ofRadialPolynomial(0.0, 1.0, new double[]{0.0, 1e-4}, 0.0, 1.0));
    }

    private static List<FederPerturbation.Parameter> parameters(FederSurface surface, int s) {
        List<FederPerturbation.Parameter> list = new ArrayList<>();
        list.add(new FederPerturbation.Curvature(s));
        list.add(new FederPerturbation.Conic(s));
        for (int i = 0; i < surface.a.length; i++)
            list.add(new FederPerturbation.Deformation(s, i + 2));
        for (int i = 0; i < surface.odd.length; i++)
            list.add(new FederPerturbation.OddDeformation(s, 2 * i + 3));
        list.add(new FederPerturbation.Separation(s));
        list.add(new FederPerturbation.Index(s));
        return list;
    }

    private int check(FederSystem system, int s, Launch launch,
                      FederPerturbation.Parameter p) {
        FederRays rays = launch.rays();
        List<FederTrace.Surface> records = system.trace(rays);
        assertTrue(rays.valid[0], "the unperturbed ray must trace");
        double[] analytic = FederPerturbation.propagate(system, records, 0, p);

        FederSurface surface = system.surfaces[s];
        double value = value(surface, p);
        // Size the step by its predicted effect rather than by the parameter's own
        // magnitude. A relative step on a coefficient of order 1e-11 perturbs the trace
        // below its own precision, and the difference is then noise rather than a
        // derivative -- which is the conditioning the probe's step sweep makes visible.
        double h = step(analytic);
        if (h == 0.0)
            return 0;
        double[] plus = image(system, s, varied(surface, p).apply(value + h), launch);
        double[] minus = image(system, s, varied(surface, p).apply(value - h), launch);

        String where = "surface " + s + " " + p + " on the " + launch.name() + " ray";
        int compared = 0;
        for (int c = 0; c < 4; c++) {
            double difference = (plus[c] - minus[c]) / (2.0 * h);
            double scale = Math.max(Math.abs(analytic[c]), Math.abs(difference));
            if (scale < NEGLIGIBLE)
                continue;               // zero by symmetry
            assertEquals(1.0, difference / analytic[c], TOLERANCE,
                    where + ", component " + c);
            compared++;
        }
        return compared;
    }

    /** A step that moves the image by {@link #TARGET_SHIFT}, or failing that tilts it. */
    private static double step(double[] analytic) {
        double shift = Math.max(Math.abs(analytic[0]), Math.abs(analytic[1]));
        if (shift > NEGLIGIBLE)
            return TARGET_SHIFT / shift;
        double tilt = Math.max(Math.abs(analytic[2]), Math.abs(analytic[3]));
        if (tilt > NEGLIGIBLE)
            return TARGET_TILT / tilt;
        return 0.0;
    }

    /** The intercept and transverse direction cosines at the focal plane. */
    private double[] image(FederSystem system, int s, FederSurface replacement,
                           Launch launch) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        FederRays rays = launch.rays();
        new FederSystem(surfaces).trace(rays);
        assertTrue(rays.valid[0], "a perturbed ray must still trace");
        return new double[]{rays.y[0], rays.z[0], rays.dirY[0], rays.dirZ[0]};
    }

    private static double value(FederSurface surface, FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature) return surface.c;
        if (p instanceof FederPerturbation.Conic) return surface.k;
        if (p instanceof FederPerturbation.Deformation d) return surface.a[d.j() - 2];
        if (p instanceof FederPerturbation.OddDeformation d) return surface.odd[(d.power() - 3) / 2];
        if (p instanceof FederPerturbation.Separation) return surface.t;
        return surface.n;
    }

    private static DoubleFunction<FederSurface> varied(FederSurface surface,
                                                       FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature)
            return v -> new FederSurface(v, surface.k, surface.a, surface.odd, surface.t, surface.n);
        if (p instanceof FederPerturbation.Conic)
            return v -> new FederSurface(surface.c, v, surface.a, surface.odd, surface.t, surface.n);
        if (p instanceof FederPerturbation.Deformation d)
            return v -> {
                double[] a = surface.a.clone();
                a[d.j() - 2] = v;
                return new FederSurface(surface.c, surface.k, a, surface.odd, surface.t, surface.n);
            };
        if (p instanceof FederPerturbation.OddDeformation d)
            return v -> {
                double[] odd = surface.odd.clone();
                odd[(d.power() - 3) / 2] = v;
                return new FederSurface(surface.c, surface.k, surface.a, odd, surface.t, surface.n);
            };
        if (p instanceof FederPerturbation.Separation)
            return v -> new FederSurface(surface.c, surface.k, surface.a, surface.odd, v, surface.n);
        return v -> new FederSurface(surface.c, surface.k, surface.a, surface.odd, surface.t, v);
    }
}
