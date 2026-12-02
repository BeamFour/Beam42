// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FederSolverSettingsTest {

    @Test
    void untouchedSettingsAreWhatLmder1Used() {
        var settings = FederOptimizationBackend.settings(SolverTolerances.DEFAULTS, 28);
        assertEquals(1e-5, settings.ftol());
        assertEquals(1e-5, settings.xtol());
        assertEquals(0.0, settings.gtol());
        assertEquals(2900, settings.maxEvaluations());
        assertNotNull(settings.monitor());
        // No time limit: the monitor lets the solve run.
        assertTrue(settings.monitor().iteration(1, new double[]{1.0}));
    }

    @Test
    void trialSettingsPassThrough() {
        var settings = FederOptimizationBackend.settings(
                new SolverTolerances(1e-7, 1e-6, 1e-9, 300, 1e-9), 28);
        assertEquals(1e-7, settings.ftol());
        assertEquals(1e-6, settings.xtol());
        assertEquals(1e-9, settings.gtol());
        assertEquals(300, settings.maxEvaluations());
        // A limit of a nanosecond has passed by the first iteration.
        assertFalse(settings.monitor().iteration(1, new double[]{1.0}));
    }
}
