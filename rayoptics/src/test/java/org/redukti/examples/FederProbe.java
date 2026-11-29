package org.redukti.examples;

import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.mathlib.Vector3;
import org.redukti.rayoptics.elem.profiles.EvenPolynomial;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.PupilType;
import org.redukti.rayoptics.raytr.RayPkg;
import org.redukti.rayoptics.raytr.RayTrace;
import org.redukti.rayoptics.raytr.RayTraceOptions;
import org.redukti.rayoptics.seq.PathSeg;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.SurfaceType;
import org.redukti.spec.VigType;

import java.util.ArrayList;
import java.util.List;

/**
 * Does Feder's local optical-path derivative hold for our trace?
 *
 * <p>Feder (J. Opt. Soc. Am. <b>58</b>, 1494 (1968)) shows that the ray-displacement
 * contributions to the optical path cancel by Snell's law at every intermediate surface,
 * so the path change produced by perturbing one construction parameter is a purely
 * <em>local</em> quantity evaluated along the unperturbed ray. His &sect;VI-C gives it per
 * parameter with the auxiliary {@code W01 = N0*X0 - N1*X1}, X being the direction cosine
 * along the optical axis. Each of those expressions is {@code W01} times the axial
 * displacement of the surface at the ray's own intersection radius, so for every parameter
 * of a surface profile the claim is
 *
 * <pre>
 *     dPi/dp = W01 * d(sag)/dp     evaluated at u = x^2 + y^2 of the intersection
 * </pre>
 *
 * <p>and the total path change to the image plane is Feder's Eq. 5.13,
 * {@code dSigma = N'(X'dx' + Y'dy') + dPi}. This program checks the claim against a
 * finite difference of a real trace: perturb one parameter, retrace the <em>same</em> ray
 * (identical pt0 and dir0, so the ray is unperturbed at the object as Feder assumes),
 * and recover dPi by subtracting the image-plane term.
 *
 * <p>Parameters covered: the curvature, the conic (ray-optics {@code ec = cc + 1}, which is
 * Feder's K) and each even-polynomial coefficient, {@code coefs[i]} multiplying
 * {@code u^(i+1)}. Run with no arguments.
 */
public class FederProbe {

    /**
     * How far the surface is made to move, in mm, at the ray's own intersection radius.
     * Each parameter's step is derived from this, so the finite difference is equally
     * conditioned for a curvature and for a 20th-order coefficient. Override as argv[0]
     * to check that what is left of the agreement scales as rounding in Sigma.
     */
    private static double sagStep = 1.0e-7;

    /** A parameter of one {@link EvenPolynomial} profile, with its analytic d(sag)/dp. */
    private interface Parameter {
        String name();

        /** d(sag)/dp at squared aperture radius u. */
        double sagDerivative(double u);

        double get();

        void set(double value);
    }

    /** Σ N_i L_i from the first surface to the image plane, and the image-plane data. */
    private record Path(double sigma, double x, double y, double dirX, double dirY, double nImage) {
    }

    private static Path measure(RayPkg pkg, List<PathSeg> path) {
        double sigma = 0.0;
        // Gap i follows interface i, so path[i].Indx is the index of the medium the
        // segment ray[i].dst crosses. The object gap is excluded: it is unchanged by a
        // perturbation downstream of the first surface, and is infinite at infinite
        // conjugates.
        // The image interface has no following gap, so its Indx is null; its dst is zero.
        for (int i = 1; i < pkg.ray.size(); i++)
            if (path.get(i).Indx != null)
                sigma += path.get(i).Indx * pkg.ray.get(i).dst;
        int last = pkg.ray.size() - 1;
        var image = pkg.ray.get(last);
        return new Path(sigma, image.p.x, image.p.y, image.d.x, image.d.y,
                path.get(last - 1).Indx);
    }

    private static RayPkg trace(OpticalModel m, Vector3 pt0, Vector3 dir0, double wvl) {
        var options = new RayTraceOptions();
        options.check_apertures = false;
        options.first_surf = 1;
        options.last_surf = m.seq_model.get_num_surfaces() - 2;
        return RayTrace.trace(m.seq_model, pt0, dir0, wvl, options);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0)
            sagStep = Double.parseDouble(args[0]);
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(ContrastProbes.inputPath());
        var prescription = Prescription.build_prescription(specs, true);
        double[] fields = {0.0, 0.707, 1.0};
        var m = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, fields, false, VigType.SetPupil, true, 0);
        double wvl = m.seq_model.central_wavelength();
        var path = m.seq_model.path(wvl, null, null, 1);

        System.out.printf("Zeiss Otus ML 50mm f/1.4 (JP2026-105585 Ex.1), wvl = %.1f nm%n", wvl);
        System.out.printf("%d surfaces, image-space index %.6f%n%n",
                m.seq_model.get_num_surfaces(), path.get(path.size() - 2).Indx);

        // Locate the even-polynomial aspheres. The model adds one surface per
        // prescription surface after the object, so model index = prescription index + 1,
        // and the profile's coefficient array is the prescription's own array by
        // reference, which is what lets a parameter be perturbed in place.
        var aspheres = new ArrayList<Integer>();
        for (int j = 0; j < prescription._surface_list.size(); j++) {
            var s = prescription._surface_list.get(j);
            if (s.is_aspheric() && !s.is_radial_asphere()
                    && m.seq_model.ifcs.get(j + 1).profile instanceof EvenPolynomial)
                aspheres.add(j + 1);
        }
        if (aspheres.isEmpty())
            throw new IllegalStateException("no even-polynomial asphere in this prescription");

        for (int surface : aspheres) {
            var profile = (EvenPolynomial) m.seq_model.ifcs.get(surface).profile;
            var spec = prescription._surface_list.get(surface - 1);
            report(m, path, wvl, surface, profile, spec);
        }
    }

    private static void report(OpticalModel m, List<PathSeg> path, double wvl,
                               int surface, EvenPolynomial profile, SurfaceType spec) {
        double[] coefs = spec.get_aspheric_coeffs();
        System.out.printf("=== model surface %d: r = %.4f, ec = %.6f, %d coefficients%n",
                surface, profile.r(), profile.ec(), coefs.length);

        var parameters = new ArrayList<Parameter>();
        parameters.add(new Parameter() {
            public String name() { return "cv"; }
            public double get() { return profile.cv; }
            public void set(double v) { profile.cv = v; profile.update(); }
            public double sagDerivative(double u) {
                // d/dc of c*u/(1 + l), l = sqrt(1 - ec*c^2*u). Feder's dPi/dc is
                // W01*u/[l(1+l)], which is W01 times this.
                double l = Math.sqrt(1.0 - profile.ec() * profile.cv * profile.cv * u);
                return u / (l * (1.0 + l));
            }
        });
        parameters.add(new Parameter() {
            public String name() { return "cc"; }
            public double get() { return profile.cc; }
            public void set(double v) { profile.cc = v; profile.update(); }
            public double sagDerivative(double u) {
                // d/dec of c*u/(1 + l); ec = cc + 1 so d/dcc is the same. Feder's
                // dPi/dK is W01*c*f^2/(2l) with f the conic sag, which equals this.
                double c = profile.cv;
                double l = Math.sqrt(1.0 - profile.ec() * c * c * u);
                return c * c * c * u * u / (2.0 * l * (1.0 + l) * (1.0 + l));
            }
        });
        for (int i = 0; i < coefs.length; i++) {
            final int index = i;
            parameters.add(new Parameter() {
                public String name() { return "coefs[" + index + "] (u^" + (index + 1) + ")"; }
                public double get() { return coefs[index]; }
                public void set(double v) { coefs[index] = v; profile.update(); }
                public double sagDerivative(double u) { return Math.pow(u, index + 1); }
            });
        }

        var to = new org.redukti.rayoptics.raytr.TraceOptions();
        to.check_apertures = false;
        to.apply_vignetting = false;
        to.pupil_type = PupilType.REL_PUPIL;

        var fields = m.optical_spec.fov.fields;
        double[][] rays = {{0, 0.5, 0.0}, {0, 0.0, 0.9}, {1, 0.5, 0.0}, {2, 0.0, 0.85}};

        for (double[] spot : rays) {
            var field = fields[(int) spot[0]];
            double[] pupil = {spot[1], spot[2]};
            var coord = m.optical_spec.ray_start_from_osp(pupil, field, PupilType.REL_PUPIL);
            Vector3 pt0 = coord.pt;
            Vector3 dir0 = coord.dir;
            if (dir0.z * m.seq_model.z_dir.get(0).value < 0)
                dir0 = dir0.negate();

            RayPkg base;
            try {
                base = trace(m, pt0, dir0, wvl);
            } catch (Exception e) {
                System.out.printf("  field %.3f pupil (%.2f,%.2f): trace failed, %s%n",
                        field.y, pupil[0], pupil[1], e.getClass().getSimpleName());
                continue;
            }
            var reference = measure(base, path);
            var incidence = base.ray.get(surface).p;
            double u = incidence.x * incidence.x + incidence.y * incidence.y;
            double n0 = path.get(surface - 1).Indx;
            double n1 = path.get(surface).Indx;
            double w01 = n0 * base.ray.get(surface - 1).d.z - n1 * base.ray.get(surface).d.z;

            System.out.printf("  field %.3f  pupil (%.2f,%.2f)   u = %.6f mm^2   "
                            + "W01 = %.9f   Sigma = %.9f mm%n",
                    field.y, pupil[0], pupil[1], u, w01, reference.sigma);
            System.out.println("    parameter             analytic dPi/dp      finite difference"
                    + "     rel err    (dSigma/dp         image-plane term)");

            for (var parameter : parameters) {
                double dsag = parameter.sagDerivative(u);
                if (dsag == 0.0 || !Double.isFinite(dsag))
                    continue;
                double analytic = w01 * dsag;
                double h = sagStep / Math.abs(dsag);
                double original = parameter.get();
                Path plus, minus;
                try {
                    parameter.set(original + h);
                    plus = measure(trace(m, pt0, dir0, wvl), path);
                    parameter.set(original - h);
                    minus = measure(trace(m, pt0, dir0, wvl), path);
                } catch (Exception e) {
                    parameter.set(original);
                    System.out.printf("    %-20s  perturbed trace failed (%s)%n",
                            parameter.name(), e.getClass().getSimpleName());
                    continue;
                } finally {
                    parameter.set(original);
                }

                double dSigma = (plus.sigma - minus.sigma) / (2.0 * h);
                // Feder Eq. 5.13: dSigma = N'(X' dx' + Y' dy') + dPi, with the image-space
                // direction cosines and index taken on the unperturbed ray.
                double imageTerm = reference.nImage
                        * (reference.dirX * (plus.x - minus.x) + reference.dirY * (plus.y - minus.y))
                        / (2.0 * h);
                double fd = dSigma - imageTerm;
                double relative = analytic == 0.0 ? Double.NaN
                        : Math.abs(fd - analytic) / Math.abs(analytic);
                System.out.printf("    %-20s  %+.12e   %+.12e   %8.1e   (%+.6e  %+.6e)%n",
                        parameter.name(), analytic, fd, relative, dSigma, imageTerm);
            }
            System.out.println();
        }
    }
}
