// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

/**
 * One rotationally symmetric surface and the space following it, in Feder's parameters.
 *
 * <p>Implements the surface definition of D. P. Feder, "Differentiation of ray-tracing
 * equations with respect to construction parameters of rotationally symmetric optics,"
 * J. Opt. Soc. Am. <b>58</b>, 1494 (1968), Eqs. (1.1)-(1.5).
 *
 * <p><b>Axes.</b> Throughout this package the optical axis is <b>x</b> and the transverse
 * coordinates are <b>y</b> and <b>z</b>, as in the papers. That is not the ray-optics
 * convention, where the axis is z; the swap happens once, where a system is built from a
 * prescription.
 *
 * <p><b>Conic.</b> {@code K} is Feder's conic parameter, which is <em>one plus</em> the
 * modern conic constant: {@code K = 1} is a sphere, 0 a paraboloid, negative a hyperboloid.
 * A prescription states the conic constant, so the conversion {@code K = cc + 1} belongs at
 * the boundary and nowhere else.
 *
 * <p><b>Deformation.</b> Feder's series runs from {@code j = 2}, Eq. (1.4), so
 * {@code A(j)} multiplies {@code u^j = r^(2j)} and its first term is {@code r^4}. There is
 * no {@code r^2} term in the published form. {@link #a} stores it with that offset removed:
 * {@code a[i]} is {@code A(i+2)}.
 *
 * <p><b>Following space.</b> {@link #t} is the vertex separation to the next surface and
 * {@link #n} the refractive index after this surface, which is how Feder indexes them:
 * {@code t_0} and {@code N_0} belong to the transfer from surface 0 to surface 1. Feder's
 * equations carry the separation themselves, through {@code zeta_0 = x_0 - t_0} in
 * Eq. (1.6), which is what makes the surface vertex the origin of each surface's own frame.
 */
public final class FederSurface {

    /** Curvature at the vertex. Zero for a plane. */
    public final double c;
    /** Feder's conic parameter, one plus the conic constant. One for a sphere. */
    public final double k;
    /** Deformation coefficients, {@code a[i] = A(i+2)}, multiplying {@code u^(i+2)}. */
    public final double[] a;
    /** Odd deformation coefficients, {@code odd[i]} multiplying {@code r^(2*i+3)}. */
    public final double[] odd;
    /** Vertex separation to the next surface, Feder's {@code t}. */
    public final double t;
    /** Refractive index of the space following this surface, Feder's {@code N}. */
    public final double n;
    /** True when the surface is a sphere or plane, so Eqs. (1.22)-(1.23) apply. */
    public final boolean spherical;

    private static final double[] NO_DEFORMATION = new double[0];

    public FederSurface(double c, double k, double[] a, double t, double n) {
        this(c, k, a, NO_DEFORMATION, t, n);
    }

    public FederSurface(double c, double k, double[] a, double[] odd, double t, double n) {
        this.c = c;
        this.k = k;
        this.a = trimmed(a);
        this.odd = trimmed(odd);
        this.t = t;
        this.n = n;
        this.spherical = k == 1.0 && undeformed();
    }

    /** A spherical or plane surface. */
    public static FederSurface sphere(double c, double t, double n) {
        return new FederSurface(c, 1.0, NO_DEFORMATION, t, n);
    }

    /**
     * A surface from the modern parameters a prescription states: the conic
     * <em>constant</em>, and coefficients indexed as {@code coefs[i]} multiplying
     * {@code r^(2(i+1))} the way {@code EvenPolynomial} holds them.
     *
     * @throws IllegalArgumentException if {@code coefs[0]} is non-zero. That is an
     *         {@code r^2} deformation term, which Feder's series has no place for; see
     *         Documentation/ANALYTICAL.md.
     */
    public static FederSurface ofConicConstant(double c, double conicConstant,
                                               double[] coefs, double t, double n) {
        double[] a = NO_DEFORMATION;
        if (coefs != null && coefs.length > 0) {
            if (coefs[0] != 0.0)
                throw new IllegalArgumentException(
                        "an r^2 deformation term (coefs[0] = " + coefs[0] + ") is outside "
                        + "Feder's series, which starts at r^4");
            a = new double[coefs.length - 1];
            System.arraycopy(coefs, 1, a, 0, a.length);
        }
        return new FederSurface(c, conicConstant + 1.0, a, t, n);
    }

    /** LensTool2 RADIAL coefficients, with index 0 for A1. */
    public static FederSurface ofRadialPolynomial(double c, double k, double[] coefs,
                                                  double t, double n) {
        if ((coefs.length > 0 && coefs[0] != 0.0) || (coefs.length > 1 && coefs[1] != 0.0))
            throw new IllegalArgumentException("Feder RADIAL deformation starts at A3");
        double[] even = new double[Math.max(0, coefs.length / 2 - 1)];
        double[] odd = new double[Math.max(0, (coefs.length - 1) / 2)];
        for (int i = 0; i < even.length; i++) even[i] = coefs[2 * i + 3];
        for (int i = 0; i < odd.length; i++) odd[i] = coefs[2 * i + 2];
        return new FederSurface(c, k, even, odd, t, n);
    }

    /** Drops trailing zero coefficients so {@link #spherical} and the loops stay short. */
    private static double[] trimmed(double[] coefs) {
        if (coefs == null)
            return NO_DEFORMATION;
        int last = coefs.length;
        while (last > 0 && coefs[last - 1] == 0.0)
            last--;
        if (last == 0)
            return NO_DEFORMATION;
        double[] result = new double[last];
        System.arraycopy(coefs, 0, result, 0, last);
        return result;
    }

    /** True when the deformation series contributes nothing, so (1.12)-(1.21) are skipped. */
    public boolean undeformed() {
        return a.length == 0 && odd.length == 0;
    }

    /** {@code l = (1 - c^2*K*u)^(1/2)}, Eq. (1.2). Returns NaN where the surface ends. */
    public double l(double u) {
        return Math.sqrt(1.0 - c * c * k * u);
    }

    /**
     * The conic sag {@code f = c*u/(1 + l)}, Eq. (1.3). The paper's other form,
     * {@code (1 - l)/(c*K)}, is algebraically identical but divides by {@code c*K} and so
     * fails at a plane or a paraboloid; this one does not.
     */
    public double f(double u, double l) {
        return c * u / (1.0 + l);
    }

    /** The deformation {@code A = sum A(j)*u^j}, Eq. (1.4) and (1.19). */
    public double deformation(double u) {
        double sum = 0.0;
        double power = u * u;                   // j starts at 2
        for (double coefficient : a) {
            sum += coefficient * power;
            power *= u;
        }
        // Extension to Feder (1.4): odd powers r^3, r^5, ...
        if (odd.length > 0) {
            power = u * Math.sqrt(u);
            for (double coefficient : odd) {
                sum += coefficient * power;
                power *= u;
            }
        }
        return sum;
    }

    /**
     * The sum of the absolute values of the terms of {@link #deformation}. Rounding in
     * that sum is proportional to this rather than to the result, which can be much
     * smaller when the terms cancel.
     */
    public double deformationMagnitude(double u) {
        double sum = 0.0;
        double power = u * u;
        for (double coefficient : a) {
            sum += Math.abs(coefficient * power);
            power *= u;
        }
        if (odd.length > 0) {
            power = u * Math.sqrt(u);
            for (double coefficient : odd) {
                sum += Math.abs(coefficient * power);
                power *= u;
            }
        }
        return sum;
    }

    /** {@code A' = sum j*A(j)*u^(j-1)}, Eq. (1.14). */
    public double deformationSlope(double u) {
        double sum = 0.0;
        double power = u;                       // u^(j-1) with j = 2
        int j = 2;
        for (double coefficient : a) {
            sum += j * coefficient * power;
            power *= u;
            j++;
        }
        if (odd.length > 0) {
            power = Math.sqrt(u);
            for (int i = 0; i < odd.length; i++) {
                sum += (i + 1.5) * odd[i] * power;
                power *= u;
            }
        }
        return sum;
    }

    /**
     * Even terms of {@code A'' = sum j*(j-1)*A(j)*u^(j-2)}, Eq. (3.10). Used only by the perturbation
     * matrices, through {@code G} of Eq. (3.11).
     */
    public double deformationCurvature(double u) {
        double sum = 0.0;
        double power = 1.0;                     // u^(j-2) with j = 2
        int j = 2;
        for (double coefficient : a) {
            sum += j * (j - 1) * coefficient * power;
            power *= u;
            j++;
        }
        return sum;
    }

    /** Conic and even terms of {@code G = 4*A'' + K*c^3/l^3}, Eq. (3.11). */
    public double g(double u, double l) {
        return 4.0 * deformationCurvature(u) + k * c * c * c / (l * l * l);
    }

    /** Odd contribution to G times u, finite at the axis even for A3. */
    double oddGTimesU(double u, double r) {
        double sum = 0.0;
        double power = r;
        for (int i = 0; i < odd.length; i++) {
            double n = 2.0 * i + 3.0;
            sum += n * (n - 2.0) * odd[i] * power;
            power *= u;
        }
        return sum;
    }

    /** The sag {@code x = f + A}, Eq. (1.5). */
    public double sag(double u) {
        return f(u, l(u)) + deformation(u);
    }

    @Override
    public String toString() {
        return "FederSurface(c=" + c + ", K=" + k + ", deformation=" + a.length
                + ", odd deformation=" + odd.length + ", t=" + t + ", N=" + n + ")";
    }
}
