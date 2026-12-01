package org.redukti.examples;

import org.redukti.feder.FederPathDerivatives;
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
import java.util.function.DoubleFunction;

/**
 * Stage 3: the local path derivatives of 1968 Eq. (6.13), inside Feder's own trace.
 *
 * <p>Each analytic derivative is compared against a finite difference of the same trace.
 * The quantity differenced is not the path but the path less its image-plane term, since
 * Eq. (5.13) gives {@code dSigma = N'*(Y'*dy' + Z'*dz') + dPi} and only {@code dPi} is what
 * (6.13) predicts. The launch is held fixed across the perturbation, so the ray is
 * unperturbed at the start plane as the derivation assumes.
 *
 * <p>Correctness shows in the <em>scaling</em> of the discrepancy, not its size at one step:
 * a correct derivative differs from the central difference by rounding, which grows as the
 * step shrinks, while an incorrect one differs by a step-independent amount. Run with an
 * optional path step in mm, default 1e-7.
 */
public class FederDerivativeProbe {

    private static final double START = 10.0;
    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";

    private static double pathStep = 1.0e-7;

    private static String lens() {
        java.nio.file.Path root = java.nio.file.Path.of(System.getProperty(
                        "maven.multiModuleProjectDirectory", System.getProperty("user.dir")))
                .toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(root.resolve("Examples")))
            root = root.resolve("..").normalize();
        return root.resolve(LENS).toAbsolutePath().toString();
    }

    /** The launch state of one ray, kept so a perturbed trace starts identically. */
    private record Launch(double x, double y, double z, double dirX, double dirY, double dirZ) {
        FederRays rays() {
            return FederRays.of(x, y, z, dirX, dirY, dirZ);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0)
            pathStep = Double.parseDouble(args[0]);

        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(lens());
        Prescription prescription = Prescription.build_prescription(specs, true);
        double[] fields = {0.0, 0.707, 1.0};
        OpticalModel model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, fields, false, VigType.SetPupil, true, 0);
        double wavelength = model.seq_model.central_wavelength();
        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(prescription, model));

        System.out.printf("Nikkor Z 58mm f/0.95, %d surfaces, path step %.1e mm%n%n",
                system.surfaceCount(), pathStep);

        // A spherical surface, an asphere, and a surface in glass, over three rays.
        int[] surfaces = {1, 7, 20, 28};
        Launch[] launches = {
                launch(model, 0, 0.85, wavelength),
                launch(model, 1, 0.707, wavelength),
                launch(model, 2, 0.5, wavelength)};
        String[] names = {"f0.000 p0.85", "f0.707 p0.707", "f1.000 p0.50"};

        for (int s : surfaces) {
            FederSurface surface = system.surfaces[s];
            System.out.printf("=== surface %d: c = %.8f, K = %.4f, %d coefficients%n",
                    s, surface.c, surface.k, surface.a.length);
            System.out.println("  ray             parameter          analytic"
                    + "            finite difference      rel err");
            for (int r = 0; r < launches.length; r++)
                report(system, s, launches[r], names[r]);
            System.out.println();
        }
    }

    private static void report(FederSystem system, int s, Launch launch, String name) {
        FederRays rays = launch.rays();
        double startTerm = FederWaveAberration.startTerm(rays, 0);
        List<FederTrace.Surface> records = system.trace(rays);
        if (!rays.valid[0]) {
            System.out.printf("  %-14s  unperturbed trace failed%n", name);
            return;
        }
        double n = FederWaveAberration.imageIndex(system);
        var reference = FederWaveAberration.atImage(rays, system, records, 0, startTerm);
        FederSurface surface = system.surfaces[s];

        check(system, s, launch, name, "dPi/dc", startTerm, reference, n,
                FederPathDerivatives.wrtCurvature(system, records, s, 0),
                v -> new FederSurface(v, surface.k, surface.a, surface.t, surface.n),
                surface.c);
        if (surface.c != 0.0)
            check(system, s, launch, name, "dPi/dK", startTerm, reference, n,
                    FederPathDerivatives.wrtConic(system, records, s, 0),
                    v -> new FederSurface(surface.c, v, surface.a, surface.t, surface.n),
                    surface.k);
        for (int i = 0; i < surface.a.length; i++) {
            final int index = i;
            int j = i + 2;
            check(system, s, launch, name, "dPi/dA(" + j + ")", startTerm, reference, n,
                    FederPathDerivatives.wrtDeformation(system, records, s, 0, j),
                    v -> {
                        double[] a = surface.a.clone();
                        a[index] = v;
                        return new FederSurface(surface.c, surface.k, a, surface.t, surface.n);
                    },
                    surface.a[i]);
        }
        check(system, s, launch, name, "dPi/dt", startTerm, reference, n,
                FederPathDerivatives.wrtSeparation(system, records, s, 0),
                v -> new FederSurface(surface.c, surface.k, surface.a, v, surface.n),
                surface.t);
        check(system, s, launch, name, "dPi/dN", startTerm, reference, n,
                FederPathDerivatives.wrtIndex(records, s, 0),
                v -> new FederSurface(surface.c, surface.k, surface.a, surface.t, v),
                surface.n);
    }

    /**
     * Compares one analytic derivative against the central difference of the path less its
     * image-plane term, Eq. (5.13). The step is sized from the analytic value so that every
     * parameter moves the path by {@link #pathStep}, which conditions them all alike.
     */
    private static void check(FederSystem system, int s, Launch launch, String ray,
                              String what, double startTerm,
                              FederWaveAberration.AtImage reference, double n,
                              double analytic, DoubleFunction<FederSurface> vary,
                              double value) {
        if (analytic == 0.0 || !Double.isFinite(analytic)) {
            System.out.printf("  %-14s  %-14s  %+.12e   (no sensitivity)%n",
                    ray, what, analytic);
            return;
        }
        double h = pathStep / Math.abs(analytic);
        var plus = measure(system, s, vary.apply(value + h), launch, startTerm);
        var minus = measure(system, s, vary.apply(value - h), launch, startTerm);
        if (plus == null || minus == null) {
            System.out.printf("  %-14s  %-14s  %+.12e   perturbed trace failed%n",
                    ray, what, analytic);
            return;
        }
        double dSigma = (plus.sigma() - minus.sigma()) / (2.0 * h);
        double imageTerm = n * (reference.dirY() * (plus.y() - minus.y())
                + reference.dirZ() * (plus.z() - minus.z())) / (2.0 * h);
        double difference = dSigma - imageTerm;
        double relative = Math.abs(difference - analytic) / Math.abs(analytic);
        System.out.printf("  %-14s  %-14s  %+.12e   %+.12e   %8.1e%n",
                ray, what, analytic, difference, relative);
    }

    private static FederWaveAberration.AtImage measure(FederSystem system, int s,
                                                       FederSurface replacement,
                                                       Launch launch, double startTerm) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        FederSystem perturbed = new FederSystem(surfaces);
        FederRays rays = launch.rays();
        List<FederTrace.Surface> records = perturbed.trace(rays);
        if (!rays.valid[0])
            return null;
        return FederWaveAberration.atImage(rays, perturbed, records, 0, startTerm);
    }

    /** The launch state at the start plane for one field and pupil zone. */
    private static Launch launch(OpticalModel model, int fieldIndex, double pupil,
                                 double wavelength) {
        var to = new TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;
        Field field = model.optical_spec.fov.fields[fieldIndex];
        var result = Trace.trace_safe(model, new Vector2(0.0, pupil), field, wavelength, to);
        var atFirst = result.pkg.ray.get(1);
        var arriving = result.pkg.ray.get(0).d;
        // RayOptics axes to Feder's: the optical axis is z there and x here, so
        // Feder x <- RayOptics z, Feder y <- RayOptics y, Feder z <- RayOptics x.
        // s is the signed distance back along the ray to the launch plane.
        double s = (-START - atFirst.p.z) / arriving.z;
        return new Launch(0.0, atFirst.p.y + s * arriving.y, atFirst.p.x + s * arriving.x,
                arriving.z, arriving.y, arriving.x);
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
