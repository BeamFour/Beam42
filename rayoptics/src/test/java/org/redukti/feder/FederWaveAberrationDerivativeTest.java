// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.junit.jupiter.api.Test;
import org.redukti.mathlib.Vector3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code dH/dp} of Eq. (6.12) against a finite difference of {@code H} itself.
 *
 * <p>This is the end-to-end check: {@code H} is validated by its own invariants, and this
 * compares the analytic derivative of it against differencing it. Every earlier stage feeds
 * in — the trace, the path sum, the local derivatives of Eq. (6.13) and the recursion of
 * §IV — so a fault anywhere shows here.
 *
 * <p>The difference holds both launches fixed, the principal ray's included, because that
 * is what the derivation assumes. Re-aiming the principal ray between the two evaluations
 * would be differencing a different function.
 */
public class FederWaveAberrationDerivativeTest {

    private static final double TARGET = 1.0e-8;
    private static final double TOLERANCE = 1.0e-5;
    private static final double NEGLIGIBLE = 1.0e-13;

    /** Lane 0 is the principal ray; it must lie in the meridian for Eq. (6.12). */
    private static final double[] HEIGHTS = {0.0, 6.0, -11.0, 15.0};
    private static final double[] SKEW = {0.0, 5.0, -8.0, 0.0};

    private static FederSystem lens(double start) {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, start, 1.0),
                new FederSurface(1.0 / 60.0, 0.8, new double[]{1.0e-7, -2.0e-11},
                        6.0, 1.5168),
                FederSurface.sphere(-1.0 / 65.0, 57.0, 1.0),
                FederSurface.sphere(0.0, 0.0, 1.0)});
    }

    private static FederRays bundle(double tilt) {
        double dirX = Math.cos(tilt), dirY = Math.sin(tilt);
        FederRays rays = new FederRays(HEIGHTS.length);
        for (int i = 0; i < HEIGHTS.length; i++)
            rays.set(i, 0.0, HEIGHTS[i], SKEW[i], dirX, dirY, 0.0);
        return rays;
    }

    /** H for every lane of a bundle, lane 0 being the reference. */
    private static double[] h(FederSystem system, double tilt) {
        FederRays rays = bundle(tilt);
        double[] starts = FederWaveAberration.startTerms(rays);
        List<FederTrace.Surface> records = system.trace(rays);
        double n = FederWaveAberration.imageIndex(system);
        var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);
        double[] values = new double[rays.size];
        for (int i = 0; i < rays.size; i++) {
            assertTrue(rays.valid[i], "ray " + i + " failed");
            values[i] = FederWaveAberration.h(principal,
                    FederWaveAberration.atImage(rays, system, records, i, starts[i]), n);
        }
        return values;
    }

    @Test
    public void referenceSphereRadiusDerivativeMatchesCentralDifference() {
        Vector3 b = new Vector3(0.0, 2.0, 0.5);
        Vector3 db = new Vector3(0.0, 0.2, 0.1);
        Vector3 image = new Vector3(0.0, 7.0, 51.0);
        Vector3 dImage = new Vector3(0.0, -0.3, 0.8);
        double step = 1e-4;
        for (double angle : new double[]{0.0, 0.2}) {
            Vector3 u = new Vector3(0.0, Math.sin(angle), Math.cos(angle));
            Vector3 du = angle == 0.0 ? new Vector3(0.0, 0.0, 0.0)
                    : new Vector3(0.0, 0.01 * Math.cos(angle), -0.01 * Math.sin(angle));
            double analytic = FederWaveAberrationDerivative.referenceSphereRadiusDerivative(
                    b, u, image, db, du, dImage, -10.0, 0.4);
            double plus = radiusAt(b, u, image, db, du, dImage, step);
            double minus = radiusAt(b, u, image, db, du, dImage, -step);
            assertEquals((plus - minus) / (2.0 * step), analytic, 1e-9);
        }
    }

    private static double radiusAt(Vector3 b, Vector3 u, Vector3 image, Vector3 db,
                                   Vector3 du, Vector3 dImage, double step) {
        Vector3 point = b.plus(db.times(step));
        Vector3 direction = u.plus(du.times(step)).normalize();
        double distance = Math.abs(direction.y) < 1e-14 ? -10.0 + 0.4 * step
                : -point.y / direction.y;
        return image.plus(dImage.times(step)).minus(point.plus(direction.times(distance))).length();
    }

    @Test
    public void finiteSphereOpdDerivativeMatchesRetraceWithMovingRadius() {
        FederSystem system = lens(10.0);
        var p = new FederPerturbation.Separation(2);
        var records = system.trace(bundle(0.1));
        double analytic = FederWaveAberrationDerivative.finiteSphereOpdDerivative(
                system, records, FederCumulative.of(system, records, 0), 0,
                FederCumulative.of(system, records, 1), 1, p, 30.0, 0.7);
        double step = 1e-4;
        double difference = (finiteSphereOpdAt(step) - finiteSphereOpdAt(-step)) / (2.0 * step);
        assertEquals(difference, analytic, 1e-8);
    }

    private static double finiteSphereOpdAt(double step) {
        FederSystem system = lens(10.0);
        system = withSurface(system, 2, varied(system.surfaces[2],
                new FederPerturbation.Separation(2)).apply(57.0 + step));
        FederRays rays = bundle(0.1);
        double[] starts = FederWaveAberration.startTerms(rays);
        var records = system.trace(rays);
        var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);
        var ray = FederWaveAberration.atImage(rays, system, records, 1, starts[1]);
        return FederWaveAberration.finiteSphereOpd(principal, ray,
                FederWaveAberration.imageIndex(system), 30.0 + 0.7 * step);
    }

    @Test
    public void dhMatchesAFiniteDifferenceOfH() {
        int compared = 0;
        for (double tilt : new double[]{0.0, 0.1}) {
            FederSystem system = lens(10.0);
            FederRays rays = bundle(tilt);
            List<FederTrace.Surface> records = system.trace(rays);
            FederCumulative[] cumulative = new FederCumulative[rays.size];
            for (int i = 0; i < rays.size; i++)
                cumulative[i] = FederCumulative.of(system, records, i);

            for (int s = 1; s <= 2; s++)
                for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s))
                    compared += check(system, records, cumulative, s, p, tilt);
        }
        assertTrue(compared >= 30, "compared " + compared);
    }

    @Test
    void radialWaveAberrationDerivativesMatchFiniteDifferences() {
        FederSystem system = lens(10.0);
        var surface = system.surfaces[1];
        system.surfaces[1] = new FederSurface(surface.c, surface.k, surface.a,
                new double[]{2e-5, -3e-8}, surface.t, surface.n);
        for (double tilt : new double[]{0.0, 0.1}) {
            var rays = bundle(tilt);
            var records = system.trace(rays);
            var cumulative = new FederCumulative[rays.size];
            for (int i = 0; i < rays.size; i++)
                cumulative[i] = FederCumulative.of(system, records, i);
            for (int power : new int[]{3, 5})
                assertEquals(rays.size - 1, check(system, records, cumulative, 1,
                        new FederPerturbation.OddDeformation(1, power), tilt));
            // The other shape parameters of the same surface must keep its odd terms.
            for (var p : List.of(new FederPerturbation.Curvature(1), new FederPerturbation.Conic(1),
                    new FederPerturbation.Deformation(1, 2)))
                assertEquals(rays.size - 1, check(system, records, cumulative, 1, p, tilt));
        }
    }

    private int check(FederSystem system, List<FederTrace.Surface> records,
                      FederCumulative[] cumulative, int s,
                      FederPerturbation.Parameter p, double tilt) {
        FederSurface surface = system.surfaces[s];
        double value = value(surface, p);
        if (p instanceof FederPerturbation.Index && s == system.surfaces.length - 2)
            return 0;               // the image-space index; asserted refused below

        int compared = 0;
        for (int ray = 1; ray < cumulative.length; ray++) {
            double analytic = FederWaveAberrationDerivative.dh(system, records,
                    cumulative[0], 0, cumulative[ray], ray, p);
            if (Math.abs(analytic) < NEGLIGIBLE)
                continue;

            double step = TARGET / Math.abs(analytic);
            double[] plus = h(withSurface(system, s, varied(surface, p).apply(value + step)),
                    tilt);
            double[] minus = h(withSurface(system, s, varied(surface, p).apply(value - step)),
                    tilt);
            double difference = (plus[ray] - minus[ray]) / (2.0 * step);

            assertEquals(1.0, difference / analytic, TOLERANCE,
                    p + " on ray " + ray + " at tilt " + tilt);
            compared++;
        }
        return compared;
    }

    /**
     * The image-space index is refused rather than answered short. It was the one parameter
     * whose finite difference disagreed, by 1.4%, because {@code N'} multiplies the bracket
     * of Eq. (6.10) and the derivative of that factor is not in Eq. (6.12).
     */
    @Test
    public void theImageSpaceIndexIsRefused() {
        FederSystem system = lens(10.0);
        FederRays rays = bundle(0.1);
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative principal = FederCumulative.of(system, records, 0);
        FederCumulative edge = FederCumulative.of(system, records, 3);
        int imageSpace = system.surfaces.length - 2;

        var thrown = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> FederWaveAberrationDerivative.dh(system, records, principal, 0,
                        edge, 3, new FederPerturbation.Index(imageSpace)));
        assertTrue(thrown.getMessage().contains("Eq. (6.12)"), thrown.getMessage());

        // An interior space is fine.
        assertTrue(Double.isFinite(FederWaveAberrationDerivative.dh(system, records,
                principal, 0, edge, 3, new FederPerturbation.Index(1))));
    }

    /**
     * H is identically zero for the principal ray, so its derivative must be too, for every
     * parameter. The terms of Eq. (6.12) do not individually vanish there — the local path
     * terms cancel and the bracket collapses only because the principal ray is its own
     * reference.
     */
    @Test
    public void dhIsZeroForThePrincipalRay() {
        FederSystem system = lens(10.0);
        FederRays rays = bundle(0.1);
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative principal = FederCumulative.of(system, records, 0);
        for (int s = 1; s <= 2; s++)
            for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s)) {
                if (p instanceof FederPerturbation.Index
                        && s == system.surfaces.length - 2)
                    continue;
                assertEquals(0.0, FederWaveAberrationDerivative.dh(system, records,
                        principal, 0, principal, 0, p), 1.0e-15, p.toString());
            }
    }

    /**
     * Feder notes that the direction term of Eq. (6.12) is usually the smallest yet apt to
     * be larger than {@code dH} itself, so dropping it would not be a small error. Asserted
     * so the agreement above cannot be passing while that term is negligible.
     */
    @Test
    public void theDirectionTermIsNotNegligible() {
        FederSystem system = lens(10.0);
        FederRays rays = bundle(0.1);
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative principal = FederCumulative.of(system, records, 0);
        FederCumulative edge = FederCumulative.of(system, records, 3);

        double worst = 0.0;
        for (int s = 1; s <= 2; s++)
            for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s)) {
                if (p instanceof FederPerturbation.Index
                        && s == system.surfaces.length - 2)
                    continue;
                double[] parts = FederWaveAberrationDerivative.parts(system, records,
                        principal, 0, edge, 3, p);
                double total = parts[0] + parts[1] + parts[2];
                if (Math.abs(total) < NEGLIGIBLE)
                    continue;
                worst = Math.max(worst, Math.abs(parts[1] / total));
            }
        assertTrue(worst > 0.05,
                "the direction term should matter somewhere, largest share " + worst);
    }

    private static List<FederPerturbation.Parameter> parameters(FederSurface surface, int s) {
        List<FederPerturbation.Parameter> list = new ArrayList<>();
        list.add(new FederPerturbation.Curvature(s));
        list.add(new FederPerturbation.Conic(s));
        for (int i = 0; i < surface.a.length; i++)
            list.add(new FederPerturbation.Deformation(s, i + 2));
        list.add(new FederPerturbation.Separation(s));
        list.add(new FederPerturbation.Index(s));
        return list;
    }

    private static FederSystem withSurface(FederSystem system, int s,
                                           FederSurface replacement) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        return new FederSystem(surfaces);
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
