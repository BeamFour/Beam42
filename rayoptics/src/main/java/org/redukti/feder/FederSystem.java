// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.redukti.rayoptics.elem.profiles.EvenPolynomial;
import org.redukti.rayoptics.elem.profiles.Spherical;
import org.redukti.rayoptics.elem.profiles.SurfaceProfile;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.seq.PathSeg;

import java.util.ArrayList;
import java.util.List;

/**
 * A sequence of {@link FederSurface}s and the trace over them.
 *
 * <p>Surfaces are numbered as Feder numbers them: index 0 is where a ray starts, which is a
 * locating plane rather than a refracting surface — the entrance pupil, in the arrangement
 * the 1957 paper uses, carried as an ordinary surface with {@code c = 0} and
 * {@code nu = 1}. Surfaces 1 to F refract. The last surface is the image plane.
 *
 * <p>Axes are Feder's, with the optical axis along <b>x</b>. The conversion from a
 * ray-optics model, where the axis is z, happens in {@link #fromModel} and nowhere else.
 */
public final class FederSystem {

    /** Surfaces in order, index 0 being the starting locating plane. */
    public final FederSurface[] surfaces;

    public FederSystem(FederSurface[] surfaces) {
        if (surfaces == null || surfaces.length < 2)
            throw new IllegalArgumentException("a system needs a start and at least one surface");
        this.surfaces = surfaces;
    }

    /** Refracting and locating surfaces after the start, excluding it. */
    public int surfaceCount() {
        return surfaces.length - 1;
    }

    /**
     * Traces a block of rays through every surface after the start.
     *
     * <p>On entry the rays hold their position relative to surface 0's vertex and their
     * direction leaving it. On return they hold both at the last surface.
     *
     * <p>The returned list is indexed <b>by surface</b>: {@code records.get(i)} belongs to
     * surface {@code i}, and {@code records.get(0)} holds the launch state, with no
     * refraction quantities. Keeping the indexing uniform matters because the derivative
     * recursion is written per surface and an off-by-one there would be invisible in any
     * result.
     */
    public List<FederTrace.Surface> trace(FederRays rays) {
        List<FederTrace.Surface> records = new ArrayList<>(surfaces.length);
        FederTrace.Surface launch = new FederTrace.Surface(rays.size);
        FederTrace.recordState(rays, launch);
        records.add(launch);
        for (int i = 1; i < surfaces.length; i++) {
            FederTrace.Surface record = new FederTrace.Surface(rays.size);
            FederTrace.advance(rays, surfaces[i - 1], surfaces[i], record);
            records.add(record);
        }
        return records;
    }

    /**
     * Builds a system from a ray-optics model at one wavelength.
     *
     * <p>The indices come from the model's own path, so the glass catalogs and their
     * dispersion are reused rather than reimplemented; the separations come from its gaps.
     * The surface shapes come from the profiles: {@code Spherical} and
     * {@code EvenPolynomial} only, which is what our prescriptions use and what Feder's
     * equations cover.
     *
     * <p>Surface 0 of the result is a plane at {@code start} units before the model's first
     * surface, standing in for the locating plane a ray is specified on. Its index is the
     * model's object-space index.
     *
     * @param coefficients deformation coefficients per model surface, indexed as
     *        {@code EvenPolynomial} holds them — {@code coefs[i]} against
     *        {@code r^(2(i+1))}. Needed because that array is not reachable from outside
     *        its own package; pass null for a wholly spherical system.
     * @throws IllegalArgumentException for a profile Feder's equations do not cover, or for
     *         an {@code r^2} deformation term
     */
    public static FederSystem fromModel(OpticalModel model, double wavelength, double start,
                                        double[][] coefficients) {
        List<PathSeg> path = model.seq_model.path(wavelength, null, null, 1);
        int last = path.size() - 1;              // the image surface

        List<FederSurface> result = new ArrayList<>(last + 1);
        // Surface 0: the locating plane the ray starts on. Its own index is the object
        // space index, and its separation is the distance forward to model surface 1.
        result.add(FederSurface.sphere(0.0, start, path.get(0).Indx));

        for (int i = 1; i <= last; i++) {
            SurfaceProfile profile = path.get(i).ifc.profile;
            double thickness = i < last ? model.seq_model.gaps.get(i).thi : 0.0;
            Double index = path.get(i).Indx;
            double n = index != null ? index : 1.0;

            double[] coefs = coefficients != null && i < coefficients.length
                    ? coefficients[i] : null;
            result.add(surfaceOf(profile, coefs, thickness, n, i));
        }
        return new FederSystem(result.toArray(new FederSurface[0]));
    }

    private static FederSurface surfaceOf(SurfaceProfile profile, double[] coefs,
                                          double thickness, double n, int which) {
        if (profile instanceof EvenPolynomial polynomial)
            return FederSurface.ofConicConstant(polynomial.cv, polynomial.cc, coefs,
                    thickness, n);
        // Spherical covers the plane surfaces a stop and an image plane use.
        if (profile instanceof Spherical)
            return FederSurface.sphere(profile.cv, thickness, n);
        throw new IllegalArgumentException("surface " + which + " has profile "
                + (profile == null ? "null" : profile.getClass().getSimpleName())
                + ", which is outside Feder's conic plus even deformation surface");
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("FederSystem(").append(surfaceCount())
                .append(" surfaces after the start)\n");
        for (int i = 0; i < surfaces.length; i++)
            sb.append("  ").append(i).append(": ").append(surfaces[i]).append('\n');
        return sb.toString();
    }
}
