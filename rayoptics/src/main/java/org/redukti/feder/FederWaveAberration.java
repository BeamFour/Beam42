// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import java.util.List;

/**
 * The optical path and Feder's characteristic function H.
 *
 * <p>Implements D. P. Feder, "Calculation of an optical merit function and its derivatives
 * with respect to the system parameters," J. Opt. Soc. Am. <b>47</b>, 913 (1957),
 * Eqs. (8), (19), (45)-(47), restated as Eqs. (5.1), (6.10) and (6.11) of D. P. Feder,
 * "Differentiation of ray-tracing equations with respect to construction parameters of
 * rotationally symmetric optics," J. Opt. Soc. Am. <b>58</b>, 1494 (1968).
 *
 * <p><b>H is an infinite-sphere measure.</b> It is the optical path difference between the
 * principal ray and an arbitrary ray, measured on a sphere of infinite radius centred where
 * the principal ray meets the focal plane. That is not the same quantity as the finite
 * reference sphere of Documentation/OPD.md, and the two are not expected to agree.
 *
 * <p>Axes are Feder's: x along the optical axis, y and z transverse.
 */
public final class FederWaveAberration {

    private FederWaveAberration() {
    }

    /**
     * {@code p0' = Q0 . T0}, 1957 Eq. (19).
     *
     * <p>This is the term that makes the path well defined for an object at infinity,
     * 1957 Eq. (47). Rays of one field then share a direction, so the incoming wavefront is
     * the plane through the start plane's vertex perpendicular to that direction, and
     * {@code p0'} is how far along its own ray each start point lies from it. Without it the
     * path would be measured from the start plane, which is not a wavefront.
     *
     * <p><b>Call this before tracing.</b> The trace overwrites the launch state.
     */
    public static double startTerm(FederRays rays, int i) {
        return rays.x[i] * rays.dirX[i] + rays.y[i] * rays.dirY[i] + rays.z[i] * rays.dirZ[i];
    }

    /** {@link #startTerm} for every ray in a block. */
    public static double[] startTerms(FederRays rays) {
        double[] terms = new double[rays.size];
        for (int i = 0; i < rays.size; i++)
            terms[i] = startTerm(rays, i);
        return terms;
    }

    /**
     * {@code Sigma = p0' + sum N_i L_i}, 1957 Eq. (47) and 1968 Eq. (5.1), accumulated from
     * the incoming wavefront to the last surface of the system.
     *
     * <p>Records are indexed by surface, so the length held by surface {@code k} was
     * travelled in the space following surface {@code k - 1}, whose index applies to it.
     *
     * <p>Eq. (47) is stated "with the first index equal to unity", so the launch term it
     * adds is geometric. It is a distance along the ray like any other and is weighted by
     * the index of the space it crosses, which this does explicitly; in air the factor is
     * one and the two readings coincide.
     */
    public static double opticalPath(FederSystem system, List<FederTrace.Surface> records,
                                     int i, double startTerm) {
        double sigma = system.surfaces[0].n * startTerm;
        for (int k = 1; k < records.size(); k++)
            sigma += system.surfaces[k - 1].n * records.get(k).length[i];
        return sigma;
    }

    /**
     * One ray where it meets the focal plane: the transverse intercept, the transverse
     * direction cosines, and the optical path to it.
     */
    public record AtImage(double y, double z, double dirY, double dirZ, double sigma) {
    }

    /**
     * Collects {@link AtImage} for one ray from a completed trace.
     *
     * @throws IllegalStateException if the ray failed. The arrays of a failed lane hold
     *         whatever the trace left there, which is finite and meaningless: its position
     *         is wherever it stopped and its path sum is short by every segment it never
     *         travelled. Callers check {@link FederRays#valid} first; a thrown exception is
     *         better than a plausible number entering a merit function.
     */
    public static AtImage atImage(FederRays rays, FederSystem system,
                                  List<FederTrace.Surface> records, int i,
                                  double startTerm) {
        if (!rays.valid[i])
            throw new IllegalStateException("ray " + i + " failed to trace; check "
                    + "FederRays.valid before collecting image data");
        return new AtImage(rays.y[i], rays.z[i], rays.dirY[i], rays.dirZ[i],
                opticalPath(system, records, i, startTerm));
    }

    /**
     * {@code H = Sigma_P - Sigma + N'*[(y' - y_P')*Y' + z'*Z']}, 1968 Eq. (6.10), which is
     * 1957 Eq. (8).
     *
     * <p>Zero for a perfect system and for the principal ray against itself. The subscript P
     * is the principal ray; the field is taken in the y meridian, which is why only y
     * carries the principal ray's offset.
     *
     * @param imageIndex {@code N'}, the index of the space before the focal plane
     */
    public static double h(AtImage principal, AtImage ray, double imageIndex) {
        return principal.sigma() - ray.sigma()
                + imageIndex * ((ray.y() - principal.y()) * ray.dirY()
                                + ray.z() * ray.dirZ());
    }

    /**
     * Returns the optical path correction to subtract from {@link #h}, in system units.
     * The sphere is centred at the principal ray's intercept on the same image plane.
     * Uses the object-facing intersection of Feder's 1957 Eq. (4).
     *
     * @throws IllegalArgumentException if the radius is not positive and finite or the ray
     *         misses the sphere
     */
    public static double finiteSphereCorrection(AtImage principal, AtImage ray,
                                                double imageIndex, double radius) {
        double y = ray.y() - principal.y();
        double z = ray.z() - principal.z();
        double along = y * ray.dirY() + z * ray.dirZ();
        double q = y * y + z * z - along * along;
        double root = sphereRoot(radius, q);
        return imageIndex * (q / (radius + root));
    }

    /** Finite-sphere OPD in system units, for the same meridional chief ray as {@link #h}. */
    public static double finiteSphereOpd(AtImage principal, AtImage ray,
                                         double imageIndex, double radius) {
        return h(principal, ray, imageIndex)
                - finiteSphereCorrection(principal, ray, imageIndex, radius);
    }

    static double sphereRoot(double radius, double q) {
        if (!(radius > 0.0) || !Double.isFinite(radius))
            throw new IllegalArgumentException("reference sphere radius must be positive and finite");
        double discriminant = Math.fma(radius, radius, -q);
        if (!(discriminant >= 0.0) || !Double.isFinite(discriminant))
            throw new IllegalArgumentException("invalid reference sphere intersection");
        return Math.sqrt(discriminant);
    }

    /** {@code N'}: the index of the space preceding the system's last surface. */
    public static double imageIndex(FederSystem system) {
        return system.surfaces[system.surfaces.length - 2].n;
    }

    /**
     * How far the focal plane must move to sit at the Par focus, 1957 §A and §C.
     *
     * <p>The Par ray is the axial ray entering the pupil at one-half the full aperture, and
     * the Par focal plane is where it crosses the axis. Feder adopts it so that the focal
     * plane is defined without tracing paraxial rays, and computes H there with
     * {@code l' = 0}. Returned as a signed axial distance from the system's last surface,
     * positive towards the image.
     *
     * @param semiAperture the largest ray height at the start plane, in system units.
     *        Feder's "one-half the full aperture" is half of this
     */
    public static double parFocalShift(FederSystem system, double semiAperture) {
        FederRays par = FederRays.of(0.0, 0.5 * semiAperture, 0.0, 1.0, 0.0, 0.0);
        system.trace(par);
        if (!par.valid[0])
            return Double.NaN;
        if (par.dirY[0] == 0.0)
            return Double.NaN;          // already parallel to the axis
        double along = -par.y[0] / par.dirY[0];
        return par.x[0] + along * par.dirX[0];
    }
}
