// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.optim.OptimizationBuilder.*;
import org.redukti.rayoptics.util.Orientation;
import org.redukti.spec.Prescription;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Constructs the finite-difference RayOptics setup from a resolved trial. */
final class RayOpticsOptimizationBackend {
    private static final int RAY_FAN_SAMPLES = 10;

    private final OptimizationProblem problem;
    private final Prescription prescription;
    private final OptimizationConfiguration configuration;

    RayOpticsOptimizationBackend(OptimizationProblem problem) {
        this.problem = problem;
        this.prescription = problem.prescription();
        this.configuration = problem.configuration();
    }

    OptimizationSetup build() {
        Analysis analysis = new Analysis(prescription, configuration.fields.clone(), configuration.mtfFrequencies.clone(), configuration.scenario);
        // GoalContrast captures node identities before the remaining analysis is configured.
        analysis._contrast_num_rings = configuration.contrastRings;
        analysis._contrast_num_spokes = configuration.contrastSpokes;
        List<Var> variables = buildVariables();
        List<Goal> goals = buildGoals(analysis, variables);
        if (goals.size() < variables.size())
            throw new IllegalArgumentException(
                    "optimization requires at least as many goals as variables: "
                            + goals.size() + " goals for " + variables.size() + " variables"
                            + "; add optical goals or enable rayAberrationGoals()");
        boolean customMaximumRadius = !problem.additionalGoalFactories().isEmpty()
                && goals.stream().anyMatch(GoalSpotMaxRadius.class::isInstance);
        var effective = configuration.effectiveAnalysis(customMaximumRadius);
        configuration.configureAnalysis(analysis, effective, !problem.additionalGoalFactories().isEmpty());
        return new OptimizationSetup(analysis, variables.toArray(new Var[0]), goals.toArray(new Goal[0]),
                configuration.solverTolerances);
    }

    /**
     * The gaps whose edge separation some varied parameter can move, sorted and
     * deduplicated: the gap a varied thickness <em>is</em>, and <em>both</em> gaps beside
     * a surface whose shape is varied.
     *
     * <p>The second half is easy to miss and was missed here originally, in both the
     * penalty and the bound form. The separation is
     * {@code gap(h) = t + sag_next(h) - sag_this(h)}, so moving a radius, conic constant
     * or aspheric coefficient closes the gap on either side of that surface with no
     * thickness variable involved anywhere. A setup that varies curvatures and aspherics
     * but no thicknesses therefore got <em>no</em> edge protection at all, silently -
     * which is precisely the configuration in which curvature is the only freedom, and
     * curvature-driven crossing is the failure the edge constraint exists to catch.
     *
     * <p>Out-of-range gap indices produced at either end of the surface list are left in
     * and rejected by the caller's {@code is_constrainable} / {@code is_boundable} check.
     */
    private static Set<Integer> edgeAffectedGaps(List<Var> variables) {
        Set<Integer> gaps = new TreeSet<>();
        for (Var variable : variables) {
            if (variable instanceof VarThickness thickness) {
                gaps.add(thickness._surface_id);
                continue;
            }
            int surface;
            if (variable instanceof VarRadius radius) surface = radius._surface_id;
            else if (variable instanceof VarAsphK conic) surface = conic._surface_id;
            else if (variable instanceof VarAsphCoeff coefficient) surface = coefficient._surface_id;
            else continue;
            gaps.add(surface - 1);
            gaps.add(surface);
        }
        return gaps;
    }

    private List<Var> buildVariables() {
        List<Var> result = new ArrayList<>();
        for (var variable : problem.variables()) {
            int surface = variable.surface();
            result.add(switch (variable.kind()) {
                case RADIUS -> new VarRadius(prescription, surface);
                case THICKNESS -> new VarThickness(prescription, surface, configuration.scenario);
                case CONIC -> new VarAsphK(prescription, surface);
                case ASPHERIC_COEFFICIENT -> new VarAsphCoeff(
                        prescription, surface, variable.coefficient(), variable.scale());
            });
        }
        result.addAll(problem.additionalVariables());
        return result;
    }

    private List<Goal> buildGoals(Analysis analysis, List<Var> variables) {
        List<Goal> result = new ArrayList<>();
        // Anchor the varied parameters to where they started. Built from the variable
        // list so the goals attach to exactly what is free to move, and built here while
        // the prescription still holds its original values.
        if (configuration.thicknessConstraintWeight != null) {
            for (Var variable : variables)
                if (variable instanceof VarThickness thickness)
                    result.add(new ConstraintThickness(analysis, thickness._surface_id,
                            configuration.thicknessConstraintWeight));
        }
        if (configuration.edgeThicknessConstraintWeight != null) {
            for (int gap : edgeAffectedGaps(variables))
                if (ConstraintEdgeThickness.is_constrainable(analysis, gap))
                    result.add(new ConstraintEdgeThickness(analysis, gap,
                            configuration.edgeThicknessConstraintWeight));
        }
        if (configuration.curvatureConstraintWeight != null) {
            for (Var variable : variables)
                if (variable instanceof VarRadius radius)
                    result.add(new ConstraintCurvature(analysis, radius._surface_id,
                            configuration.curvatureConstraintWeight));
        }
        for (var mtf : problem.mtfTargets()) {
            result.add(new GoalGeoMTF(analysis, mtf.field() + 1,
                    mtf.sagittal() ? Orientation.SAGITTAL : Orientation.TANGENTIAL,
                    mtf.frequency(), mtf.target(), mtf.weight()));
        }

        for (int contrast_index = 0; contrast_index < configuration.contrastGoals.size(); contrast_index++) {
            ContrastGoals curve = configuration.contrastGoals.get(contrast_index);
            for (int field = 0; field < configuration.fields.length; field++) {
                for (int wavelength = 0; wavelength < prescription._wvls.length; wavelength++) {
                    double wavelengthWeight = prescription._wts[wavelength];
                    for (int spoke = 0; spoke < configuration.contrastSpokes; spoke++) {
                        for (int ring = 0; ring < configuration.contrastRings; ring++) {
                            result.add(new GoalContrast(analysis, contrast_index, curve.frequency, field + 1,
                                    wavelength, ring, spoke, Orientation.SAGITTAL,
                                    wavelengthWeight * curve.sagittalWeights[field]));
                            result.add(new GoalContrast(analysis, contrast_index, curve.frequency, field + 1,
                                    wavelength, ring, spoke, Orientation.TANGENTIAL,
                                    wavelengthWeight * curve.tangentialWeights[field]));
                        }
                    }
                }
            }
        }

        if (configuration.contrastBalanceFields != null) {
            double[] wavelengthWeights = new double[prescription._wvls.length];
            for (int w = 0; w < wavelengthWeights.length; w++)
                wavelengthWeights[w] = prescription._wts[w];
            for (int contrast_index = 0; contrast_index < configuration.contrastGoals.size(); contrast_index++) {
                ContrastGoals curve = configuration.contrastGoals.get(contrast_index);
                for (int field = 0; field < configuration.fields.length; field++) {
                    if (!configuration.contrastBalanceFields[field]) continue;
                    result.add(new GoalContrastBalance(analysis, contrast_index, curve.frequency,
                            field + 1, wavelengthWeights,
                            curve.sagittalWeights[field], curve.tangentialWeights[field],
                            configuration.contrastBalanceWeight));
                }
            }
        }

        if (configuration.spotRmsGoals != null) {
            for (int field = 0; field < configuration.fields.length; field++)
                result.add(new GoalSpotRMS(analysis, field + 1,
                        configuration.spotRmsGoals.targets[field], configuration.spotRmsGoals.weights[field]));
        }
        if (configuration.addSpotDeviationGoals) {
            int samples = configuration.gaussianQuadratureRings * configuration.gaussianQuadratureSpokes;
            for (int field = 0; field < configuration.fields.length; field++) {
                for (int wavelength = 0; wavelength < prescription._wvls.length; wavelength++) {
                    double wavelengthWeight = prescription._wts[wavelength];
                    for (int sample = 0; sample < samples; sample++) {
                        result.add(new GoalSpotDeviation(analysis, field + 1, wavelength,
                                sample, Orientation.X,
                                wavelengthWeight * configuration.spotDeviationXWeights[field]));
                        result.add(new GoalSpotDeviation(analysis, field + 1, wavelength,
                                sample, Orientation.Y,
                                wavelengthWeight * configuration.spotDeviationYWeights[field]));
                    }
                }
            }
        }
        if (configuration.spotMaxRadiusGoals != null) {
            for (int field = 0; field < configuration.fields.length; field++)
                result.add(new GoalSpotMaxRadius(analysis, field + 1,
                        configuration.spotMaxRadiusGoals.targets[field], configuration.spotMaxRadiusGoals.weights[field]));
        }

        // Anchor first-order properties to the requested prescription values, unless the
        // caller has set targets of its own.
        result.add(paraxialGoal(analysis, problem.effectiveFocalLength()));
        result.add(paraxialGoal(analysis, problem.fNumber()));

        if (configuration.addRayAberrationGoals) {
            for (int field = 1; field <= configuration.fields.length; field++) {
                for (int orientation = Orientation.SAGITTAL; orientation <= Orientation.TANGENTIAL; orientation++) {
                    for (int wavelength = 0; wavelength < prescription._wvls.length; wavelength++) {
                        double weight = prescription._wts[wavelength];
                        for (int sample = 0; sample < RAY_FAN_SAMPLES; sample++)
                            result.add(new GoalRayAberration(analysis, field, orientation, sample,
                                    prescription._wvls[wavelength], 0.0, weight));
                    }
                }
            }
        }
        for (ParaxialGoal goal : configuration.paraxialGoals)
            if (goal.paraxId() != ParaxHelper.Effective_focal_length && goal.paraxId() != ParaxHelper.Fno)
                result.add(new GoalParax(analysis, goal.paraxId(), goal.target(), goal.weight()));
        for (GoalFactory factory : problem.additionalGoalFactories()) {
            Goal goal = factory.create(analysis);
            if (goal == null)
                throw new IllegalArgumentException("an additional goal factory returned null");
            if (goal._analysis != analysis)
                throw new IllegalArgumentException("additional goals must use the Analysis supplied to their factory");
            result.add(goal);
        }
        return result;
    }

    private static GoalParax paraxialGoal(Analysis analysis, ParaxialGoal goal) {
        return new GoalParax(analysis, goal.paraxId(), goal.target(), goal.weight());
    }
}
