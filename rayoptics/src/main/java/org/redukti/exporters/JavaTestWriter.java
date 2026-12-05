// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.exporters;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Emits a JUnit regression test that builds a model and asserts it against
 * reference values captured from upstream ray-optics.
 * <p>
 * The model half comes from {@link JavaModelWriter}, so the system under test is
 * the same one the Python side described. The reference values are inlined as
 * literals rather than loaded from a fixture at run time: when a change moves a
 * number, the diff names the quantity and shows the delta, which is how the
 * ZeissOtus regeneration stayed reviewable.
 * <p>
 * Regenerate rather than edit. Values are grouped into separate test methods so
 * a failure says which layer moved - first order, paraxial, vignetting or Seidel
 * - instead of stopping at the first bad assertion.
 */
public class JavaTestWriter {

    /** Relative tolerance for quantities that are analytic on both sides. */
    private static final String EXACT_TOL = "1.0e-12";
    /**
     * Vignetting factors come from an iterated search - SecantSolver here
     * against scipy's newton upstream - so they agree to about 1e-8 rather than
     * to the last bit. Compare them as converging to the same root.
     */
    private static final String SOLVER_TOL = "1.0e-6";
    /**
     * Absolute tolerance, in waves, between Feder's OPD and ours when both use the same
     * launches and reference sphere.
     */
    private static final String SAME_LAUNCH_TOL = "1e-8";
    /**
     * Ray data cannot be compared more tightly than the starting ray it is
     * traced from, and that starting ray comes from two iterated results.
     * trace_base aims through Field.aim_info, which iterate_ray solves for, and
     * scales the pupil by the vignetting factors, which calc_vignetted_ray
     * solves for. Neither agrees with upstream beyond solver tolerance.
     * <p>
     * The residual propagates linearly rather than amplifying. On the Otus outer
     * field, vuy differs by 6.7e-8 relative, so the vignetted pupil coordinate
     * differs by 3.4e-8, which over a 17.5mm entrance pupil radius is 5.9e-7mm
     * of ray height - and the largest observed ray position difference is
     * 5.7e-7. op_delta differs by at most a few times 1e-9 relative.
     * <p>
     * 1e-6 sits about an order of magnitude above that, and still pins the
     * kernel: a defect in bend, reflect, the intersections or the transforms
     * moves ray data by far more than this.
     */
    private static final String RAY_TOL = "1.0e-6";

    private final String package_name;
    private final String class_name;
    private final String source_description;

    public JavaTestWriter(String package_name, String class_name, String source_description) {
        this.package_name = package_name;
        this.class_name = class_name;
        this.source_description = source_description;
    }

    public String write(ModelSpec spec, Map<String, String> reference) {
        var sb = new StringBuilder();
        preamble(sb);
        model(spec, sb);
        first_order(reference, sb);
        paraxial(reference, sb);
        vignetting(reference, sb);
        chief_ray_aiming(reference, sb);
        ray_trace(reference, sb);
        aberration_fans(reference, sb);
        feder_opd_fans(spec, reference, sb);
        seidel(reference, sb);
        sb.append("}\n");
        return sb.toString();
    }

    private void preamble(StringBuilder sb) {
        sb.append("package ").append(package_name).append(";\n\n")
          .append("import org.junit.jupiter.api.Assertions;\n")
          .append("import org.junit.jupiter.api.Test;\n")
          .append("import org.redukti.rayoptics.elem.profiles.EvenPolynomial;\n")
          .append("import org.redukti.rayoptics.elem.profiles.RadialPolynomial;\n")
          .append("import org.redukti.rayoptics.analysis.TransverseRayAberrationAnalysis;\n")
          .append("import org.redukti.rayoptics.analysis.WavefrontAberrationAnalysis;\n")
          .append("import org.redukti.rayoptics.optical.OpticalModel;\n")
          .append("import org.redukti.rayoptics.parax.ThirdOrder;\n")
          .append("import org.redukti.rayoptics.parax.ThirdOrderData;\n")
          .append("import org.redukti.rayoptics.raytr.Trace;\n")
          .append("import org.redukti.rayoptics.raytr.TraceOptions;\n")
          .append("import org.redukti.rayoptics.raytr.VigCalc;\n")
          .append("import org.redukti.rayoptics.seq.SurfaceData;\n")
          .append("import org.redukti.rayoptics.specs.FieldSpec;\n")
          .append("import org.redukti.rayoptics.specs.ImageKey;\n")
          .append("import org.redukti.rayoptics.specs.PupilSpec;\n")
          .append("import org.redukti.rayoptics.specs.ValueKey;\n")
          .append("import org.redukti.rayoptics.specs.WvlSpec;\n")
          .append("import org.redukti.rayoptics.specs.WvlWt;\n")
          .append("import org.redukti.rayoptics.util.Pair;\n\n")
          .append("/**\n")
          .append(" * Upstream regression test for ").append(source_description).append(".\n")
          .append(" * <p>\n")
          .append(" * Generated by ").append(JavaTestWriter.class.getSimpleName())
          .append(" - do not edit, regenerate.\n")
          .append(" * Reference values were captured from upstream ray-optics running the\n")
          .append(" * equivalent generated Python model.\n")
          .append(" */\n")
          .append("public class ").append(class_name).append(" {\n\n")
          .append("    /** Relative tolerance, floored so near-zero values do not demand exactness. */\n")
          .append("    private static void assertClose(String what, double expected, double actual, double rel) {\n")
          .append("        double tol = Math.max(rel, Math.abs(expected) * rel);\n")
          .append("        Assertions.assertEquals(expected, actual, tol, what);\n")
          .append("    }\n\n");
    }

    private void model(ModelSpec spec, StringBuilder sb) {
        var body = new JavaModelWriter(package_name, class_name).write(spec);
        // reuse the builder body, re-indented as a private helper
        int start = body.indexOf("    public static OpticalModel build() {");
        int end = body.lastIndexOf("    }\n");
        sb.append("    private static OpticalModel build() {\n")
          .append(body, body.indexOf('\n', start) + 1, end)
          .append("    }\n\n");
    }

    private void first_order(Map<String, String> ref, StringBuilder sb) {
        sb.append("    @Test\n")
          .append("    public void first_order_data() {\n")
          .append("        var fod = build().optical_spec.parax_data.fod;\n");
        for (var e : sorted(ref, "fod.").entrySet()) {
            var name = e.getKey().substring("fod.".length());
            sb.append("        assertClose(\"fod.").append(name).append("\", ")
              .append(literal(e.getValue())).append(", fod.").append(name)
              .append(", ").append(EXACT_TOL).append(");\n");
        }
        sb.append("    }\n\n");
    }

    private void paraxial(Map<String, String> ref, StringBuilder sb) {
        sb.append("    @Test\n")
          .append("    public void paraxial_rays() {\n")
          .append("        var pd = build().optical_spec.parax_data;\n");
        for (var tag : new String[]{"ax", "pr"}) {
            var accessor = tag.equals("ax") ? "pd.ax_ray" : "pd.pr_ray";
            for (var e : sorted(ref, tag + ".").entrySet()) {
                var parts = e.getKey().split("\\.");
                var index = parts[1];
                var field = parts[2];
                sb.append("        assertClose(\"").append(e.getKey()).append("\", ")
                  .append(literal(e.getValue())).append(", ").append(accessor)
                  .append(".get(").append(index).append(").").append(field)
                  .append(", ").append(EXACT_TOL).append(");\n");
            }
        }
        sb.append("    }\n\n");
    }

    private void vignetting(Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "fld.");
        if (entries.isEmpty())
            return;
        sb.append("    @Test\n")
          .append("    public void vignetting_factors() {\n")
          .append("        var fields = build().optical_spec.fov.fields;\n");
        for (var e : entries.entrySet()) {
            var parts = e.getKey().split("\\.");
            sb.append("        assertClose(\"").append(e.getKey()).append("\", ")
              .append(literal(e.getValue())).append(", fields[").append(parts[1])
              .append("].").append(parts[2])
              .append(", ").append(SOLVER_TOL).append(");\n");
        }
        sb.append("    }\n\n");
    }

    /**
     * Pins the chief ray aiming result per field. For a wide angle model this is
     * the only assertion that reaches find_real_enp_rev1 directly - vignetting
     * depends on it, but only at solver tolerance, so a regression there could
     * otherwise slip through.
     * <p>
     * Upstream overloads aim_info: a scalar z_enp in wide angle mode, an x,y aim
     * point otherwise. Beam42 splits it into Field.z_enp and Field.aim_info, so
     * the key that was recorded selects which one to check.
     */
    private void chief_ray_aiming(Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "aim.");
        if (entries.isEmpty())
            return;
        sb.append("    @Test\n")
          .append("    public void chief_ray_aiming() {\n")
          .append("        var fields = build().optical_spec.fov.fields;\n");
        for (var e : entries.entrySet()) {
            var parts = e.getKey().split("\\.");
            var index = parts[1];
            var what = parts[2];
            if (what.equals("z_enp")) {
                sb.append("        Assertions.assertNotNull(fields[").append(index)
                  .append("].z_enp, \"").append(e.getKey()).append(" - expected wide angle aiming\");\n")
                  .append("        assertClose(\"").append(e.getKey()).append("\", ")
                  .append(literal(e.getValue())).append(", fields[").append(index)
                  .append("].z_enp, ").append(SOLVER_TOL).append(");\n");
            }
            else {
                var component = what.equals("x") ? "0" : "1";
                sb.append("        Assertions.assertNotNull(fields[").append(index)
                  .append("].aim_info, \"").append(e.getKey()).append(" - expected paraxial aiming\");\n")
                  .append("        assertClose(\"").append(e.getKey()).append("\", ")
                  .append(literal(e.getValue())).append(", fields[").append(index)
                  .append("].aim_info[").append(component).append("], ")
                  .append(SOLVER_TOL).append(");\n");
            }
        }
        sb.append("    }\n\n");
    }

    /**
     * Transverse ray aberration and OPD along the x and y pupil fans, per field
     * and wavelength. These are what the optimizer's ray-aberration and MTF
     * goals are built on, so they are the layer where a regression would show up
     * as a moved optimum rather than as an obviously wrong number.
     * <p>
     * The pupil coordinate is asserted alongside each value. Failed rays are
     * dropped rather than padded on the Java side, so if a ray that traced when
     * the reference was captured later fails, the fans stop being index aligned
     * - checking the pupil makes that surface as a failure instead of silently
     * comparing different rays.
     */
    private void aberration_fans(Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "fan.");
        if (entries.isEmpty())
            return;
        // fan.<field>.<wavelength>.<xy>.<ray>.<quantity>
        Map<String, Map<Integer, double[]>> fans = new LinkedHashMap<>();
        for (var e : entries.entrySet()) {
            var p = e.getKey().split("\\.");
            var fan_key = p[1] + "." + p[2] + "." + p[3];
            var ray = Integer.parseInt(p[4]);
            var slot = switch (p[5]) {
                case "pupil" -> 0;
                case "t_abr" -> 1;
                case "opd" -> 2;
                default -> throw new IllegalArgumentException("Unknown fan quantity " + p[5]);
            };
            fans.computeIfAbsent(fan_key, k -> new java.util.TreeMap<>())
                .computeIfAbsent(ray, k -> new double[3])[slot] = Double.parseDouble(e.getValue());
        }

        sb.append("    @Test\n")
          .append("    public void aberration_fans() {\n")
          .append("        var opm = build();\n")
          .append("        var options = new TraceOptions();\n");
        for (var fan : fans.entrySet()) {
            var p = fan.getKey().split("\\.");
            var fi = p[0];
            var wi = p[1];
            var xy = p[2];
            var tag = "f" + fi + "w" + wi + "xy" + xy;
            sb.append("\n        var abr").append(tag)
              .append(" = TransverseRayAberrationAnalysis.eval_abr_fan(opm, ").append(fi)
              .append(", ").append(xy).append(", ").append(fan.getValue().size())
              .append(", false, options).fans.get(").append(wi).append(");\n")
              .append("        var opd").append(tag)
              .append(" = WavefrontAberrationAnalysis.eval_opd_fan(opm, ").append(fi)
              .append(", ").append(xy).append(", ").append(fan.getValue().size())
              .append(", false, options).fans.get(").append(wi).append(");\n")
              .append("        Assertions.assertEquals(").append(fan.getValue().size())
              .append(", abr").append(tag).append(".fan_y.size(), \"fan ").append(fan.getKey())
              .append(" ray count\");\n");
            for (var ray : fan.getValue().entrySet()) {
                var i = ray.getKey();
                var v = ray.getValue();
                var label = "fan." + fan.getKey() + "." + i;
                sb.append("        assertClose(\"").append(label).append(".pupil\", ")
                  .append(JavaModelWriter.num(v[0])).append(", abr").append(tag)
                  .append(".fan_x.get(").append(i).append("), ").append(SOLVER_TOL).append(");\n")
                  .append("        assertClose(\"").append(label).append(".t_abr\", ")
                  .append(JavaModelWriter.num(v[1])).append(", abr").append(tag)
                  .append(".fan_y.get(").append(i).append("), ").append(SOLVER_TOL).append(");\n")
                  .append("        assertClose(\"").append(label).append(".opd\", ")
                  .append(JavaModelWriter.num(v[2])).append(", opd").append(tag)
                  .append(".fan_y.get(").append(i).append("), ").append(SOLVER_TOL).append(");\n");
            }
        }
        sb.append("    }\n\n");
    }

    /**
     * The same OPD values again, computed through Feder's trace and characteristic
     * function instead of ours.
     * <p>
     * The reference values were captured from upstream ray-optics, so this measures the
     * Feder implementation against something independent of it rather than against our own
     * OPD code. {@code FederOpdComparison} reuses the launches and reference
     * sphere ray-optics aimed, so what the two can differ by is the wave aberration
     * calculation alone.
     * <p>
     * At {@link #SOLVER_TOL}, for the reason the ray data uses it: Feder is traced from the
     * same iterated launches, so it cannot agree with upstream more tightly than they do.
     * Against our own OPD from the same launches the agreement is a few times 1e-9 waves,
     * and each fan asserts that at {@link #SAME_LAUNCH_TOL}.
     * <p>
     * Emitted only where every surface is within Feder's form, which is a conic plus a
     * series in even powers of the aperture starting at r^4. An even A2 asphere carries an
     * r^2 term Feder's series has no slot for, and a radial asphere carries odd powers he
     * does not admit at all; both are skipped until the implementation covers them, rather
     * than approximated. Only the reference wavelength is asserted: trace_fan centres every
     * wavelength's sphere on the central one's image point, which is not the chief ray's own
     * intercept at any other wavelength.
     */
    private void feder_opd_fans(ModelSpec spec, Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "fan.");
        if (entries.isEmpty())
            return;
        var outside = feder_unsupported_surfaces(spec);
        if (!outside.isEmpty()) {
            sb.append("    // No feder_opd_fans: surface")
              .append(outside.size() > 1 ? "s " : " ")
              .append(String.join(", ", outside))
              .append(outside.size() > 1 ? " are " : " is ")
              .append("outside Feder's conic plus\n")
              .append("    // even series in r^4 and up. Regenerate once the feder package covers\n")
              .append("    // an r^2 term and odd powers.\n\n");
            return;
        }

        // fan.<field>.<wavelength>.<xy>.<ray>.opd, reference wavelength only
        var reference_wavelength = Integer.toString(spec.reference_wavelength_index());
        Map<String, Map<Integer, String>> fans = new LinkedHashMap<>();
        for (var e : entries.entrySet()) {
            var p = e.getKey().split("\\.");
            if (!p[5].equals("opd") || !p[2].equals(reference_wavelength))
                continue;
            fans.computeIfAbsent(p[1] + "." + p[3], k -> new TreeMap<>())
                .put(Integer.parseInt(p[4]), e.getValue());
        }
        if (fans.isEmpty())
            return;

        sb.append("    @Test\n")
          .append("    public void feder_opd_fans() {\n")
          .append("        var opm = build();\n")
          .append("        var options = new TraceOptions();\n")
          .append("        var coefs = feder_coefficients();\n");
        for (var fan : fans.entrySet()) {
            var p = fan.getKey().split("\\.");
            var fi = p[0];
            var xy = p[1];
            var tag = "f" + fi + "xy" + xy;
            sb.append("\n        var opd").append(tag)
              .append(" = WavefrontAberrationAnalysis.eval_opd_fan(opm, ").append(fi)
              .append(", ").append(xy).append(", ").append(fan.getValue().size())
              .append(", false, options).fans.get(").append(reference_wavelength).append(");\n")
              .append("        var feder").append(tag)
              .append(" = FederOpdComparison.evaluate(opm, opd").append(tag)
              .append(", FederOpdComparison.referenceGeometry(opm, ").append(fi).append("), coefs);\n")
              .append("        Assertions.assertArrayEquals(opd").append(tag)
              .append(".fan_y.stream().mapToDouble(Double::doubleValue).toArray(),\n")
              .append("                feder").append(tag).append(", ").append(SAME_LAUNCH_TOL)
              .append(", \"same-launch OPD ").append(tag).append("\");\n")
              .append("        Assertions.assertEquals(").append(fan.getValue().size())
              .append(", feder").append(tag).append(".length, \"feder fan ")
              .append(fan.getKey()).append(" ray count\");\n");
            for (var ray : fan.getValue().entrySet()) {
                sb.append("        assertClose(\"feder.").append(fi).append('.')
                  .append(reference_wavelength).append('.').append(xy).append('.')
                  .append(ray.getKey()).append(".opd\", ").append(literal(ray.getValue()))
                  .append(", feder").append(tag).append('[').append(ray.getKey())
                  .append("], ").append(SOLVER_TOL).append(");\n");
            }
        }
        sb.append("    }\n\n");
        feder_coefficients(spec, sb);
    }

    /**
     * Prescription surfaces whose shape Feder's equations do not cover, as the numbers the
     * prescription gives them.
     */
    private List<String> feder_unsupported_surfaces(ModelSpec spec) {
        var outside = new ArrayList<String>();
        var surfaces = spec.prescription._surfaces;
        for (int i = 0; i < surfaces.length; i++) {
            if (surfaces[i].is_radial_asphere())
                outside.add((i + 1) + " (radial)");
            else if (surfaces[i].is_even_a2_asphere())
                outside.add((i + 1) + " (even A2)");
        }
        return outside;
    }

    /**
     * The deformation coefficients {@code FederSystem.fromModel} requires, indexed by model
     * surface. A prescription surface is one further along, the model carrying an object
     * interface before it, and a null row means the surface is a plain conic.
     */
    private void feder_coefficients(ModelSpec spec, StringBuilder sb) {
        var surfaces = spec.prescription._surfaces;
        sb.append("    private static double[][] feder_coefficients() {\n")
          .append("        var coefs = new double[").append(surfaces.length + 2)
          .append("][];\n");
        for (int i = 0; i < surfaces.length; i++) {
            if (!surfaces[i].is_aspheric())
                continue;
            sb.append("        coefs[").append(i + 1).append("] = ")
              .append(JavaModelWriter.array(surfaces[i].get_aspheric_coeffs()))
              .append(";\n");
        }
        sb.append("        return coefs;\n")
          .append("    }\n\n");
    }

    /**
     * Full ray segments through every surface, per field and pupil point.
     * <p>
     * This is the only assertion that reaches the trace kernel directly - bend,
     * reflect, the surface intersections and the per-surface transforms.
     * Everything else exercises those through aggregates, where a defect shows
     * up indirectly if at all.
     * <p>
     * Emitted as one test method per ray rather than one for all of them. A
     * single method holding every assertion would run to thousands of
     * statements and risk the 64KB limit on compiled method size; splitting
     * also means a failure names which ray diverged.
     */
    private void ray_trace(Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "ray.");
        if (entries.isEmpty())
            return;
        // group by field.pupil
        Map<String, Map<String, String>> rays = new LinkedHashMap<>();
        for (var e : entries.entrySet()) {
            var rest = e.getKey().substring("ray.".length());
            var p = rest.split("\\.", 3);
            rays.computeIfAbsent(p[0] + "." + p[1], k -> new LinkedHashMap<>())
                .put(p[2], e.getValue());
        }

        for (var ray : rays.entrySet()) {
            var ids = ray.getKey().split("\\.");
            var fi = ids[0];
            var pi = ids[1];
            var values = ray.getValue();
            var pupil_x = values.get("pupil.x");
            var pupil_y = values.get("pupil.y");
            var segments = values.get("num_segments");
            if (pupil_x == null || pupil_y == null || segments == null)
                throw new IllegalStateException("Incomplete ray reference for " + ray.getKey());

            sb.append("    @Test\n")
              .append("    public void ray_trace_f").append(fi).append("_p").append(pi).append("() {\n")
              .append("        var opm = build();\n")
              .append("        var fld = opm.optical_spec.fov.fields[").append(fi).append("];\n")
              .append("        var wvl = opm.seq_model.central_wavelength();\n")
              .append("        var pkg = Trace.trace_base(opm, new double[]{")
              .append(literal(pupil_x)).append(", ").append(literal(pupil_y))
              .append("}, fld, wvl, new TraceOptions());\n")
              .append("        Assertions.assertEquals(").append(segments)
              .append(", pkg.ray.size(), \"ray.").append(ray.getKey()).append(" segment count\");\n")
              .append("        assertClose(\"ray.").append(ray.getKey()).append(".op_delta\", ")
              .append(literal(values.get("op_delta"))).append(", pkg.op_delta, ")
              .append(RAY_TOL).append(");\n");

            int count = Integer.parseInt(segments);
            for (int si = 0; si < count; si++) {
                sb.append("        var s").append(si).append(" = pkg.ray.get(").append(si).append(");\n");
                for (var part : new String[][]{{"p", "p"}, {"d", "d"}, {"n", "nrml"}}) {
                    for (var axis : new String[]{"x", "y", "z"}) {
                        var key = si + "." + part[0] + "." + axis;
                        var v = values.get(key);
                        if (v == null)
                            continue;
                        sb.append("        assertClose(\"ray.").append(ray.getKey()).append('.').append(key)
                          .append("\", ").append(literal(v)).append(", s").append(si)
                          .append('.').append(part[1]).append('.').append(axis)
                          .append(", ").append(RAY_TOL).append(");\n");
                    }
                }
                var dst = values.get(si + ".dst");
                if (dst != null) {
                    sb.append("        assertClose(\"ray.").append(ray.getKey()).append('.').append(si)
                      .append(".dst\", ").append(literal(dst)).append(", s").append(si)
                      .append(".dst, ").append(RAY_TOL).append(");\n");
                }
            }
            sb.append("    }\n\n");
        }
    }

    private void seidel(Map<String, String> ref, StringBuilder sb) {
        var entries = sorted(ref, "seidel.");
        if (entries.isEmpty())
            return;
        // group by row label: "11", "11.asp", "sum"
        Map<String, double[]> rows = new LinkedHashMap<>();
        for (var e : entries.entrySet()) {
            var rest = e.getKey().substring("seidel.".length());
            int split = rest.lastIndexOf('.');
            var row = rest.substring(0, split);
            var col = rest.substring(split + 1);
            rows.computeIfAbsent(row, k -> new double[5])[column_index(col)] =
                    Double.parseDouble(e.getValue());
        }
        sb.append("    @Test\n")
          .append("    public void seidel_coefficients() {\n")
          .append("        var opm = build();\n")
          .append("        var third_order = ThirdOrder.compute_third_order(opm);\n")
          .append("        double[] sum = new double[5];\n")
          .append("        for (ThirdOrderData d : third_order.values()) {\n")
          .append("            accumulate(sum, d.seidel());\n")
          .append("            if (d.has_aspheric())\n")
          .append("                accumulate(sum, d.aspheric());\n")
          .append("        }\n");
        for (var e : rows.entrySet()) {
            var row = e.getKey();
            var v = e.getValue();
            if (row.equals("sum")) {
                emit_row(sb, "seidel.sum", "sum", v);
            }
            else if (row.endsWith(".asp")) {
                var surf = row.substring(0, row.length() - ".asp".length());
                sb.append("        var asp").append(surf)
                  .append(" = third_order.get(").append(surf).append(").aspheric();\n");
                emit_row(sb, "seidel." + row, "asp" + surf, v);
            }
            else {
                sb.append("        var s").append(row)
                  .append(" = third_order.get(").append(row).append(").seidel();\n");
                emit_row(sb, "seidel." + row, "s" + row, v);
            }
        }
        sb.append("    }\n\n")
          .append("    private static void accumulate(double[] into, double[] add) {\n")
          .append("        for (int i = 0; i < into.length; i++)\n")
          .append("            into[i] += add[i];\n")
          .append("    }\n\n");
    }

    private void emit_row(StringBuilder sb, String label, String var, double[] v) {
        String[] names = {"S-I", "S-II", "S-III", "S-IV", "S-V"};
        for (int i = 0; i < 5; i++) {
            sb.append("        assertClose(\"").append(label).append(' ').append(names[i])
              .append("\", ").append(JavaModelWriter.num(v[i])).append(", ")
              .append(var).append('[').append(i).append("], ").append(EXACT_TOL).append(");\n");
        }
    }

    private static int column_index(String col) {
        return switch (col) {
            case "S-I" -> 0;
            case "S-II" -> 1;
            case "S-III" -> 2;
            case "S-IV" -> 3;
            case "S-V" -> 4;
            default -> throw new IllegalArgumentException("Unknown Seidel column " + col);
        };
    }

    /** Entries with the given prefix, ordered by surface index where present. */
    private static Map<String, String> sorted(Map<String, String> ref, String prefix) {
        Map<String, String> out = new TreeMap<>(JavaTestWriter::compare_keys);
        for (var e : ref.entrySet()) {
            if (e.getKey().startsWith(prefix))
                out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** Sorts numeric path segments numerically so surface 10 follows surface 9. */
    private static int compare_keys(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.min(pa.length, pb.length); i++) {
            int c;
            if (pa[i].matches("\\d+") && pb[i].matches("\\d+"))
                c = Integer.compare(Integer.parseInt(pa[i]), Integer.parseInt(pb[i]));
            else
                c = pa[i].compareTo(pb[i]);
            if (c != 0)
                return c;
        }
        return Integer.compare(pa.length, pb.length);
    }

    /** Python repr of a float parses as a Java literal once suffixed. */
    private static String literal(String value) {
        return JavaModelWriter.num(Double.parseDouble(value));
    }
}
