// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.mathlib.M;
import org.redukti.mathlib.MinPack;

import java.util.Arrays;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public class LMDerMeritFunction implements MinPack.Lmder_Function {

    private static final Logger logger = Logger.getLogger(LMDerMeritFunction.class.getName());

    /**
     * Residual reported for a goal that cannot be evaluated (a killed ray,
     * a NaN, an exception in the analysis). Large enough that lmder rejects
     * the trial step; goals and tests compare against it directly.
     */
    public static final double BIGVAL = 9.876543e+99;
    private static final int MAX_JACOBIAN_STEP_REDUCTIONS = 8;

    private double weights[];
    private Analysis analysis;
    private Var[] vars;
    private Goal[] functions;
    private boolean use_native;
    /** Solver tolerances handed to the solver this builds; see SolverTolerances. */
    private final SolverTolerances tolerances;
    /** Every analysis.compute(), including Jacobian probes that lmder does not count. */
    private int evaluations;
    private int iterations;
    private final long started = System.nanoTime();
    /** Checked once per iteration; see {@link #stopWhen}. */
    private SolveStop stop = new SolveStop(SolverTolerances.NO_TIME_LIMIT);

    public LMDerMeritFunction(Analysis analysis, Var[] vars, Goal[] functions, boolean use_native) {
        this(analysis, vars, functions, use_native, SolverTolerances.DEFAULTS);
    }

    public LMDerMeritFunction(Analysis analysis, Var[] vars, Goal[] functions, boolean use_native,
                              SolverTolerances tolerances) {
        this.tolerances = tolerances;
        this.analysis = analysis;
        this.vars = vars;
        this.functions = functions;
        this.weights = new double[functions.length];
        this.use_native = use_native;
        for (int i = 0; i < functions.length; i++) {
            if (!Double.isFinite(functions[i]._weight) || functions[i]._weight < 0.0)
                throw new IllegalArgumentException("Goal weight must be finite and non-negative");
            weights[i] = Math.sqrt(functions[i]._weight);
        }
        for (int i = 0; i < vars.length; i++)
            vars[i].read_from_prescription();
    }

    @Override
    public boolean hasJacobian() {
        return true;
    }

    @Override
    public int apply(int m, int n, double[] x, double[] fvec, double[] fjac, int ldfjac, int iflag) {
        // m should be size of outs
        // n should be size of vars
        // x is current guess for vars
        // fvec is the result of outs
        // fjac is jacobian

        assert m == functions.length;
        assert n == vars.length;

        // if the nprint parameter to lmder is positive, the function is
        // called every nprint iterations with iflag=0, so that the
        // function may perform special operations, such as printing
        // residuals.
        if (iflag == 0)
            return reportProgress(m, fvec);
        if (iflag != 2) {
            computeResiduals(x, fvec);
        } else {
            // compute jacobian
            if (!buildJacobian(x, fjac, ldfjac))
                return -99;
        }
        return 0;
    }

    /**
     * Evaluates the weighted residuals (value - target)*weight at x.
     * On any failure (killed ray, NaN in x, exception in the analysis)
     * all residuals are set to BIGVAL so that lmder rejects the trial step.
     * lmder minimizes ||fvec||^2, so fvec must be the deviation from target:
     * using the raw goal value would drive EFL/Fno/MTF towards zero.
     */
    private void computeResiduals(double[] x, double[] fvec) {
        boolean okay = true;
        evaluations++;
        try {
            for (int i = 0; i < x.length; i++) {
                vars[i].set_scaled_value(x[i]);
                vars[i].write_to_prescription();
            }
            analysis.compute();
        } catch (Exception e) {
            okay = false;
        }
        for (int i = 0; i < functions.length; i++) {
            double value = okay ? functions[i].value() : BIGVAL;
            double r;
            if (!Double.isFinite(value) || value >= BIGVAL) {
                r = BIGVAL;
            } else {
                r = (value - functions[i]._target) * weights[i];
            }
            fvec[i] = Double.isFinite(r) ? r : BIGVAL;
        }
    }

    @Override
    public int apply(int m, int n, double[] x, double[] fvec, int iflag) {
        // m should be size of outs
        // n should be size of vars
        // x is current guess for vars
        // fvec is the result of outs
        // fjac is jacobian

        assert m == functions.length;
        assert n == vars.length;

        // if the nprint parameter to lmder is positive, the function is
        // called every nprint iterations with iflag=0, so that the
        // function may perform special operations, such as printing
        // residuals.
        if (iflag == 0)
            return reportProgress(m, fvec);
        computeResiduals(x, fvec);
        return 0;
    }

    /**
     * Stops the solve at the start of an iteration once {@code stop} is due. lmder then
     * returns {@link SolveStop#STATUS} with x at the design it last accepted.
     */
    public void stopWhen(SolveStop stop) {
        this.stop = stop;
    }

    /**
     * One line per lmder iteration, so a long solve can be told apart from a stuck one.
     * Returns the status for lmder: 0 to carry on, {@link SolveStop#STATUS} to stop.
     */
    private int reportProgress(int m, double[] fvec) {
        iterations++;
        int status = stop.due() ? SolveStop.STATUS : 0;
        if (!logger.isLoggable(Level.CONFIG))
            return status;
        double sos = 0.0;
        for (int i = 0; i < m; i++)
            sos += fvec[i] * fvec[i];
        logger.config(String.format(Locale.ROOT, "lmder: iter=%d evaluations=%d merit=%.9g elapsed=%.1f s",
                iterations, evaluations, Math.sqrt(sos / m), (System.nanoTime() - started) / 1e9));
        if (status != 0)
            logger.config("lmder: stopping, " + stop.reason());
        return status;
    }

    public boolean buildJacobian(double[] x, double[] fjac, int ldfjac) {
        final int n = vars.length;
        final int m = functions.length;
        double[] base = new double[m];
        double[] forward = new double[m];
        double[] backward = new double[m];
        double[] restored = new double[m];
        double[] delta = new double[n];
        boolean success = false;

        try {
            // A derivative is meaningful only around a fully valid accepted point.
            // This also re-establishes x if the preceding LM trial was rejected.
            success = evaluate(x, delta, base);
            for (int j = 0; success && j < n; j++) {
                // Fixed absolute step per variable (scaled units). A relative step
                // degenerates at zero-valued parameters such as fresh aspherics.
                double step = vars[j]._d_delta;
                if (!Double.isFinite(step) || step <= 0.0) {
                    success = false;
                    break;
                }

                boolean usable = false;
                for (int attempt = 0; attempt <= MAX_JACOBIAN_STEP_REDUCTIONS; attempt++) {
                    delta[j] = step;
                    boolean forwardComplete = evaluate(x, delta, forward);
                    delta[j] = -step;
                    boolean backwardComplete = evaluate(x, delta, backward);
                    delta[j] = 0.0;

                    usable = everyResidualHasPerturbedValue(forward, backward);
                    if (forwardComplete && backwardComplete) break;
                    if (attempt < MAX_JACOBIAN_STEP_REDUCTIONS) step *= 0.5;
                }
                if (!usable) {
                    success = false;
                    break;
                }

                for (int i = 0; i < m; i++) {
                    double derivative;
                    if (isUsable(forward[i]) && isUsable(backward[i]))
                        derivative = (forward[i] - backward[i]) / (2.0 * step);
                    else if (isUsable(forward[i]))
                        derivative = (forward[i] - base[i]) / step;
                    else
                        derivative = (base[i] - backward[i]) / step;
                    derivative *= weights[i];
                    if (!Double.isFinite(derivative)) {
                        success = false;
                        break;
                    }
                    fjac[i + j * ldfjac] = derivative;
                }
            }
        } finally {
            // A failed probe must never leak its prescription or partial analysis
            // state to the caller. Restoration failure invalidates the Jacobian.
            Arrays.fill(delta, 0.0);
            success &= evaluate(x, delta, restored);
        }
        return success;
    }

    private static boolean everyResidualHasPerturbedValue(
            double[] forward, double[] backward) {
        for (int i = 0; i < forward.length; i++)
            if (!isUsable(forward[i]) && !isUsable(backward[i])) return false;
        return true;
    }

    private static boolean isUsable(double value) {
        return Double.isFinite(value) && value < BIGVAL;
    }

    /** Evaluate raw goal values at {@code x + delta}; invalid goals are stored as NaN. */
    private boolean evaluate(double[] x, double[] delta, double[] values) {
        evaluations++;
        try {
            for (int i = 0; i < delta.length; i++) {
                vars[i].set_scaled_value(x[i] + delta[i]);
                vars[i].write_to_prescription();
            }
            analysis.compute();
        } catch (Exception e) {
            Arrays.fill(values, Double.NaN);
            return false;
        }
        boolean complete = true;
        for (int i = 0; i < functions.length; i++) {
            double value = functions[i].value();
            if (isUsable(value)) values[i] = value;
            else {
                values[i] = Double.NaN;
                complete = false;
            }
        }
        return complete;
    }

    /** Retained for callers that need to evaluate a complete perturbed goal vector. */
    public boolean nudge(double[] x, double[] delta, double[] resid) {
        return evaluate(x, delta, resid);
    }

    private void validateInitialContrastSamples() {
        if (analysis._contrasts == null) return;
        int invalidCount = 0;
        String first = null;
        for (var contrast : analysis._contrasts) {
            for (var field : contrast.fields) {
                for (var wavelength : field.wavelengths()) {
                    for (var sample : wavelength.samples()) {
                        if (sample.valid()) continue;
                        invalidCount++;
                        if (first == null) {
                            var failure = sample.failure();
                            first = "first failure: " + failure.ray() + " ray encountered "
                                    + failure.exceptionType() + " at surface " + failure.surface()
                                    + ", field=" + field.field().y
                                    + ", wavelength=" + wavelength.wavelength() + " nm"
                                    + ", frequency=" + contrast.spatialFrequency + " cycles/mm"
                                    + ", pupil=" + sample.pupil();
                        }
                    }
                }
            }
        }
        if (invalidCount > 0)
            throw new IllegalStateException("Cannot start optimization: " + invalidCount
                    + " contrast samples contain failed rays; " + first);
    }

    private void validateMtfProxyGoals() {
        for (var diagnostic : GoalMTFProxy.frequencyDiagnostics(functions)) {
            String prefix = "MTF proxy frequency=" + diagnostic.frequency() + " cycles/model-length: ";
            if (diagnostic.validSamples() > 0) {
                String summary = prefix + "max abs(pi*f*delta)=" + diagnostic.maxArgument()
                        + " at " + diagnostic.worstSample().sampleDescription();
                if (diagnostic.outsideMonotonicInterval())
                    logger.warning(summary + "; at or above pi/2, merit reduction can increase aberration");
                else logger.config(summary);
            }
            if (diagnostic.invalidSamples() > 0)
                logger.warning(prefix + diagnostic.invalidSamples() + " invalid samples; first: "
                        + diagnostic.firstInvalidSample().sampleDescription());
        }
    }

    private void validateInputs() {
        analysis.compute();
        validateInitialContrastSamples();
        validateMtfProxyGoals();
    }

    public Solver getSolver() {
        validateInputs();
        return new LMDerSolver(analysis, vars, functions, use_native, tolerances);
    }

    @Override
    public String toString() {
        var sb = new StringBuilder();
        sb.append("Vars:\n");
        for (int i = 0; i < vars.length; i++)
            sb.append(vars[i].toString()).append('\n');
        sb.append("Values:\n");
        for (int i = 0; i < functions.length; i++)
            sb.append(functions[i].toString()).append('\n');
        sb.append("RMS: ").append(getRMS()).append('\n');
        return sb.toString();
    }

    public Goal[] goals() {
        return functions;
    }
    public Var[] variables() {
        return vars;
    }
    public double getRMS() {
        double sos = 0.0;
        double[] resid = new double[functions.length];
        for (int i = 0; i < functions.length; i++) {
            resid[i] = (functions[i]._target - functions[i]. value())*weights[i];
            sos += M.square(resid[i]);
        }
        if (M.isZero(sos))
            return sos;
        return Math.sqrt(sos / functions.length);
    }
}
