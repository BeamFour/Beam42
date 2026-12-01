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
     * {@code L_-1}, the launch term for an object at a finite distance, 1957 Eq. (1.32) of
     * Appendix I.
     *
     * <pre>
     *     L_-1 = [2*beta*y0 - alpha*(y0^2 + z0^2)] / [X0^-1 + (1 + beta^2)^(1/2)]
     *
     *     X0^-2 = 1 + (beta - alpha*y0)^2 + alpha^2*z0^2        Eq. (1.30)
     * </pre>
     *
     * <p>Feder states the opening equations for an object at infinity and gives the
     * modifications for a finite object distance in Appendix I. {@code alpha^-1} is the
     * <b>signed</b> object distance from the starting plane, so {@code alpha} is negative
     * for a real object in front of it, and {@code beta = H0*alpha} is the field-angle
     * tangent. {@code L_-1} replaces {@code p0'} in the path sum: Eq. (1.32) writes
     * {@code Sigma = N0*L_-1 + sum N_K*L_K}.
     *
     * <p>{@code L_-1} is the geometric distance from the object point to this ray's start
     * point, less the distance to the launch-plane origin. The latter is a constant
     * that cancels in {@link #h}. What
     * Eq. (1.32) buys over computing that difference directly is conditioning: at an object
     * distance of {@code 1e10} mm the two path lengths agree to more digits than a double
     * carries, so differencing them on axis returns zero where the rationalized form
     * returns the correct {@code 4.5e-8} mm.
     *
     * <p>At {@code alpha = 0} this reduces identically to Eq. (45): the numerator becomes
     * {@code 2*beta*y0} and the denominator {@code 2*(1 + beta^2)^(1/2)}, giving
     * {@code y0*Y0}. The {@code z0*Z0} of Eq. (1.31) vanishes there with {@code Z0}, which
     * is why the infinite-object form carries no {@code z} term.
     *
     * <p>This matters because a model standing an infinite conjugate off as a large number
     * does have a curved incoming wavefront. At {@code 1e10} mm, which ray-optics uses,
     * treating it as a plane costs {@code 7.8e-5} waves at the edge of an f/0.95 pupil.
     * See Documentation/ANALYTICAL_RESULTS.md.
     *
     * @param chief          the principal ray's lane, which fixes {@code beta} by inverting
     *                       {@code Y0 = (beta - alpha*y0)*X0} of Eq. (1.30)
     * @param objectDistance the <b>unsigned</b> axial distance from the object to the
     *                       starting plane, as a model's object gap gives it;
     *                       {@code alpha = -1/objectDistance}. Infinite or non-positive is
     *                       an object at infinity and defers to {@link #startTerms}
     * @throws IllegalArgumentException if a ray does not start on the plane. Appendix I is
     *                                  stated for rays on the pupil plane, where
     *                                  {@code x0 = 0}; a ray held somewhere else would get
     *                                  a term measured from the wrong place
     */
    public static double[] startTerms(FederRays rays, int chief, double objectDistance) {
        if (!Double.isFinite(objectDistance) || objectDistance <= 0.0)
            return startTerms(rays);
        double alpha = -1.0 / objectDistance;
        // beta from the principal ray, which is on the axis of the field by definition.
        double beta = rays.dirY[chief] / rays.dirX[chief] + alpha * rays.y[chief];
        double[] terms = new double[rays.size];
        for (int i = 0; i < rays.size; i++) {
            if (rays.x[i] != 0.0)
                throw new IllegalArgumentException("ray " + i + " starts at x = "
                        + rays.x[i] + "; Appendix I's L_-1 is measured from the object to a "
                        + "start point on the plane, so x0 must be zero");
            terms[i] = finiteObjectStartTerm(rays.y[i], rays.z[i], beta, alpha);
        }
        return terms;
    }

    /** Appendix I Eq. (1.32) at a point on the launch plane, with signed inverse distance `alpha`. */
    public static double finiteObjectStartTerm(double y, double z, double beta, double alpha) {
        double tilt = beta - alpha * y;
        double root = Math.sqrt(1.0 + tilt * tilt + alpha * alpha * z * z);
        return (2.0 * beta * y - alpha * (y * y + z * z))
                / (root + Math.sqrt(1.0 + beta * beta));
    }

    /**
     * {@code Sigma = p0' + sum N_i L_i}, 1957 Eq. (47) and 1968 Eq. (5.1), accumulated from
     * the incoming wavefront to the last surface of the system.
     *
     * <p>Records are indexed by surface, so the length held by surface {@code k} was
     * travelled in the space following surface {@code k - 1}, whose index applies to it.
     *
     * <p>Beam43 extension to 1957 Eq. (47) and 1968 Eq. (5.1). Multiply the geometric
     * launch distance by the fixed launch-space index. Feder's unity-index case
     * follows when that factor is one.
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
