package org.redukti.examples;

import org.redukti.feder.FederCumulative;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.feder.FederWaveAberration;
import org.redukti.feder.FederWaveAberrationDerivative;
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
 * The end of the chain: {@code dH/dp} of Eq. (6.12) on the primary test case, against a
 * finite difference of {@code H}, and what it costs against obtaining the same thing by
 * retracing.
 *
 * <p>The second measurement is the one the work exists for. A finite-difference Jacobian
 * needs two complete traces per parameter; this needs one trace, one backward pass per ray,
 * and three matrix-vector products per parameter.
 */
public class FederDhProbe {

    private static final double START = 10.0;
    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";
    /** Lane 0 is the chief ray; the rest are pupil zones. */
    private static final double[] PUPILS = {0.0, 0.3, 0.5, 0.707, 0.85};

    private static double target = 1.0e-8;

    private static String lens() {
        java.nio.file.Path root = java.nio.file.Path.of(System.getProperty(
                        "maven.multiModuleProjectDirectory", System.getProperty("user.dir")))
                .toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(root.resolve("Examples")))
            root = root.resolve("..").normalize();
        return root.resolve(LENS).toAbsolutePath().toString();
    }

    private record Launch(double y, double z, double dirX, double dirY, double dirZ) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0)
            target = Double.parseDouble(args[0]);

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

        System.out.printf("Nikkor Z 58mm f/0.95, %d surfaces, dH target %.1e mm (%.4f waves)%n%n",
                system.surfaceCount(), target, target / lambda);

        List<Launch> launches = launches(model, 1, wavelength);     // the 0.707 field
        List<Double> errors = new ArrayList<>();
        int[] surfaces = {1, 7, 20, 28};

        System.out.println("  surface  parameter     ray   analytic dH/dp"
                + "       finite difference     rel err");
        for (int s : surfaces)
            for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s)) {
                if (p instanceof FederPerturbation.Index
                        && s == system.surfaces.length - 2)
                    continue;
                report(system, launches, s, p, errors);
            }

        errors.sort(Double::compare);
        System.out.printf("%n%d comparisons, median %.1e, worst %.1e%n%n", errors.size(),
                errors.get(errors.size() / 2), errors.get(errors.size() - 1));

        cost(system, launches);
    }

    private static void report(FederSystem system, List<Launch> launches, int s,
                               FederPerturbation.Parameter p, List<Double> errors) {
        FederRays rays = bundle(launches);
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative principal = FederCumulative.of(system, records, 0);
        FederSurface surface = system.surfaces[s];
        double value = value(surface, p);

        for (int ray = 2; ray < rays.size; ray += 2) {
            double analytic = FederWaveAberrationDerivative.dh(system, records,
                    principal, 0, FederCumulative.of(system, records, ray), ray, p);
            if (Math.abs(analytic) < 1.0e-13) {
                continue;
            }
            double h = target / Math.abs(analytic);
            Double plus = hOf(system, s, varied(surface, p).apply(value + h), launches, ray);
            Double minus = hOf(system, s, varied(surface, p).apply(value - h), launches, ray);
            if (plus == null || minus == null)
                continue;
            double difference = (plus - minus) / (2.0 * h);
            double relative = Math.abs(difference - analytic) / Math.abs(analytic);
            errors.add(relative);
            System.out.printf("  %7d  %-12s %3d   %+.10e   %+.10e   %8.1e%n",
                    s, label(p), ray, analytic, difference, relative);
        }
    }

    /** H for one lane of the bundle, in a system with one surface replaced. */
    private static Double hOf(FederSystem system, int s, FederSurface replacement,
                              List<Launch> launches, int ray) {
        FederSurface[] surfaces = system.surfaces.clone();
        surfaces[s] = replacement;
        FederSystem perturbed = new FederSystem(surfaces);
        FederRays rays = bundle(launches);
        double[] starts = FederWaveAberration.startTerms(rays);
        List<FederTrace.Surface> records = perturbed.trace(rays);
        if (!rays.valid[0] || !rays.valid[ray])
            return null;
        var principal = FederWaveAberration.atImage(rays, perturbed, records, 0, starts[0]);
        return FederWaveAberration.h(principal,
                FederWaveAberration.atImage(rays, perturbed, records, ray, starts[ray]),
                FederWaveAberration.imageIndex(perturbed));
    }

    /**
     * Analytic {@code dH/dp} for every parameter and every ray, against the same thing by
     * central differences, which is what a finite-difference Jacobian costs.
     */
    private static void cost(FederSystem system, List<Launch> launches) {
        List<FederPerturbation.Parameter> all = new ArrayList<>();
        for (int s = 1; s < system.surfaces.length - 1; s++)
            for (FederPerturbation.Parameter p : parameters(system.surfaces[s], s)) {
                if (p instanceof FederPerturbation.Index
                        && s == system.surfaces.length - 2)
                    continue;
                all.add(p);
            }
        System.out.printf("%d parameters, %d rays%n", all.size(), launches.size());

        for (int warm = 0; warm < 50; warm++) {
            analytic(system, launches, all);
            differenced(system, launches, all);
        }
        long a = 0, d = 0;
        int repeats = 20;
        for (int i = 0; i < repeats; i++) {
            long t0 = System.nanoTime();
            analytic(system, launches, all);
            a += System.nanoTime() - t0;
            t0 = System.nanoTime();
            differenced(system, launches, all);
            d += System.nanoTime() - t0;
        }
        System.out.printf("one full dH/dp block: analytic %.2f ms, by retracing %.2f ms, "
                        + "%.0fx%n",
                a / 1.0e6 / repeats, d / 1.0e6 / repeats, (double) d / a);
    }

    private static double analytic(FederSystem system, List<Launch> launches,
                                   List<FederPerturbation.Parameter> all) {
        FederRays rays = bundle(launches);
        List<FederTrace.Surface> records = system.trace(rays);
        FederCumulative principal = FederCumulative.of(system, records, 0);
        double sink = 0.0;
        for (int ray = 1; ray < rays.size; ray++) {
            FederCumulative c = FederCumulative.of(system, records, ray);
            for (FederPerturbation.Parameter p : all)
                sink += FederWaveAberrationDerivative.dh(system, records, principal, 0,
                        c, ray, p);
        }
        return sink;
    }

    private static double differenced(FederSystem system, List<Launch> launches,
                                      List<FederPerturbation.Parameter> all) {
        double sink = 0.0;
        for (FederPerturbation.Parameter p : all) {
            FederSurface surface = system.surfaces[p.surface()];
            double value = value(surface, p);
            double h = Math.max(Math.abs(value), 1.0) * 1.0e-6;
            for (int sign = -1; sign <= 1; sign += 2) {
                FederSurface[] surfaces = system.surfaces.clone();
                surfaces[p.surface()] = varied(surface, p).apply(value + sign * h);
                FederSystem perturbed = new FederSystem(surfaces);
                FederRays rays = bundle(launches);
                double[] starts = FederWaveAberration.startTerms(rays);
                List<FederTrace.Surface> records = perturbed.trace(rays);
                if (!rays.valid[0])
                    continue;
                var principal = FederWaveAberration.atImage(rays, perturbed, records, 0,
                        starts[0]);
                double n = FederWaveAberration.imageIndex(perturbed);
                for (int ray = 1; ray < rays.size; ray++) {
                    if (!rays.valid[ray])
                        continue;
                    sink += FederWaveAberration.h(principal, FederWaveAberration.atImage(
                            rays, perturbed, records, ray, starts[ray]), n);
                }
            }
        }
        return sink;
    }

    private static FederRays bundle(List<Launch> launches) {
        FederRays rays = new FederRays(launches.size());
        for (int i = 0; i < launches.size(); i++) {
            Launch l = launches.get(i);
            rays.set(i, 0.0, l.y(), l.z(), l.dirX(), l.dirY(), l.dirZ());
        }
        return rays;
    }

    private static List<Launch> launches(OpticalModel model, int fieldIndex,
                                         double wavelength) {
        var to = new TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;
        Field field = model.optical_spec.fov.fields[fieldIndex];
        List<Launch> list = new ArrayList<>();
        for (double py : PUPILS)
            for (double px : new double[]{0.0, py == 0.0 ? 0.0 : 0.5 * py}) {
                if (py == 0.0 && px != 0.0)
                    continue;
                var result = Trace.trace_safe(model, new Vector2(px, py), field,
                        wavelength, to);
                var atFirst = result.pkg.ray.get(1);
                var arriving = result.pkg.ray.get(0).d;
                // RayOptics axes to Feder's: the optical axis is z there and x here, so
                // Feder x <- RayOptics z, Feder y <- RayOptics y, Feder z <- RayOptics x.
                // s is the signed distance back along the ray to the launch plane.
                double s = (-START - atFirst.p.z) / arriving.z;
                list.add(new Launch(atFirst.p.y + s * arriving.y,
                        atFirst.p.x + s * arriving.x,
                        arriving.z, arriving.y, arriving.x));
            }
        return list;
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

    private static String label(FederPerturbation.Parameter p) {
        if (p instanceof FederPerturbation.Curvature) return "c";
        if (p instanceof FederPerturbation.Conic) return "K";
        if (p instanceof FederPerturbation.Deformation d) return "A(" + d.j() + ")";
        if (p instanceof FederPerturbation.Separation) return "t";
        return "N";
    }

    private static double value(FederSurface surface, FederPerturbation.Parameter p) {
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
