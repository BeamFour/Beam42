package org.redukti.examples;

import org.redukti.feder.FederRays;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.mathlib.Vector2;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.PupilType;
import org.redukti.rayoptics.raytr.RayPkg;
import org.redukti.rayoptics.raytr.Trace;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.VigType;



/**
 * Stage 1 validation: does the Feder trace agree with ours, surface by surface?
 *
 * <p>The reference is {@code RayTrace}, which
 * {@code NikkorZ58mmf095Ex1UpstreamTest} separately pins to upstream ray-optics across
 * 3673 assertions, nine complete traces among them. Agreement here plus that test gives
 * agreement with upstream by transitivity.
 *
 * <p>Each ray is started on a plane a short distance before the first surface, at the point
 * where our own traced ray crosses that plane. Starting at the object is no use: the Nikkor
 * models an infinite conjugate as 1e10 mm, and Feder's transfer would lose every digit to
 * cancellation. Nothing else about our trace is used as input.
 *
 * <p>Reports the worst disagreement per ray over all surfaces, in position and in
 * direction, together with Feder's own two checks: 1951 Eq. (10), that the point of
 * incidence lies on the surface, and Eq. (11), that the refracted direction is a unit
 * vector.
 */
public class FederTraceProbe {

    /** Where the Feder ray starts, in mm before the first surface. Any value works. */
    private static final double START = 10.0;

    private static final String LENS =
            "Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt";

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

        FederSystem system = FederSystem.fromModel(model, wavelength, START,
                deformationCoefficients(prescription, model));
        System.out.printf("Nikkor Z 58mm f/0.95, wvl = %.4f nm%n", wavelength);
        System.out.printf("%d surfaces after the start; %d aspheric%n%n",
                system.surfaceCount(), aspheric(system));

        var to = new TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;

        System.out.println(" field  pupil        max |dp| mm    max |dd|      "
                + "max |on surface|   max |unit-1|   max |n(1.16)-n(1.22)|   worst");

        var fieldSpecs = model.optical_spec.fov.fields;
        double[] pupils = {0.0, 0.707, 1.0};
        for (int fi = 0; fi < fieldSpecs.length; fi++) {
            for (double py : pupils) {
                var result = Trace.trace_safe(model, new Vector2(0.0, py), fieldSpecs[fi],
                        wavelength, to);
                if (result.pkg == null) {
                    System.out.printf("%6.3f  (0,%.3f)   reference trace failed%n",
                            fieldSpecs[fi].y, py);
                    continue;
                }
                compare(system, result.pkg, fieldSpecs[fi].y, py);
            }
        }
    }

    private static void compare(FederSystem system, RayPkg reference, double field,
                                double pupil) {
        // Our ray, at the first surface: position in that surface's frame and the
        // direction arriving there, which is the direction leaving the object surface.
        var atFirst = reference.ray.get(1);
        var arriving = reference.ray.get(0).d;

        // Walk back to the starting plane, which sits START before the first surface.
        double s = (-START - atFirst.p.z) / arriving.z;
        double startY = atFirst.p.y + s * arriving.y;
        double startZ = atFirst.p.x + s * arriving.x;   // Feder z is our x

        // Feder axes: x along the axis, so x <- our z, y <- our y, z <- our x.
        FederRays rays = FederRays.of(0.0, startY, startZ,
                arriving.z, arriving.y, arriving.x);

        double worstPosition = 0.0, worstDirection = 0.0;
        double worstOnSurface = 0.0, worstUnit = 0.0, worstNormal = 0.0;
        int worstSurface = -1;

        // Surface i of the system is surface i of the model, so compare against ray[i].
        // Advanced one surface at a time so each can be scored separately; FederSystem
        // itself does the whole sequence in one pass.
        for (int i = 1; i < system.surfaces.length; i++) {
            FederSurface surface = system.surfaces[i];
            FederTrace.Surface record = new FederTrace.Surface(1);
            FederTrace.advance(rays, system.surfaces[i - 1], surface, record);
            if (!rays.valid[0]) {
                System.out.printf("%6.3f  (0,%.3f)   Feder trace failed at surface %d%n",
                        field, pupil, i);
                return;
            }
            if (i >= reference.ray.size())
                break;

            var expected = reference.ray.get(i);
            double dp = Math.max(Math.abs(rays.x[0] - expected.p.z),
                    Math.max(Math.abs(rays.y[0] - expected.p.y),
                            Math.abs(rays.z[0] - expected.p.x)));
            double dd = Math.max(Math.abs(rays.dirX[0] - expected.d.z),
                    Math.max(Math.abs(rays.dirY[0] - expected.d.y),
                            Math.abs(rays.dirZ[0] - expected.d.x)));
            if (Math.max(dp, dd) > Math.max(worstPosition, worstDirection))
                worstSurface = i;
            worstPosition = Math.max(worstPosition, dp);
            worstDirection = Math.max(worstDirection, dd);

            worstOnSurface = Math.max(worstOnSurface, Math.abs(
                    FederTrace.onSurfaceResidual(surface, rays.x[0], record.u[0])));
            worstUnit = Math.max(worstUnit, Math.abs(FederTrace.unitDirectionResidual(
                    rays.dirX[0], rays.dirY[0], rays.dirZ[0])));
            worstNormal = Math.max(worstNormal, normalDisagreement(surface, record));
        }

        System.out.printf("%6.3f  (0,%.3f)   %10.3e   %10.3e   %14.3e   %12.3e   "
                        + "%11.3e   %d%n",
                field, pupil, worstPosition, worstDirection, worstOnSurface, worstUnit,
                worstNormal, worstSurface);
    }

    /**
     * On a spherical surface the trace takes Eq. (1.22); the general Eq. (1.16) must give
     * the same unit normal. Feder presents (1.22) as a simplification of (1.16), so the two
     * agreeing is a check that costs nothing and is independent of our trace.
     */
    private static double normalDisagreement(FederSurface surface,
                                             FederTrace.Surface record) {
        if (!surface.spherical)
            return 0.0;
        double u = record.u[0];
        double l = surface.l(u);
        double slope = surface.c / l;                       // (1.15) with A' = 0
        double ex = 1.0 / Math.sqrt(1.0 + slope * slope * u);   // (1.16)
        return Math.abs(ex - record.ex[0]);
    }

    private static int aspheric(FederSystem system) {
        int count = 0;
        for (FederSurface surface : system.surfaces)
            if (!surface.undeformed()) count++;
        return count;
    }

    /**
     * Deformation coefficients per model surface, taken from the prescription because
     * {@code EvenPolynomial.coefs} is not reachable from outside its package. Model surface
     * i is prescription surface i-1.
     */
    private static double[][] deformationCoefficients(Prescription prescription,
                                                      OpticalModel model) {
        int surfaces = model.seq_model.get_num_surfaces();
        double[][] result = new double[surfaces][];
        for (int j = 0; j < prescription._surface_list.size(); j++) {
            var surface = prescription._surface_list.get(j);
            if (!surface.is_aspheric())
                continue;
            if (surface.is_radial_asphere())
                throw new IllegalArgumentException("surface " + (j + 1)
                        + " is a radial asphere, which Feder's series does not cover");
            if (j + 1 < surfaces)
                result[j + 1] = surface.get_aspheric_coeffs();
        }
        return result;
    }
}
