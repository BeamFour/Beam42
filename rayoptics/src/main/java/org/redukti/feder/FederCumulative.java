// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import java.util.Arrays;
import java.util.List;

/**
 * The cumulative perturbation matrices, for many parameters on one ray.
 *
 * <p>Implements Eqs. (6.8) and (6.9) of D. P. Feder, "Differentiation of ray-tracing
 * equations with respect to construction parameters of rotationally symmetric optics,"
 * J. Opt. Soc. Am. <b>58</b>, 1494 (1968).
 *
 * <p>{@link FederPerturbation#propagate} walks the whole system once per parameter. Here the
 * products are accumulated from the focal plane backwards, Eq. (6.8),
 *
 * <pre>
 *     C_last = I,    C_i' = C_(i+1)*T_i,    C_i = C_i'*R_i
 * </pre>
 *
 * <p>after which each parameter's derivative is one to three matrix-vector products,
 * Eq. (6.9): one for a separation, two for an index, three for a shape parameter. The cost
 * of a whole Jacobian column set is then one backward pass rather than one forward pass per
 * parameter, which is the point of §IV.
 *
 * <p>The two forms must agree to rounding, and they share the direct terms of Table II, so
 * that agreement tests the matrices and the order they are assembled in — which is where
 * Eqs. (6.8) and (6.9) can be mis-transcribed without any single expression looking wrong.
 *
 * <p>Built for one ray. Feder's numbering has the focal plane as the surface after the last
 * refracting one, and no refraction is applied there; this holds for a system whose last
 * surface is a locating plane in a single medium, which is what {@link FederSystem} builds.
 */
public final class FederCumulative {

    private FederSystem system;
    private List<FederTrace.Surface> records;
    private int ray;
    /**
     * {@code C_i} of Eq. (6.8), row-major 4x4, indexed by surface. {@code C_0} is not
     * part of Eq. (6.8) and stays null.
     */
    private final double[][] c;
    /** {@code C_i'} of Eq. (6.8). */
    private final double[][] cPrime;
    /** Scratch for one direct term of Table II; makes an instance single-threaded. */
    private final double[] term = new double[4];
    /** Scratch for the eight elements of one block of Table I. */
    private final double[] elements = new double[8];
    /** Scratch for that block as a full 4x4. */
    private final double[] block = new double[16];

    private FederCumulative(int surfaces) {
        c = new double[surfaces][];
        cPrime = new double[surfaces][];
        for (int i = 0; i < surfaces; i++) {
            cPrime[i] = new double[16];
            if (i >= 1)
                c[i] = new double[16];
        }
    }

    /**
     * Accumulates the matrices of Eq. (6.8) for one ray, in a single backward pass.
     *
     * @throws IllegalStateException if the ray failed to trace
     */
    public static FederCumulative of(FederSystem system, List<FederTrace.Surface> records,
                                     int ray) {
        return of(null, system, records, ray);
    }

    /**
     * As {@link #of(FederSystem, List, int)}, refilling {@code reuse} in place when it was
     * built for a system with the same number of surfaces. The previous contents of
     * {@code reuse} are overwritten.
     *
     * @param reuse an earlier instance, or null
     * @return {@code reuse} if it fits, otherwise a new instance
     */
    public static FederCumulative of(FederCumulative reuse, FederSystem system,
                                     List<FederTrace.Surface> records, int ray) {
        int surfaces = system.surfaces.length;
        FederCumulative cumulative = reuse != null && reuse.c.length == surfaces
                ? reuse : new FederCumulative(surfaces);
        cumulative.build(system, records, ray);
        return cumulative;
    }

    private void build(FederSystem system, List<FederTrace.Surface> records, int ray) {
        this.system = system;
        this.records = records;
        this.ray = ray;
        int last = system.surfaces.length - 1;

        identity(c[last]);                                                // C_last = I
        for (int i = last - 1; i >= 0; i--) {
            // T_i is the transfer from surface i to i + 1, which this package indexes by
            // its destination, so it is the transfer recorded at surface i + 1.
            FederPerturbation.transfer(system, records, i + 1, ray, elements);
            transferMatrix(elements, block);
            multiply(c[i + 1], block, cPrime[i]);
            if (i >= 1) {
                FederPerturbation.refraction(system, records, i, ray, elements);
                refractionMatrix(elements, block);
                multiply(cPrime[i], block, c[i]);
            }
        }
        // Not one of Feder's: C_i' is C_(i+1)*T_i, and there is no transfer out of the
        // focal plane. Eq. (4.12) still refers to it, for the index of the space that ends
        // at the focal plane, and what it means there is that a direction perturbation
        // introduced at the focal plane reaches the focal plane unchanged. Identity says
        // exactly that, and holds because nu = 1 on a locating plane.
        identity(cPrime[last]);
    }

    /**
     * {@code D_p r} at the focal plane, assembled by Eq. (6.9).
     *
     * @return {@code (D_p y, D_p z, D_p Y, D_p Z)}
     */
    public double[] derivative(FederPerturbation.Parameter p) {
        double[] total = new double[4];
        derivative(p, total);
        return total;
    }

    /**
     * Overwrites the first four entries of a caller-owned derivative buffer with
     * {@code (D_p y, D_p z, D_p Y, D_p Z)}.
     */
    public void derivative(FederPerturbation.Parameter p, double[] total) {
        Arrays.fill(total, 0, 4, 0.0);
        int s = p.surface();

        if (p instanceof FederPerturbation.Separation) {
            // Eq. (4.13): one product. The separation appears only in the transfer out of
            // the surface it follows.
            if (FederPerturbation.directTransfer(system, records, s + 1, ray, p, term))
                accumulate(total, c[s + 1], term);
            return;
        }
        if (p instanceof FederPerturbation.Index) {
            // Eq. (4.12): two products. The index is the one leaving surface s and
            // entering surface s + 1, so it acts in both refractions.
            if (FederPerturbation.directRefraction(system, records, s, ray, p, term))
                accumulate(total, cPrime[s], term);
            if (FederPerturbation.directRefraction(system, records, s + 1, ray, p, term))
                accumulate(total, cPrime[s + 1], term);
            return;
        }
        // Eq. (4.14): three products for a shape parameter, which moves where the ray
        // lands on the surface, how it refracts there, and where it leaves from.
        if (FederPerturbation.directTransfer(system, records, s, ray, p, term))
            accumulate(total, c[s], term);
        if (FederPerturbation.directRefraction(system, records, s, ray, p, term))
            accumulate(total, cPrime[s], term);
        if (FederPerturbation.directTransfer(system, records, s + 1, ray, p, term))
            accumulate(total, c[s + 1], term);
    }

    private static void accumulate(double[] total, double[] matrix, double[] term) {
        if (matrix == null)
            return;
        for (int row = 0; row < 4; row++) {
            double sum = 0.0;
            for (int k = 0; k < 4; k++)
                sum += matrix[row * 4 + k] * term[k];
            total[row] += sum;
        }
    }

    private static void identity(double[] m) {
        Arrays.fill(m, 0.0);
        m[0] = m[5] = m[10] = m[15] = 1.0;
    }

    /** {@code out = a*b} for row-major 4x4s; {@code out} must not be {@code a} or {@code b}. */
    private static void multiply(double[] a, double[] b, double[] out) {
        for (int row = 0; row < 4; row++)
            for (int col = 0; col < 4; col++) {
                double sum = 0.0;
                for (int k = 0; k < 4; k++)
                    sum += a[row * 4 + k] * b[k * 4 + col];
                out[row * 4 + col] = sum;
            }
    }

    /** The transfer block as a full 4x4; the direction rows pass through, Eq. (6.2). */
    private static void transferMatrix(double[] t, double[] m) {
        m[0] = t[0];  m[1] = t[1];  m[2] = t[2];   m[3] = t[3];
        m[4] = t[4];  m[5] = t[5];  m[6] = t[6];   m[7] = t[7];
        m[8] = 0.0;   m[9] = 0.0;   m[10] = 1.0;   m[11] = 0.0;
        m[12] = 0.0;  m[13] = 0.0;  m[14] = 0.0;   m[15] = 1.0;
    }

    /** The refraction block as a full 4x4; the position rows pass through, Eq. (6.2). */
    private static void refractionMatrix(double[] r, double[] m) {
        m[0] = 1.0;   m[1] = 0.0;   m[2] = 0.0;    m[3] = 0.0;
        m[4] = 0.0;   m[5] = 1.0;   m[6] = 0.0;    m[7] = 0.0;
        m[8] = r[0];  m[9] = r[1];  m[10] = r[2];  m[11] = r[3];
        m[12] = r[4]; m[13] = r[5]; m[14] = r[6];  m[15] = r[7];
    }
}
