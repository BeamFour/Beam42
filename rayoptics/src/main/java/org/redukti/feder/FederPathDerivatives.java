// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import java.util.List;

/**
 * The local derivative of the optical path with respect to a construction parameter.
 *
 * <p>Implements Eq. (6.13) of D. P. Feder, "Differentiation of ray-tracing equations with
 * respect to construction parameters of rotationally symmetric optics," J. Opt. Soc. Am.
 * <b>58</b>, 1494 (1968).
 *
 * <p><b>Why no perturbed ray is needed.</b> Feder shows in §V that the contributions of the
 * ray's own displacement cancel at every intermediate surface by Snell's law, so the change
 * of optical path produced by perturbing a parameter is a purely local quantity evaluated
 * along the <em>unperturbed</em> ray. He remarks that this is Fermat's principle, proved
 * there from Snell's law. The consequence is that these derivatives cost nothing beyond the
 * trace that has already been run.
 *
 * <p><b>What they are not.</b> {@code dPi} is not the derivative of anything measurable on
 * its own. The path to the focal plane changes by Eq. (5.13),
 * {@code dSigma = N'*(Y'*dy' + Z'*dz') + dPi}, and the wave aberration by Eq. (6.12), both
 * of which need the image-plane terms that only the perturbation recursion of §IV supplies.
 *
 * <p>Every method takes records indexed by surface, as {@link FederSystem#trace} returns
 * them, and a surface index in the same numbering.
 */
public final class FederPathDerivatives {

    private FederPathDerivatives() {
    }

    /**
     * {@code dPi/dp} for whichever parameter is named, Eq. (6.13).
     *
     * <p>One parameter perturbs one surface or one space, so the sum of Eq. (5.12) reduces
     * to the single term this returns.
     */
    public static double local(FederSystem system, List<FederTrace.Surface> records,
                               FederPerturbation.Parameter p, int ray) {
        int s = p.surface();
        if (p instanceof FederPerturbation.Curvature)
            return wrtCurvature(system, records, s, ray);
        if (p instanceof FederPerturbation.Conic)
            return wrtConic(system, records, s, ray);
        if (p instanceof FederPerturbation.Deformation d)
            return wrtDeformation(system, records, s, ray, d.j());
        // Eq. (6.13) extended to the axial displacement r^n of an odd term.
        if (p instanceof FederPerturbation.OddDeformation)
            return pathFactor(system, records, s, ray)
                    * FederPerturbation.sagSensitivity(system.surfaces[s], records.get(s), ray, p);
        if (p instanceof FederPerturbation.Separation)
            return wrtSeparation(system, records, s, ray);
        return wrtIndex(records, s, ray);
    }

    /**
     * {@code W01 = N0*X0 - N1*X1}, the factor every shape derivative at a surface shares.
     *
     * <p>Indices and axial direction cosines either side of the surface. This is what makes
     * each of the shape derivatives below equal {@code W01} times the axial displacement of
     * the surface at the ray's own intersection radius — the terms of Eqs. (2.7) and (2.8).
     */
    public static double pathFactor(FederSystem system, List<FederTrace.Surface> records,
                                    int surface, int ray) {
        double before = system.surfaces[surface - 1].n * records.get(surface - 1).dirX[ray];
        double after = system.surfaces[surface].n * records.get(surface).dirX[ray];
        return before - after;
    }

    /**
     * {@code dPi/dc = W01*u/[l*(1 + l)]}, Eq. (6.13).
     *
     * @param surface the surface whose curvature is varied
     */
    public static double wrtCurvature(FederSystem system, List<FederTrace.Surface> records,
                                      int surface, int ray) {
        FederTrace.Surface at = records.get(surface);
        double l = at.l[ray];
        return pathFactor(system, records, surface, ray) * at.u[ray] / (l * (1.0 + l));
    }

    /**
     * {@code dPi/dK = W01*c*f^2/(2*l)}, Eq. (6.13), with respect to Feder's conic parameter
     * {@code K}, which is one plus the conic constant. The derivative with respect to the
     * conic constant is the same number, the two differing by an additive constant.
     */
    public static double wrtConic(FederSystem system, List<FederTrace.Surface> records,
                                  int surface, int ray) {
        FederTrace.Surface at = records.get(surface);
        double f = at.f[ray];
        return pathFactor(system, records, surface, ray)
                * system.surfaces[surface].c * f * f / (2.0 * at.l[ray]);
    }

    /**
     * {@code dPi/dA(j) = W01*u^j}, Eq. (6.13), for the deformation coefficient of order
     * {@code j} — which multiplies {@code u^j = r^(2j)} and so starts at {@code j = 2}.
     */
    public static double wrtDeformation(FederSystem system, List<FederTrace.Surface> records,
                                        int surface, int ray, int j) {
        if (j < 2)
            throw new IllegalArgumentException(
                    "Feder's deformation series starts at j = 2; j = " + j + " has no term");
        return pathFactor(system, records, surface, ray)
                * Math.pow(records.get(surface).u[ray], j);
    }

    /**
     * {@code dPi/dt = N*X}, Eq. (6.13), for the separation following {@code surface} —
     * so the index and axial direction cosine are those leaving it.
     *
     * <p>A separation is not a local surface displacement: changing it moves every surface
     * downstream. The path derivative is still local, but the recursion's treatment of it
     * differs, which is why Eq. (4.13) needs only a single matrix product where a curvature
     * needs three.
     */
    public static double wrtSeparation(FederSystem system, List<FederTrace.Surface> records,
                                       int surface, int ray) {
        return system.surfaces[surface].n * records.get(surface).dirX[ray];
    }

    /**
     * {@code dPi/dN = L}, Eq. (6.13), for the index of the space following {@code surface}:
     * the geometric length the ray travels in it.
     */
    public static double wrtIndex(List<FederTrace.Surface> records, int surface, int ray) {
        if (surface == 0)
            throw new IllegalArgumentException("the index of the launch space is not "
                    + "covered by Eq. (6.13): the path from the incoming wavefront is "
                    + "weighted by it too, so the derivative carries a p0' term this "
                    + "expression omits");
        return records.get(surface + 1).length[ray];
    }
}
