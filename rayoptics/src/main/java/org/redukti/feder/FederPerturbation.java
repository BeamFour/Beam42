// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import java.util.List;

/**
 * The perturbation recursion: how a change in one construction parameter propagates to the
 * ray at the focal plane.
 *
 * <p>Implements §IV and §VI of D. P. Feder, "Differentiation of ray-tracing equations with
 * respect to construction parameters of rotationally symmetric optics," J. Opt. Soc. Am.
 * <b>58</b>, 1494 (1968): Eqs. (6.1)-(6.4) for the recursion, Table I for the elements of
 * the transfer and refraction matrices, and Table II for the direct terms a varied parameter
 * introduces.
 *
 * <p>The propagated quantity is {@code (D_p y, D_p z, D_p Y, D_p Z)} — the derivatives of
 * the ray's transverse position and direction cosines. Both matrices of Eq. (6.2) are the
 * identity in half, so this carries eight coefficients each rather than two 4x4 blocks:
 * the transfer updates position from position and direction, the refraction updates
 * direction from the new position and the old direction.
 *
 * <p>This is the forward form. The paper notes that when intermediate results are wanted
 * one is better off propagating the perturbation surface by surface, as a ray is traced,
 * which is what {@link #propagate} does: one pass per parameter. The cumulative matrices of
 * Eqs. (6.8)-(6.9) are the alternative for many parameters at the focal plane only, where
 * one backward pass serves every parameter; they are not implemented here yet.
 *
 * <p>Records must be those of {@link FederSystem#trace}, indexed by surface.
 */
public final class FederPerturbation {

    private FederPerturbation() {
    }

    /** Which construction parameter is varied, and where. */
    public sealed interface Parameter {
        /** The surface the parameter belongs to; for a space, the surface preceding it. */
        int surface();
    }

    /** The curvature of a surface. */
    public record Curvature(int surface) implements Parameter {
    }

    /** Feder's conic parameter {@code K} of a surface, one plus the conic constant. */
    public record Conic(int surface) implements Parameter {
    }

    /** The deformation coefficient {@code A(j)} of a surface, {@code j >= 2}. */
    public record Deformation(int surface, int j) implements Parameter {
    }

    /** Odd radial deformation coefficient multiplying {@code r^power}. */
    public record OddDeformation(int surface, int power) implements Parameter {
        public OddDeformation {
            if (power < 3 || power % 2 == 0)
                throw new IllegalArgumentException("odd deformation power must be odd and at least 3");
        }
    }

    /** The vertex separation following a surface. */
    public record Separation(int surface) implements Parameter {
    }

    /** The refractive index of the space following a surface. */
    public record Index(int surface) implements Parameter {
    }

    /**
     * The transfer block of Eq. (6.2), from surface {@code i - 1} to surface {@code i},
     * with the elements of Table I. Named as {@code y_Y} for {@code d(y_i)/d(Y_(i-1))}.
     */
    public record Transfer(double y_y, double y_z, double y_Y, double y_Z,
                           double z_y, double z_z, double z_Y, double z_Z) {

        /** Updates the position components in place; the direction passes through. */
        void apply(double[] v) {
            double y = y_y * v[0] + y_z * v[1] + y_Y * v[2] + y_Z * v[3];
            double z = z_y * v[0] + z_z * v[1] + z_Y * v[2] + z_Z * v[3];
            v[0] = y;
            v[1] = z;
        }
    }

    /**
     * The refraction block of Eq. (6.2) at surface {@code i}, with the elements of Table I.
     * Named as {@code Y_y} for {@code d(Y_i)/d(y_i)}.
     */
    public record Refraction(double Y_y, double Y_z, double Y_Y, double Y_Z,
                             double Z_y, double Z_z, double Z_Y, double Z_Z) {

        /** Updates the direction components in place; the position passes through. */
        void apply(double[] v) {
            double Y = Y_y * v[0] + Y_z * v[1] + Y_Y * v[2] + Y_Z * v[3];
            double Z = Z_y * v[0] + Z_z * v[1] + Z_Y * v[2] + Z_Z * v[3];
            v[2] = Y;
            v[3] = Z;
        }
    }

    /** Table I's transfer block for the step into surface {@code i}. */
    public static Transfer transfer(FederSystem system, List<FederTrace.Surface> records,
                                    int i, int ray) {
        double[] m = new double[8];
        transfer(system, records, i, ray, m);
        return new Transfer(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7]);
    }

    /**
     * Table I's transfer block for the step into surface {@code i}, written to the first
     * eight entries of {@code m} in the order of {@link Transfer}'s components.
     */
    public static void transfer(FederSystem system, List<FederTrace.Surface> records,
                                int i, int ray, double[] m) {
        FederTrace.Surface from = records.get(i - 1);        // Feder's subscript 0
        FederTrace.Surface at = records.get(i);              // Feder's subscript 1

        double e0x = from.ex[ray], e0y = from.ey[ray], e0z = from.ez[ray];
        double e1x = at.ex[ray], e1y = at.ey[ray], e1z = at.ez[ray];
        double xi0Prime = from.xiPrime[ray];
        double xi1 = at.xi[ray];
        double l0 = at.length[ray];
        double dirX0 = from.dirX[ray], dirY0 = from.dirY[ray], dirZ0 = from.dirZ[ray];

        double a = e1x * e0y - e0x * e1y;
        double b = e1x * e0z - e0x * e1z;
        double q = e0x * xi1;
        double r = dirX0 * xi1;
        double a1y = at.ay[ray], a1z = at.az[ray];

        m[0] = (e1x * xi0Prime - dirZ0 * b) / q;
        m[1] = dirY0 * b / q;
        m[2] = l0 * (e1x + dirZ0 * a1y) / r;
        m[3] = -l0 * dirY0 * a1y / r;
        m[4] = dirZ0 * a / q;
        m[5] = (e1x * xi0Prime - dirY0 * a) / q;
        m[6] = l0 * dirZ0 * a1z / r;
        m[7] = l0 * (e1x - dirY0 * a1z) / r;
    }

    /** Table I's refraction block at surface {@code i}. */
    public static Refraction refraction(FederSystem system,
                                        List<FederTrace.Surface> records, int i, int ray) {
        double[] m = new double[8];
        refraction(system, records, i, ray, m);
        return new Refraction(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7]);
    }

    /**
     * Table I's refraction block at surface {@code i}, written to the first eight entries
     * of {@code m} in the order of {@link Refraction}'s components.
     */
    public static void refraction(FederSystem system, List<FederTrace.Surface> records,
                                  int i, int ray, double[] m) {
        FederTrace.Surface from = records.get(i - 1);
        FederTrace.Surface at = records.get(i);
        FederSurface surface = system.surfaces[i];

        double nu = system.surfaces[i - 1].n / surface.n;
        double e1x = at.ex[ray], e1y = at.ey[ray], e1z = at.ez[ray];
        double xi1 = at.xi[ray], xi1Prime = at.xiPrime[ray], g1 = at.g[ray];
        double dirX0 = from.dirX[ray];
        double dirX1 = at.dirX[ray];
        double y1 = at.y[ray], z1 = at.z[ray];
        // alpha' = nu*alpha, Eq. (1.28): Snell's law in vector form.
        double a1yPrime = nu * at.ay[ray], a1zPrime = nu * at.az[ray];

        double s = dirX0 * xi1Prime;
        double f1 = at.slope[ray];
        double g = surface.g(at.u[ray], at.l[ray]);
        double j = (f1 * f1 * f1 - g) * e1x * e1x * dirX1;

        double jyy = j * y1 * y1, jyz = j * y1 * z1, jzz = j * z1 * z1;
        // RADIAL extension of Table I. Contract the odd part of G with the
        // transverse coordinates before evaluating it. A3 makes G singular
        // on axis, but all three products have a zero limit there.
        double u = at.u[ray];
        if (surface.odd.length > 0 && u > 0.0) {
            double r = Math.sqrt(u);
            double ey = y1 / r, ez = z1 / r;
            double oddJ = -surface.oddGTimesU(u, r) * e1x * e1x * dirX1;
            jyy += oddJ * ey * ey;
            jyz += oddJ * ey * ez;
            jzz += oddJ * ez * ez;
        }

        // Table I gives the derivative of the column quantity with respect to the row
        // quantity, so the Y row of this matrix is read down the table's Y_1 column.
        m[0] = (jyy - f1 * (dirX1 - e1z * a1yPrime)) * g1 / xi1Prime;
        m[1] = (jyz - f1 * e1y * a1yPrime) * g1 / xi1Prime;
        m[2] = (nu * dirX1 * xi1 + g1 * e1z * a1yPrime) / s;
        m[3] = -g1 * e1y * a1yPrime / s;
        m[4] = (jyz + f1 * e1z * a1zPrime) * g1 / xi1Prime;
        m[5] = (jzz - f1 * (dirX1 + e1y * a1zPrime)) * g1 / xi1Prime;
        m[6] = g1 * e1z * a1zPrime / s;
        m[7] = (nu * dirX1 * xi1 - g1 * e1y * a1zPrime) / s;
    }

    /**
     * Table II's {@code S_p}: the axial displacement of the surface per unit parameter at
     * the ray's own intersection radius.
     *
     * <p>This is the same quantity that Eq. (6.13) multiplies by {@code W01} to give the
     * path derivative, which is the terms of Eqs. (2.7) and (2.8).
     */
    static double sagSensitivity(FederSurface surface, FederTrace.Surface at, int ray,
                                 Parameter p) {
        return sagSensitivity(surface, at.u[ray], at.l[ray], at.f[ray], p);
    }

    /** Sag derivative at fixed squared height for the given parameter kind. */
    public static double sagSensitivity(FederSurface surface, double u, Parameter p) {
        double l = surface.l(u);
        return sagSensitivity(surface, u, l, surface.f(u, l), p);
    }

    private static double sagSensitivity(FederSurface surface, double u, double l,
                                         double f, Parameter p) {
        if (p instanceof Curvature)
            return u / (l * (1.0 + l));
        if (p instanceof Conic)
            return surface.c * f * f / (2.0 * l);
        if (p instanceof Deformation d)
            return Math.pow(u, d.j());
        if (p instanceof OddDeformation d)
            return Math.sqrt(u) * Math.pow(u, (d.power() - 1) / 2);
        return 0.0;
    }

    /** Table II's {@code B_p}, which scales the direction perturbation at the surface. */
    static double slopeSensitivity(FederSurface surface, FederTrace.Surface at, int ray,
                                   Parameter p) {
        double u = at.u[ray], l = at.l[ray];
        if (p instanceof Curvature)
            return 1.0 / (l * l * l);
        if (p instanceof Conic)
            return surface.c * surface.c * surface.c * u / (2.0 * l * l * l);
        if (p instanceof Deformation d)
            return 2.0 * d.j() * Math.pow(u, d.j() - 1);
        if (p instanceof OddDeformation d)
            return d.power() * Math.sqrt(u) * Math.pow(u, (d.power() - 3) / 2);
        return 0.0;
    }

    private static boolean isShape(Parameter p) {
        return p instanceof Curvature || p instanceof Conic
                || p instanceof Deformation || p instanceof OddDeformation;
    }

    /**
     * Propagates one parameter's perturbation to the last surface, Eq. (6.1) applied
     * forward.
     *
     * <p>The ray is unperturbed where it starts, so the recursion begins at zero and picks
     * up the direct terms of Table II where the varied parameter acts. A shape parameter
     * acts three times — on the transfer into its surface, on the refraction there, and on
     * the transfer out of it — which is why Eq. (6.9) needs three products for a curvature
     * and one for a separation.
     *
     * @return {@code (D_p y, D_p z, D_p Y, D_p Z)} at the last surface
     * @throws IllegalStateException if the ray failed, in which case the records hold
     *         zeros past the failure and the matrices divide by them. Returning the NaNs
     *         that result would put them straight into a Jacobian row.
     */
    public static double[] propagate(FederSystem system, List<FederTrace.Surface> records,
                                     int ray, Parameter p) {
        if (!valid(records, ray))
            throw new IllegalStateException("ray " + ray + " failed to trace; check "
                    + "FederRays.valid before propagating a perturbation");
        double[] v = new double[4];
        double[] term = new double[4];
        for (int i = 1; i < system.surfaces.length; i++) {
            transfer(system, records, i, ray).apply(v);
            if (directTransfer(system, records, i, ray, p, term))
                add(v, term);
            refraction(system, records, i, ray).apply(v);
            if (directRefraction(system, records, i, ray, p, term))
                add(v, term);
        }
        return v;
    }

    private static void add(double[] v, double[] term) {
        for (int i = 0; i < 4; i++)
            v[i] += term[i];
    }

    /**
     * Table II's {@code y1} and {@code y2} rows: {@code d_p h_i}, the direct effect of the
     * varied parameter on the intercept at surface {@code i}.
     *
     * @param term receives {@code (d_p y, d_p z, 0, 0)} in its first four entries; left
     *             unchanged where there is no direct effect
     * @return false where the parameter has no direct effect on this transfer
     */
    public static boolean directTransfer(FederSystem system,
                                         List<FederTrace.Surface> records, int i, int ray,
                                         Parameter p, double[] term) {
        FederTrace.Surface from = records.get(i - 1);
        FederTrace.Surface at = records.get(i);
        int k = p.surface();

        if (p instanceof Separation && i == k + 1)
            return intercept(from, at, ray, 1.0, term);
        if (!isShape(p))
            return false;
        if (i == k) {
            // The surface's own shape moves where the ray lands on it.
            return intercept(from, at, ray,
                    sagSensitivity(system.surfaces[k], at, ray, p), term);
        }
        if (i == k + 1) {
            // And moves where the ray leaves it, so the next transfer starts elsewhere.
            return intercept(from, at, ray,
                    -sagSensitivity(system.surfaces[k], records.get(k), ray, p), term);
        }
        return false;
    }

    private static boolean intercept(FederTrace.Surface from, FederTrace.Surface at,
                                     int ray, double sensitivity, double[] term) {
        double scale = at.ex[ray] * sensitivity / at.xi[ray];
        term[0] = from.dirY[ray] * scale;
        term[1] = from.dirZ[ray] * scale;
        term[2] = 0.0;
        term[3] = 0.0;
        return true;
    }

    /**
     * Table II's {@code Y1} and {@code Z1} rows: {@code d_p theta_i}, the direct effect of
     * the varied parameter on the direction leaving surface {@code i}.
     *
     * @param term receives {@code (0, 0, d_p Y, d_p Z)} in its first four entries; left
     *             unchanged where there is no direct effect
     * @return false where the parameter has no direct effect on this refraction
     */
    public static boolean directRefraction(FederSystem system,
                                           List<FederTrace.Surface> records, int i,
                                           int ray, Parameter p, double[] term) {
        FederTrace.Surface at = records.get(i);
        int k = p.surface();

        if (p instanceof Index) {
            // The varied index is the one leaving surface k and entering surface k + 1, so
            // it appears in both refractions, with opposite signs. Eq. (3.18).
            double n = system.surfaces[k].n;
            double sign = i == k ? -1.0 : i == k + 1 ? 1.0 : 0.0;
            if (sign == 0.0)
                return false;
            term[0] = 0.0;
            term[1] = 0.0;
            term[2] = sign * directionByIndex(at, ray, n, true);
            term[3] = sign * directionByIndex(at, ray, n, false);
            return true;
        }
        if (!isShape(p) || i != k)
            return false;

        // Table II's V factor: the surface tilts under the ray, so it refracts differently.
        double vFactor = at.g[ray] * at.dirX[ray] * at.ex[ray] * at.ex[ray] / at.xiPrime[ray];
        double bp = slopeSensitivity(system.surfaces[k], at, ray, p);
        term[0] = 0.0;
        term[1] = 0.0;
        term[2] = -vFactor * at.y[ray] * bp;
        term[3] = -vFactor * at.z[ray] * bp;
        return true;
    }

    /**
     * A failed ray leaves its incidence cosine at zero past the failure, which the
     * matrices divide by. Checked once rather than per surface.
     */
    private static boolean valid(List<FederTrace.Surface> records, int ray) {
        for (int i = 1; i < records.size(); i++)
            if (records.get(i).xi[ray] == 0.0)
                return false;
        return true;
    }

    /** Table II's {@code b_i} and {@code d_i}, the index terms. */
    private static double directionByIndex(FederTrace.Surface at, int ray, double n,
                                           boolean inY) {
        double direction = inY ? at.dirY[ray] : at.dirZ[ray];
        double normal = inY ? at.ey[ray] : at.ez[ray];
        return (direction - normal / at.xiPrime[ray]) / n;
    }
}
