// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.DoubleFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every derivative of 1968 Eq. (6.13) against a finite difference of the same trace.
 *
 * <p>The quantity differenced is the optical path less its image-plane term, because
 * Eq. (5.13) gives {@code dSigma = N'*(Y'*dy' + Z'*dz') + dPi} and (6.13) predicts only
 * {@code dPi}. Comparing against the raw path would fail by a large factor, and on the
 * primary test case by more than the answer itself.
 *
 * <p>The system here is synthetic so the test carries no file dependency, but it has a
 * conic with a deformation series on one surface, so all five parameter kinds are
 * exercised. `FederDerivativeProbe` does the same on a real lens over a step sweep, which
 * is what establishes that the residual is rounding rather than error.
 */
public class FederPathDerivativesTest {

    /** The path change each step is sized to produce, in mm. */
    private static final double PATH_STEP = 1.0e-6;
    /** Rounding in a path of some tens of mm, divided by the step, leaves about this. */
    private static final double TOLERANCE = 1.0e-5;

    /** A singlet whose first surface is an ellipsoid with a deformation series. */
    private static FederSystem system() {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),
                new FederSurface(1.0 / 60.0, 0.8, new double[]{1.0e-7, -2.0e-11},
                        6.0, 1.5168),
                FederSurface.sphere(-1.0 / 60.0, 57.0, 1.0),
                FederSurface.sphere(0.0, 0.0, 1.0)});
    }

    private record Launch(double y, double dirX, double dirY) {
        FederRays rays() {
            return FederRays.of(0.0, y, 0.0, dirX, dirY, 0.0);
        }
    }

    @Test
    public void everyPathDerivativeMatchesAFiniteDifference() {
        FederSystem system = system();
        Launch[] launches = {
                new Launch(12.0, 1.0, 0.0),
                new Launch(-8.0, 1.0, 0.0),
                new Launch(10.0, Math.cos(0.15), Math.sin(0.15))};

        int checked = 0;
        for (Launch launch : launches)
            for (int s = 1; s <= 2; s++)
                checked += checkSurface(system, s, launch);
        assertTrue(checked >= 30,
                "expected every parameter of two surfaces over three rays, got " + checked);
    }

    private int checkSurface(FederSystem system, int s, Launch launch) {
        FederRays rays = launch.rays();
        double startTerm = FederWaveAberration.startTerm(rays, 0);
        List<FederTrace.Surface> records = system.trace(rays);
        assertTrue(rays.valid[0], "the unperturbed ray must trace");
        double n = FederWaveAberration.imageIndex(system);
        var reference = FederWaveAberration.atImage(rays, system, records, 0, startTerm);
        FederSurface at = system.surfaces[s];

        int checked = 0;
        checked += check(system, s, launch, "dPi/dc", startTerm, reference, n,
                FederPathDerivatives.wrtCurvature(system, records, s, 0),
                v -> new FederSurface(v, at.k, at.a, at.t, at.n), at.c);
        checked += check(system, s, launch, "dPi/dK", startTerm, reference, n,
                FederPathDerivatives.wrtConic(system, records, s, 0),
                v -> new FederSurface(at.c, v, at.a, at.t, at.n), at.k);
        for (int i = 0; i < at.a.length; i++) {
            final int index = i;
            checked += check(system, s, launch, "dPi/dA(" + (i + 2) + ")", startTerm,
                    reference, n,
                    FederPathDerivatives.wrtDeformation(system, records, s, 0, i + 2),
                    v -> {
                        double[] a = at.a.clone();
                        a[index] = v;
                        return new FederSurface(at.c, at.k, a, at.t, at.n);
                    }, at.a[i]);
        }
        checked += check(system, s, launch, "dPi/dt", startTerm, reference, n,
                FederPathDerivatives.wrtSeparation(system, records, s, 0),
                v -> new FederSurface(at.c, at.k, at.a, v, at.n), at.t);
        checked += check(system, s, launch, "dPi/dN", startTerm, reference, n,
                FederPathDerivatives.wrtIndex(records, s, 0),
                v -> new FederSurface(at.c, at.k, at.a, at.t, v), at.n);
        return checked;
    }

    private int check(FederSystem system, int s, Launch launch, String what,
                      double startTerm, FederWaveAberration.AtImage reference, double n,
                      double analytic, DoubleFunction<FederSurface> vary, double value) {
        String where = "surface " + s + " " + what + " at y = " + launch.y();
        assertTrue(Double.isFinite(analytic), where + " must be finite");
        if (analytic == 0.0)
            return 0;                   // no sensitivity to difference against

        double h = PATH_STEP / Math.abs(analytic);
        var plus = measure(system, s, vary.apply(value + h), launch, startTerm);
        var minus = measure(system, s, vary.apply(value - h), launch, startTerm);

        double dSigma = (plus.sigma() - minus.sigma()) / (2.0 * h);
        double imageTerm = n * (reference.dirY() * (plus.y() - minus.y())
                + reference.dirZ() * (plus.z() - minus.z())) / (2.0 * h);
        double difference = dSigma - imageTerm;

        assertEquals(1.0, difference / analytic, TOLERANCE, where);
        return 1;
    }

    private FederWaveAberration.AtImage measure(FederSystem system, int s,
                                                FederSurface replacement, Launch launch,
                                                double startTerm) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        FederSystem perturbed = new FederSystem(surfaces);
        FederRays rays = launch.rays();
        List<FederTrace.Surface> records = perturbed.trace(rays);
        assertTrue(rays.valid[0], "a perturbed ray must still trace");
        return FederWaveAberration.atImage(rays, perturbed, records, 0, startTerm);
    }

    /**
     * The image-plane term is not a correction but a leading one: differencing the raw path
     * would give something of the same order as the answer, and often of the opposite sign.
     * Asserted so the test cannot pass for the wrong reason.
     */
    @Test
    public void theImagePlaneTermIsNotNegligible() {
        FederSystem system = system();
        Launch launch = new Launch(12.0, 1.0, 0.0);
        FederRays rays = launch.rays();
        double startTerm = FederWaveAberration.startTerm(rays, 0);
        List<FederTrace.Surface> records = system.trace(rays);
        double n = FederWaveAberration.imageIndex(system);
        var reference = FederWaveAberration.atImage(rays, system, records, 0, startTerm);
        FederSurface at = system.surfaces[1];

        double analytic = FederPathDerivatives.wrtCurvature(system, records, 1, 0);
        double h = PATH_STEP / Math.abs(analytic);
        var plus = measure(system, 1, new FederSurface(at.c + h, at.k, at.a, at.t, at.n),
                launch, startTerm);
        var minus = measure(system, 1, new FederSurface(at.c - h, at.k, at.a, at.t, at.n),
                launch, startTerm);
        double dSigma = (plus.sigma() - minus.sigma()) / (2.0 * h);
        double imageTerm = n * (reference.dirY() * (plus.y() - minus.y())
                + reference.dirZ() * (plus.z() - minus.z())) / (2.0 * h);

        assertTrue(Math.abs(imageTerm) > 0.1 * Math.abs(analytic),
                "the image-plane term should be comparable to dPi, got " + imageTerm
                        + " against " + analytic);
        assertTrue(Math.abs(dSigma - analytic) > 0.1 * Math.abs(analytic),
                "the raw path derivative should differ materially from dPi");
    }
}
