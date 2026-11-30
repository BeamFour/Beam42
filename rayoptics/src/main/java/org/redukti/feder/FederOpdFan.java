// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import org.redukti.feder.optim.RayLaunch;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.TraceFanPoints;

import java.util.List;

/**
 * Feder's optical path difference over a ray-optics OPD fan.
 *
 * <p>Takes the fan a {@code WavefrontAberrationAnalysis.eval_opd_fan} call produced and
 * recomputes the same quantity through Feder's trace and characteristic function, corrected
 * to the finite reference sphere. The launches and the reference sphere are the ones
 * ray-optics already aimed and built, so what the two answer differ by is the wave
 * aberration calculation alone and not the aiming.
 *
 * <p>This exists for the generated upstream regression tests: their OPD values were
 * captured from upstream ray-optics, so comparing Feder against them measures it against
 * an independent reference. It is equally usable for plotting Feder's OPD fans.
 *
 * <p>Agreement with {@code eval_opd_fan} is at rounding, a few times {@code 1e-9} waves,
 * measured over three lenses in Documentation/ANALYTICAL_RESULTS.md. The one thing needed
 * to reach that is the finite-object launch term of 1957 Appendix I, Eq. (1.32), applied by
 * {@link FederWaveAberration#startTerms(FederRays, int, double)}: a model standing an
 * infinite conjugate off as {@code 1e10} mm has a curved incoming wavefront, worth up to
 * {@code 7.8e-5} waves, where Eqs. (45) to (47) assume a plane.
 */
public final class FederOpdFan {

    /**
     * Where Feder's starting plane sits before the first surface, in model units.
     *
     * <p>Only the plane's own position; nothing depends on the value beyond it being clear
     * of the first surface, since the start term measures each ray from the incoming
     * wavefront rather than from the plane.
     */
    public static final double LAUNCH_DISTANCE = 10.0;

    private FederOpdFan() {
    }

    /**
     * Feder's finite-sphere OPD in waves, one per point of {@code fan}, aligned with its
     * {@code fan_y}.
     *
     * <p><b>Call this immediately after the {@code eval_opd_fan} that produced
     * {@code fan}.</b> The chief ray and reference sphere it used are left on the field,
     * and this reads them from there; anything that re-aims the field in between would
     * silently compare against a different sphere.
     *
     * @param fieldIndex   the field {@code fan} was traced for
     * @param coefficients deformation coefficients per model surface, as
     *                     {@link FederSystem#fromModel} indexes and requires them
     * @throws IllegalStateException    if the field holds no chief ray or reference sphere,
     *                                  or a ray cannot be launched or traced
     * @throws IllegalArgumentException if {@code fan} is not at the model's central
     *                                  wavelength. {@code trace_fan} centres every
     *                                  wavelength's sphere on the central one's image
     *                                  point, which is not the chief ray's own intercept
     *                                  at any other wavelength, so the correction here
     *                                  would be centred wrongly
     */
    public static double[] opd(OpticalModel model, int fieldIndex, TraceFanPoints fan,
                               double[][] coefficients) {
        double wavelength = model.seq_model.central_wavelength();
        if (fan.wvl != wavelength)
            throw new IllegalArgumentException("the fan is at " + fan.wvl + " nm but the "
                    + "central wavelength is " + wavelength + " nm; the reference sphere "
                    + "of a non-central wavelength is not centred on its own chief ray");
        var field = model.optical_spec.fov.fields[fieldIndex];
        if (field.chief_ray == null || field.ref_sphere == null)
            throw new IllegalStateException("field " + fieldIndex + " holds no chief ray "
                    + "or reference sphere; call this straight after eval_opd_fan");

        double lambda = model.nm_to_sys_units(wavelength);
        double radius = field.ref_sphere.ref_sphere_radius;
        var system = FederSystem.fromModel(model, wavelength, LAUNCH_DISTANCE, coefficients);

        // Lane 0 is the chief ray, which is what H measures every other ray against.
        int count = fan.fan.size();
        FederRays rays = new FederRays(count + 1);
        RayLaunch.fromRayOptics(field.chief_ray.chief_ray, LAUNCH_DISTANCE).place(rays, 0);
        for (int i = 0; i < count; i++) {
            var pkg = fan.fan.get(i).ray_pkg;
            if (pkg == null)
                throw new IllegalStateException("fan point " + i + " has no ray to launch");
            RayLaunch.fromRayOptics(pkg, LAUNCH_DISTANCE).place(rays, i + 1);
        }

        double objectDistance = model.seq_model.gaps.get(0).thi - LAUNCH_DISTANCE;
        double[] starts = FederWaveAberration.startTerms(rays, 0, objectDistance);
        List<FederTrace.Surface> records = system.trace(rays);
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
}
