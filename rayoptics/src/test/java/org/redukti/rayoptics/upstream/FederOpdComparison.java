// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.rayoptics.upstream;

import org.redukti.feder.FederRays;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederWaveAberration;
import org.redukti.feder.optim.RayLaunch;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.RefSphereCR;
import org.redukti.rayoptics.raytr.Trace;
import org.redukti.rayoptics.raytr.TraceFanPoints;

/** Recomputes RayOptics fan OPDs with Feder for comparison with upstream fixtures. */
public final class FederOpdComparison {
    private static final double LAUNCH_DISTANCE = 10.0;

    private FederOpdComparison() {
    }

    /** Recover the reference band's geometry even if a multiband trace left another band on the field. */
    public static RefSphereCR referenceGeometry(OpticalModel model, int fieldIndex) {
        var field = model.optical_spec.fov.fields[fieldIndex];
        return Trace.setup_pupil_coords(model, field, model.seq_model.central_wavelength(),
                model.optical_spec.defocus().get_focus(), null, null);
    }

    /** Returns OPD in waves, aligned with the supplied reference-wavelength fan. */
    public static double[] evaluate(OpticalModel model, TraceFanPoints fan, RefSphereCR geometry,
                                    double[][] coefficients) {
        double wavelength = model.seq_model.central_wavelength();
        var chief = geometry.chief_ray_pkg.chief_ray;
        if (fan.wvl != wavelength || chief.wvl != wavelength)
            throw new IllegalArgumentException("comparison requires reference-wavelength fan and geometry");
        var image = geometry.ref_sphere.image_pt;
        if (model.optical_spec.defocus().get_focus() != 0.0 || image.z != 0.0)
            throw new IllegalArgumentException("comparison requires zero defocus");
        var launch = RayLaunch.fromRayOptics(chief, LAUNCH_DISTANCE);
        if (Math.abs(launch.z()) > 1e-12 || Math.abs(launch.dirZ()) > 1e-12 || Math.abs(image.x) > 1e-12)
            throw new IllegalArgumentException("comparison requires a field in Feder's y meridian");

        double lambda = model.nm_to_sys_units(wavelength);
        double radius = geometry.ref_sphere.ref_sphere_radius;
        var system = FederSystem.fromModel(model, wavelength, LAUNCH_DISTANCE, coefficients);

        // Lane 0 is the chief ray, which is what H measures every other ray against.
        int count = fan.fan.size();
        FederRays rays = new FederRays(count + 1);
        place(rays, 0, launch);
        for (int i = 0; i < count; i++) {
            var pkg = fan.fan.get(i).ray_pkg;
            if (pkg == null)
                throw new IllegalStateException("fan point " + i + " has no ray to launch");
            place(rays, i + 1, RayLaunch.fromRayOptics(pkg, LAUNCH_DISTANCE));
        }

        double objectDistance = RayLaunch.objectDistance(model, chief, LAUNCH_DISTANCE);
        double[] starts = FederWaveAberration.startTerms(rays, 0, objectDistance);
        var records = system.trace(rays);
        double imageIndex = FederWaveAberration.imageIndex(system);
        var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);

        double[] result = new double[count];
        for (int i = 0; i < count; i++) {
            if (!rays.valid[i + 1])
                throw new IllegalStateException("Feder's trace lost fan point " + i
                        + ", which ray-optics traced");
            var atImage = FederWaveAberration.atImage(rays, system, records, i + 1,
                    starts[i + 1]);
            result[i] = FederWaveAberration.finiteSphereOpd(principal, atImage,
                    imageIndex, radius) / lambda;
        }
        return result;
    }

    private static void place(FederRays rays, int lane, RayLaunch launch) {
        rays.set(lane, 0.0, launch.y(), launch.z(), launch.dirX(), launch.dirY(), launch.dirZ());
    }
}
