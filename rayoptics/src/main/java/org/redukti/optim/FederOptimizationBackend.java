// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.analysis.ContrastAnalysis;
import org.redukti.analysis.ContrastOptions;
import org.redukti.analysis.SpotAnalysis;
import org.redukti.analysis.SpotOptions;
import org.redukti.analysis.SpotAnalysisResult;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSystem;
import org.redukti.feder.optim.FederGoal;
import org.redukti.feder.optim.FederOptimizer;
import org.redukti.feder.optim.FederVariable;
import org.redukti.feder.optim.RayLaunch;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.spec.Prescription;
import org.redukti.spec.RayOpticsModelBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Builds a fixed-launch analytic optimization for geometric MTF trials. */
public final class FederOptimizationBackend {
    private static final double LAUNCH_DISTANCE = 10.0;
    private static final double CURVATURE_STEP = 1e-3;
    /**
     * ftol and xtol for a trial that does not set them. The defaults in
     * {@link SolverTolerances} are the rayoptics backend's, which run a Feder solve far
     * longer for no gain; this is the tolerance the Feder backend has always used.
     */
    static final double DEFAULT_TOLERANCE = 1e-5;
    private static final Logger logger = Logger.getLogger(FederOptimizationBackend.class.getName());

    private FederOptimizationBackend() {}

    public static final class Setup {
        private final FederOptimizer optimizer;
        private final List<FederGoal> goals;
        private final SpotAnalysisResult spots;
        private final double[] baselineParaxial;
        private final OptimizationProblem problem;

        private Setup(FederOptimizer optimizer, List<FederGoal> goals, SpotAnalysisResult spots,
                      double[] baselineParaxial, OptimizationProblem problem) {
            this.optimizer = optimizer;
            this.goals = List.copyOf(goals);
            this.spots = spots;
            this.baselineParaxial = baselineParaxial;
            this.problem = problem;
        }

        public FederOptimizer optimizer() { return optimizer; }
        public List<FederGoal> goals() { return goals; }
        /** Spot samples for an MTF setup, or null for a contrast setup. */
        public SpotAnalysisResult spots() { return spots; }
        public double[] baselineParaxial() { return baselineParaxial.clone(); }
        public int variableCount() { return problem.variables().size(); }

        /**
         * Solves with the trial's solver settings and writes the accepted variables to the
         * prescription. A solve stopped by its time limit or an interrupt returns
         * {@link FederOptimizer#STOPPED} and is applied like any other.
         */
        public FederOptimizer.Result solveAndApply() {
            var settings = settings(problem.configuration().solverTolerances, variableCount());
            return apply(optimizer.solve(settings));
        }

        /** Solves with lmder1's stopping tests at {@code tolerance}, ignoring the trial's. */
        public FederOptimizer.Result solveAndApply(double tolerance) {
            return apply(optimizer.solve(tolerance));
        }

        private FederOptimizer.Result apply(FederOptimizer.Result result) {
            if (result.status() <= 0 && result.status() != FederOptimizer.STOPPED)
                throw new IllegalStateException("Feder solve failed with status " + result.status());

            Prescription prescription = problem.prescription();
            for (var variable : problem.variables()) {
                var surface = prescription._surfaces[variable.surface()];
                var solved = result.system().surfaces[variable.surface() + 1];
                switch (variable.kind()) {
                    case RADIUS -> surface._radius = solved.c == 0.0 ? 0.0 : 1.0 / solved.c;
                    case THICKNESS -> {
                        if (surface._thickness_by_scenario == null)
                            surface._thickness = solved.t;
                        else
                            surface._thickness_by_scenario[problem.configuration().scenario] = solved.t;
                    }
                    case CONIC -> surface._k = solved.k - 1.0;
                    case ASPHERIC_COEFFICIENT -> {
                        int index = variable.coefficient();
                        var parameter = variable(variable, prescription).parameter();
                        double[] coefficients = solved.a;
                        int slot;
                        if (parameter instanceof FederPerturbation.OddDeformation odd) {
                            coefficients = solved.odd;
                            slot = (odd.power() - 3) / 2;
                        } else {
                            slot = ((FederPerturbation.Deformation) parameter).j() - 2;
                        }
                        surface._coeffs[index] = slot < coefficients.length ? coefficients[slot] : 0.0;
                    }
                }
            }
            return result;
        }
    }

    static Setup build(OptimizationProblem problem) {
        var config = problem.configuration();
        var prescription = problem.prescription();
        boolean contrast = !config.contrastGoals.isEmpty();
        if ((contrast ? !problem.mtfTargets().isEmpty() : problem.mtfTargets().isEmpty()) || config.spotRmsGoals != null
                || config.spotMaxRadiusGoals != null || config.addSpotDeviationGoals
                || config.addRayAberrationGoals
                || config.paraxialGoals.stream().anyMatch(goal ->
                        goal.paraxId() != ParaxHelper.Effective_focal_length && goal.paraxId() != ParaxHelper.Fno)
                || !problem.additionalVariables().isEmpty() || !problem.additionalGoalFactories().isEmpty())
            throw new IllegalArgumentException("Feder requires geometric MTF or contrast goals, with optional EFL, f-number and geometry penalties");
        if (config.scenario != 0 || (!contrast && prescription._configurations != null))
            throw new IllegalArgumentException("Feder requires configuration 0 and a single-configuration prescription for MTF");
        var variables = problem.variables().stream().map(v -> variable(v, prescription)).toList();
        var model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, config.fields, false, config.vigType, true, config.scenario);
        var coefficients = new double[model.seq_model.get_num_surfaces()][];
        for (int i = 0; i < prescription._surfaces.length; i++)
            coefficients[i + 1] = prescription._surfaces[i].get_aspheric_coeffs();

        if (contrast)
            return buildContrast(problem, variables, model, coefficients);
        var options = new SpotOptions().check_apertures(config.checkSpotApertures);
        if (config.useHexapolarSpotPattern)
            options.use_hexapolar().num_rays(config.hexapolarSpotRays);
        else
            options.use_gaussian_quadrature().num_rings(config.gaussianQuadratureRings)
                    .num_spokes(config.gaussianQuadratureSpokes)
                    .inner_pupil_radius(config.gaussianQuadratureInnerRadius);
        var spots = SpotAnalysis.eval(model, options);

        var samples = new ArrayList<List<FederGoal.SpotSample>>();
        for (int field = 0; field < config.fields.length; field++)
            samples.add(new ArrayList<>());
        var wavelengths = spots.spot_results.get(0).trace_results.stream()
                .map(grid -> grid.wvl)
                .sorted(Comparator.comparingDouble(w -> Math.abs(w - model.seq_model.central_wavelength())))
                .toList();
        var bands = new ArrayList<FederOptimizer.Wavelength>();
        double maxWeight = Arrays.stream(prescription._wts).max().orElse(0.0);
        if (!(maxWeight > 0.0))
            throw new IllegalArgumentException("Feder MTF requires a positive wavelength weight");
        int ray = 0;
        for (double wavelength : wavelengths) {
            double bandWeight = wavelengthWeight(prescription, wavelength) / maxWeight;
            // Keep the first band for the paraxial goals even if its MTF weight is zero.
            if (bandWeight == 0.0 && !bands.isEmpty()) continue;
            var launches = new ArrayList<RayLaunch>();
            for (int field = 0; field < samples.size(); field++) {
                var grid = spots.spot_results.get(field).trace_results.stream()
                        .filter(item -> item.wvl == wavelength).findFirst().orElseThrow();
                double total = grid.grid.stream().filter(item -> item.valid)
                        .mapToDouble(item -> item.weight).sum();
                if (!(total > 0.0))
                    throw new IllegalArgumentException("No valid Feder launches at field "
                            + config.fields[field] + " and wavelength " + wavelength);
                for (var item : grid.grid) {
                    if (!item.valid) continue;
                    double sampleWeight = bandWeight * (item.weight / total);
                    if (sampleWeight > 0.0)
                        samples.get(field).add(new FederGoal.SpotSample(ray, sampleWeight));
                    ray++;
                    launches.add(RayLaunch.fromRayOptics(item.ray_pkg, LAUNCH_DISTANCE));
                }
            }
            var system = FederSystem.fromModel(model, wavelength, LAUNCH_DISTANCE, coefficients);
            bands.add(new FederOptimizer.Wavelength(system, launches));
        }

        var goals = new ArrayList<FederGoal>();
        var reference = bands.get(0).system();
        addGeometryGoals(problem, variables, reference, goals);
        for (var mtf : problem.mtfTargets()) {
            if (mtf.weight() > 0.0)
                goals.add(new FederGoal.GeometricMtf(samples.get(mtf.field()),
                        mtf.sagittal() ? FederGoal.Axis.Z : FederGoal.Axis.Y,
                        mtf.frequency(), mtf.target(), mtf.weight()));
        }
        return finish(problem, variables, model, bands, goals, spots, List.of());
    }

    private record BalanceRows(List<Integer> sagittal, List<Integer> tangential) {
        BalanceRows() { this(new ArrayList<>(), new ArrayList<>()); }
    }

    private static Setup buildContrast(OptimizationProblem problem, List<FederVariable> variables,
                                       OpticalModel model, double[][] coefficients) {
        var config = problem.configuration();
        var prescription = problem.prescription();
        var wavelengths = Arrays.stream(prescription._wvls).boxed().sorted(Comparator.comparingDouble(
                w -> Math.abs(w - model.seq_model.central_wavelength()))).toList();
        var launches = new ArrayList<List<RayLaunch>>();
        var startTerms = new ArrayList<List<Double>>();
        for (double wavelength : wavelengths) {
            launches.add(new ArrayList<>());
            startTerms.add(new ArrayList<>());
        }
        var goals = new ArrayList<FederGoal>();
        var centering = new ArrayList<FederOptimizer.ContrastCentering>();
        var fields = Arrays.asList(model.optical_spec.fov.fields);
        for (var curve : config.contrastGoals) {
            var center = new CenteringRows[fields.size()][2];
            if (config.centerContrastResiduals)
                for (int field = 0; field < fields.size(); field++) {
                    if (curve.sagittalWeights[field] > 0.0)
                        center[field][0] = new CenteringRows();
                    if (curve.tangentialWeights[field] > 0.0)
                        center[field][1] = new CenteringRows();
                }
            var balance = new BalanceRows[fields.size()];
            if (config.contrastBalanceFields != null && config.contrastBalanceWeight > 0.0)
                for (int field = 0; field < balance.length; field++)
                    if (config.contrastBalanceFields[field])
                        balance[field] = new BalanceRows();
            var options = new ContrastOptions(curve.frequency).num_rings(config.contrastRings)
                    .num_spokes(config.contrastSpokes).calibrate_frequency(config.calibrateContrastFrequency)
                    .aim_exit_pupil(config.aimContrastAtExitPupil);
            var result = ContrastAnalysis.eval(model, options, (rays, field, wavelength, focus) -> {
                int fieldIndex = fields.indexOf(field);
                int band = wavelengths.indexOf(wavelength);
                double weight = wavelengthWeight(prescription, wavelength) * rays.weight();
                double sagittal = weight * curve.sagittalWeights[fieldIndex];
                double tangential = weight * curve.tangentialWeights[fieldIndex];
                var centerField = center[fieldIndex];
                boolean referenceSamples = band == 0 && rays.weight() > 0.0;
                if (sagittal == 0.0 && tangential == 0.0
                        && !(referenceSamples && (centerField[0] != null || centerField[1] != null)))
                    return null;
                if (rays.reference() == null || rays.sagittal() == null || rays.tangential() == null)
                    throw new IllegalArgumentException("failed baseline contrast ray at field " + field.y
                            + ", wavelength " + wavelength + ", frequency " + curve.frequency);
                var raysInBand = launches.get(band);
                var startsInBand = startTerms.get(band);
                var chief = field.chief_ray.chief_ray;
                var chiefLaunch = RayLaunch.fromRayOptics(chief, LAUNCH_DISTANCE);
                double objectDistance = RayLaunch.objectDistance(model, chief, LAUNCH_DISTANCE);
                int reference = raysInBand.size();
                var referenceLaunch = RayLaunch.fromRayOptics(rays.reference(), LAUNCH_DISTANCE);
                raysInBand.add(referenceLaunch);
                startsInBand.add(referenceLaunch.startTerm(chiefLaunch, objectDistance));
                var sphere = field.ref_sphere;
                for (int axis = 0; axis < 2; axis++) {
                    double goalWeight = axis == 0 ? sagittal : tangential;
                    var centerRows = centerField[axis];
                    boolean centerSample = referenceSamples && centerRows != null;
                    if (goalWeight == 0.0 && !centerSample) continue;
                    int partner = raysInBand.size();
                    var partnerLaunch = RayLaunch.fromRayOptics(
                            axis == 0 ? rays.sagittal() : rays.tangential(), LAUNCH_DISTANCE);
                    raysInBand.add(partnerLaunch);
                    startsInBand.add(partnerLaunch.startTerm(chiefLaunch, objectDistance));
                    double lambda = model.nm_to_sys_units(wavelength);
                    // Centering uses pupil weights even if the reference band has zero merit weight.
                    if (centerSample)
                        centerRows.samples().add(new FederGoal.ContrastPair(band, reference, partner,
                                sphere.image_pt.y, sphere.image_pt.x, sphere.ref_sphere_radius,
                                lambda, rays.weight()));
                    if (goalWeight != 0.0) {
                        var rows = balance[fieldIndex];
                        if (rows != null)
                            (axis == 0 ? rows.sagittal() : rows.tangential()).add(goals.size());
                        if (centerRows != null)
                            centerRows.rows().add(goals.size());
                        goals.add(new FederGoal.ContrastPair(band, reference, partner,
                                sphere.image_pt.y, sphere.image_pt.x, sphere.ref_sphere_radius,
                                lambda, goalWeight));
                    }
                }
                return null;
            });
            for (var orientations : center)
                for (var rows : orientations)
                    if (rows != null && !rows.rows().isEmpty())
                        centering.add(new FederOptimizer.ContrastCentering(rows.samples(), rows.rows()));
            for (var rows : balance)
                if (rows != null && (!rows.sagittal().isEmpty() || !rows.tangential().isEmpty()))
                    goals.add(new FederGoal.ContrastBalance(
                            rows.sagittal(), rows.tangential(), config.contrastBalanceWeight));
            for (var field : result.fields)
                for (var band : field.wavelengths())
                    if (band.samples().stream().anyMatch(sample -> !sample.valid()))
                        throw new IllegalArgumentException("invalid baseline contrast sample at field "
                                + field.field().y + ", wavelength " + band.wavelength());
        }

        if (goals.isEmpty())
            throw new IllegalArgumentException("Feder contrast requires a positive-weight sample");

        var bands = new ArrayList<FederOptimizer.Wavelength>();
        for (int i = 0; i < wavelengths.size(); i++) {
            var system = FederSystem.fromModel(model, wavelengths.get(i), LAUNCH_DISTANCE, coefficients);
            if (!launches.get(i).isEmpty()) {
                bands.add(new FederOptimizer.Wavelength(system, launches.get(i), startTerms.get(i)));
            } else {
                // Keep the reference band and preserve wavelength-block indices for the goals.
                var field = model.optical_spec.fov.fields[0];
                var chief = org.redukti.rayoptics.raytr.Trace.setup_pupil_coords(model, field,
                        wavelengths.get(i), model.optical_spec.defocus().get_focus(), null, null);
                bands.add(new FederOptimizer.Wavelength(system, List.of(
                        RayLaunch.fromRayOptics(chief.chief_ray_pkg.chief_ray, LAUNCH_DISTANCE))));
            }
        }
        addGeometryGoals(problem, variables, bands.get(0).system(), goals);
        return finish(problem, variables, model, bands, goals, null, centering);
    }

    private record CenteringRows(List<FederGoal.ContrastPair> samples, List<Integer> rows) {
        CenteringRows() { this(new ArrayList<>(), new ArrayList<>()); }
    }

    private static Setup finish(OptimizationProblem problem, List<FederVariable> variables,
                                OpticalModel model, List<FederOptimizer.Wavelength> bands,
                                List<FederGoal> goals, SpotAnalysisResult spots,
                                List<FederOptimizer.ContrastCentering> centering) {
        var efl = problem.effectiveFocalLength();
        if (efl.weight() > 0.0)
            goals.add(new FederGoal.EffectiveFocalLength(efl.target(), efl.weight()));
        var fNumber = problem.fNumber();
        var parax = model.optical_spec.parax_data;
        if (fNumber.weight() > 0.0) {
            Integer stop = model.seq_model.stop_surface;
            if (stop == null)
                throw new IllegalArgumentException("Feder f-number anchor requires an aperture stop");
            goals.add(new FederGoal.FNumber(stop, Math.abs(parax.ax_ray.get(stop).ht),
                    fNumber.target(), fNumber.weight()));
        }
        return new Setup(new FederOptimizer(bands, variables, goals, List.of(), centering), goals, spots,
                ParaxHelper.asArray(parax.fod), problem);
    }

    private static FederVariable variable(OptimizationProblem.Variable variable, Prescription prescription) {
        int surface = variable.surface() + 1;
        return switch (variable.kind()) {
            case RADIUS -> new FederVariable(new FederPerturbation.Curvature(surface), CURVATURE_STEP);
            case THICKNESS -> new FederVariable(new FederPerturbation.Separation(surface), 1.0);
            case CONIC -> new FederVariable(new FederPerturbation.Conic(surface), 1.0);
            case ASPHERIC_COEFFICIENT -> {
                int order = variable.coefficient() + 1;
                boolean radial = prescription._surfaces[variable.surface()].is_radial_asphere();
                if (radial ? order < 3 : order < 2)
                    throw new IllegalArgumentException("surface " + (variable.surface() + 1)
                            + ": Feder cannot vary " + (radial ? "RADIAL A" + order
                            : "EVEN A2") + "; RADIAL terms start at A3 and EVEN terms at A4");
                FederPerturbation.Parameter parameter = radial && order % 2 != 0
                        ? new FederPerturbation.OddDeformation(surface, order)
                        : new FederPerturbation.Deformation(surface, radial ? order / 2 : order);
                yield new FederVariable(parameter, 1.0 / variable.scale());
            }
        };
    }

    private static void addGeometryGoals(OptimizationProblem problem, List<FederVariable> variables,
                                         FederSystem reference, List<FederGoal> goals) {
        var config = problem.configuration();
        Set<Integer> gaps = new TreeSet<>();
        for (var variable : variables) {
            var parameter = variable.parameter();
            int surface = parameter.surface();
            gaps.add(surface);
            if (parameter instanceof FederPerturbation.Separation)
                addAnchor(goals, parameter, reference.surfaces[surface].t, config.thicknessConstraintWeight);
            else
                gaps.add(surface - 1);
        }
        var surfaces = problem.prescription()._surfaces;
        if (config.edgeThicknessConstraintWeight != null && config.edgeThicknessConstraintWeight > 0.0) {
            for (int surface : gaps) {
                if (surface < 1 || surface >= surfaces.length) continue;
                double height = 0.5 * Math.min(surfaces[surface - 1].get_diameter_by_scenario(0),
                        surfaces[surface].get_diameter_by_scenario(0));
                double gap = FederGoal.EdgeGap.gapAt(reference, surface, height);
                if (height > 0.0 && Double.isFinite(gap) && gap > 0.0)
                    goals.add(FederGoal.EdgeGap.anchored(reference, surface, height, config.edgeThicknessConstraintWeight));
            }
        }
        for (var variable : variables) {
            if (variable.parameter() instanceof FederPerturbation.Curvature curvature)
                addAnchor(goals, curvature, reference.surfaces[curvature.surface()].c, config.curvatureConstraintWeight);
        }
    }

    private static double wavelengthWeight(Prescription prescription, double wavelength) {
        for (int index = 0; index < prescription._wvls.length; index++) {
            if (prescription._wvls[index] == wavelength) return prescription._wts[index];
        }
        throw new IllegalArgumentException("Unknown Feder wavelength: " + wavelength);
    }

    /**
     * The trial's solver settings as the Feder solve takes them. A tolerance the trial
     * left at its default becomes {@link #DEFAULT_TOLERANCE} for ftol and xtol, and 0 for
     * gtol, which is what lmder1 uses.
     */
    static FederOptimizer.Settings settings(SolverTolerances tolerances, int variables) {
        double ftol = tolerances.ftol() != SolverTolerances.DEFAULT_FTOL
                ? tolerances.ftol() : DEFAULT_TOLERANCE;
        double xtol = tolerances.xtol() != SolverTolerances.DEFAULT_XTOL
                ? tolerances.xtol() : DEFAULT_TOLERANCE;
        double gtol = tolerances.gtol() != SolverTolerances.DEFAULT_GTOL
                ? tolerances.gtol() : 0.0;
        int maxfev = tolerances.maxEvaluations(variables);
        var stop = new SolveStop(tolerances.timeLimit());
        if (logger.isLoggable(Level.CONFIG))
            logger.config(String.format(Locale.ROOT,
                    "feder: n=%d ftol=%g xtol=%g gtol=%g maxfev=%d time-limit=%s",
                    variables, ftol, xtol, gtol, maxfev,
                    tolerances.timeLimit() > 0.0 ? tolerances.timeLimit() + " s" : "none"));
        var monitor = new FederOptimizer.Monitor() {
            private int iteration;
            private boolean stopped;

            @Override
            public boolean iteration(int evaluations, double[] residuals) {
                // lmder calls once more after it stops; that call's answer is ignored.
                if (stopped)
                    return false;
                iteration++;
                stopped = stop.due();
                if (logger.isLoggable(Level.CONFIG)) {
                    double sse = 0.0;
                    for (double residual : residuals)
                        sse += residual * residual;
                    logger.config(String.format(Locale.ROOT,
                            "feder: iter=%d evaluations=%d sse=%.9g elapsed=%.1f s",
                            iteration, evaluations, sse, stop.elapsed()));
                    if (stopped)
                        logger.config("feder: stopping, " + stop.reason());
                }
                return !stopped;
            }
        };
        return new FederOptimizer.Settings(ftol, xtol, gtol, maxfev, monitor);
    }

    private static void addAnchor(List<FederGoal> goals, FederPerturbation.Parameter parameter,
                                  double target, Double weight) {
        if (weight != null && weight > 0.0)
            goals.add(new FederGoal.ParameterAnchor(parameter, target, weight / (target * target)));
    }
}
