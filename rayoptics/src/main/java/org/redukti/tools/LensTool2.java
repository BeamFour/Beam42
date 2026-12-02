// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.tools;

import org.redukti.analysis.*;
import org.redukti.exporters.ZemaxExporter;
import org.redukti.importers.obench.ObenchFetcher;
import org.redukti.importers.obench.OpticalBenchDataImporter;
import org.redukti.mathlib.M;
import org.redukti.feder.optim.FederOptimizer;
import org.redukti.optim.OptimizationPipeline;
import org.redukti.optim.OptimizationTrial;
import org.redukti.optim.SolveStop;
import org.redukti.optim.Var;
import org.redukti.plotter.ContrastPupilMapPlot;
import org.redukti.plotter.GeoMTFByFieldPlot;
import org.redukti.plotter.GeoMTFPlot;
import org.redukti.plotter.PupilMapPlot;
import org.redukti.plotter.RayAberrationPlot;
import org.redukti.plotter.SpotDiagram;
import org.redukti.rayoptics.analysis.*;
import org.redukti.layout.Layout2D;
import org.redukti.layout.LayoutOptions;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.parax.FirstOrderData;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.specs.FieldSnapshot;
import org.redukti.rayoptics.util.Orientation;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;
import org.redukti.spec.VigType;
import org.redukti.util.Args;
import org.redukti.util.Helper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

public class LensTool2 {

    /**
     * Vignetting for the LAYOUT diagrams, whatever the analysis uses.
     *
     * <p>A layout draws the rim rays of each bundle, so it needs the factors that say where
     * the bundle actually ends: without them the drawn rays are the nominal pupil's, which
     * on a wide angle lens is not the bundle the apertures pass. This is why the layout has
     * always set its own vignetting rather than following --vig-type.
     */
    private static final VigType LAYOUT_VIG_TYPE = VigType.SetPupil;

    /**
     * Vignetting for the routine airspace optimization (--optimize), which is not the
     * analysis setting: a merit function wants a ray set that keeps its sensitivity to the
     * variables rather than one that measures the lens exactly, and the vignetted bundle
     * gives that for fewer rays. A [trial n] states its own, defaulting the same way
     * through OptimizationBuilder.
     */
    private static final VigType OPTIMIZATION_VIG_TYPE = VigType.SetPupil;

    public static OpticalBenchDataImporter.LensSpecifications getSpecsFromFile(String specfile) throws Exception {
        OpticalBenchDataImporter.LensSpecifications specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_file(specfile);
        return specs;
    }

    /**
     * When --patent is used, downloads the prescription from the Optical Bench and
     * saves it next to the other output, so that everything downstream - including
     * the output file names - works exactly as it does for a local specfile, and
     * the source the report was built from is kept alongside the report.
     *
     * @return false if the lens could not be fetched, having already reported why
     */
    private static boolean resolveSpecfile(Args arguments) {
        if (arguments.patent == null)
            return true;
        String url = ObenchFetcher.urlFor(arguments.patent, arguments.example);
        try {
            String content = ObenchFetcher.fetch(arguments.patent, arguments.example);
            Path target = Path.of(arguments.outdir,
                    ObenchFetcher.fileNameFor(arguments.patent, arguments.example));
            Files.createDirectories(target.toAbsolutePath().getParent());
            Files.writeString(target, content);
            arguments.specfile = target.toString();
            System.out.println("Fetched " + url);
            System.out.println("Saved " + target);
            return true;
        }
        catch (ObenchFetcher.NotFoundException e) {
            System.err.println(e.getMessage());
            return false;
        }
        catch (Exception e) {
            System.err.println("Could not fetch " + url + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Reads the prescription text, optionally running the glass type matcher over it
     * first. The matched prescription is used for this run only; it replaces the
     * input file just when --update-specfile asks for that.
     */
    private static String loadSpecText(Args arguments) throws Exception {
        Path specpath = Path.of(arguments.specfile);
        String text = Files.readString(specpath);
        if (!arguments.assign_glass_types)
            return text;
        var result = GlassFinder.enrich(text, arguments.force,
                arguments.index_line_value(), arguments.abbe_line_value());
        System.out.printf("Assigned %d glass types; %d ambiguous; %d unmatched%n",
                result.selected(), result.ambiguous(), result.unmatched());
        if (result.ambiguous() > 0)
            System.out.println("Ambiguous surfaces carry candidate= fields; pick one by hand for a better fit");
        if (arguments.update_specfile) {
            Files.writeString(specpath, result.text());
            System.out.println("Updated " + specpath);
        }
        return result.text();
    }
    public static Prescription createPrescription(OpticalBenchDataImporter.LensSpecifications specs, boolean use_glass_types, boolean d_line) {
        return Prescription.build_prescription(specs, use_glass_types, false, d_line);
    }
    public static Prescription createPrescription(OpticalBenchDataImporter.LensSpecifications specs, boolean use_glass_types, boolean weighted, boolean d_line) {
        return Prescription.build_prescription(specs, use_glass_types, weighted, d_line);
    }
    public static Prescription createPrescription(OpticalBenchDataImporter.LensSpecifications specs, boolean use_glass_types, double[] wvls, double[] wts) {
        return Prescription.build_prescription(specs,use_glass_types,wvls,wts);
    }
    public static OpticalModel createSystem(Prescription prescription, boolean fov_angle, VigType vig_type, boolean use_wideangle_aiming, double[] fields, int config) {
        return new RayOpticsModelBuilder(prescription).build_optical_model(fov_angle,fields,false,vig_type,use_wideangle_aiming,config);
    }

    /** Save analysis apertures without changing the prescription used to compute the analyses. */
    static Prescription prescriptionWithAnalysisApertures(Prescription prescription,
                                                          OpticalModel[] models, VigType vigType) throws Exception {
        var specs = new OpticalBenchDataImporter.LensSpecifications();
        specs.parse_buffer(prescription.to_opt_bench_str(new StringBuilder()).toString());
        var result = createPrescription(specs, true, prescription._wvls, prescription._wts);
        if (vigType != VigType.SetStopAperture && vigType != VigType.SetApertures
                && vigType != VigType.SetFnum)
            return result;
        var surfaces = result.get_surfaces();
        // Glass apertures are shared across configurations; the stop may vary.
        double[] sharedDiameters = new double[surfaces.length];
        for (var surface : surfaces) {
            if (surface.is_aperture_stop() && result.get_num_configurations() > 0
                    && surface._diameter_by_scenario == null) {
                surface._diameter_by_scenario = new double[models.length];
                java.util.Arrays.fill(surface._diameter_by_scenario, surface._diameter);
            }
        }
        for (int config = 0; config < models.length; config++) {
            var targets = new ArrayList<Integer>();
            for (int i = 0; i < surfaces.length; i++) {
                if (vigType != VigType.SetStopAperture || surfaces[i].is_aperture_stop())
                    targets.add(i);
            }
            result.update_apertures_from(models[config], config, null, targets,
                    Prescription.APERTURE_DECIMALS);
            for (int i : targets) {
                if (!surfaces[i].is_aperture_stop())
                    sharedDiameters[i] = Math.max(sharedDiameters[i], surfaces[i]._diameter);
            }
        }
        if (vigType != VigType.SetStopAperture) {
            for (int i = 0; i < surfaces.length; i++) {
                if (!surfaces[i].is_aperture_stop())
                    surfaces[i]._diameter = sharedDiameters[i];
            }
        }
        return result;
    }

    /** Record the source filename without its local filesystem path. */
    static String prescriptionOutput(Prescription prescription, String specFile) {
        var sb = prescription.to_opt_bench_str(new StringBuilder());
        sb.append("\n[notes]\n");
        sb.append("source prescription\t").append(escapeNote(Helper.getFilename(specFile))).append('\n');
        return sb.toString();
    }

    private static String escapeNote(String value) {
        return value.replace("\\", "\\\\").replace("\t", "\\t")
                .replace("\r", "\\r").replace("\n", "\\n");
    }

    public static void outputSpotAnalysis(SpotAnalysisResult.SpotResultsForField result, Path output_file, Double radius) throws Exception {
        if (output_file != null) {
            Helper.createOutputFile(output_file, new SpotDiagram(result).plot(radius));
        } else {
            System.out.println(new SpotDiagram(result).plot(radius));
        }
    }

    private static DecimalFormat decimalFormat = M.decimal_format();
    public static StringBuilder fodToMarkdown(FirstOrderData fod, StringBuilder sb) {
        sb.append("| parameter | value |\n");
        sb.append("| ---       | ---   |\n");
        return   sb.append("| effective_focal_length |" + decimalFormat.format(fod.efl) +
                "\n| back_focal_length | " + decimalFormat.format(fod.bfl) +
                "\n| optical_invariant | " + decimalFormat.format(fod.opt_inv) +
                "\n| object_distance | " + fod.obj_dist +
                "\n| image_distance | " + decimalFormat.format(fod.img_dist) +
                "\n| power | " + decimalFormat.format(fod.power) +
                "\n| pp1_H | " + decimalFormat.format(fod.pp1) +
                "\n| ppk_H' | " + decimalFormat.format(fod.ppk) +
                "\n| ffl_F | " + decimalFormat.format(fod.ffl) +
                "\n| fno | " + decimalFormat.format(fod.fno) +
                "\n| enp_dist_P | " + decimalFormat.format(fod.enp_dist) +
                "\n| enp_radius | " + decimalFormat.format(fod.enp_radius) +
                "\n| exp_dist_P' | " + decimalFormat.format(fod.exp_dist) +
                "\n| exp_radius | " + decimalFormat.format(fod.exp_radius) +
                "\n| m | " + decimalFormat.format(fod.m) +
                "\n| red | " + fod.red +
                "\n| n_obj | " + decimalFormat.format(fod.n_obj) +
                "\n| n_img | " + decimalFormat.format(fod.n_img) +
                "\n| img_ht | " + decimalFormat.format(fod.img_ht) +
                "\n| obj_ang | " + decimalFormat.format(fod.obj_ang) +
                "\n| obj_na | " + decimalFormat.format(fod.obj_na) +
                "\n| img_na | " + decimalFormat.format(fod.img_na) +
                "|\n");
    }

    public static StringBuilder spotResultsMarkdownTable(SpotAnalysisResult spotAnalysisResult, StringBuilder sb) {
        sb.append("| Field | Spot Mean Radius (µm) | Spot Max Radius (µm) |\n");
        sb.append("| ---   | ---              | ---             |\n");
        for (var result: spotAnalysisResult.spot_results) {
            sb.append(" | ").append(result.fld)
                    .append(" | ").append(decimalFormat.format(result.get_mean_radius()))
                    .append(" | ").append(decimalFormat.format(result.get_max_radius()))
                    .append("|\n");
        }
        return sb;
    }

    public static StringBuilder startREADME(OpticalBenchDataImporter.LensSpecifications specs) {
        Prescription prescription = Prescription.build_prescription(specs,true);
        return startREADME(prescription);
    }

    public static StringBuilder startREADME(Prescription prescription) {
        StringBuilder sb = prescription.to_markdown_str(new StringBuilder());
        return sb;
    }

    /** Use the final geometry, including optimized airspaces, with the weighted spectrum. */
    static Prescription createWeightedPrescription(Prescription prescription, boolean dLineOnly) throws Exception {
        var finalSpecs = new OpticalBenchDataImporter.LensSpecifications();
        finalSpecs.parse_buffer(prescription.to_opt_bench_str(new StringBuilder()).toString());
        return createPrescription(finalSpecs, true, true, dLineOnly);
    }

    public static StringBuilder addConfigLabelToREADME(StringBuilder sb, String label) {
        if (label != null)
            sb.append("# ").append(label).append("\n");
        return sb;
    }

    public static StringBuilder addLayoutsToREADME(StringBuilder sb, String scenario_filesuffix) {
        sb.append("## Layouts\n");
        sb.append(String.format("![Layout Elements](./layoutonly%s.svg)\n",scenario_filesuffix));
        sb.append(String.format("![Layout](./layout%s.svg)\n",scenario_filesuffix));
        return sb;
    }
    public static StringBuilder addSpotDiagramsToREADME(StringBuilder sb, String scenario_filesuffix) {
        sb.append("## Spot Diagrams\n");
        sb.append(String.format("![Spot Diagram Field 0.0](./spot%s.svg)\n", scenario_filesuffix));
        sb.append(String.format("![Spot Diagram Field 0.7](./spot-semi-skew%s.svg)\n", scenario_filesuffix));
        sb.append(String.format("![Spot Diagram Field 1.0](./spot-skew%s.svg)\n", scenario_filesuffix));
        return sb;
    }

    public static void addFodToREADME(StringBuilder sb, FirstOrderData fod) {
        sb.append("## Paraxial Parameters\n");
        fodToMarkdown(fod,sb);
    }

    public static void addSpotReportToREADME(StringBuilder sb, SpotAnalysisResult spotAnalysisResult) {
        sb.append("## Spot Analysis\n");
        spotResultsMarkdownTable(spotAnalysisResult,sb);
    }

    public static void addMTFsToREADME(StringBuilder sb,  String scenario_filesuffix, int[] mtf_freqs) {
        // describe the frequencies actually plotted, not the default ones
        String freq_legend = GeoMTFByFieldPlot.freq_legend(mtf_freqs);
        sb.append("## Polychromatic Geometric MTF\n");
        sb.append(String.format("![Polychromatic Geometrical MTF](./mtf%s.svg)\n", scenario_filesuffix));
        sb.append(String.format("* %s cycles/mm\n", freq_legend));
        sb.append("* Solid lines represent sagittal, dashed lines tangential\n");
        sb.append("* To generate above, MTFs for wavelengths 587.5618(d), 486.1327(F), 656.2725(C) were calculated across 10 fields, and then averaged\n");
        sb.append("## Polychromatic Geometric MTF (Weighted)\n");
        sb.append(String.format("![Polychromatic Geometrical MTF Weighted](./mtf-w%s.svg)\n", scenario_filesuffix));
        sb.append(String.format("* %s cycles/mm\n", freq_legend));
        sb.append("* Solid lines represent sagittal, dashed lines tangential\n");
        sb.append("* To generate above, MTFs for wavelengths 587.5618(d) wt(1.0), 656.2725(C) wt(0.475), 546.074(e) wt(0.98), 486.1327(F) wt(0.49), 435.8343(g) wt(0.15) were calculated across 10 fields, and then combined using weighted average\n");
    }

    public static void createREADME(StringBuilder sb, String specFile, Prescription prescription, Path output_file) throws Exception {
        String filename = Helper.getFilename(specFile);
        String zmxFilename = Helper.replaceExtension(filename, ".zmx");
        sb.append("## Resources\n");
        sb.append("* [OpticalBench Compatible Data File, tab delimited](./prescription.txt)\n");
        sb.append("* [Zemax file](./" + zmxFilename + ")\n\n");
        // A lens folder usually holds several prescriptions, so record which one this
        // report came from and how finished it is. Just the name: the file sits in the
        // same folder as this README.
        sb.append("Generated from `" + filename + "`, status **" + prescription.get_status() + "**\n\n");
        sb.append("Report / Zemax file generated using [Beam42](https://github.com/BeamFour/Beam42) on " + LocalDate.now() + "\n");
        Helper.createOutputFile(output_file,sb.toString());
    }


    private static SpotAnalysisResult generateSpotDiagrams(OpticalModel opm,Args arguments,boolean standardSize, String filename_suffix) throws Exception {
        // The diagrams always use the same sampling; the user's choice of
        // pattern only affects the reported numbers.
        var diagramAnalysis = SpotAnalysis.eval(opm, spotDiagramOptions());
        var spotAnalysis = SpotAnalysis.eval(opm, spotOptions(arguments));
        Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,suffixed_name("spot-report",filename_suffix,".txt"),arguments.outdir), spotAnalysis.toString());
        for (int i = 0; i < diagramAnalysis.spot_results.size(); i++) {
            var spotFld = diagramAnalysis.spot_results.get(i);
            String filename = null;
            if (spotFld.fld.y == 0.0)
                filename = suffixed_name("spot", filename_suffix, ".svg");
            else if (spotFld.fld.y == 0.7)
                filename = suffixed_name("spot-semi-skew", filename_suffix, ".svg");
            else if (spotFld.fld.y == 1.0)
                filename = suffixed_name("spot-skew", filename_suffix, ".svg");
            if (filename == null)
                continue;
            var outfile = Helper.getOutputFileWithPath(arguments.specfile, filename, arguments.outdir);
            outputSpotAnalysis(spotFld, outfile,standardSize ? 600. : null);
        }
        return spotAnalysis;
    }

    /**
     * @param wavelengthReport also write {@code <outname>-wavelength-report<suffix>.txt}, the
     *                         monochromatic MTF tabulated like the contrast report
     */
    private static void generateMTFs(OpticalModel opm, Args arguments, double[] fields, Map<Double,Double> wv_wts, String outname, String filename_suffix,
                                     boolean wavelengthReport) throws Exception {
        var spotAnalysis = SpotAnalysis.eval(opm, spotOptions(arguments));
        var mtfs = new ArrayList<PolyMTF>();
        var monoMtfs = new ArrayList<List<MonochromaticGeometricMTF>>();
        var monoFields = new double[spotAnalysis.spot_results.size()];
        for (int i = 0; i < spotAnalysis.spot_results.size(); i++) {
            var spotFld = spotAnalysis.spot_results.get(i);
            var cfg = spotFld.mtfHistogramConfig();
            PolyMTF polyMtfForField = null;
            var monoForField = new ArrayList<MonochromaticGeometricMTF>();
            monoMtfs.add(monoForField);
            monoFields[i] = spotFld.fld.y;
            for (var intercepts: spotFld.intercepts) {
                String filename = suffixed_name("mtf-fld" + i + "-" + (int)intercepts.wvl, filename_suffix,  ".svg");
                var output_file = Helper.getOutputFileWithPath(arguments.specfile,filename,arguments.outdir);
                var mtf = new MonochromaticGeometricMTF(intercepts, cfg);
                monoForField.add(mtf);
                if (polyMtfForField == null)
                    polyMtfForField = new PolyMTF(mtf.mtf.fft_size,mtf.h2d.pixel_size);
                var wt = wv_wts.getOrDefault(intercepts.wvl,0.0);
                if (wt != 0.0)
                    polyMtfForField.add(mtf.mtf, wt);
                if (arguments.do_mono_chrome_mtfs)
                    Helper.createOutputFile(output_file,new GeoMTFPlot(spotFld.fld,mtf).plot());
            }
            if (polyMtfForField != null) {
                polyMtfForField.compute();
                mtfs.add(polyMtfForField);
            }
        }
        int[] freqs = arguments.mtf_freqs;
        var mtfResults = new ArrayList<MTFResultByFreq>();
        for (var freq: freqs)
            mtfResults.add(new MTFResultByFreq(mtfs,freq));
        var mtffile = Helper.getOutputFileWithPath(arguments.specfile,suffixed_name(outname, filename_suffix, ".svg"),arguments.outdir);
        var plot = new GeoMTFByFieldPlot(mtfResults,fields);
        Helper.createOutputFile(mtffile,plot.plot());
        var mtfdata = Helper.getOutputFileWithPath(arguments.specfile,suffixed_name(outname, filename_suffix, ".csv"),arguments.outdir);
        Helper.createOutputFile(mtfdata,plot.toString());
        if (wavelengthReport)
            Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                    suffixed_name(outname + "-wavelength-report", filename_suffix, ".txt"), arguments.outdir),
                    MonochromaticMTFReport.report(monoFields, monoMtfs, freqs));
    }

    /**
     * Writes the polychromatic diffraction MTF by field as {@code <outname><suffix>.svg} and
     * {@code .csv}, weighting the wavelengths of the model by {@code wv_wts}. Not linked to
     * the README.
     *
     * <p>Leaves each field's chief ray and reference sphere set up by the last wavelength's
     * wavefront trace.
     */
    private static void generateDiffractionMTFs(OpticalModel opm, Args arguments, double[] fields, Map<Double,Double> wv_wts,
                                                String outname, String filename_suffix) throws Exception {
        var wvls = opm.optical_spec.wvls.wavelengths;
        var weights = new double[wvls.length];
        for (int i = 0; i < wvls.length; i++)
            weights[i] = wv_wts.getOrDefault(wvls[i], 0.0);
        var mtfs = new ArrayList<PolyDiffractionMTF>();
        for (var fld : opm.optical_spec.fov.fields)
            mtfs.add(new PolyDiffractionMTF(opm, fld, wvls, weights, 0.0,
                    arguments.diffraction_pupil_rays, 2 * arguments.diffraction_pupil_rays));
        for (int fi = 0; fi < mtfs.size(); fi++) {
            var warning = diffractionWindowWarning(mtfs.get(fi), fields[fi]);
            if (warning != null)
                System.err.println(outname + filename_suffix + ": " + warning);
        }
        var mtfResults = new ArrayList<MTFResultByFreq>();
        for (var freq : arguments.mtf_freqs)
            mtfResults.add(MTFResultByFreq.from_diffraction(opm, mtfs, freq));
        var plot = new GeoMTFByFieldPlot(mtfResults, fields);
        Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                suffixed_name(outname, filename_suffix, ".svg"), arguments.outdir), plot.plot());
        Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                suffixed_name(outname, filename_suffix, ".csv"), arguments.outdir), plot.toString());
    }

    /**
     * A warning when the geometric spot of the field does not fit the PSF window at some
     * wavelength, naming the worst wavelength; null when it fits at every wavelength.
     */
    static String diffractionWindowWarning(PolyDiffractionMTF mtf, double field) {
        DiffractionMTF worst = null;
        for (var mono : mtf.mono)
            if (worst == null || mono.spot_to_window > worst.spot_to_window)
                worst = mono;
        if (worst == null || worst.spot_to_window <= 1.0)
            return null;
        return String.format("diffraction MTF at field %.2f may be wrong: the spot at %.1f nm is %.2f times"
                        + " the PSF window; try --diffraction-pupil-rays %d",
                field, worst.wvl, worst.spot_to_window, worst.suggested_n_pupil());
    }

    private static void generateRayAberrationPlots(OpticalModel opm, Args arguments, String filname_suffix) throws Exception {
        var rayAber = TransverseRayAberrationAnalysis.eval(opm, 21, false, new TraceOptions());
        for (var fan_results: rayAber.results) {
            String filename = suffixed_name("rayabbr-fld" + fan_results.fi + "-" + (fan_results.xy == 1? "tan" : "sag"), filname_suffix, ".svg");
            var output_file = Helper.getOutputFileWithPath(arguments.specfile,filename,arguments.outdir);
            Helper.createOutputFile(output_file, new RayAberrationPlot(rayAber).plot(fan_results, 0));
        }
        var opdAber = WavefrontAberrationAnalysis.eval(opm, 21, false, new TraceOptions());
        for (var fan_results: opdAber.results) {
            String filename = suffixed_name("opdabbr-fld" + fan_results.fi + "-" + (fan_results.xy == 1? "tan" : "sag"), filname_suffix, ".svg");
            var output_file = Helper.getOutputFileWithPath(arguments.specfile,filename,arguments.outdir);
            Helper.createOutputFile(output_file, new RayAberrationPlot(opdAber).plot(fan_results, 0));
        }
    }

    /**
     * Writes the measured pupil maps: which part of each field's pupil the lens passes,
     * which surface blocks the rest, and how well the vignetting factors describe it.
     *
     * <p>Named like the spot diagrams, and for the same three fields, so a map sits beside
     * the spot it explains. The report covers every field.
     */
    private static void generatePupilMaps(OpticalModel opm, Args arguments, String filename_suffix) throws Exception {
        // A field at a time, so one field whose bundle cannot be bounded costs only its own
        // map: the pupil maps are a diagnostic, and must not take the rest of the report down.
        var maps = new PupilMapAnalysis.PupilMapResult();
        var unmapped = new StringBuilder();
        for (int fi = 0; fi < opm.optical_spec.fov.fields.length; fi++) {
            try {
                maps.maps.addAll(PupilMapAnalysis.eval(opm, arguments.pupil_map_samples, new int[]{fi}).maps);
            }
            catch (IllegalStateException e) {
                System.err.println("No pupil map: " + e.getMessage());
                unmapped.append("not mapped: ").append(e.getMessage()).append('\n');
            }
        }
        Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                suffixed_name("pupil-report", filename_suffix, ".txt"), arguments.outdir),
                maps.toString() + unmapped);
        for (var map : maps.maps) {
            String filename = null;
            if (map.fld.y == 0.0)
                filename = suffixed_name("pupil", filename_suffix, ".svg");
            else if (map.fld.y == 0.7)
                filename = suffixed_name("pupil-semi-skew", filename_suffix, ".svg");
            else if (map.fld.y == 1.0)
                filename = suffixed_name("pupil-skew", filename_suffix, ".svg");
            if (filename == null)
                continue;
            Helper.createOutputFile(
                    Helper.getOutputFileWithPath(arguments.specfile, filename, arguments.outdir),
                    new PupilMapPlot(map).plot());
        }
    }

    /**
     * Writes the contrast OPD differences at each --mtf frequency, with the optimizer's
     * default sampling. Exit-pupil aiming is on: too slow for every optimizer evaluation,
     * but affordable once per report, and it realises the requested frequency at every
     * sample rather than per field.
     */
    private static void generateContrastReport(OpticalModel opm, Args arguments, String outname, String filename_suffix) throws Exception {
        Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                suffixed_name(outname, filename_suffix, ".txt"), arguments.outdir),
                ContrastReport.report(opm, arguments.mtf_freqs, contrastReportOptions()));
    }

    private static ContrastOptions contrastReportOptions() {
        return new ContrastOptions(0.0)
                .num_rings(CONTRAST_NUM_RINGS)
                .num_spokes(CONTRAST_NUM_SPOKES)
                .aim_exit_pupil(true);
    }

    /**
     * Writes the contrast pupil maps at the reference wavelength, for the same three fields
     * as the spot diagrams, sampled as the contrast report is. A frequency the analysis
     * cannot sample is left out of the maps and reported on the console.
     */
    private static void generateContrastPupilMaps(OpticalModel opm, Args arguments, String filename_suffix) throws Exception {
        int[] freqs = arguments.mtf_freqs;
        var results = new ContrastAnalysisResult[freqs.length];
        for (int k = 0; k < freqs.length; k++) {
            try {
                results[k] = ContrastAnalysis.eval(opm, contrastReportOptions().with_frequency(freqs[k]));
            }
            catch (IllegalArgumentException e) {
                System.err.println("No contrast pupil map at " + freqs[k] + " cycles/mm: " + e.getMessage());
            }
        }
        int wi = opm.optical_spec.wvls.reference_wvl;
        var fields = opm.optical_spec.fov.fields;
        for (int fi = 0; fi < fields.length; fi++) {
            String name;
            if (fields[fi].y == 0.0)
                name = "contrast-pupil";
            else if (fields[fi].y == 0.7)
                name = "contrast-pupil-semi-skew";
            else if (fields[fi].y == 1.0)
                name = "contrast-pupil-skew";
            else
                continue;
            var maps = new ContrastPupilMap[freqs.length][2];
            FieldSnapshot snapshot = null;
            for (int k = 0; k < freqs.length; k++) {
                if (results[k] == null)
                    continue;
                var field = results[k].fields.get(fi);
                snapshot = field.field();
                var block = field.wavelengths().get(wi);
                maps[k][0] = new ContrastPupilMap(block, Orientation.SAGITTAL);
                maps[k][1] = new ContrastPupilMap(block, Orientation.TANGENTIAL);
            }
            if (snapshot == null)
                continue;
            Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile,
                    suffixed_name(name, filename_suffix, ".svg"), arguments.outdir),
                    new ContrastPupilMapPlot(snapshot, freqs, maps).plot());
        }
    }

    // The optimizer's default contrast sampling, see OptimizationConfiguration
    private static final int CONTRAST_NUM_RINGS = 6;
    private static final int CONTRAST_NUM_SPOKES = 12;

    // Sampling defaults, should be defaulted via Args preferably
    private static final int HEXAPOLAR_NUM_RINGS = 64;
    private static final int GAUSS_QUADRATURE_NUM_RINGS = 14;
    private static final int GAUSS_QUADRATURE_NUM_SPOKES = 20;

    /** Spot diagrams are always drawn from hexapolar sampling of 21 rings, regardless of --use-spot-pattern. */
    private static SpotOptions spotDiagramOptions() {
        // We limit this to 21 to avoid creating huge svg files
        return new SpotOptions().use_hexapolar().num_rings(21);
    }

    /** Sampling for the spot report and MTFs, as selected by --use-spot-pattern. */
    private static SpotOptions spotOptions(Args arguments) {
        // TODO allow user to set the values for GQ and Hexapolar
        // The defaults should really come from Args
        SpotOptions options = new SpotOptions();
        if (arguments.spot_pattern == SpotOptions.PATTERN_GAUSS_QUADRATURE)
            return options.use_gaussian_quadrature()
                    .num_rings(GAUSS_QUADRATURE_NUM_RINGS)
                    .num_spokes(GAUSS_QUADRATURE_NUM_SPOKES);
        if (arguments.spot_pattern == SpotOptions.PATTERN_GRID)
            return options.use_grid().num_rays(arguments.spot_grid_size);
        return options.use_hexapolar().num_rings(HEXAPOLAR_NUM_RINGS);
    }

    private static OpticalModel createLayoutSystem(
            Prescription prescription,
            int config,
            VigType vigType,
            boolean useWideAngleAiming) {

        double[] layoutFields = {0.0, 1.0};

        return createSystem(
                prescription,
                true,
                vigType,
                useWideAngleAiming,
                layoutFields,
                config);
    }

    public static void doLayoutDiagrams(Prescription prescription,Args arguments, int config, String filename_suffix) throws Exception {
        // First we use rayoptics to get ray starts
        // For very wide angle lenses, blindly spraying rays doesn't work very well
        var opm = createLayoutSystem(prescription,config,LAYOUT_VIG_TYPE,true);
        Layout2D layout = new Layout2D();
        Path output = Helper.getOutputFileWithPath(arguments.specfile,suffixed_name("layout-fan",filename_suffix,".svg"),arguments.outdir);
        String fan = layout.renderSvg(opm, 1000, 500,
                new LayoutOptions().drawReferenceRays(false).fanRayCount(9).clipRays(true).useTraceFan(true));
        Files.writeString(output, fan);
        output = Helper.getOutputFileWithPath(arguments.specfile,suffixed_name("layoutonly",filename_suffix,".svg"),arguments.outdir);
        String elements = layout.renderSvg(opm, 1000, 500,
                new LayoutOptions().drawReferenceRays(false));
        Files.writeString(output, elements);
        String reference = layout.renderSvg(opm, 1000, 500,
                new LayoutOptions());
        output = Helper.getOutputFileWithPath(arguments.specfile,suffixed_name("layout",filename_suffix,".svg"),arguments.outdir);
        Files.writeString(output, reference);
    }

    /**
     * Runs the routine airspace optimization. A prime gets its back focus
     * varied; a zoom gets the airspaces that change between zoom settings
     * varied, one configuration at a time, because a variable cannot yet be
     * shared across configurations.
     */
    private static void runDefaultOptimizations(Prescription prescription, Args arguments,
                                                VigType vigType) throws Exception {
        int backFocus = DefaultOptimizations.findBackFocusSurface(prescription);
        int configurations = Math.max(prescription.get_num_configurations(), 1);
        boolean zoom = prescription.get_num_configurations() > 1;
        for (int config = 0; config < configurations; config++) {
            int[] surfaces;
            String what;
            if (zoom) {
                surfaces = DefaultOptimizations.findVariableThicknesses(prescription);
                what = "variable airspaces";
            }
            else if (backFocus >= 0) {
                surfaces = new int[]{backFocus};
                what = "back focus at surface " + (backFocus + 1);
            }
            else {
                System.out.println("Could not identify a back focus airspace to optimize; skipping");
                return;
            }
            if (surfaces.length == 0) {
                System.out.println("No variable airspaces to optimize; skipping");
                return;
            }
            var objective = arguments.optimize_goal.equals("mtf")
                    ? DefaultOptimizations.Objective.MTF
                    : DefaultOptimizations.Objective.CONTRAST;
            var result = DefaultOptimizations.optimizeThicknesses(prescription, surfaces,
                    arguments.mtf_freqs, config, vigType, objective, arguments.optimize_all_fields);
            System.out.printf("Optimized %s for configuration %d on %s: status %d, merit %.6g -> %.6g%s%n",
                    what, config, arguments.optimize_goal, result.status(), result.before(), result.after(),
                    result.improved() ? "" : " (no improvement)");
        }
    }

    /** How long Ctrl-C waits for a solve to reach its next iteration and be written out. */
    private static final long INTERRUPT_WAIT_SECONDS = 120;

    /**
     * {@link #runOptimizationTrial}, with Ctrl-C stopping the solve at its next iteration
     * rather than ending the process. The JVM runs shutdown hooks on Ctrl-C and halts once
     * they return, so the hook asks the solve to stop and then waits for the result to be
     * written. The hook is removed again before the report, which Ctrl-C still ends at
     * once.
     */
    private static String runOptimizationTrialInterruptibly(String specText, Args arguments) throws Exception {
        var written = new CountDownLatch(1);
        var hook = new Thread(() -> {
            SolveStop.interrupt();
            System.out.println("Interrupted: stopping the solve at its next iteration");
            try {
                if (!written.await(INTERRUPT_WAIT_SECONDS, TimeUnit.SECONDS))
                    System.out.println("Gave up waiting; nothing was written");
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "solve-interrupt");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            return runOptimizationTrial(specText, arguments);
        } finally {
            written.countDown();
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException shuttingDown) {
                // Ctrl-C arrived: the hook is already running and exits once this returns.
            }
        }
    }

    /**
     * Runs the [trial n] or [pipeline n] section of the prescription - trials and pipelines
     * share one numbering - writes the optimized prescription, and points the rest of the run
     * at that file, so the report describes the optimized lens.
     * <p>A pipeline runs its trials in order, each starting from the design the one before it
     * produced, and writes one result at the end.
     * <p>The file, and so the report, goes to the --outdir given on the command line; failing
     * that to the trial's or pipeline's own outdir, relative to the specfile; failing that
     * next to the specfile.
     *
     * @return the optimized prescription text
     */
    public static String runOptimizationTrial(String specText, Args arguments) throws Exception {
        int number = arguments.optimize_trial;
        var pipeline = OptimizationTrial.readPipeline(specText, number);
        String optimized;
        String outdir;
        String suffix;
        if (pipeline == null) {
            var builder = OptimizationTrial.read(specText, number, arguments.use_glass_types);
            solveTrial(builder, number, arguments.optimize_with_feder);
            // The prescription as Beam42 writes it, then the trial as the builder writes it, so
            // the result can be reported on or the trial run again: surface positions are the
            // same in both.
            optimized = builder.prescription().to_opt_bench_str(new StringBuilder())
                    .append('\n').append(builder.toTrial(number)).toString();
            outdir = builder.outdir();
            suffix = "-trial" + number + ".txt";
        }
        else {
            System.out.println("Pipeline " + number
                    + (pipeline.description() != null ? ": " + pipeline.description() : "")
                    + ": trials " + pipeline.trialsText());
            String text = specText;
            var trials = new LinkedHashMap<Integer, OptimizationTrial.TrialDefinition>();
            for (int trial : pipeline.distinctTrials())
                trials.put(trial, OptimizationTrial.parse(specText, trial));
            for (int stage : pipeline.trials()) {
                var builder = trials.get(stage).createBuilder(text, arguments.use_glass_types);
                solveTrial(builder, stage, arguments.optimize_with_feder);
                text = carriedForward(builder.prescription(), pipeline, trials);
                if (SolveStop.interrupted()) {
                    System.out.println("Pipeline " + number + " interrupted after trial " + stage);
                    break;
                }
            }
            optimized = text;
            outdir = pipeline.outdir();
            suffix = "-pipeline" + number + ".txt";
        }
        if (arguments.optimize_with_feder)
            suffix = "-feder" + suffix;
        Path specDirectory = Path.of(arguments.specfile).toAbsolutePath().getParent();
        Path directory = arguments.outdir != null ? Path.of(arguments.outdir)
                : outdir != null ? specDirectory.resolve(outdir)
                : specDirectory;
        Files.createDirectories(directory);
        Path output = directory.resolve(
                Helper.getOutputPathChangeExt(arguments.specfile, suffix).getFileName());
        Files.writeString(output, optimized);
        System.out.println("Wrote " + output);
        arguments.specfile = output.toString();
        return optimized;
    }

    /** Solves one trial, reporting what it varied and what that did to the merit. */
    private static void solveTrial(org.redukti.optim.OptimizationBuilder builder, int number, boolean feder) {
        if (feder) {
            var setup = builder.buildFeder();
            var optimizer = setup.optimizer();
            double[] initial = optimizer.residuals(optimizer.initialCoordinates());
            var result = setup.solveAndApply();
            System.out.printf("Trial %d (Feder), %d variables, %d goals%n",
                    number, setup.variableCount(), setup.goals().size());
            System.out.printf("Status %d, fixed-launch SSE %.6g -> %.6g%s%n", result.status(),
                    java.util.Arrays.stream(initial).map(x -> x * x).sum(),
                    java.util.Arrays.stream(result.residuals()).map(x -> x * x).sum(),
                    stoppedNote(result.status() == FederOptimizer.STOPPED));
            return;
        }
        var setup = builder.build();
        var meritFunction = setup.meritFunction(false);
        Var[] variables = setup.variables();
        double[] start = new double[variables.length];
        for (int i = 0; i < variables.length; i++) {
            variables[i].read_from_prescription();
            start[i] = variables[i].get_unscaled_value();
        }
        System.out.println("Trial " + number
                + (builder.description() != null ? ": " + builder.description() : ""));
        System.out.println(variables.length + " variables, " + setup.goals().length + " goals");
        setup.analysis().compute();
        double before = meritFunction.getRMS();
        int status = meritFunction.getSolver().solve();
        double after = meritFunction.getRMS();
        System.out.printf("Status %d, merit %.6g -> %.6g%s%s%n", status, before, after,
                after < before ? "" : " (no improvement)", stoppedNote(status == SolveStop.STATUS));
        for (int i = 0; i < variables.length; i++)
            System.out.println("  " + OptimizationTrial.describe(variables[i]) + ": " + start[i]
                    + " -> " + variables[i].get_unscaled_value());
    }

    /** Says why a solve ended early; the design it reports is the last one accepted. */
    private static String stoppedNote(boolean stopped) {
        if (!stopped)
            return "";
        return SolveStop.interrupted() ? " (interrupted)" : " (stopped at the time limit)";
    }

    /**
     * What a pipeline hands to its next stage, and writes at the end: the design as it now
     * stands, the pipeline, and every trial the pipeline names. Stage prescriptions still
     * round-trip through text, but trial definitions are parsed only once and reused.
     * The result can run the pipeline again as it stands.
     */
    private static String carriedForward(Prescription prescription, OptimizationPipeline pipeline,
                                         Map<Integer, OptimizationTrial.TrialDefinition> trials) {
        var sb = prescription.to_opt_bench_str(new StringBuilder());
        sb.append('\n').append(pipeline.toPipeline());
        for (var trial : trials.values())
            sb.append('\n').append(trial.toTrial());
        return sb.toString();
    }

    private static String suffixed_name(String baseName, String suffix, String ext) {
        return baseName + suffix + ext;
    }

    /** Held so the level set on it survives: the JDK keeps loggers only weakly. */
    private static Logger configuredLogger;

    /**
     * Sends the loggers to the console, one bare message per line, so warnings read as they
     * did when they were printed directly. Without --verbose or --debug only warnings show,
     * as they do with Python's logging defaults upstream.
     *
     * <p>--verbose is scoped to the optimizer. The ray-optics info messages fire on every
     * chief ray aim, so inside an optimization they outnumber the progress lines thousands to
     * one; they come with --debug, or selectively through a java.util.logging.config.file,
     * which still applies here - only the format is defaulted.
     */
    private static void configureLogging(Args arguments) {
        if (System.getProperty("java.util.logging.SimpleFormatter.format") == null)
            System.setProperty("java.util.logging.SimpleFormatter.format", "%5$s%6$s%n");
        Level level;
        if (arguments.debug) {
            configuredLogger = Logger.getLogger("org.redukti");
            level = Level.FINE;
        }
        else if (arguments.verbose) {
            configuredLogger = Logger.getLogger("org.redukti.optim");
            level = Level.CONFIG;
        }
        else
            return;
        configuredLogger.setLevel(level);
        for (Handler handler : Logger.getLogger("").getHandlers())
            handler.setLevel(level);
    }

    public static void main(String[] args) throws Exception {
        Args arguments = Args.parseArguments(args);
        configureLogging(arguments);
        if (arguments.patent != null && arguments.specfile != null) {
            System.err.println("Use either --specfile or --patent, not both");
            System.exit(1);
        }
        if (arguments.patent != null && arguments.example == null) {
            System.err.println("--patent also needs --example, e.g. --patent JP1993-034592 --example 2");
            System.exit(1);
        }
        if (arguments.patent != null && arguments.outdir == null) {
            // A fetched lens has no local file to take its location from, so the
            // caller has to say where the download and the report should land
            // rather than have them appear in whatever the working directory is.
            System.err.println("--patent also needs --outdir, naming the directory to put the lens and its report in");
            System.exit(1);
        }
        if (arguments.specfile == null && arguments.patent == null) {
            System.err.println("Usage: (--specfile inputfile [--outdir dir] | --patent number --example n --outdir dir) \\");
            System.err.println("       [--only-d-line] [--dont-use-glass-types] [--verbose|--debug] \\");
            System.err.println("       [--output-ray-aberration-plots] [--output-wavelength-mtfs] [--auto-size-spot-diagrams] \\");
            System.err.println("       [--use-spot-pattern " + Args.spot_pattern_names() + "] [--spot-grid-size count] [--vig-type " + Args.vig_type_names() + "] \\");
            System.err.println("       [--real-ray-aiming|--paraxial-ray-aiming] [--mtf freq,freq,...] \\");
            System.err.println("       [--assign-glass-types [--index-line d|e] [--abbe-line d|e] [--force] [--update-specfile]] [--optimize [--optimize-goal contrast|mtf] | --optimize all-fields | --optimize trial]");
            System.err.println("       --assign-glass-types matches each surface's nd/vd to a catalog glass for this run;");
            System.err.println("         --force re-matches surfaces that already name a glass, --update-specfile writes the result back to the specfile");
            System.err.println("         --index-line e when the prescription quotes the refractive index at the e line rather than the d line");
            System.err.println("         --abbe-line e  when it also quotes the Abbe number as ve; Leica patents use ne with ve, ne with vd is usually an error");
            System.err.println("       --optimize varies the back focus on a prime, or airspaces whose thickness differs across the selected configurations on a zoom, at the central field");
            System.err.println("       --optimize all-fields uses fields 0.0 through 1.0 in steps of 0.1, with the same airspace variables");
            System.err.println("       --optimize-goal defaults to contrast; mtf uses the geometric MTF directly, which stalls more easily");
            System.err.println("       --optimize n runs the specfile's [trial n] section, writes the result as <specfile>-trial<n>.txt and reports on it");
            System.err.println("         a [pipeline n] section runs its trials in order, each starting from the last result, and writes <specfile>-pipeline<n>.txt");
            System.err.println("       --optimize-backend feder selects the analytic backend for supported numbered MTF or contrast trials");
            System.err.println("       --vig-type settles the models the analysis outputs are computed from; the layouts and --optimize set their own");
            System.err.println("       --output-pupil-maps writes pupil[-semi-skew|-skew].svg and pupil-report.txt: the part of each field's pupil the lens passes,");
            System.err.println("         the surface that blocks the rest, and how well the vignetting factors describe it; --pupil-map-samples sets the grid, default "
                    + PupilMapAnalysis.DEFAULT_NUM_SAMPLES);
            System.err.println("       --output-wavelength-mtf-report writes mtf-w-wavelength-report.txt: the monochromatic geometric MTF");
            System.err.println("         per --mtf frequency, wavelength, orientation and field, in the layout of the contrast report");
            System.err.println("       --output-diffraction-mtf writes mtf-diffraction.svg/.csv and mtf-diffraction-w.svg/.csv: the polychromatic");
            System.err.println("         diffraction MTF by field, for the same wavelengths and weights as mtf and mtf-w; not linked to the README");
            System.err.println("       --diffraction-pupil-rays N sets rays across the diffraction pupil (default 64; even, at least 4)");
            System.err.println("         the FFT size is 2N x 2N; applies to both diffraction wavelength sets, without automatic refinement");
            System.err.println("       --export-vignetting adds a [vignetting] section to prescription.txt: the vignetting factors");
            System.err.println("         of each field and configuration, as set by --vig-type");
            System.err.println("       --output-contrast-pupil-maps writes contrast-pupil[-semi-skew|-skew].svg: where in the pupil each --mtf");
            System.err.println("         frequency loses contrast, sagittal and tangential, at the reference wavelength");
            System.err.println("       --output-contrast-report writes contrast-report-w.txt: the RMS contrast OPD difference");
            System.err.println("         per --mtf frequency, wavelength, orientation and field, for the weighted MTF wavelengths");
            System.err.println("       --mtf takes spatial frequencies in cycles/mm and defaults to 10,30,50, which is what the reports under Examples/ use");
            System.err.println("       --real-ray-aiming aims the chief ray by tracing a real ray at the entrance pupil, --paraxial-ray-aiming uses paraxial aiming; real is the default");
            System.err.println("       --patent fetches the prescription from the PhotonsToPhotos Optical Bench, e.g. --patent JP1993-034592 --example 2 --outdir ef14mm");
            System.err.println("         --outdir is required with --patent: a fetched lens has no local file to take its location from");
            System.err.println("       Output files are created alongside the specfile unless --outdir is given");
            System.err.println("       --verbose logs the optimizer's progress, one line per iteration;");
            System.err.println("         --debug logs everything, including ray-optics' info and debug traces, which are voluminous during an optimization");
            System.exit(1);
        }
        if (!resolveSpecfile(arguments))
            System.exit(1);
        if (arguments.update_specfile && !arguments.assign_glass_types) {
            System.err.println("--update-specfile only applies with --assign-glass-types");
            System.exit(1);
        }
        try {
            long startTime = System.nanoTime();
            final double[] fields = {0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0};
            // --vig-type settles the models the analysis outputs are computed from; the
            // layouts and the routine optimization set their own.
            VigType analysisVigType = arguments.vig_type;
            // Real ray aiming is what makes very wide angle lenses trace correctly,
            // so it stays on unless the caller asks for paraxial aiming.
            boolean realRayAiming = arguments.real_ray_aiming == null || arguments.real_ray_aiming;
            String specText = loadSpecText(arguments);
            if (arguments.optimize_trial != null) {
                specText = runOptimizationTrialInterruptibly(specText, arguments);
                if (SolveStop.interrupted()) {
                    System.out.println("Interrupted: the optimized prescription is written, the report is skipped");
                    return;
                }
            }
            var specs = new OpticalBenchDataImporter.LensSpecifications();
            specs.parse_buffer(specText);
            var prescription = createPrescription(specs,arguments.use_glass_types,arguments.only_d_line);
            if (arguments.optimize)
                runDefaultOptimizations(prescription, arguments, OPTIMIZATION_VIG_TYPE);
            // The vignetting can alter the prescription (aperture diameters)
            // So we want to capture the changed values
            var analysisModels = new OpticalModel[Math.max(prescription.get_num_configurations(), 1)];
            for (int config = 0; config < analysisModels.length; config++)
                analysisModels[config] = createSystem(prescription, true, analysisVigType,
                        realRayAiming, fields, config);
            var outputPrescription = prescriptionWithAnalysisApertures(prescription, analysisModels, analysisVigType);
            if (arguments.export_vignetting)
                outputPrescription.set_vignetting_from(analysisModels);
            String prescription_output = prescriptionOutput(outputPrescription, arguments.specfile);
            Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile, "prescription.txt", arguments.outdir), prescription_output);
            ZemaxExporter zemaxExporter = new ZemaxExporter();
            // Named from the specfile but placed like every other output, so that
            // --outdir keeps the whole report together and a run cannot write over
            // a Zemax file sitting beside the input.
            String zmxName = Helper.replaceExtension(Helper.getFilename(arguments.specfile), ".zmx");
            Helper.createOutputFile(
                    Helper.getOutputFileWithPath(arguments.specfile, zmxName, arguments.outdir),
                    zemaxExporter.generate(outputPrescription, arguments.only_d_line));
            StringBuilder SB = startREADME(outputPrescription);
            var prescriptionForWeightedMTF = createWeightedPrescription(prescription, arguments.only_d_line);
            for (int config = 0; config < Math.max(prescription.get_num_configurations(),1); config++) {
                if (prescription.get_num_configurations() > 0)
                    addConfigLabelToREADME(SB,prescription._configuration_names[config]);
                var scenario_filesuffix = prescription.get_num_configurations() > 0 ? ("-"+config) : "";
                var opm = analysisModels[config];
                var sm = opm.seq_model;
                var osp = opm.optical_spec;
                var fod = opm.optical_spec.parax_data.fod;
                System.out.println(sm.list_surfaces(new StringBuilder()).toString());
                System.out.println(sm.list_gaps(new StringBuilder()).toString());
                System.out.println(osp.list_str(new StringBuilder()).toString());
                Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile, suffixed_name("vig", scenario_filesuffix, ".txt"), arguments.outdir), osp.list_str(new StringBuilder()).toString());
                Helper.createOutputFile(Helper.getOutputFileWithPath(arguments.specfile, suffixed_name("paraxial", scenario_filesuffix, ".txt"), arguments.outdir), fod.toString());
                doLayoutDiagrams(outputPrescription, arguments, config, scenario_filesuffix);

//            StringBuilder buf = new StringBuilder();
//            for (int i = 0; i < fields.length; i++) {
//                Trace.list_ray(buf,osp.fov.fields[i].chief_ray.chief_ray,null,null);
//            }
//            System.out.println(buf.toString());
//            buf = new StringBuilder();
                //System.out.println(Trace.list_ray(buf,Trace.trace_ray(opm, Vector2.vector2_0,osp.fov.fields[4],sm.central_wavelength(),new TraceOptions()).pkg,null,null).toString());

                var spotAnalysis = generateSpotDiagrams(opm, arguments, !arguments.auto_size_spots, scenario_filesuffix);
                if (arguments.output_pupil_maps)
                    generatePupilMaps(opm, arguments, scenario_filesuffix);
                addLayoutsToREADME(SB,scenario_filesuffix);
                addSpotDiagramsToREADME(SB,scenario_filesuffix);
                addFodToREADME(SB,fod);
                addSpotReportToREADME(SB,spotAnalysis);
                spotAnalysis = null;
                addMTFsToREADME(SB,scenario_filesuffix,arguments.mtf_freqs);
                generateMTFs(opm, arguments, fields, prescription.get_wvl_wts(), "mtf", scenario_filesuffix, false);
                if (arguments.do_ray_aberrations)
                    generateRayAberrationPlots(opm, arguments, scenario_filesuffix);
                // Last on this model: it leaves the fields set up for its last wavelength.
                if (arguments.output_diffraction_mtf)
                    generateDiffractionMTFs(opm, arguments, fields, prescription.get_wvl_wts(), "mtf-diffraction", scenario_filesuffix);
                // Generate MTF with weighted average across wavelengths
                opm = createSystem(prescriptionForWeightedMTF, true, analysisVigType, realRayAiming, fields, config);
                // The wavelength report from the weighted model only, whose wavelengths include
                // the unweighted ones, matching the contrast report.
                generateMTFs(opm, arguments, fields, prescriptionForWeightedMTF.get_wvl_wts(), "mtf-w", scenario_filesuffix,
                        arguments.output_wavelength_mtf_report);
                // From the weighted model only: its wavelengths include the unweighted ones,
                // and the values are per wavelength, so they agree where the two overlap.
                // Last on this model: the contrast trace leaves each field's chief ray and
                // reference sphere set up for its last wavelength.
                if (arguments.output_contrast_report)
                    generateContrastReport(opm, arguments, "contrast-report-w", scenario_filesuffix);
                if (arguments.output_contrast_pupil_maps)
                    generateContrastPupilMaps(opm, arguments, scenario_filesuffix);
                // After the contrast outputs, which expect the fields as the contrast trace left them.
                if (arguments.output_diffraction_mtf)
                    generateDiffractionMTFs(opm, arguments, fields, prescriptionForWeightedMTF.get_wvl_wts(), "mtf-diffraction-w", scenario_filesuffix);
            }
            createREADME(SB,
                    arguments.specfile,
                    outputPrescription,
                    Helper.getOutputFileWithPath(arguments.specfile, "README.md", arguments.outdir));
            long finishTime = System.nanoTime();
            System.out.println("Finished in " + TimeUnit.NANOSECONDS.toSeconds(finishTime-startTime) + " secs");
        }
        catch (Exception e) {
            System.err.println("Failed due to: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
