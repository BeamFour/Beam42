// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.analysis.SpotAnalysis;
import org.redukti.analysis.SpotOptions;
import org.redukti.analysis.SpotAnalysisResult;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSystem;
import org.redukti.feder.optim.FederGoal;
import org.redukti.feder.optim.FederOptimizer;
import org.redukti.feder.optim.FederVariable;
import org.redukti.feder.optim.RayLaunch;
import org.redukti.spec.RayOpticsModelBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Builds a fixed-launch analytic optimization for geometric MTF trials. */
public final class FederOptimizationBackend {
    private static final double LAUNCH_DISTANCE = 10.0;
    private static final double CURVATURE_STEP = 1e-3;

    private FederOptimizationBackend() {}

    public record Setup(FederOptimizer optimizer, List<FederGoal> goals,
                        SpotAnalysisResult spots, double[] baselineParaxial) {
        public Setup {
            goals = List.copyOf(goals);
            baselineParaxial = baselineParaxial.clone();
        }

        @Override
        public double[] baselineParaxial() {
            return baselineParaxial.clone();
        }
    }

    static Setup build(OptimizationProblem problem) {
        var config = problem.configuration();
        var prescription = problem.prescription();
        if (problem.mtfTargets().isEmpty() || config.spotRmsGoals != null
                || config.spotMaxRadiusGoals != null || config.addSpotDeviationGoals
                || config.addRayAberrationGoals || !config.contrastGoals.isEmpty()
                || config.paraxialGoals.stream().anyMatch(goal ->
                        goal.paraxId() != ParaxHelper.Effective_focal_length && goal.paraxId() != ParaxHelper.Fno)
                || !problem.additionalVariables().isEmpty() || !problem.additionalGoalFactories().isEmpty())
            throw new IllegalArgumentException("Feder requires geometric MTF goals, with optional EFL, f-number and geometry penalties");
        if (prescription._configurations != null || config.scenario != 0)
            throw new IllegalArgumentException("Feder requires a single-configuration prescription");
        if (!config.solverTolerances.equals(SolverTolerances.DEFAULTS))
            throw new IllegalArgumentException("Feder does not support trial solver settings");

        var variables = problem.variables().stream().map(FederOptimizationBackend::variable).toList();
        var model = new RayOpticsModelBuilder(prescription)
                .build_optical_model(true, config.fields, false, config.vigType, true, config.scenario);
        var options = new SpotOptions().check_apertures(config.checkSpotApertures);
        if (config.useHexapolarSpotPattern)
            options.use_hexapolar().num_rays(config.hexapolarSpotRays);
        else
            options.use_gaussian_quadrature().num_rings(config.gaussianQuadratureRings)
                    .num_spokes(config.gaussianQuadratureSpokes)
                    .inner_pupil_radius(config.gaussianQuadratureInnerRadius);
        var spots = SpotAnalysis.eval(model, options);

        var coefficients = new double[model.seq_model.get_num_surfaces()][];
        for (int i = 0; i < prescription._surfaces.length; i++)
            coefficients[i + 1] = prescription._surfaces[i].get_aspheric_coeffs();

        var samples = new ArrayList<List<FederGoal.SpotSample>>();
        for (int field = 0; field < config.fields.length; field++)
            samples.add(new ArrayList<>());
        var wavelengths = spots.spot_results.get(0).trace_results.stream()
                .map(grid -> grid.wvl)
                .sorted(Comparator.comparingDouble(w -> Math.abs(w - model.seq_model.central_wavelength())))
                .toList();
        var bands = new ArrayList<FederOptimizer.Wavelength>();
        int ray = 0;
        for (double wavelength : wavelengths) {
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
                    samples.get(field).add(new FederGoal.SpotSample(ray++, item.weight / total));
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
        return new Setup(new FederOptimizer(bands, variables, goals), goals, spots,
                ParaxHelper.asArray(parax.fod));
    }

    private static FederVariable variable(OptimizationProblem.Variable variable) {
        int surface = variable.surface() + 1;
        return switch (variable.kind()) {
            case RADIUS -> new FederVariable(new FederPerturbation.Curvature(surface), CURVATURE_STEP);
            case THICKNESS -> new FederVariable(new FederPerturbation.Separation(surface), 1.0);
            case CONIC -> new FederVariable(new FederPerturbation.Conic(surface), 1.0);
            case ASPHERIC_COEFFICIENT -> new FederVariable(
                    new FederPerturbation.Deformation(surface, variable.coefficient() + 1),
                    1.0 / variable.scale());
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

    private static void addAnchor(List<FederGoal> goals, FederPerturbation.Parameter parameter,
                                  double target, Double weight) {
        if (weight != null && weight > 0.0)
            goals.add(new FederGoal.ParameterAnchor(parameter, target, weight / (target * target)));
    }
}
