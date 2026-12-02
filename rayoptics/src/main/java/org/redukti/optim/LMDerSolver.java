// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.mathlib.MinPack;

import java.util.Arrays;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public class LMDerSolver implements Solver {

    private static final Logger logger = Logger.getLogger(LMDerSolver.class.getName());

    private Analysis analysis;
    /** number of vars in lmder parlance */
    private Var[] vars;
    /** number of functions in lmder parlance */
    private Goal[] functions;
    private boolean use_native = false;
    /** What a trial asked for; a null field keeps the default chosen below. */
    private final SolverTolerances tolerances;

    public LMDerSolver(Analysis analysis, Var[] vars, Goal[] functions, boolean use_native) {
        this(analysis, vars, functions, use_native, SolverTolerances.DEFAULTS);
    }

    public LMDerSolver(Analysis analysis, Var[] vars, Goal[] functions, boolean use_native,
                       SolverTolerances tolerances) {
        this.analysis = analysis;
        this.vars = vars;
        this.functions = functions;
        this.use_native = use_native;
        this.tolerances = tolerances;
    }

    @Override
    public int solve() {
        var fcn = new LMDerMeritFunction(analysis, vars, functions, use_native);
        fcn.stopWhen(new SolveStop(tolerances.timeLimit()));
        int m = functions.length;           // number of functions
        int n = vars.length;                // number of variables, must not exceed m
        if (m < n)
            throw new IllegalArgumentException("Number of goals must be >= number of variables");

        // Setup initial solution vector - this is just read from the values in
        // the prescription
        double[] x  = new double[n];
        for (int i = 0; i < x.length; i++) {
            // x[] will be scaled values
            x[i] = vars[i].read_from_prescription();
        }
        double[] diag = new double[n];
        Arrays.fill(diag, 1.0);

        int info = 0;
        if (use_native) {
//            try {
//                info = MinpackFFM.lmder(fcn, m, n, x, diag,2);
//            }
//            catch (Throwable t) {
//                info = -99;
//            }
        }
        else {
            double[] fvec = new double[m];      // Results of goals
            double[] fjac = new double[m * n];    // Space for jacobian
            int ldfjac = m;
            // The defaults live in SolverTolerances; a trial's 'solver' settings
            // replace them there, so this only reads what it was given.
            double ftol = tolerances.ftol();
            double xtol = tolerances.xtol();
            double gtol = tolerances.gtol();
            int maxfev = tolerances.maxEvaluations(n);
            if (logger.isLoggable(Level.CONFIG))
                logger.config(String.format(Locale.ROOT,
                        "lmder: n=%d m=%d ftol=%g xtol=%g gtol=%g maxfev=%d time-limit=%s",
                        n, m, ftol, xtol, gtol, maxfev, tolerances.timeLimit() > 0.0
                                ? tolerances.timeLimit() + " s" : "none"));
            int mode = 1; // 1=scale internally 2=scale using diag
            double factor = 100;
            int nprint = 1;

            int[] nfev = new int[1], njev = new int[1];
            int[] ipvt = new int[n];
            double epsfcn = 0.0;

            double[] qtf = new double[n];
            double[] wa1 = new double[n];
            double[] wa2 = new double[n];
            double[] wa3 = new double[n];
            double[] wa4 = new double[m];
            info = MinPack.lmder(fcn, m, n, x, fvec, fjac, ldfjac,
                    ftol, xtol, gtol, maxfev, diag, mode, factor, nprint,
                    nfev, njev, ipvt, qtf, wa1, wa2, wa3, wa4, epsfcn);
            System.out.println("lmder: info=" + info + " nfev=" + nfev[0] + " njev=" + njev[0]
                    + " (each njev costs 2n=" + (2 * n) + " evaluations via central differences)");
        }

        // Set final solution vector
        for (int i = 0; i < x.length; i++) {
            vars[i].set_scaled_value(x[i]);
            // Update prescription
            vars[i].write_to_prescription();
        }
        // A failed Jacobian or rejected trial can leave Analysis describing the
        // last perturbed point, including partially populated contrast results.
        // Recompute at lmder's accepted x so reporting is coherent even for info < 0.
        analysis.compute();

        return info;
    }}
