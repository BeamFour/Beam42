// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

/**
 * Ends a solve early, at the start of its next iteration, keeping the design the solver
 * had accepted by then.
 *
 * <p>Two things end it: the trial's {@code solver time-limit}, and {@link #interrupt()},
 * which LensTool2 calls on Ctrl-C. The interrupt is process-wide and stays set, so a
 * pipeline stops after the stage it interrupted.
 */
public final class SolveStop {

    /**
     * The solver status of a solve that was stopped early. lmder returns the negative
     * value the function gave it, and no other stop in Beam42 uses this one.
     */
    public static final int STATUS = -2;

    private static volatile boolean interrupted;

    private final long started = System.nanoTime();
    private final long limit;

    /** Starts the clock; {@code seconds} of {@link SolverTolerances#NO_TIME_LIMIT} sets none. */
    public SolveStop(double seconds) {
        limit = seconds > 0.0 ? (long) (seconds * 1e9) : Long.MAX_VALUE;
    }

    /** Asks every solve, current and later, to stop at its next iteration. */
    public static void interrupt() {
        interrupted = true;
    }

    public static boolean interrupted() {
        return interrupted;
    }

    /** True once the solve should stop. */
    public boolean due() {
        return interrupted || System.nanoTime() - started >= limit;
    }

    /** Why {@link #due()} is true, for the status line. */
    public String reason() {
        return interrupted ? "interrupted" : "time limit reached";
    }

    /** Seconds since the solve started. */
    public double elapsed() {
        return (System.nanoTime() - started) / 1e9;
    }
}
