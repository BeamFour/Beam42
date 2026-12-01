// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.optim.OptimizationBuilder.GoalFactory;
import org.redukti.optim.OptimizationBuilder.ParaxialGoal;
import org.redukti.spec.Prescription;

import java.util.List;

/** Validated trial inputs before a backend creates its variables, goals, and solver. */
record OptimizationProblem(Prescription prescription, OptimizationConfiguration configuration,
                           List<Variable> variables, List<MtfTarget> mtfTargets,
                           ParaxialGoal effectiveFocalLength,
                           ParaxialGoal fNumber, List<Var> additionalVariables,
                           List<GoalFactory> additionalGoalFactories) {
    OptimizationProblem {
        configuration = configuration.copy();
        variables = List.copyOf(variables);
        mtfTargets = List.copyOf(mtfTargets);
        additionalVariables = List.copyOf(additionalVariables);
        additionalGoalFactories = List.copyOf(additionalGoalFactories);
    }

    /** One field/frequency/direction target. MTF is a fraction between zero and one. */
    record MtfTarget(int field, int frequency, boolean sagittal, double target, double weight) {}

    enum VariableKind { RADIUS, THICKNESS, CONIC, ASPHERIC_COEFFICIENT }

    /**
     * A zero-based prescription variable. Coefficient scales multiply the physical
     * coefficient to give the scaled coordinate. Radius selection is in radius units.
     */
    record Variable(VariableKind kind, int surface, int coefficient, double scale) {
        Variable(VariableKind kind, int surface) {
            this(kind, surface, -1, 1.0);
        }
    }
}
