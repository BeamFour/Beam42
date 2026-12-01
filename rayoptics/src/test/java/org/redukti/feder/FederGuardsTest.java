// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.junit.jupiter.api.Test;
import org.redukti.rayoptics.elem.profiles.EvenPolynomial;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The failure modes that produce a plausible wrong answer rather than an obvious one.
 *
 * <p>Everything else in this package is checked by comparing the trace, or a derivative of
 * it, against something. None of those comparisons can see a surface that was converted
 * into a different shape, or a ray that failed and left finite-looking numbers behind: the
 * trace is self-consistent either way and every finite difference still agrees with it.
 */
public class FederGuardsTest {

    /** The coefficients as EvenPolynomial holds them: index i against r^(2(i+1)). */
    private static final double[] COEFS = {0.0, 1.0e-7, -2.0e-11, 4.0e-15};

    private static EvenPolynomial profile() {
        return new EvenPolynomial().r(60.0).cc(-0.2).coefs(COEFS.clone());
    }

    /**
     * The converted surface must have the model's shape. This is the comparison that
     * {@code FederSystem.fromModel} makes for every surface it builds.
     */
    @Test
    public void aConvertedSurfaceHasTheShapeOfItsProfile() {
        EvenPolynomial profile = profile();
        FederSurface surface = FederSurface.ofConicConstant(profile.cv, profile.cc,
                COEFS.clone(), 0.0, 1.0);
        for (double r : new double[]{2.0, 8.0, 16.0, 24.0})
            assertEquals(profile.sag(r, 0.0), surface.sag(r * r), 1.0e-14,
                    "sag at r = " + r);
    }

    /**
     * And dropping the deformation must be detectable by that comparison. Without this the
     * guard could be vacuous: if the conic alone happened to match the full surface closely
     * enough, nothing would be protected.
     */
    @Test
    public void droppingTheDeformationChangesTheShapeDetectably() {
        EvenPolynomial profile = profile();
        FederSurface conicOnly = FederSurface.ofConicConstant(profile.cv, profile.cc,
                null, 0.0, 1.0);
        double worst = 0.0;
        for (double r : new double[]{2.0, 8.0, 16.0, 24.0})
            worst = Math.max(worst, Math.abs(conicOnly.sag(r * r) - profile.sag(r, 0.0)));
        assertTrue(worst > 1.0e-6,
                "a dropped deformation must show in the sag, worst was " + worst);
    }

    /**
     * Feder's series has no {@code r^2} term, so a prescription that uses one cannot be
     * converted. Silently ignoring it would be the same class of error.
     */
    @Test
    public void anRSquaredDeformationTermIsRejected() {
        double[] withA2 = {3.0e-5, 1.0e-7};
        var thrown = assertThrows(IllegalArgumentException.class,
                () -> FederSurface.ofConicConstant(1.0 / 60.0, 0.0, withA2, 0.0, 1.0));
        assertTrue(thrown.getMessage().contains("r^4"), thrown.getMessage());
    }

    /** A system a ray cannot get through: a small sphere, struck far off axis. */
    private static FederSystem unreachable() {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),
                FederSurface.sphere(1.0 / 4.0, 10.0, 1.5168),
                FederSurface.sphere(0.0, 0.0, 1.0)});
    }

    @Test
    public void aFailedRayIsMarkedAndNotReported() {
        FederSystem system = unreachable();
        FederRays rays = FederRays.of(0.0, 40.0, 0.0, 1.0, 0.0, 0.0);
        double startTerm = FederWaveAberration.startTerm(rays, 0);
        List<FederTrace.Surface> records = system.trace(rays);

        assertFalse(rays.valid[0], "the ray cannot reach this surface");
        assertEquals(0, rays.validCount());

        // The lane still holds finite numbers, which is exactly the danger.
        assertTrue(Double.isFinite(rays.y[0]) && Double.isFinite(rays.dirY[0]));

        assertThrows(IllegalStateException.class,
                () -> FederWaveAberration.atImage(rays, system, records, 0, startTerm),
                "image data from a failed ray must not be handed out");
        assertThrows(IllegalStateException.class,
                () -> FederPerturbation.propagate(system, records, 0,
                        new FederPerturbation.Curvature(1)),
                "a Jacobian row from a failed ray must not be handed out");
    }

    /**
     * Eq. (6.13) gives {@code dPi/dN = L}, but for the launch space the path from the
     * incoming wavefront is weighted by that index too, so the derivative carries a term
     * the expression omits. Rejected rather than answered wrongly.
     */
    @Test
    public void theLaunchSpaceIndexIsNotOfferedAsAPathDerivative() {
        FederSystem system = new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),
                FederSurface.sphere(1.0 / 60.0, 20.0, 1.5168),
                FederSurface.sphere(0.0, 0.0, 1.0)});
        FederRays rays = FederRays.of(0.0, 10.0, 0.0, 1.0, 0.0, 0.0);
        List<FederTrace.Surface> records = system.trace(rays);
        assertTrue(rays.valid[0]);

        assertEquals(records.get(2).length[0],
                FederPathDerivatives.wrtIndex(records, 1, 0), 0.0,
                "an ordinary space is the ray length in it");
        assertThrows(IllegalArgumentException.class,
                () -> FederPathDerivatives.wrtIndex(records, 0, 0));
    }
}
