package org.redukti.examples;

import org.redukti.feder.FederRays;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.feder.FederWaveAberration;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.mathlib.Vector2;
import org.redukti.rayoptics.analysis.WavefrontAberrationAnalysis;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.PupilType;
import org.redukti.rayoptics.raytr.Trace;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.specs.Field;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.VigType;

import java.util.List;

/**
 * Feder's {@code H} against our own OPD, across the pupil, both in waves.
 *
 * <p>They are different quantities and are not expected to be equal: {@code H} is measured
 * on a sphere of infinite radius centred where the principal ray meets the focal plane,
 * while ours uses the finite reference sphere of Documentation/OPD.md. What this program is
 * for is seeing <em>how</em> they differ — whether the shapes agree and the two are related
 * by something simple, which bears directly on whether a goal expressed in one could be
 * differentiated through the other.
 */
public class FederOpdComparisonProbe {

    private static final double START = 10.0;
    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";
    private static final double[] PUPILS =
            {-1.0, -0.85, -0.707, -0.5, -0.25, 0.0, 0.25, 0.5, 0.707, 0.85, 1.0};

    private static String lens() {
        java.nio.file.Path root = java.nio.file.Path.of(System.getProperty(
                        "maven.multiModuleProjectDirectory", System.getProperty("user.dir")))
                .toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(root.resolve("Examples")))
            root = root.resolve("..").normalize();
        return root.resolve(LENS).toAbsolutePath().toString();
    }

    public static void main(String[] args) throws Exception {
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(lens());
        Prescription prescription = Prescription.build_prescription(specs, true);
        double[] fields = {0.0, 0.707, 1.0};
        OpticalModel model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, fields, false, VigType.SetPupil, true, 0);
        double wavelength = model.seq_model.central_wavelength();
        double lambda = model.nm_to_sys_units(wavelength);
        double focus = model.optical_spec.defocus().get_focus();

        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(prescription, model));

        System.out.printf("Nikkor Z 58mm f/0.95, %.4f nm, waves of %.6g mm%n",
                wavelength, lambda);
        System.out.println("H is on an infinite reference sphere, ours on a finite one.\n");

        var to = new TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;

        for (int fi = 0; fi < model.optical_spec.fov.fields.length; fi++) {
            Field field = model.optical_spec.fov.fields[fi];
            var coords = Trace.setup_pupil_coords(model, field, wavelength, focus,
                    null, null);
            field.chief_ray = coords.chief_ray_pkg;
            field.ref_sphere = coords.ref_sphere;

            double sphereRadius = field.ref_sphere.ref_sphere_radius;
            System.out.printf("field %.3f, reference sphere R = %.4f mm%n",
                    field.y, sphereRadius);
            System.out.println("   pupil        H (waves)     ours (waves)    "
                    + "H - ours      N'h^2/2R    ratio      h (mm)");

            // Lane 0 is the chief ray, as H requires.
            FederRays rays = new FederRays(PUPILS.length + 1);
            Double[] ourOpd = new Double[PUPILS.length];
            if (!place(model, field, wavelength, to, 0.0, rays, 0))
                continue;
            for (int i = 0; i < PUPILS.length; i++) {
                place(model, field, wavelength, to, PUPILS[i], rays, i + 1);
                var result = Trace.trace_safe(model, new Vector2(0.0, PUPILS[i]), field,
                        wavelength, to);
                ourOpd[i] = result.pkg == null ? null
                        : WavefrontAberrationAnalysis.opd(model, new Vector2(0.0, PUPILS[i]),
                        1, result.pkg, field, wavelength, focus);
            }

            double[] starts = FederWaveAberration.startTerms(rays);
            List<FederTrace.Surface> records = system.trace(rays);
            var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);
            double n = FederWaveAberration.imageIndex(system);

            for (int i = 0; i < PUPILS.length; i++) {
                if (!rays.valid[i + 1]) {
                    System.out.printf("  %6.3f   Feder ray failed%n", PUPILS[i]);
                    continue;
                }
                double h = FederWaveAberration.h(principal,
                        FederWaveAberration.atImage(rays, system, records, i + 1,
                                starts[i + 1]), n) / lambda;
                if (ourOpd[i] == null) {
                    System.out.printf("  %6.3f   %12.5f   our OPD unavailable%n",
                            PUPILS[i], h);
                    continue;
                }
                double ours = ourOpd[i];
                // The finite sphere of radius R crosses the ray sqrt(R^2 - d^2) from the
                // foot of the perpendicular rather than R, where d is the ray's closest
                // approach to the image point. So the two measures should differ by
                // N'*d^2/(2R), to leading order, and by nothing else.
                var image = records.get(system.surfaces.length - 1);
                double dy = image.y[i + 1] - image.y[0];
                double dz = image.z[i + 1] - image.z[0];
                double along = dy * image.dy[i + 1] + dz * image.dz[i + 1];
                double miss = Math.sqrt(Math.max(0.0, dy * dy + dz * dz - along * along));
                double predicted = n * miss * miss / (2.0 * sphereRadius) / lambda;
                double observed = h - ours;
                System.out.printf("  %6.3f   %12.5f   %12.5f   %12.5f   %10.5f   %8s   %8.4f%n",
                        PUPILS[i], h, ours, observed, predicted,
                        Math.abs(predicted) > 1.0e-4
                                ? String.format("%.4f", observed / predicted) : "-",
                        miss);
            }
            System.out.println();
        }
    }

    private static boolean place(OpticalModel model, Field field, double wavelength,
                                 TraceOptions to, double pupil, FederRays rays, int lane) {
        var result = Trace.trace_safe(model, new Vector2(0.0, pupil), field, wavelength, to);
        if (result.pkg == null || result.pkg.ray.size() < 2)
            return false;
        var atFirst = result.pkg.ray.get(1);
        var arriving = result.pkg.ray.get(0).d;
        double s = (-START - atFirst.p.z) / arriving.z;
        rays.set(lane, 0.0, atFirst.p.y + s * arriving.y, atFirst.p.x + s * arriving.x,
                arriving.z, arriving.y, arriving.x);
        return true;
    }

    private static double[][] coefficients(Prescription prescription, OpticalModel model) {
        double[][] result = new double[model.seq_model.get_num_surfaces()][];
        for (int j = 0; j < prescription._surface_list.size(); j++) {
            var surface = prescription._surface_list.get(j);
            if (surface.is_aspheric() && j + 1 < result.length)
                result[j + 1] = surface.get_aspheric_coeffs();
        }
        return result;
    }
}
