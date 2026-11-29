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
import org.redukti.rayoptics.raytr.RayPkg;
import org.redukti.rayoptics.raytr.Trace;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.raytr.TraceRingsDef;
import org.redukti.rayoptics.specs.Field;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.VigType;

import java.util.Arrays;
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
 *
 * <p>Optional arguments are the prescription path, whether to check apertures,
 * and a normalized field for a 3-ring, 4-spoke Gaussian quadrature comparison.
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
        String prescriptionPath = args.length == 0 ? lens() : args[0];
        boolean checkApertures = args.length > 1 && Boolean.parseBoolean(args[1]);
        specs.parse_file(prescriptionPath);
        Prescription prescription = Prescription.build_prescription(specs, true);
        boolean quadrature = args.length > 2;
        double targetField = quadrature ? Double.parseDouble(args[2]) : 0.0;
        double[] fields = quadrature ? new double[]{0.0, targetField, 1.0}
                : new double[]{0.0, 0.5, 0.707, 0.85, 1.0};
        var pupils = quadrature
                ? Trace.generate_gaussian_quadrature(new TraceRingsDef(), 3, 4).stream()
                        .map(point -> point.pupil()).toList()
                : Arrays.stream(PUPILS).mapToObj(y -> new Vector2(0.0, y)).toList();
        OpticalModel model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, fields, false, VigType.SetPupil, true, 0);
        double wavelength = model.seq_model.central_wavelength();
        double lambda = model.nm_to_sys_units(wavelength);
        double focus = 0.0; // Both calculations use the traced image plane.

        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(prescription, model));

        System.out.printf("%s, %.4f nm, waves of %.6g mm, aperture checks %s%n",
                prescriptionPath, wavelength, lambda, checkApertures ? "on" : "off");
        System.out.println("H is on an infinite reference sphere, ours on a finite one.\n");

        var to = new TraceOptions();
        to.check_apertures = checkApertures;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;

        for (int fi = 0; fi < model.optical_spec.fov.fields.length; fi++) {
            Field field = model.optical_spec.fov.fields[fi];
            if (quadrature && field.y != targetField)
                continue;
            var coords = Trace.setup_pupil_coords(model, field, wavelength, focus,
                    null, null);
            field.chief_ray = coords.chief_ray_pkg;
            field.ref_sphere = coords.ref_sphere;

            double sphereRadius = field.ref_sphere.ref_sphere_radius;
            System.out.printf("field %.3f, reference sphere R = %.4f mm%n",
                    field.y, sphereRadius);
            System.out.println("    pupil x,y           H (waves)     ours (waves)    "
                    + "H - ours      correction    residual     h (mm)");

            // Lane 0 is the chief ray, as H requires.
            FederRays rays = new FederRays(pupils.size() + 1);
            Double[] ourOpd = new Double[pupils.size()];
            boolean[] launched = new boolean[pupils.size()];
            if (!place(coords.chief_ray_pkg.chief_ray, rays, 0))
                continue;
            for (int i = 0; i < pupils.size(); i++) {
                Vector2 pupil = pupils.get(i);
                var result = Trace.trace_safe(model, pupil, field, wavelength, to);
                launched[i] = place(result.pkg, rays, i + 1);
                if (!launched[i]) {
                    rays.invalidate(i + 1);
                    continue;
                }
                ourOpd[i] = WavefrontAberrationAnalysis.opd(model, pupil,
                        1, result.pkg, field, wavelength, focus);
            }

            double[] starts = FederWaveAberration.startTerms(rays);
            List<FederTrace.Surface> records = system.trace(rays);
            var principal = FederWaveAberration.atImage(rays, system, records, 0, starts[0]);
            double n = FederWaveAberration.imageIndex(system);

            for (int i = 0; i < pupils.size(); i++) {
                Vector2 pupil = pupils.get(i);
                String label = String.format("(%+.6f,%+.6f)", pupil.x, pupil.y);
                if (!launched[i]) {
                    System.out.printf("  %s   RayOptics launch unavailable%n", label);
                    continue;
                }
                if (!rays.valid[i + 1]) {
                    System.out.printf("  %s   Feder ray failed%n", label);
                    continue;
                }
                var atImage = FederWaveAberration.atImage(rays, system, records, i + 1,
                        starts[i + 1]);
                double h = FederWaveAberration.h(principal, atImage, n) / lambda;
                if (ourOpd[i] == null) {
                    System.out.printf("  %s   %12.5f   our OPD unavailable%n", label, h);
                    continue;
                }
                double ours = ourOpd[i];
                var image = records.get(system.surfaces.length - 1);
                double dy = image.y[i + 1] - image.y[0];
                double dz = image.z[i + 1] - image.z[0];
                double along = dy * image.dirY[i + 1] + dz * image.dirZ[i + 1];
                double miss = Math.sqrt(Math.max(0.0, dy * dy + dz * dz - along * along));
                double predicted = FederWaveAberration.finiteSphereCorrection(
                        principal, atImage, n, sphereRadius) / lambda;
                double observed = h - ours;
                System.out.printf("  %s   %12.5f   %12.5f   %12.5f   %12.5f   %+10.3e   %8.4f%n",
                        label, h, ours, observed, predicted,
                        observed - predicted,
                        miss);
            }
            System.out.println();
        }
    }

    private static boolean place(RayPkg ray, FederRays rays, int lane) {
        if (ray == null || ray.ray.size() < 2)
            return false;
        var atFirst = ray.ray.get(1);
        var arriving = ray.ray.get(0).d;
        // RayOptics axes to Feder's: the optical axis is z there and x here, so
        // Feder x <- RayOptics z, Feder y <- RayOptics y, Feder z <- RayOptics x.
        // s is the signed distance back along the ray to the launch plane.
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
