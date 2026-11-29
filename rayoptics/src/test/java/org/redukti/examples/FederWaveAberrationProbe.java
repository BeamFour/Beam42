package org.redukti.examples;

import org.redukti.feder.FederRays;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.feder.FederWaveAberration;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.mathlib.Vector2;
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
 * Stage 2: Feder's characteristic function H on the primary test case.
 *
 * <p>H is the optical path difference between the principal ray and an arbitrary ray on a
 * sphere of infinite radius centred where the principal ray meets the focal plane, 1957
 * Eq. (8) and 1968 Eq. (6.10). It is not our finite-sphere OPD and is not expected to equal
 * it, so this program reports H rather than comparing it. The invariants that do constrain
 * it are asserted in {@code FederWaveAberrationTest}.
 *
 * <p>Start points come from our own traced rays, as in {@code FederTraceProbe}, only so that
 * the rays sit at the pupil coordinates our analyses use.
 */
public class FederWaveAberrationProbe {

    private static final double START = 10.0;
    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";
    private static final double[] PUPILS = {0.0, 0.3, 0.5, 0.707, 0.85, 1.0};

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

        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(prescription, model));
        double pupilRadius = model.optical_spec.parax_data.fod.enp_radius;
        double parShift = FederWaveAberration.parFocalShift(system, pupilRadius);

        System.out.printf("Nikkor Z 58mm f/0.95, wvl = %.4f nm, lambda = %.6g mm%n",
                wavelength, lambda);
        System.out.printf("entrance pupil radius %.4f mm, image-space index %.4f%n",
                pupilRadius, FederWaveAberration.imageIndex(system));
        System.out.printf("Par focal plane: %+.6f mm from the model image plane%n%n",
                parShift);

        for (int atPar = 0; atPar <= 1; atPar++) {
            FederSystem at = atPar == 1 ? refocused(system, parShift) : system;
            System.out.println(atPar == 1
                    ? "H at the Par focal plane, in waves:"
                    : "H at the model image plane, in waves:");
            System.out.print("  field ");
            for (double p : PUPILS)
                System.out.printf("%12.3f", p);
            System.out.println();

            var to = new TraceOptions();
            to.check_apertures = false;
            to.apply_vignetting = false;
            to.pupil_type = PupilType.REL_PUPIL;

            for (Field field : model.optical_spec.fov.fields) {
                FederRays rays = new FederRays(PUPILS.length + 1);
                if (!launch(model, field, wavelength, to, rays)) {
                    System.out.printf("  %5.3f  could not be launched%n", field.y);
                    continue;
                }
                double[] starts = FederWaveAberration.startTerms(rays);
                List<FederTrace.Surface> records = at.trace(rays);
                double imageIndex = FederWaveAberration.imageIndex(at);
                var principal = FederWaveAberration.atImage(rays, at, records, 0, starts[0]);

                System.out.printf("  %5.3f ", field.y);
                for (int i = 1; i < rays.size; i++) {
                    if (!rays.valid[i]) {
                        System.out.printf("%12s", "failed");
                        continue;
                    }
                    double h = FederWaveAberration.h(principal,
                            FederWaveAberration.atImage(rays, at, records, i, starts[i]),
                            imageIndex);
                    System.out.printf("%12.4f", h / lambda);
                }
                System.out.println();
            }
            System.out.println();
        }
    }

    /** Lane 0 is the principal ray; lanes 1 onwards are {@link #PUPILS}. */
    private static boolean launch(OpticalModel model, Field field, double wavelength,
                                  TraceOptions to, FederRays rays) {
        if (!place(model, field, wavelength, to, 0.0, rays, 0))
            return false;
        for (int i = 0; i < PUPILS.length; i++)
            if (!place(model, field, wavelength, to, PUPILS[i], rays, i + 1))
                return false;
        return true;
    }

    private static boolean place(OpticalModel model, Field field, double wavelength,
                                 TraceOptions to, double pupil, FederRays rays, int lane) {
        var result = Trace.trace_safe(model, new Vector2(0.0, pupil), field, wavelength, to);
        if (result.pkg == null || result.pkg.ray.size() < 2)
            return false;
        var atFirst = result.pkg.ray.get(1);
        var arriving = result.pkg.ray.get(0).d;
        // RayOptics axes to Feder's: the optical axis is z there and x here, so
        // Feder x <- RayOptics z, Feder y <- RayOptics y, Feder z <- RayOptics x.
        // s is the signed distance back along the ray to the launch plane.
        double s = (-START - atFirst.p.z) / arriving.z;
        rays.set(lane, 0.0, atFirst.p.y + s * arriving.y, atFirst.p.x + s * arriving.x,
                arriving.z, arriving.y, arriving.x);
        return true;
    }

    /** The same system with its focal plane moved, for H at the Par focus. */
    private static FederSystem refocused(FederSystem system, double shift) {
        FederSurface[] surfaces = system.surfaces.clone();
        int before = surfaces.length - 2;
        FederSurface s = surfaces[before];
        surfaces[before] = new FederSurface(s.c, s.k, s.a, s.t + shift, s.n);
        return new FederSystem(surfaces);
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
