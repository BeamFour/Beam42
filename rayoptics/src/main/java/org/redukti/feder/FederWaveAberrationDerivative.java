// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.redukti.mathlib.Vector3;

import java.util.List;

/**
 * The derivative of the characteristic function with respect to a construction parameter.
 *
 * <p>Implements Eq. (6.12) of D. P. Feder, "Differentiation of ray-tracing equations with
 * respect to construction parameters of rotationally symmetric optics," J. Opt. Soc. Am.
 * <b>58</b>, 1494 (1968):
 *
 * <pre>
 *     dH/dp = dPi_P/dp - dPi/dp
 *             + N'*[(y' - y_P')*dY'/dp + z'*dZ'/dp + (Y_P' - Y')*dy_P'/dp]
 * </pre>
 *
 * <p>This is the assembly the whole exercise was for. The two {@code dPi} terms are local,
 * from Eq. (6.13), and cost nothing beyond the trace; the three image-plane terms come from
 * the perturbation recursion of §IV. Nothing is retraced.
 *
 * <p><b>At a fixed focal plane.</b> Eq. (6.12) assumes the focal plane stays where it is.
 * A parameter that moves it — the separation preceding it, which is the back focus — is
 * still handled correctly, because the recursion carries that motion; what the equation
 * does not include is an <em>additional</em> chosen refocus, which is 1957 Eq. (53).
 *
 * <p><b>With the principal ray fixed.</b> The derivation holds every ray's launch fixed, the
 * principal ray included. If a caller re-aims the principal ray through the stop after each
 * parameter change, that re-aiming is a further dependence Eq. (6.12) does not describe.
 * See Documentation/ANALYTICAL.md.
 *
 * <p>The principal ray is assumed to lie in the meridian, {@code z_P' = 0}, which is why
 * only {@code y} carries its offset and why no {@code dz_P'/dp} term appears.
 *
 * <p><b>The end media are not parameters here.</b> {@code N'} stands in Eq. (6.10) as a
 * constant, so Eq. (6.12) has no term for varying it; the image-space index is therefore
 * rejected rather than answered short by
 * {@code (dN'/dp)*[(y' - y_P')*Y' + z'*Z']}. The launch-space index is rejected for the
 * matching reason one equation earlier, in {@link FederPathDerivatives#wrtIndex}: the path
 * from the incoming wavefront is weighted by it. Both ends of the system are where the
 * formulation holds something fixed, and neither is a variable in this project — glasses
 * are chosen from catalogs, and the media outside the lens are air.
 */
public final class FederWaveAberrationDerivative {

    private FederWaveAberrationDerivative() {
    }

    /**
     * Computes the RayOptics reference-sphere radius derivative in the image-gap frame.
     * Beam42 extension for use with the differentiated finite-sphere correction.
     * B and u are the chief-ray intercept and outgoing unit direction after the last
     * optical surface. I is the image centre, including defocus. All derivatives are
     * with respect to the same parameter. The paraxial inputs are used when
     * {@code abs(u.y) < 1e-14}, matching RayOptics' exit-pupil construction.
     */
    public static double referenceSphereRadiusDerivative(Vector3 b, Vector3 u, Vector3 image,
                                                          Vector3 db, Vector3 du, Vector3 dImage,
                                                          double paraxialDistance,
                                                          double dParaxialDistance) {
        boolean paraxial = Math.abs(u.y) < 1e-14;
        double s = paraxial ? paraxialDistance : -b.y / u.y;
        double ds = paraxial ? dParaxialDistance : -(db.y + s * du.y) / u.y;
        Vector3 radiusVector = image.minus(b.plus(u.times(s)));
        double radius = radiusVector.length();
        if (!(radius > 0.0) || !Double.isFinite(radius))
            throw new IllegalArgumentException("reference sphere radius must be positive and finite");
        Vector3 dRadiusVector = dImage.minus(db.plus(u.times(ds)).plus(du.times(s)));
        return radiusVector.times(1.0 / radius).dot(dRadiusVector);
    }

    /**
     * Finite-sphere OPD derivative at fixed launches and image-space index.
     * Beam42 extension to 1968 Eq. (6.12), obtained by differentiating the
     * finite-radius correction from 1957 Eq. (4).
     * The reference sphere is centred at the meridional chief-ray intercept.
     * Supply its radius derivative for the same parameter, or zero for a fixed radius.
     */
    public static double finiteSphereOpdDerivative(
            FederSystem system, List<FederTrace.Surface> records,
            FederCumulative principal, int principalRay, FederCumulative arbitrary, int ray,
            FederPerturbation.Parameter p, double radius, double dRadiusDp) {
        int last = system.surfaces.length - 1;
        requireNotImageIndex(p, last);
        FederTrace.Surface image = records.get(last);
        double n = FederWaveAberration.imageIndex(system);
        double[] dPrincipal = principal.derivative(p);
        double[] dRay = arbitrary.derivative(p);
        double y = image.y[ray] - image.y[principalRay];
        double z = image.z[ray] - image.z[principalRay];
        double dy = dRay[0] - dPrincipal[0];
        double dz = dRay[1] - dPrincipal[1];
        double along = y * image.dirY[ray] + z * image.dirZ[ray];
        double dAlong = dy * image.dirY[ray] + dz * image.dirZ[ray]
                + y * dRay[2] + z * dRay[3];
        double q = y * y + z * z - along * along;
        double halfDq = y * dy + z * dz - along * dAlong;
        double root = FederWaveAberration.sphereRoot(radius, q);
        if (root == 0.0)
            throw new IllegalArgumentException("reference sphere derivative is singular at tangency");
        double correction = q / (radius + root);
        return dh(system, records, principalRay, ray, p, dPrincipal, dRay)
                - n * ((halfDq - correction * dRadiusDp) / root);
    }

    /**
     * {@code dH/dp} for one ray of a traced block against the principal ray of the same
     * block.
     *
     * @param records      the block's records, indexed by surface
     * @param principal    the cumulative matrices for the principal ray's lane
     * @param principalRay that lane
     * @param arbitrary    the cumulative matrices for the lane being measured
     * @param ray          that lane
     */
    public static double dh(FederSystem system, List<FederTrace.Surface> records,
                            FederCumulative principal, int principalRay,
                            FederCumulative arbitrary, int ray,
                            FederPerturbation.Parameter p) {
        int last = system.surfaces.length - 1;
        requireNotImageIndex(p, last);
        return dh(system, records, principalRay, ray, p,
                principal.derivative(p), arbitrary.derivative(p));
    }

    private static double dh(FederSystem system, List<FederTrace.Surface> records,
                             int principalRay, int ray, FederPerturbation.Parameter p,
                             double[] dPrincipal, double[] dRay) {
        int last = system.surfaces.length - 1;
        FederTrace.Surface image = records.get(last);
        double n = system.surfaces[last - 1].n;

        double yPrincipal = image.y[principalRay];
        double principalDirY = image.dirY[principalRay];
        double y = image.y[ray];
        double z = image.z[ray];
        double rayDirY = image.dirY[ray];

        double localPrincipal = FederPathDerivatives.local(system, records, p, principalRay);
        double local = FederPathDerivatives.local(system, records, p, ray);

        return localPrincipal - local
                + n * ((y - yPrincipal) * dRay[2]
                       + z * dRay[3]
                       + (principalDirY - rayDirY) * dPrincipal[0]);
    }

    private static void requireNotImageIndex(FederPerturbation.Parameter p, int last) {
        if (p instanceof FederPerturbation.Index && p.surface() == last - 1)
            throw new IllegalArgumentException("the image-space index is not covered by "
                    + "Eq. (6.12): N' appears explicitly in Eq. (6.10) and is treated as a "
                    + "constant, so dH/dp would be short by "
                    + "(dN'/dp)*[(y' - y_P')*Y' + z'*Z']");
    }

    /**
     * The three parts of Eq. (6.12) separately, for inspection: the difference of local
     * path terms, the image-ray direction terms, and the principal-ray displacement term.
     *
     * <p>Their relative sizes are worth seeing. Feder remarks that the direction term is
     * usually the smallest of them yet is "apt to be larger than dH itself", so an error
     * in it matters more than its magnitude suggests.
     */
    public static double[] parts(FederSystem system, List<FederTrace.Surface> records,
                                 FederCumulative principal, int principalRay,
                                 FederCumulative arbitrary, int ray,
                                 FederPerturbation.Parameter p) {
        int last = system.surfaces.length - 1;
        requireNotImageIndex(p, last);
        FederTrace.Surface image = records.get(last);
        double n = system.surfaces[last - 1].n;
        double[] dPrincipal = principal.derivative(p);
        double[] dRay = arbitrary.derivative(p);

        return new double[]{
                FederPathDerivatives.local(system, records, p, principalRay)
                        - FederPathDerivatives.local(system, records, p, ray),
                n * ((image.y[ray] - image.y[principalRay]) * dRay[2]
                        + image.z[ray] * dRay[3]),
                n * (image.dirY[principalRay] - image.dirY[ray]) * dPrincipal[0]};
    }
}
