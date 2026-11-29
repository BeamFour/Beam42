package org.redukti.examples;

import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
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

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

/**
 * Stage 4: the perturbation recursion of 1968 §IV and §VI, against finite differences.
 *
 * <p>Every element of Tables I and II is exercised: the propagated derivatives of the
 * image-plane intercept and of the transverse direction cosines are compared against
 * central differences of a retraced perturbed system, for every parameter kind on several
 * surfaces and several rays.
 *
 * <p>As in the other probes, correctness shows in the scaling of the discrepancy with step
 * size rather than its size at one step. Run with an optional relative step, default 1e-6.
 */
public class FederRecursionProbe {

    private static final double START = 10.0;
    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";

    /** Step as a fraction of the axial extent, so all parameters are conditioned alike. */
    private static double step = 1.0e-6;

    private static String lens() {
        java.nio.file.Path root = java.nio.file.Path.of(System.getProperty(
                        "maven.multiModuleProjectDirectory", System.getProperty("user.dir")))
                .toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(root.resolve("Examples")))
            root = root.resolve("..").normalize();
        return root.resolve(LENS).toAbsolutePath().toString();
    }

    private record Launch(double x, double y, double z, double dx, double dy, double dz) {
        FederRays rays() {
            return FederRays.of(x, y, z, dx, dy, dz);
        }
    }

    /** What a perturbed trace produces at the focal plane. */
    private record AtImage(double y, double z, double dy, double dz) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0)
            step = Double.parseDouble(args[0]);

        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(lens());
        Prescription prescription = Prescription.build_prescription(specs, true);
        double[] fields = {0.0, 0.707, 1.0};
        OpticalModel model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, fields, false, VigType.SetPupil, true, 0);
        double wavelength = model.seq_model.central_wavelength();
        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(prescription, model));

        System.out.printf("Nikkor Z 58mm f/0.95, %d surfaces, relative step %.1e%n%n",
                system.surfaceCount(), step);

        // Skew rays matter: a meridional ray leaves z and Z, and so half of Table I,
        // identically zero, which hides any error in those elements.
        Launch[] launches = {
                launch(model, 0, 0.0, 0.85, wavelength),
                launch(model, 1, 0.0, 0.707, wavelength),
                launch(model, 1, 0.50, 0.50, wavelength),
                launch(model, 2, 0.60, 0.30, wavelength)};
        String[] names = {"f0.000 p(0,.85)", "f0.707 p(0,.71)",
                "f0.707 p(.5,.5)", "f1.000 p(.6,.3)"};
        int[] surfaces = {1, 7, 20, 28};

        List<Double> errors = new ArrayList<>();
        for (int s : surfaces) {
            FederSurface surface = system.surfaces[s];
            System.out.printf("=== surface %d: c = %.8f, K = %.4f, %d coefficients%n",
                    s, surface.c, surface.k, surface.a.length);
            System.out.println("  ray              parameter      "
                    + "  rel err Dy      Dz          DY          DZ");
            for (int r = 0; r < launches.length; r++)
                for (FederPerturbation.Parameter p : parameters(surface, s))
                    report(system, launches[r], names[r], p, surface, s, errors);
            System.out.println();
        }

        errors.sort(Double::compare);
        System.out.printf("%d comparisons, median %.1e, worst %.1e%n",
                errors.size(), errors.get(errors.size() / 2), errors.get(errors.size() - 1));
    }

    private static List<FederPerturbation.Parameter> parameters(FederSurface surface, int s) {
        List<FederPerturbation.Parameter> list = new ArrayList<>();
        list.add(new FederPerturbation.Curvature(s));
        if (surface.c != 0.0)
            list.add(new FederPerturbation.Conic(s));
        for (int i = 0; i < surface.a.length; i++)
            list.add(new FederPerturbation.Deformation(s, i + 2));
        list.add(new FederPerturbation.Separation(s));
        list.add(new FederPerturbation.Index(s));
        return list;
    }

    private static void report(FederSystem system, Launch launch, String name,
                               FederPerturbation.Parameter p, FederSurface surface, int s,
                               List<Double> errors) {
        FederRays rays = launch.rays();
        List<FederTrace.Surface> records = system.trace(rays);
        if (!rays.valid[0]) {
            System.out.printf("  %-16s %-14s unperturbed trace failed%n", name, label(p));
            return;
        }
        double[] analytic = FederPerturbation.propagate(system, records, 0, p);

        double value = currentValue(surface, p);
        double h = Math.abs(value) > 0.0 ? Math.abs(value) * step : step;
        var plus = measure(system, s, replace(surface, p, value + h), launch);
        var minus = measure(system, s, replace(surface, p, value - h), launch);
        if (plus == null || minus == null) {
            System.out.printf("  %-16s %-14s perturbed trace failed%n", name, label(p));
            return;
        }
        double[] difference = {
                (plus.y() - minus.y()) / (2.0 * h),
                (plus.z() - minus.z()) / (2.0 * h),
                (plus.dy() - minus.dy()) / (2.0 * h),
                (plus.dz() - minus.dz()) / (2.0 * h)};

        System.out.printf("  %-16s %-14s", name, label(p));
        for (int c = 0; c < 4; c++) {
            double scale = Math.max(Math.abs(analytic[c]), Math.abs(difference[c]));
            if (scale < 1.0e-14) {
                System.out.printf("%12s", "both ~0");
                continue;
            }
            double relative = Math.abs(difference[c] - analytic[c]) / scale;
            errors.add(relative);
            System.out.printf("%12.1e", relative);
        }
        System.out.println();
    }

    private static String label(FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature) return "c";
        if (p instanceof FederPerturbation.Conic) return "K";
        if (p instanceof FederPerturbation.Deformation d) return "A(" + d.j() + ")";
        if (p instanceof FederPerturbation.Separation) return "t";
        return "N";
    }

    private static double currentValue(FederSurface surface,
                                       FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature) return surface.c;
        if (p instanceof FederPerturbation.Conic) return surface.k;
        if (p instanceof FederPerturbation.Deformation d) return surface.a[d.j() - 2];
        if (p instanceof FederPerturbation.Separation) return surface.t;
        return surface.n;
    }

    private static DoubleFunction<FederSurface> varied(FederSurface surface,
                                                       FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature)
            return v -> new FederSurface(v, surface.k, surface.a, surface.t, surface.n);
        if (p instanceof FederPerturbation.Conic)
            return v -> new FederSurface(surface.c, v, surface.a, surface.t, surface.n);
        if (p instanceof FederPerturbation.Deformation d)
            return v -> {
                double[] a = surface.a.clone();
                a[d.j() - 2] = v;
                return new FederSurface(surface.c, surface.k, a, surface.t, surface.n);
            };
        if (p instanceof FederPerturbation.Separation)
            return v -> new FederSurface(surface.c, surface.k, surface.a, v, surface.n);
        return v -> new FederSurface(surface.c, surface.k, surface.a, surface.t, v);
    }

    private static FederSurface replace(FederSurface surface,
                                        FederPerturbation.Parameter p, double value) {
        return varied(surface, p).apply(value);
    }

    private static AtImage measure(FederSystem system, int s, FederSurface replacement,
                                   Launch launch) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        FederRays rays = launch.rays();
        new FederSystem(surfaces).trace(rays);
        if (!rays.valid[0])
            return null;
        return new AtImage(rays.y[0], rays.z[0], rays.dy[0], rays.dz[0]);
    }

    private static Launch launch(OpticalModel model, int fieldIndex, double pupilX,
                                 double pupilY, double wavelength) {
        var to = new TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;
        Field field = model.optical_spec.fov.fields[fieldIndex];
        var result = Trace.trace_safe(model, new Vector2(pupilX, pupilY), field,
                wavelength, to);
        var atFirst = result.pkg.ray.get(1);
        var arriving = result.pkg.ray.get(0).d;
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
