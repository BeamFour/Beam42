// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

/**
 * Feder's ray trace: transfer, deformation correction, and refraction.
 *
 * <p>Implements D. P. Feder, "Differentiation of ray-tracing equations with respect to
 * construction parameters of rotationally symmetric optics," J. Opt. Soc. Am. <b>58</b>,
 * 1494 (1968), §I, Eqs. (1.6)-(1.27), with the checks of D. P. Feder, "Optical calculations
 * with automatic computing machinery," J. Opt. Soc. Am. <b>41</b>, 630 (1951), Eqs. (10) and
 * (11).
 *
 * <p>Every step below cites the equation it implements. The axis is <b>x</b>, as in the
 * papers; see {@link FederSurface} on axes and on the conic and deformation conventions.
 *
 * <p>The state advanced by {@link #advance} is the position at a surface, in that surface's
 * frame, together with the direction after that surface. The vertex separation is carried
 * inside the equations, through {@code zeta_0 = x_0 - t_0} of Eq. (1.6), which is how the
 * paper keeps each surface's vertex as the origin of its own frame.
 */
public final class FederTrace {

    private FederTrace() {
    }

    /** How many times the deformation correction of Eqs. (1.12)-(1.21) may repeat. */
    public static final int MAX_DEFORMATION_ITERATIONS = 10;
    /** Axial agreement, in system units, that ends the deformation iteration. */
    public static final double DEFORMATION_TOLERANCE = 1.0e-14;
    /**
     * Agreement accepted when the iteration runs out: at least twice
     * {@link #DEFORMATION_TOLERANCE}, and otherwise this many machine epsilons of the
     * magnitudes summed in the gap. Measured stalls on JP2018-189733 Example 1 stay under
     * one epsilon of that magnitude.
     */
    private static final double ROUNDING_FACTOR = 4.0;
    private static final double FINAL_DEFORMATION_TOLERANCE = 2.0 * DEFORMATION_TOLERANCE;

    /**
     * Per-surface intermediates the derivative recursion will need, and which the checks
     * and the probes read. Allocated per surface, one array per attribute, indexed by ray.
     *
     * <p>Feder 1968 Table I writes the elements of the transfer and refraction perturbation
     * matrices in terms of exactly these, so a trace that retains them can be differentiated
     * without being run again.
     */
    public static final class Surface {
        /** Position at the point of incidence, in this surface's frame, Eq. (1.11). */
        public final double[] x, y, z;
        /** Direction cosines leaving this surface, Eq. (1.27). */
        public final double[] dirX, dirY, dirZ;
        /** Unit surface normal at the point of incidence, Eq. (1.16) or (1.22). */
        public final double[] ex, ey, ez;
        /** {@code alpha = eps x Q}, Eq. (6.4); needed by Table I, not by the trace. */
        public final double[] ax, ay, az;
        /** Cosines of incidence and refraction, Eqs. (1.17) and (1.25). */
        public final double[] xi, xiPrime;
        /** Eq. (1.26). */
        public final double[] g;
        /** Ray length from the previous surface, Eq. (1.10) plus any (1.21) corrections. */
        public final double[] length;
        /** Squared aperture radius at incidence, Eq. (1.12). */
        public final double[] u;
        /** Eqs. (1.13), (1.18) and (1.15). */
        public final double[] l, f, slope;
        /** Deformation corrections applied; zero for a conic or a sphere. */
        public final int[] iterations;

        public Surface(int size) {
            x = new double[size];
            y = new double[size];
            z = new double[size];
            dirX = new double[size];
            dirY = new double[size];
            dirZ = new double[size];
            ex = new double[size];
            ey = new double[size];
            ez = new double[size];
            ax = new double[size];
            ay = new double[size];
            az = new double[size];
            xi = new double[size];
            xiPrime = new double[size];
            g = new double[size];
            length = new double[size];
            u = new double[size];
            l = new double[size];
            f = new double[size];
            slope = new double[size];
            iterations = new int[size];
        }
    }

    /**
     * Transfers every valid ray from {@code from} to {@code to} and refracts it there.
     *
     * <p>On entry the positions are relative to {@code from}'s vertex and the directions are
     * those leaving {@code from}; on return both are at {@code to}. A ray that misses, or
     * that totally internally reflects, is marked invalid and left alone thereafter.
     *
     * @param record if not null, receives this surface's intermediates
     */
    public static void advance(FederRays rays, FederSurface from, FederSurface to,
                               Surface record) {
        double nu = from.n / to.n;                                        // (1.24)
        for (int i = 0; i < rays.size; i++) {
            if (!rays.valid[i])
                continue;
            if (!advanceOne(rays, i, from, to, nu, record))
                rays.invalidate(i);
        }
    }

    private static boolean advanceOne(FederRays rays, int i, FederSurface from,
                                      FederSurface to, double nu, Surface record) {
        final double dirX = rays.dirX[i], dirY = rays.dirY[i], dirZ = rays.dirZ[i];

        // --- Transfer to the conic, 1968 Eqs. (1.6)-(1.11). Closed form; the deformation
        // --- is corrected for afterwards.
        double zeta = rays.x[i] - from.t;                                 // (1.6)
        double b = dirX - to.c * (to.k * zeta * dirX + rays.y[i] * dirY + rays.z[i] * dirZ);  // (1.7)
        double cc = to.c * (to.k * dirX * dirX + dirY * dirY + dirZ * dirZ);          // (1.8)
        double d = to.c * (to.k * zeta * zeta + rays.y[i] * rays.y[i]
                + rays.z[i] * rays.z[i]) - 2.0 * zeta;                    // (1.9)
        double discriminant = b * b - cc * d;
        if (!(discriminant >= 0.0))
            return false;                       // the ray misses the surface
        double root = Math.sqrt(discriminant);
        double denominator = b + root;
        if (denominator == 0.0)
            return false;
        double length = d / denominator;                                  // (1.10)

        double x1 = zeta + length * dirX;                                   // (1.11)
        double y1 = rays.y[i] + length * dirY;
        double z1 = rays.z[i] + length * dirZ;

        double u = y1 * y1 + z1 * z1;                                     // (1.12)
        double l = to.l(u);
        double f = to.f(u, l);
        double slope = 0.0;
        double ex, ey, ez, xi;
        int iterations = 0;

        if (to.spherical) {
            // --- Spherical specialisation, Eqs. (1.22)-(1.23). The normal is already a
            // --- unit vector, and the incidence cosine falls out of the discriminant.
            ex = 1.0 - to.c * x1;                                         // (1.22)
            ey = -to.c * y1;
            ez = -to.c * z1;
            xi = root;                                                    // (1.23)
            // The simplification skips (1.15), but the perturbation matrices of Table I
            // need F at every surface, so it is computed here rather than left at zero.
            slope = normalSlope(to, u, l);                                // (1.15)
        }
        else {
            // --- General normal, Eqs. (1.13)-(1.17). Equivalent to (1.22) when K = 1 and
            // --- the deformation is zero, which the tests assert.
            if (Double.isNaN(l))
                return false;
            slope = normalSlope(to, u, l);                                // (1.14)-(1.15)
            ex = 1.0 / Math.sqrt(1.0 + slope * slope * u);                // (1.16)
            ey = -slope * ex * y1;
            ez = -slope * ex * z1;
            xi = dirX * ex + dirY * ey + dirZ * ez;                             // (1.17)

            if (!to.undeformed()) {
                // --- Deformation correction, Eqs. (1.18)-(1.21), repeated from (1.11).
                for (iterations = 1; iterations <= MAX_DEFORMATION_ITERATIONS; iterations++) {
                    double sag = f + to.deformation(u);                   // (1.18)-(1.20)
                    double gap = sag - x1;
                    if (xi == 0.0)
                        return false;
                    double correction = gap * ex / xi;                    // (1.21)
                    length += correction;

                    x1 = zeta + length * dirX;                              // (1.11) again
                    y1 = rays.y[i] + length * dirY;
                    z1 = rays.z[i] + length * dirZ;

                    u = y1 * y1 + z1 * z1;                                // (1.12)
                    l = to.l(u);                                          // (1.13)
                    if (Double.isNaN(l))
                        return false;
                    f = to.f(u, l);
                    slope = normalSlope(to, u, l);                        // (1.14)-(1.15)
                    ex = 1.0 / Math.sqrt(1.0 + slope * slope * u);        // (1.16)
                    ey = -slope * ex * y1;
                    ez = -slope * ex * z1;
                    xi = dirX * ex + dirY * ey + dirZ * ez;                     // (1.17)

                    if (Math.abs(gap) <= DEFORMATION_TOLERANCE)
                        break;
                }
                if (iterations > MAX_DEFORMATION_ITERATIONS) {
                    // Roundoff in the sag evaluation can keep an otherwise converged
                    // intercept just outside the normal tolerance. Check the point
                    // after the last correction before rejecting the ray. That rounding
                    // scales with the terms summed, which cancel on strongly aspheric
                    // surfaces, so the limit does too.
                    double finalGap = f + to.deformation(u) - x1;
                    double magnitude = Math.abs(f) + Math.abs(x1) + to.deformationMagnitude(u);
                    double limit = Math.max(FINAL_DEFORMATION_TOLERANCE,
                            ROUNDING_FACTOR * Math.ulp(1.0) * magnitude);
                    if (!(Math.abs(finalGap) <= limit))
                        return false;
                    iterations = MAX_DEFORMATION_ITERATIONS;
                }
            }
        }

        // --- Refraction, Eqs. (1.25)-(1.27).
        double sineRatio = 1.0 - nu * nu * (1.0 - xi * xi);
        if (sineRatio < 0.0)
            return false;                       // total internal reflection
        double xiPrime = Math.sqrt(sineRatio);                            // (1.25)
        double g = xiPrime - nu * xi;                                     // (1.26)

        double dirX1 = nu * dirX + g * ex;                                    // (1.27)
        double dirY1 = nu * dirY + g * ey;
        double dirZ1 = nu * dirZ + g * ez;

        rays.x[i] = x1;
        rays.y[i] = y1;
        rays.z[i] = z1;
        rays.dirX[i] = dirX1;
        rays.dirY[i] = dirY1;
        rays.dirZ[i] = dirZ1;

        if (record != null) {
            record.x[i] = x1;
            record.y[i] = y1;
            record.z[i] = z1;
            record.dirX[i] = dirX1;
            record.dirY[i] = dirY1;
            record.dirZ[i] = dirZ1;
            record.ex[i] = ex;
            record.ey[i] = ey;
            record.ez[i] = ez;
            // alpha = eps x Q, with Q the direction *before* refraction, Eq. (6.4)
            record.ax[i] = ey * dirZ - ez * dirY;
            record.ay[i] = ez * dirX - ex * dirZ;
            record.az[i] = ex * dirY - ey * dirX;
            record.xi[i] = xi;
            record.xiPrime[i] = xiPrime;
            record.g[i] = g;
            record.length[i] = length;
            record.u[i] = u;
            record.l[i] = l;
            record.f[i] = f;
            record.slope[i] = slope;
            record.iterations[i] = iterations;
        }
        return true;
    }

    /**
     * Copies the current position and direction into a record without tracing.
     *
     * <p>Used for the starting plane, so that a record exists for every surface including
     * surface 0. The derivative recursion indexes by surface, and an off-by-one there would
     * not show up in any result.
     */
    public static void recordState(FederRays rays, Surface record) {
        for (int i = 0; i < rays.size; i++) {
            record.x[i] = rays.x[i];
            record.y[i] = rays.y[i];
            record.z[i] = rays.z[i];
            record.dirX[i] = rays.dirX[i];
            record.dirY[i] = rays.dirY[i];
            record.dirZ[i] = rays.dirZ[i];
            // The starting surface is a locating plane, so its normal is the axis and
            // nothing refracts there. The perturbation matrices read both, and leaving
            // them zero would divide by zero: the result multiplies a zero vector, but
            // zero times NaN is NaN.
            record.ex[i] = 1.0;
            record.xi[i] = rays.dirX[i];
            record.xiPrime[i] = rays.dirX[i];
        }
    }

    /** {@code F = 2*A' + c/l}, Eqs. (1.14) and (1.15). */
    private static double normalSlope(FederSurface surface, double u, double l) {
        return 2.0 * surface.deformationSlope(u) + surface.c / l;
    }

    /**
     * 1951 Eq. (10): the point of incidence lies on the surface.
     *
     * <p>Generalised from the printed spherical form {@code c*(x^2 + y^2 + z^2) - 2*x = 0}
     * to the surface of 1968 Eq. (1.5), against which it reads as {@code x - f - A = 0} —
     * which is also 1968 Eq. (2.2). Returned as a residual in system units, so a caller can
     * judge it against the scale of the lens.
     */
    public static double onSurfaceResidual(FederSurface surface, double x, double u) {
        return x - surface.sag(u);
    }

    /** 1951 Eq. (11): the refracted direction is still a unit vector. */
    public static double unitDirectionResidual(double dirX, double dirY, double dirZ) {
        return dirX * dirX + dirY * dirY + dirZ * dirZ - 1.0;
    }
}
