// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Invariants of Feder's characteristic function H, which hold whatever the system is and so
 * test the path bookkeeping of {@link FederWaveAberration} without a reference
 * implementation.
 *
 * <p>Two systems here cannot aberrate at all: a sequence of plane surfaces in one medium,
 * and a plane-parallel plate in collimated light. A plane wavefront stays plane through
 * both, and the reference sphere of H is centred on the principal ray's intercept with its
 * radius at infinity, so the reference is that same plane. H must therefore be zero for
 * every ray, at every field. It is not trivially zero in the arithmetic: the paths to the
 * focal plane differ between rays by exactly the amount the image-plane term of
 * Eq. (6.10) removes.
 */
public class FederWaveAberrationTest {

    /** Σ is tens of mm here, so rounding lands near 1e-15. */
    private static final double TOLERANCE = 1.0e-13;

    private static final double[] PUPIL_HEIGHTS = {0.0, 2.0, -3.5, 7.0, -9.25};

    /** A tilted collimated bundle, with the principal ray first. */
    private static FederRays collimated(double tilt, double start) {
        double dirY = Math.sin(tilt);
        double dirX = Math.cos(tilt);
        FederRays rays = new FederRays(PUPIL_HEIGHTS.length);
        for (int i = 0; i < PUPIL_HEIGHTS.length; i++)
            rays.set(i, 0.0, PUPIL_HEIGHTS[i], 0.0, dirX, dirY, 0.0);
        return rays;
    }

    private static double[] wavefrontAberrations(FederSystem system, FederRays rays) {
        double[] starts = FederWaveAberration.startTerms(rays);
        List<FederTrace.Surface> records = system.trace(rays);
        double n = FederWaveAberration.imageIndex(system);
        var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);
        double[] h = new double[rays.size];
        for (int i = 0; i < rays.size; i++) {
            assertTrue(rays.valid[i], "ray " + i + " failed to trace");
            h[i] = FederWaveAberration.h(principal,
                    FederWaveAberration.atImage(rays, system, records, i, starts[i]), n);
        }
        return h;
    }

    @Test
    public void planeSurfacesInOneMediumCannotAberrate() {
        FederSystem system = new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),      // start plane
                FederSurface.sphere(0.0, 20.0, 1.0),
                FederSurface.sphere(0.0, 0.0, 1.0)});     // focal plane
        for (double tilt : new double[]{0.0, 0.05, 0.2, 0.35}) {
            double[] h = wavefrontAberrations(system, collimated(tilt, 10.0));
            for (int i = 0; i < h.length; i++)
                assertEquals(0.0, h[i], TOLERANCE,
                        "tilt " + tilt + ", ray " + i);
        }
    }

    @Test
    public void plateInCollimatedLightCannotAberrate() {
        FederSystem system = new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.0),      // start plane
                FederSurface.sphere(0.0, 6.0, 1.5168),    // plate, front
                FederSurface.sphere(0.0, 25.0, 1.0),      // plate, back
                FederSurface.sphere(0.0, 0.0, 1.0)});     // focal plane
        for (double tilt : new double[]{0.0, 0.05, 0.2, 0.35}) {
            double[] h = wavefrontAberrations(system, collimated(tilt, 10.0));
            for (int i = 0; i < h.length; i++)
                assertEquals(0.0, h[i], TOLERANCE,
                        "tilt " + tilt + ", ray " + i);
        }
    }

    /**
     * A lens that does aberrate. H must not depend on where the starting plane is put, so
     * long as the rays are the same physical rays — which is the test of the {@code p0'}
     * term of 1957 Eq. (47). Moving the plane back by {@code s} changes every path by
     * {@code s*X0}, the same for all rays of one field, and H is a difference of paths.
     */
    @Test
    public void hDoesNotDependOnWhereTheRayIsLaunched() {
        double tilt = 0.12;
        double dirX = Math.cos(tilt), dirY = Math.sin(tilt);

        double[] near = wavefrontAberrations(lens(10.0), collimated(tilt, 10.0));

        // The same physical rays, launched 40 mm further back: a straight line in one
        // medium, so each start point moves by the shift divided by the axial cosine.
        double shift = 40.0;
        FederRays far = new FederRays(PUPIL_HEIGHTS.length);
        for (int i = 0; i < PUPIL_HEIGHTS.length; i++)
            far.set(i, 0.0, PUPIL_HEIGHTS[i] - (shift / dirX) * dirY, 0.0, dirX, dirY, 0.0);
        double[] moved = wavefrontAberrations(lens(10.0 + shift), far);

        for (int i = 0; i < near.length; i++)
            assertEquals(near[i], moved[i], TOLERANCE, "ray " + i);

        // And the lens does aberrate, so the test above is not vacuous.
        double worst = 0.0;
        for (double h : near)
            worst = Math.max(worst, Math.abs(h));
        assertTrue(worst > 1.0e-4, "expected a measurable aberration, got " + worst);
    }

    @Test
    public void hIsZeroForThePrincipalRayAgainstItself() {
        double[] h = wavefrontAberrations(lens(10.0), collimated(0.1, 10.0));
        assertEquals(0.0, h[0], 0.0, "the principal ray is the reference");
    }

    /**
     * The Par ray is the axial ray at half the full aperture, and the Par focal plane is
     * where it crosses the axis, 1957 §A. For a positive lens that is a short distance
     * before the paraxial focus, since the lens here is under-corrected.
     */
    @Test
    public void parFocalShiftLandsNearTheFocus() {
        FederSystem system = lens(10.0);
        double shift = FederWaveAberration.parFocalShift(system, 20.0);
        assertTrue(Double.isFinite(shift), "the Par ray must reach the axis");
        assertTrue(Math.abs(shift) < 10.0,
                "the Par focus should be near the focal plane, got " + shift);
    }

    /**
     * On axis the system is rotationally symmetric about the ray bundle, so H must be an
     * even function of the pupil height. Nothing in the implementation enforces that: the
     * paths, the intercepts and the image-plane term are all computed per ray and signed,
     * so the symmetry only appears if the bookkeeping is right.
     */
    @Test
    public void onAxisHIsEvenInThePupilHeight() {
        double[] heights = {1.0, 4.0, 9.0, 14.0};
        FederRays rays = new FederRays(1 + 2 * heights.length);
        rays.set(0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0);              // the principal ray
        for (int i = 0; i < heights.length; i++) {
            rays.set(1 + 2 * i, 0.0, heights[i], 0.0, 1.0, 0.0, 0.0);
            rays.set(2 + 2 * i, 0.0, -heights[i], 0.0, 1.0, 0.0, 0.0);
        }
        double[] h = wavefrontAberrations(lens(10.0), rays);
        for (int i = 0; i < heights.length; i++)
            assertEquals(h[1 + 2 * i], h[2 + 2 * i], TOLERANCE,
                    "H at +/-" + heights[i] + " must agree");
        assertTrue(Math.abs(h[h.length - 1]) > 1.0e-4,
                "expected a measurable aberration at the edge");
    }

    /**
     * The same, immersed in a medium of index 1.5. Feder's Eq. (47) states the path with
     * the first index equal to unity, so the launch term it adds is geometric; in any other
     * medium that term has to be weighted by the index like every other segment.
     */
    @Test
    public void planeSurfacesInADenseMediumCannotAberrateEither() {
        FederSystem system = new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, 10.0, 1.5),      // start plane, in glass
                FederSurface.sphere(0.0, 20.0, 1.5),
                FederSurface.sphere(0.0, 0.0, 1.5)});     // focal plane
        for (double tilt : new double[]{0.0, 0.05, 0.2, 0.35}) {
            double[] h = wavefrontAberrations(system, collimated(tilt, 10.0));
            for (int i = 0; i < h.length; i++)
                assertEquals(0.0, h[i], TOLERANCE, "tilt " + tilt + ", ray " + i);
        }
    }

    /**
     * {@code L_-1} of 1957 Eq. (1.32) is the optical path from the object point to each
     * ray's start point, less the distance from the object to the launch-plane origin.
     *
     * <p>Checked against that definition directly, at an object distance where computing it
     * that way is still well conditioned. At the 1e10 mm a model uses for infinity it is
     * not, which is the reason Eq. (1.32) is written with a rationalized denominator, and
     * the reason this test uses 1e3 mm instead.
     */
    @Test
    public void finiteObjectLaunchTermIsThePathExcess() {
        double distance = 1.0e3;
        for (double height : new double[]{0.0, 40.0, -120.0}) {
            // Rays from one object point to a spread of start points on the plane.
            double[][] starts = {{0.0, 0.0}, {9.0, 0.0}, {-9.0, 0.0}, {4.0, 7.5}, {0.0, -6.0}};
            FederRays rays = new FederRays(starts.length);
            for (int i = 0; i < starts.length; i++) {
                double dy = starts[i][0] - height, dz = starts[i][1];
                double length = Math.sqrt(distance * distance + dy * dy + dz * dz);
                rays.set(i, 0.0, starts[i][0], starts[i][1],
                        distance / length, dy / length, dz / length);
            }
            double[] terms = FederWaveAberration.startTerms(rays, 1, distance);
            double originDistance = Math.hypot(distance, height);
            for (int i = 0; i < starts.length; i++) {
                double expected = Math.sqrt(distance * distance
                        + Math.pow(starts[i][0] - height, 2)
                        + starts[i][1] * starts[i][1]) - originDistance;
                assertEquals(expected, terms[i], 1.0e-10,
                        "object height " + height + ", ray " + i);
            }
        }
    }

    /**
     * Eq. (1.32) reduces to Eq. (45) as the object goes to infinity, so the two forms must
     * meet rather than merely come close.
     */
    @Test
    public void finiteObjectLaunchTermMeetsTheInfiniteForm() {
        for (double tilt : new double[]{0.0, 0.05, 0.35}) {
            FederRays rays = collimated(tilt, 10.0);
            double[] plane = FederWaveAberration.startTerms(rays);
            // An infinite or non-positive distance is an object at infinity by contract.
            for (double distance : new double[]{Double.POSITIVE_INFINITY, 0.0, -1.0}) {
                double[] terms = FederWaveAberration.startTerms(rays, 0, distance);
                for (int i = 0; i < plane.length; i++)
                    assertEquals(plane[i], terms[i], 0.0,
                            "tilt " + tilt + ", distance " + distance + ", ray " + i);
            }
            // And a very distant object approaches it from the finite branch.
            double[] distant = FederWaveAberration.startTerms(rays, 0, 1.0e18);
            for (int i = 0; i < plane.length; i++)
                assertEquals(plane[i], distant[i], 1.0e-12, "tilt " + tilt + ", ray " + i);
        }
    }

    /** Appendix I measures from a start point on the plane, so x0 must be zero. */
    @Test
    public void finiteObjectLaunchTermRejectsAnOffPlaneStart() {
        FederRays rays = collimated(0.1, 10.0);
        rays.x[2] = 0.5;
        var error = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> FederWaveAberration.startTerms(rays, 0, 1.0e4));
        assertTrue(error.getMessage().contains("x0 must be zero"), error.getMessage());
    }

    /** A positive singlet, with the focal plane roughly at the paraxial focus. */
    private static FederSystem lens(double start) {
        return new FederSystem(new FederSurface[]{
                FederSurface.sphere(0.0, start, 1.0),           // start plane
                FederSurface.sphere(1.0 / 60.0, 6.0, 1.5168),   // front
                FederSurface.sphere(-1.0 / 60.0, 57.5, 1.0),    // back
                FederSurface.sphere(0.0, 0.0, 1.0)});           // focal plane
    }
}
