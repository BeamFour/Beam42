package org.redukti.examples;

import org.redukti.feder.FederRays;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.feder.FederWaveAberration;
import org.redukti.rayoptics.analysis.WavefrontAberrationAnalysis;
import org.redukti.rayoptics.elem.profiles.EvenPolynomial;
import org.redukti.rayoptics.elem.profiles.SurfaceProfile;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.RayPkg;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.raytr.VigCalc;
import org.redukti.rayoptics.specs.Field;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Feder's finite-sphere OPD against the OPD fans the upstream tests pin.
 *
 * <p>The numbers in {@code org.redukti.rayoptics.upstream.*UpstreamTest.aberration_fans}
 * were captured from Michael Hayford's ray-optics and are asserted to 1e-6, so our
 * {@code eval_opd_fan} is held to them. Reproducing those same fans through Feder's trace
 * and his characteristic function, corrected to the finite reference sphere, therefore
 * compares Feder against an independent reference rather than against ourselves.
 *
 * <p>Each test's {@code build()} is private, so it is reached by reflection: the point is
 * to measure the very model the numbers were captured for, not a re-entered copy of it.
 *
 * <p>Not every lens can be compared. Feder's surface is a conic plus a series in even
 * powers of the aperture, so a {@code RadialPolynomial} profile with odd-power terms is
 * outside it and is reported as such rather than approximated.
 *
 * <p>Each lens is run at every object distance named in {@link #DISTANCES}, because the
 * stand-in a model uses for infinity is what the plane start term of 1957 Eq. (47)
 * disagrees with. The run also reports how far our own OPD moves between those distances,
 * which is a separate question from how well Feder matches it at either.
 */
public class FederUpstreamOpdProbe {

    private static final double START = 10.0;

    private static final String[] LENSES = {
            "US004123144Example08PUpstreamTest",
            "US004717245Example02PUpstreamTest",
            "NikkorZ58mmf095Ex1UpstreamTest",
            "JP2026105585Example01UpstreamTest",
            "JP2018189733Example01PUpstreamTest",
    };

    /**
     * Object distances to try, in mm. The first is what the generated tests were built
     * and captured with. The second is what Zemax substitutes for infinity.
     */
    private static final double[] DISTANCES =
            {1.0e10, 1.0e11, 1.0e12, 1.0e13, 1.0e14, 1.0e15, 1.0e16,
             1.0e18, 1.0e20, Double.POSITIVE_INFINITY};

    private static final int NUM_RAYS = 21;

    public static void main(String[] args) throws Exception {
        String[] lenses = args.length > 0 ? args : LENSES;
        for (String lens : lenses) {
            System.out.println("================================================================");
            try {
                report(lens);
            } catch (Exception e) {
                System.out.printf("%s: cannot compare: %s%n", lens,
                        e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            System.out.println();
        }
    }

    /** One fan's worth of comparison, at one object distance. */
    private record Fan(double fieldY, int xy, int compared, double peakToValley,
                       double maxPlane, double rmsPlane, double meanPlane,
                       double maxCurved, double edgeSag, double worstPupil,
                       List<Double> values) {
    }

    private static void report(String lens) throws Exception {
        System.out.println(lens);
        List<List<Fan>> runs = new ArrayList<>();
        for (double distance : DISTANCES) {
            try {
                runs.add(run(lens, distance));
            } catch (Exception e) {
                System.out.printf("%n  object at %.0e mm: RayOptics cannot set this model "
                        + "up: %s%n", distance,
                        e.getClass().getSimpleName() + ": " + e.getMessage());
                runs.add(List.of());
            }
        }

        for (int r = 0; r < DISTANCES.length; r++) {
            if (runs.get(r).isEmpty())
                continue;
            System.out.printf("%n  object at %.0e mm%n", DISTANCES[r]);
            System.out.println("  field  fan   n    upstream P-V        max |diff|"
                    + "          rms diff         mean diff      max |diff| curved"
                    + "    edge sag");
            for (Fan fan : runs.get(r)) {
                if (fan.compared() == 0) {
                    System.out.printf("  %5.3f  %s   no comparable rays%n",
                            fan.fieldY(), fan.xy() == 0 ? "x" : "y");
                    continue;
                }
                System.out.printf("  %5.3f  %s   %2d   %12.6f   %14.3e   %14.3e   %+14.3e"
                                + "   %14.3e   %10.3e   worst at rho %+.2f%n",
                        fan.fieldY(), fan.xy() == 0 ? "x" : "y", fan.compared(),
                        fan.peakToValley(), fan.maxPlane(), fan.rmsPlane(),
                        fan.meanPlane(), fan.maxCurved(), fan.edgeSag(),
                        fan.worstPupil());
            }
        }

        // How much our own OPD moves when the stand-in for infinity changes. The upstream
        // values were captured at the first distance and are asserted to a relative 1e-6,
        // so a shift above that would make them distance-specific.
        if (runs.get(0).isEmpty())
            return;
        System.out.printf("%n  our own OPD against the %.0e mm values, max change in waves"
                + " per fan%n", DISTANCES[0]);
        System.out.print("  distance ");
        for (Fan fan : runs.get(0))
            System.out.printf("  %5.3f %s   ", fan.fieldY(), fan.xy() == 0 ? "x" : "y");
        System.out.println();
        for (int r = 1; r < DISTANCES.length; r++) {
            if (runs.get(r).isEmpty())
                continue;
            System.out.printf("  %-8.0e ", DISTANCES[r]);
            for (int f = 0; f < runs.get(0).size(); f++) {
                if (f >= runs.get(r).size()) {
                    System.out.print("        -   ");
                    continue;
                }
                Fan a = runs.get(0).get(f), b = runs.get(r).get(f);
                if (a.values().size() != b.values().size()) {
                    // Rays were gained or lost, so the samples no longer line up.
                    System.out.printf("  %2d vs %2d   ", a.values().size(),
                            b.values().size());
                    continue;
                }
                double worst = 0.0;
                for (int i = 0; i < a.values().size(); i++) {
                    Double va = a.values().get(i), vb = b.values().get(i);
                    if (va != null && vb != null)
                        worst = Math.max(worst, Math.abs(vb - va));
                }
                System.out.printf("  %9.2e ", worst);
            }
            System.out.println();
        }
    }

    private static List<Fan> run(String lens, double objectDistance) throws Exception {
        OpticalModel model = build(lens, objectDistance);
        double wavelength = model.seq_model.central_wavelength();
        double lambda = model.nm_to_sys_units(wavelength);
        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                coefficients(model));

        if (objectDistance == DISTANCES[0])
            System.out.printf("  %s%n  %.4f nm, %d surfaces, waves of %.6g mm%n",
                    model.system_spec.title, wavelength, system.surfaceCount(), lambda);

        // The object sits this far in front of the starting plane.
        double fromStart = model.seq_model.gaps.get(0).thi - START;
        List<Fan> fans = new ArrayList<>();
        for (int fi = 0; fi < model.optical_spec.fov.fields.length; fi++)
            for (int xy = 0; xy < 2; xy++)
                fans.add(compare(model, system, lambda, fi, xy, fromStart));
        return fans;
    }

    private static Fan compare(OpticalModel model, FederSystem system, double lambda,
                               int fi, int xy, double objectDistance) {
        var options = new TraceOptions();
        var fan = WavefrontAberrationAnalysis
                .eval_opd_fan(model, fi, xy, NUM_RAYS, false, options).fans.get(0);
        // trace_fan leaves the field holding the chief ray and reference sphere it used.
        Field field = model.optical_spec.fov.fields[fi];
        double radius = field.ref_sphere.ref_sphere_radius;

        int n = fan.fan.size();
        FederRays rays = new FederRays(n + 1);            // lane 0 is the chief ray
        if (!place(field.chief_ray.chief_ray, rays, 0))
            return new Fan(field.y, xy, 0, 0, 0, 0, 0, 0, 0, Double.NaN, List.of());
        for (int i = 0; i < n; i++)
            if (!place(fan.fan.get(i).ray_pkg, rays, i + 1))
                rays.invalidate(i + 1);

        double[] starts = FederWaveAberration.startTerms(rays);
        double[] curved = curvedWavefrontStartTerms(rays, starts, objectDistance);
        List<FederTrace.Surface> records = system.trace(rays);
        double imageIndex = FederWaveAberration.imageIndex(system);

        int compared = 0;
        double maxDiff = 0.0, sumSq = 0.0, sum = 0.0, maxCurved = 0.0;
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        double worstPupil = Double.NaN;
        for (int pass = 0; pass < 2; pass++) {
            double[] terms = pass == 0 ? starts : curved;
            var principal = FederWaveAberration.atImage(rays, system, records, 0, terms[0]);
            for (int i = 0; i < n; i++) {
                Double upstream = fan.fan_y.get(i);
                if (upstream == null || !rays.valid[i + 1])
                    continue;
                var atImage = FederWaveAberration.atImage(rays, system, records, i + 1,
                        terms[i + 1]);
                double feder = FederWaveAberration.finiteSphereOpd(principal, atImage,
                        imageIndex, radius) / lambda;
                double diff = feder - upstream;
                if (pass == 1) {
                    maxCurved = Math.max(maxCurved, Math.abs(diff));
                    continue;
                }
                if (Math.abs(diff) > maxDiff) {
                    maxDiff = Math.abs(diff);
                    worstPupil = fan.fan_x.get(i);
                }
                sumSq += diff * diff;
                sum += diff;
                low = Math.min(low, upstream);
                high = Math.max(high, upstream);
                compared++;
            }
        }
        if (compared == 0)
            return new Fan(field.y, xy, 0, 0, 0, 0, 0, 0, 0, Double.NaN, List.of());

        // The sag of the incoming sphere at the outermost start point, relative to the
        // chief ray's, in waves. This is the size the plane start term is wrong by.
        double sag = 0.0;
        for (int i = 1; i < rays.size; i++)
            if (rays.valid[i])
                sag = Math.max(sag, Math.abs(curved[i] - starts[i]
                        - (curved[0] - starts[0])));
        return new Fan(field.y, xy, compared, high - low, maxDiff,
                Math.sqrt(sumSq / compared), sum / compared, maxCurved, sag / lambda,
                worstPupil, List.copyOf(fan.fan_y));
    }

    /** Puts a ray-optics ray on Feder's starting plane, in Feder's axes. */
    private static boolean place(RayPkg ray, FederRays rays, int lane) {
        if (ray == null || ray.ray == null || ray.ray.size() < 2)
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

    /**
     * Feder's start terms with the incoming wavefront treated as a sphere rather than a
     * plane.
     *
     * <p>1957 Eq. (47) makes the path well defined for an object at infinity: rays of one
     * field then share a direction and the incoming wavefront is a plane, so {@code T.Q}
     * is how far along its own ray each start point lies from it. A model that writes
     * "infinity" as a large but finite object distance has a wavefront of radius
     * {@code D = |O|} instead, {@code O} being the object point relative to the starting
     * plane's vertex. Expanding {@code T.Q} and the true path {@code |T - O| - D} to second
     * order in {@code T} leaves
     *
     * <pre>
     *     T.Q - (|T - O| - D) = s^2 / (2 D),    s^2 = |T|^2 - (T.e)^2
     * </pre>
     *
     * <p>where {@code e} is the common field direction. Note that {@code s} is measured
     * from the line through the <em>vertex</em> along {@code e}, not from the chief ray's
     * own start point; the two differ at first order off axis, and only the first is the
     * sag of the incoming sphere. Any constant part of it cancels in {@code H}.
     *
     * <p>That is a diagnostic, not an improvement to the equation: the correction is the
     * size of the only residual left against the upstream fans, and showing it accounts
     * for that residual places the difference in the launch rather than in the
     * characteristic function. It vanishes as the object distance grows.
     */
    private static double[] curvedWavefrontStartTerms(FederRays rays, double[] plane,
                                                      double objectDistance) {
        double[] result = plane.clone();
        double cosine = rays.dirX[0];
        if (!Double.isFinite(objectDistance) || objectDistance <= 0.0 || cosine <= 0.0)
            return result;
        double distance = objectDistance / cosine;     // |O|, along the chief ray
        double ex = rays.dirX[0], ey = rays.dirY[0], ez = rays.dirZ[0];
        for (int i = 0; i < rays.size; i++) {
            double x = rays.x[i], y = rays.y[i], z = rays.z[i];
            double along = x * ex + y * ey + z * ez;
            double s2 = Math.max(0.0, x * x + y * y + z * z - along * along);
            result[i] = plane[i] - s2 / (2.0 * distance);
        }
        return result;
    }

    /**
     * Builds a generated test's model, optionally at a different object distance.
     *
     * <p>The rebuild repeats what the generated {@code build()} does after setting the
     * gap: update, set vignetting, update again. Without that the aiming and the
     * vignetting factors would still belong to the distance the test was generated with.
     */
    private static OpticalModel build(String lens, double objectDistance) throws Exception {
        Class<?> test = Class.forName("org.redukti.rayoptics.upstream." + lens);
        Method build = test.getDeclaredMethod("build");
        build.setAccessible(true);
        OpticalModel model = (OpticalModel) build.invoke(null);
        if (model.seq_model.gaps.get(0).thi != objectDistance) {
            model.seq_model.gaps.get(0).thi = objectDistance;
            model.update_model();
            VigCalc.set_vig(model, false);
            model.update_model();
        }
        return model;
    }

    /**
     * The deformation coefficients of every surface, indexed as the model's path is.
     * {@code EvenPolynomial.coefs} is package private, so it is read reflectively; a
     * probe may do that where production code may not.
     */
    private static double[][] coefficients(OpticalModel model) throws Exception {
        var ifcs = model.seq_model.ifcs;
        double[][] result = new double[ifcs.size()][];
        for (int i = 0; i < ifcs.size(); i++) {
            SurfaceProfile profile = ifcs.get(i).profile;
            if (!(profile instanceof EvenPolynomial))
                continue;
            var field = EvenPolynomial.class.getDeclaredField("coefs");
            field.setAccessible(true);
            result[i] = (double[]) field.get(profile);
        }
        return result;
    }
}
