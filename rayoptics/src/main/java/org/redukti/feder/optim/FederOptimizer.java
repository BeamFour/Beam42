// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederCumulative;
import org.redukti.feder.FederPathDerivatives;
import org.redukti.feder.FederWaveAberration;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.mathlib.MinPack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Least squares with fixed launches and analytic Feder derivatives.
 * Launch indices enumerate the wavelength blocks in order, then the rays within each block.
 */
public final class FederOptimizer {
    private final List<Wavelength> wavelengths;
    private final int rayCount;
    private final boolean contrast;
    private final List<FederVariable> variables;
    private final List<FederGoal> goals;
    private final List<FederRadialClearance> clearances;
    private final List<ContrastCentering> contrastCentering;
    private final int[] centeringByRow;
    /** One ray's cumulative matrices, refilled for each ray of each Jacobian evaluation. */
    private FederCumulative cumulative;
    /** Image-plane ray derivatives, one set per variable, refilled by each Jacobian evaluation. */
    private final ImagePlaneRayDerivatives[] rayDerivatives;

    public FederOptimizer(FederSystem system, List<RayLaunch> launches,
                          List<FederVariable> variables, List<FederGoal> goals) {
        this(List.of(new Wavelength(system, launches)), variables, goals);
    }

    /** One index set and its fixed launches. All wavelength blocks share the same geometry. */
    public record Wavelength(FederSystem system, List<RayLaunch> launches, List<Double> startTerms) {
        public Wavelength(FederSystem system, List<RayLaunch> launches) {
            this(system, launches, List.of());
        }

        public Wavelength {
            launches = List.copyOf(launches);
            startTerms = List.copyOf(startTerms);
            if (launches.isEmpty())
                throw new IllegalArgumentException("each wavelength requires fixed launches");
            if (!startTerms.isEmpty() && (startTerms.size() != launches.size()
                    || startTerms.stream().anyMatch(term -> !Double.isFinite(term))))
                throw new IllegalArgumentException("provide one finite start term per launch");
        }
    }

    /** The first block is the reference wavelength for paraxial goals and the solve result. */
    public FederOptimizer(List<Wavelength> wavelengths, List<FederVariable> variables,
                          List<FederGoal> goals) {
        this(wavelengths, variables, goals, List.of());
    }

    /** Rejects trial geometries that fail any of the specified radial clearances. */
    public FederOptimizer(List<Wavelength> wavelengths, List<FederVariable> variables,
                          List<FederGoal> goals, List<FederRadialClearance> clearances) {
        this(wavelengths, variables, goals, clearances, List.of());
    }

    /**
     * One field, frequency and orientation. Reference pairs use pupil quadrature weights.
     * Their mean is subtracted from all the listed goal rows, across wavelengths.
     */
    public record ContrastCentering(List<FederGoal.ContrastPair> referencePairs, List<Integer> rows) {
        public ContrastCentering {
            referencePairs = List.copyOf(referencePairs);
            rows = List.copyOf(rows);
        }
    }

    public FederOptimizer(List<Wavelength> wavelengths, List<FederVariable> variables,
                          List<FederGoal> goals, List<FederRadialClearance> clearances,
                          List<ContrastCentering> contrastCentering) {
        this.wavelengths = wavelengths.stream()
                .map(w -> new Wavelength(copySystem(w.system()), w.launches(), w.startTerms())).toList();
        rayCount = this.wavelengths.stream().mapToInt(w -> w.launches().size()).sum();
        this.variables = List.copyOf(variables);
        rayDerivatives = new ImagePlaneRayDerivatives[this.variables.size()];
        for (int j = 0; j < rayDerivatives.length; j++)
            rayDerivatives[j] = new ImagePlaneRayDerivatives(new double[rayCount], new double[rayCount],
                    new double[rayCount], new double[rayCount]);
        this.goals = List.copyOf(goals);
        contrast = this.goals.stream().anyMatch(FederGoal.ContrastPair.class::isInstance);
        this.clearances = List.copyOf(clearances);
        this.contrastCentering = List.copyOf(contrastCentering);
        centeringByRow = new int[this.goals.size()];
        Arrays.fill(centeringByRow, -1);
        if (this.wavelengths.isEmpty() || variables.isEmpty() || goals.size() < variables.size())
            throw new IllegalArgumentException("provide launches and at least as many goals as variables");
        var baseline = this.wavelengths.get(0).system().surfaces;
        int image = baseline.length - 1;
        for (var clearance : this.clearances)
            if (clearance.surface() >= image - 1)
                throw new IllegalArgumentException("clearance must lie between optical surfaces");
        for (Wavelength wavelength : this.wavelengths)
            validateGeometry(baseline, wavelength.system().surfaces);
        var parameters = new HashSet<>();
        for (FederVariable variable : this.variables) {
            variable.validate(image);
            if (variable.parameter() instanceof FederPerturbation.Index) {
                if (contrast)
                    throw new IllegalArgumentException("contrast does not support index variables");
                if (this.wavelengths.size() > 1)
                    throw new IllegalArgumentException("multi-wavelength index variables require a dispersion model");
            }
            if (!parameters.add(variable.parameter()))
                throw new IllegalArgumentException("duplicate optimization parameter: " + variable.parameter());
        }
        for (int row = 0; row < this.goals.size(); row++) {
            FederGoal goal = this.goals.get(row);
            if (goal instanceof FederGoal.SpotRms spot) {
                for (var sample : spot.samples())
                    checkRay(sample.ray());
                for (var sample : spot.centroidSamples())
                    checkRay(sample.ray());
            } else if (goal instanceof FederGoal.GeometricMtf mtf) {
                for (var sample : mtf.samples())
                    checkRay(sample.ray());
            } else if (goal instanceof FederGoal.EdgeGap gap) {
                if (gap.surface() >= image - 1)
                    throw new IllegalArgumentException("edge gap must lie between optical surfaces");
            } else if (goal instanceof FederGoal.FNumber fNumber) {
                if (fNumber.stopSurface() >= image)
                    throw new IllegalArgumentException("f-number stop must be an optical surface");
            } else if (goal instanceof FederGoal.ParameterAnchor anchor) {
                if (anchor.parameter().surface() >= image)
                    throw new IllegalArgumentException("anchor must lie on an optical surface");
            } else if (goal instanceof FederGoal.ContrastBalance balance) {
                checkContrastRows(balance.sagittal(), row);
                checkContrastRows(balance.tangential(), row);
            } else if (goal instanceof FederGoal.ContrastPair pair) {
                checkContrastPair(pair);
            } else if (goal instanceof FederGoal.RayAberration aberration) {
                checkRay(aberration.ray());
                checkRay(aberration.referenceRay());
            }
        }
        for (int group = 0; group < this.contrastCentering.size(); group++) {
            var centering = this.contrastCentering.get(group);
            for (var pair : centering.referencePairs()) {
                checkContrastPair(pair);
                if (pair.band() != 0)
                    throw new IllegalArgumentException("centering samples must use the reference wavelength");
            }
            for (int row : centering.rows()) {
                if (row < 0 || row >= this.goals.size()
                        || !(this.goals.get(row) instanceof FederGoal.ContrastPair)
                        || centeringByRow[row] >= 0)
                    throw new IllegalArgumentException("centering requires distinct contrast pair rows");
                centeringByRow[row] = group;
            }
        }
    }

    private void checkContrastPair(FederGoal.ContrastPair pair) {
        if (pair.band() >= wavelengths.size()
                || Math.max(pair.reference(), pair.partner()) >= wavelengths.get(pair.band()).launches().size())
            throw new IllegalArgumentException("contrast pair is outside its wavelength block");
    }

    private void checkContrastRows(List<Integer> rows, int balanceRow) {
        for (int row : rows)
            if (row < 0 || row >= balanceRow || !(goals.get(row) instanceof FederGoal.ContrastPair))
                throw new IllegalArgumentException("balance requires preceding contrast pair rows");
    }

    private static void validateGeometry(FederSurface[] reference, FederSurface[] surfaces) {
        int image = surfaces.length - 1;
        if (surfaces.length != reference.length)
            throw new IllegalArgumentException("wavelength blocks must share geometry");
        if (surfaces[0].c != 0 || !surfaces[0].undeformed()
                || surfaces[image].c != 0 || !surfaces[image].undeformed()
                || surfaces[image].n != surfaces[image - 1].n)
            throw new IllegalArgumentException("the first and last surfaces must be locating planes");
        for (int i = 0; i <= image; i++) {
            var a = reference[i];
            var b = surfaces[i];
            if (a.c != b.c || a.k != b.k || a.t != b.t || !Arrays.equals(a.a, b.a)
                    || !Arrays.equals(a.odd, b.odd))
                throw new IllegalArgumentException("wavelength blocks must share geometry");
        }
    }

    private static FederSystem copySystem(FederSystem system) {
        return new FederSystem(Arrays.stream(system.surfaces)
                .map(s -> new FederSurface(s.c, s.k, s.a, s.odd, s.t, s.n))
                .toArray(FederSurface[]::new));
    }

    private void checkRay(int ray) {
        if (ray >= rayCount)
            throw new IllegalArgumentException("goal ray is outside the launch list: " + ray);
    }

    /** The solver uses offsets from the baseline, so its starting coordinates are zero. */
    public double[] initialCoordinates() {
        return new double[variables.size()];
    }

    /** Weighted residuals and their column-major Jacobian in solver coordinates. */
    public record Evaluation(double[] residuals, double[] jacobian) {
    }

    public record Result(FederSystem system, double[] coordinates, double[] residuals, int status) {
    }

    /**
     * The status of a solve that a {@link Monitor} stopped. The result holds the design
     * the solver had accepted by then.
     */
    public static final int STOPPED = -2;

    /** Watches a solve, once per iteration. */
    @FunctionalInterface
    public interface Monitor {
        /**
         * Called at the start of each solver iteration.
         *
         * @param evaluations trial steps traced so far, the count lmder's maxfev limits
         * @param residuals   the residuals at the accepted point; do not modify
         * @return false to stop the solve, which then returns {@link #STOPPED}
         */
        boolean iteration(int evaluations, double[] residuals);
    }

    /**
     * lmder's stopping tests, and the monitor. {@link #solve(double)} is
     * {@code ftol = xtol = tolerance}, {@code gtol = 0}, {@code 100 * (n + 1)} evaluations
     * and no monitor, which is what lmder1 uses.
     *
     * @param monitor null to run without one
     */
    public record Settings(double ftol, double xtol, double gtol, int maxEvaluations, Monitor monitor) {
    }

    /** Evaluates the weighted residuals without constructing the Jacobian. */
    public double[] residuals(double[] coordinates) {
        return requireTrace(coordinates).residuals();
    }

    /** Evaluates the analytic Jacobian at an explicit trial point. */
    public Evaluation evaluate(double[] coordinates) {
        Trial trial = requireTrace(coordinates);
        double[] jacobian = new double[goals.size() * variables.size()];
        jacobian(trial, jacobian, goals.size());
        return new Evaluation(trial.residuals(), jacobian);
    }

    /** Solves the configured goals and returns the accepted system for inspection. */
    public Result solve(double tolerance) {
        return solve(initialCoordinates(), tolerance);
    }

    /** Solves from explicit offsets relative to the original geometry. */
    public Result solve(double[] coordinates, double tolerance) {
        if (!(tolerance > 0.0) || !Double.isFinite(tolerance))
            throw new IllegalArgumentException("solver tolerance must be positive and finite");
        return solve(coordinates, new Settings(tolerance, tolerance, 0.0,
                100 * (variables.size() + 1), null));
    }

    /** Solves the configured goals with explicit stopping tests. */
    public Result solve(Settings settings) {
        return solve(initialCoordinates(), settings);
    }

    /** Solves from explicit offsets relative to the original geometry. */
    public Result solve(double[] coordinates, Settings settings) {
        int m = goals.size(), n = variables.size();
        if (settings.maxEvaluations() <= 0)
            throw new IllegalArgumentException("solver evaluation limit must be positive");
        double[] x = coordinates.clone();
        Trial initial = requireTrace(x);
        double initialNorm = 0.0;
        for (double residual : initial.residuals())
            initialNorm = Math.hypot(initialNorm, residual);
        double penalty = 10.0 * Math.max(1.0, initialNorm);
        if (!Double.isFinite(penalty))
            throw new IllegalArgumentException("initial merit is too large");

        MinPack.Lmder_Function function = new MinPack.Lmder_Function() {
            private double[] lastCoordinates = x.clone();
            private Trial lastTrial = initial;
            private int evaluations = 1;

            @Override
            public boolean hasJacobian() {
                return true;
            }

            @Override
            public int apply(int rows, int columns, double[] coordinates, double[] fvec,
                             double[] fjac, int ldfjac, int iflag) {
                // Before anything is traced: x and fvec are the accepted point here.
                if (iflag == 0)
                    return settings.monitor().iteration(evaluations, fvec) ? 0 : STOPPED;
                if (!Arrays.equals(lastCoordinates, coordinates)) {
                    lastTrial = trace(coordinates);
                    lastCoordinates = coordinates.clone();
                    evaluations++;
                }
                if (iflag == 1) {
                    if (lastTrial == null) {
                        // A failed trial must cost more than the initial accepted point.
                        Arrays.fill(fvec, penalty);
                    } else {
                        System.arraycopy(lastTrial.residuals(), 0, fvec, 0, m);
                    }
                } else if (iflag == 2) {
                    if (lastTrial == null)
                        return -1;
                    try {
                        jacobian(lastTrial, fjac, ldfjac);
                    } catch (IllegalStateException singular) {
                        return -1;
                    }
                }
                return 0;
            }
        };

        double[] fvec = new double[m];
        double[] fjac = new double[m * n];
        double[] diag = new double[n];
        // The call lmder1 makes, except that a monitor asks for the per-iteration callback.
        int status = MinPack.lmder(function, m, n, x, fvec, fjac, m,
                settings.ftol(), settings.xtol(), settings.gtol(), settings.maxEvaluations(),
                diag, 1, 100.0, settings.monitor() == null ? 0 : 1,
                new int[1], new int[1], new int[n], new double[n],
                new double[n], new double[n], new double[n], new double[m], 0.0);
        if (status == 8)
            status = 4;             // as lmder1 reports it
        Trial accepted = requireTrace(x);
        return new Result(copySystem(accepted.system()), x, accepted.residuals(), status);
    }

    private record TraceBlock(FederSystem system, int offset, int count,
                              List<FederTrace.Surface> records, double[] paths) {
        FederTrace.Surface image() { return records.get(records.size() - 1); }
    }

    private record Intercepts(double[] y, double[] z) {
    }

    private record Trial(FederSystem system, Intercepts rays, List<TraceBlock> blocks, double[] residuals) {
    }

    private Trial requireTrace(double[] coordinates) {
        Trial trial = trace(coordinates);
        if (trial == null)
            throw new IllegalArgumentException("trial failed clearance, fixed-launch tracing or goal evaluation");
        return trial;
    }

    private Trial trace(double[] coordinates) {
        if (coordinates.length != variables.size())
            throw new IllegalArgumentException("wrong number of solver coordinates");
        var intercepts = new Intercepts(new double[rayCount], new double[rayCount]);
        var blocks = new ArrayList<TraceBlock>(wavelengths.size());
        int offset = 0;
        for (Wavelength wavelength : wavelengths) {
            FederSystem system = trialSystem(wavelength.system().surfaces, coordinates);
            if (system == null)
                return null;
            if (offset == 0)
                for (var clearance : clearances)
                    if (!clearance.allows(system))
                        return null;
            var launches = wavelength.launches();
            var rays = new FederRays(launches.size());
            for (int i = 0; i < rays.size; i++)
                launches.get(i).place(rays, i);
            double[] paths = null;
            if (contrast) {
                var starts = wavelength.startTerms();
                paths = starts.isEmpty() ? FederWaveAberration.startTerms(rays)
                        : starts.stream().mapToDouble(Double::doubleValue).toArray();
            }
            var records = system.trace(rays);
            for (int i = 0; i < rays.size; i++) {
                if (!rays.valid[i] || !Double.isFinite(rays.y[i]) || !Double.isFinite(rays.z[i]))
                    return null;
            }
            System.arraycopy(rays.y, 0, intercepts.y, offset, rays.size);
            System.arraycopy(rays.z, 0, intercepts.z, offset, rays.size);
            if (paths != null)
                for (int i = 0; i < paths.length; i++)
                    paths[i] = FederWaveAberration.opticalPath(system, records, i, paths[i]);
            blocks.add(new TraceBlock(system, offset, rays.size, records, paths));
            offset += rays.size;
        }
        FederSystem reference = blocks.get(0).system();
        double[] residuals = residuals(reference, intercepts, blocks);
        for (double residual : residuals)
            if (!Double.isFinite(residual))
                return null;
        return new Trial(reference, intercepts, blocks, residuals);
    }

    private FederSystem trialSystem(FederSurface[] baseline, double[] coordinates) {
        FederSurface[] surfaces = baseline.clone();
        for (int j = 0; j < coordinates.length; j++) {
            FederVariable variable = variables.get(j);
            int s = variable.parameter().surface();
            double value = Math.fma(variable.scale(), coordinates[j], variable.value(baseline[s]));
            if (!Double.isFinite(value) || (variable.parameter() instanceof FederPerturbation.Index
                    && value <= 0.0))
                return null;
            surfaces[s] = variable.withValue(surfaces[s], value);
        }
        return new FederSystem(surfaces);
    }

    private double[] residuals(FederSystem system, Intercepts rays, List<TraceBlock> blocks) {
        double[] residuals = new double[goals.size()];
        double[] offsets = contrastOffsets(pair -> pairValue(blocks, pair));
        for (int i = 0; i < goals.size(); i++) {
            FederGoal goal = goals.get(i);
            double value;
            if (goal instanceof FederGoal.SpotRms spot) {
                value = spot(rays, spot).rms();
            } else if (goal instanceof FederGoal.GeometricMtf mtf) {
                value = mtf(rays, mtf, null);
            } else if (goal instanceof FederGoal.ContrastPair pair) {
                value = pairValue(blocks, pair);
                if (centeringByRow[i] >= 0)
                    value -= offsets[centeringByRow[i]];
            } else if (goal instanceof FederGoal.ContrastBalance balance) {
                value = dotRows(balance.sagittal(), residuals, residuals, 0)
                        - dotRows(balance.tangential(), residuals, residuals, 0);
            } else if (goal instanceof FederGoal.EdgeGap gap) {
                value = FederGoal.EdgeGap.gapAt(system, gap.surface(), gap.height());
            } else if (goal instanceof FederGoal.ParameterAnchor anchor) {
                value = anchor.value(system);
            } else if (goal instanceof FederGoal.EffectiveFocalLength) {
                value = FederParaxial.trace(system, -1, null).focalLength(imageIndex(system));
            } else if (goal instanceof FederGoal.FNumber fNumber) {
                value = FederParaxial.trace(system, fNumber.stopSurface(), null).fNumber(fNumber.stopHeight());
            } else {
                var aberration = (FederGoal.RayAberration) goal;
                double[] coordinate = aberration.axis() == FederGoal.Axis.Y ? rays.y : rays.z;
                value = coordinate[aberration.ray()] - coordinate[aberration.referenceRay()];
            }
            residuals[i] = Math.sqrt(goal.weight()) * (value - goal.target());
        }
        return residuals;
    }

    private void jacobian(Trial trial, double[] jacobian, int stride) {
        Intercepts rays = trial.rays();
        // Ray by ray, so each ray's matrices are used for every variable while still in cache.
        double[] rayDerivative = new double[4];
        for (TraceBlock block : trial.blocks()) {
            for (int i = 0; i < block.count(); i++) {
                for (int s = 1; s < block.records().size(); s++) {
                    var record = block.records().get(s);
                    if (record.xi[i] == 0.0 || record.xiPrime[i] == 0.0)
                        throw new IllegalStateException("singular ray derivative at surface " + s);
                }
                cumulative = FederCumulative.of(cumulative, block.system(), block.records(), i);
                int k = block.offset() + i;
                for (int j = 0; j < variables.size(); j++) {
                    cumulative.derivative(variables.get(j).parameter(), rayDerivative);
                    var derivatives = rayDerivatives[j];
                    derivatives.y[k] = rayDerivative[0];
                    derivatives.z[k] = rayDerivative[1];
                    derivatives.dirY[k] = rayDerivative[2];
                    derivatives.dirZ[k] = rayDerivative[3];
                }
            }
        }
        Spot[] spots = new Spot[goals.size()];
        double[][] mtfSensitivities = new double[goals.size()][];
        for (int i = 0; i < goals.size(); i++) {
            if (goals.get(i) instanceof FederGoal.SpotRms spot)
                spots[i] = spot(rays, spot);
            else if (goals.get(i) instanceof FederGoal.GeometricMtf mtf) {
                mtfSensitivities[i] = new double[mtf.samples().size()];
                mtf(rays, mtf, mtfSensitivities[i]);
            }
        }

        for (int j = 0; j < variables.size(); j++) {
            FederVariable variable = variables.get(j);
            var derivatives = rayDerivatives[j];
            double[] offsets = contrastOffsets(pair ->
                    pairDerivative(trial.blocks(), pair, variable.parameter(), derivatives));
            for (int i = 0; i < goals.size(); i++) {
                FederGoal goal = goals.get(i);
                double derivative;
                if (goal instanceof FederGoal.SpotRms spot) {
                    derivative = spotDerivative(rays, spot, spots[i], derivatives);
                } else if (goal instanceof FederGoal.GeometricMtf mtf) {
                    double[] axis = mtf.axis() == FederGoal.Axis.Y ? derivatives.y : derivatives.z;
                    derivative = 0.0;
                    for (int k = 0; k < mtf.samples().size(); k++)
                        derivative += mtfSensitivities[i][k]
                                * axis[mtf.samples().get(k).ray()];
                } else if (goal instanceof FederGoal.ContrastPair pair) {
                    derivative = pairDerivative(trial.blocks(), pair, variable.parameter(), derivatives);
                    if (centeringByRow[i] >= 0)
                        derivative -= offsets[centeringByRow[i]];
                } else if (goal instanceof FederGoal.ContrastBalance balance) {
                    int column = j * stride;
                    // The referenced rows already include their weights and the variable scale.
                    double[] residuals = trial.residuals();
                    double difference = dotRows(balance.sagittal(), residuals, jacobian, column)
                            - dotRows(balance.tangential(), residuals, jacobian, column);
                    double scaled = 2.0 * Math.sqrt(balance.weight()) * difference;
                    if (!Double.isFinite(scaled))
                        throw new IllegalStateException("non-finite Feder balance Jacobian entry");
                    jacobian[i + column] = scaled;
                    continue;
                } else if (goal instanceof FederGoal.EdgeGap gap) {
                    derivative = edgeDerivative(trial.system(), gap, variable.parameter());
                } else if (goal instanceof FederGoal.ParameterAnchor anchor) {
                    derivative = anchor.parameter().equals(variable.parameter()) ? 1.0 : 0.0;
                } else if (goal instanceof FederGoal.EffectiveFocalLength) {
                    derivative = FederParaxial.trace(trial.system(), -1, variable.parameter())
                            .focalLengthDerivative(imageIndex(trial.system()));
                } else if (goal instanceof FederGoal.FNumber fNumber) {
                    derivative = FederParaxial.trace(trial.system(), fNumber.stopSurface(), variable.parameter())
                            .fNumberDerivative(fNumber.stopHeight());
                } else {
                    var aberration = (FederGoal.RayAberration) goal;
                    double[] axis = aberration.axis() == FederGoal.Axis.Y ? derivatives.y : derivatives.z;
                    derivative = axis[aberration.ray()] - axis[aberration.referenceRay()];
                }
                double scaled = Math.sqrt(goal.weight()) * variable.scale() * derivative;
                if (!Double.isFinite(scaled))
                    throw new IllegalStateException("non-finite Feder Jacobian entry");
                jacobian[i + j * stride] = scaled;
            }
        }
    }

    // Beam42 contrast centering projects out the reference band's pupil-weighted
    // mean. The same linear operation on raw OPD derivatives gives the offset Jacobian.
    private double[] contrastOffsets(ToDoubleFunction<FederGoal.ContrastPair> evaluate) {
        double[] offsets = new double[contrastCentering.size()];
        for (int i = 0; i < offsets.length; i++) {
            double sum = 0.0;
            double weight = 0.0;
            for (var pair : contrastCentering.get(i).referencePairs()) {
                sum += pair.weight() * evaluate.applyAsDouble(pair);
                weight += pair.weight();
            }
            offsets[i] = weight > 0.0 ? sum / weight : 0.0;
        }
        return offsets;
    }

    private static double pairValue(List<TraceBlock> blocks, FederGoal.ContrastPair pair) {
        var block = blocks.get(pair.band());
        return (contrastPath(block, pair, pair.partner())
                - contrastPath(block, pair, pair.reference())) / pair.wavelength();
    }

    /**
     * Derivatives of the transverse intercepts and direction cosines at the image plane
     * for one construction parameter (one Jacobian column). Each array is indexed by ray
     * across wavelength blocks.
     */
    private record ImagePlaneRayDerivatives(double[] y, double[] z, double[] dirY, double[] dirZ) {
    }

    private static double pairDerivative(List<TraceBlock> blocks, FederGoal.ContrastPair pair,
                                         FederPerturbation.Parameter parameter, ImagePlaneRayDerivatives derivatives) {
        var block = blocks.get(pair.band());
        return (contrastDerivative(block, pair, pair.partner(), parameter,
                derivatives)
                - contrastDerivative(block, pair, pair.reference(), parameter,
                derivatives)) / pair.wavelength();
    }

    private static double dotRows(List<Integer> rows, double[] left, double[] right, int offset) {
        double sum = 0.0;
        for (int row : rows)
            sum += left[row] * right[offset + row];
        return sum;
    }

    // Beam42 extension of Feder's 1957 Eq. (4) for RayOptics contrast. Evaluate each
    // ray against the supplied transverse image centre shared across wavelengths.
    // The common optical path offset cancels when the two ray values are subtracted.
    private static double contrastPath(TraceBlock block, FederGoal.ContrastPair pair, int ray) {
        var image = block.image();
        double y = image.y[ray] - pair.imageY(), z = image.z[ray] - pair.imageZ();
        double along = y * image.dirY[ray] + z * image.dirZ[ray];
        double q = y * y + z * z - along * along;
        double root = Math.sqrt(pair.radius() * pair.radius() - q);
        return imageIndex(block.system()) * (along - q / (pair.radius() + root)) - block.paths()[ray];
    }

    // Differentiate the shared-centre extension with the launch, centre, radius and image index fixed.
    private static double contrastDerivative(TraceBlock block, FederGoal.ContrastPair pair, int ray,
                                             FederPerturbation.Parameter parameter, ImagePlaneRayDerivatives d) {
        var image = block.image();
        int i = block.offset() + ray;
        double y = image.y[ray] - pair.imageY(), z = image.z[ray] - pair.imageZ();
        double along = y * image.dirY[ray] + z * image.dirZ[ray];
        double direction = y * d.dirY[i] + z * d.dirZ[i];
        double dAlong = d.y[i] * image.dirY[ray] + d.z[i] * image.dirZ[ray] + direction;
        double q = y * y + z * z - along * along;
        double dCorrection = (y * d.y[i] + z * d.z[i] - along * dAlong) /
                Math.sqrt(pair.radius() * pair.radius() - q);
        // The projected intercept motion cancels the image term in the optical path derivative.
        return imageIndex(block.system()) * (direction - dCorrection)
                - FederPathDerivatives.local(block.system(), block.records(), parameter, ray);
    }

    private static double imageIndex(FederSystem system) {
        return system.surfaces[system.surfaces.length - 1].n;
    }

    private static double edgeDerivative(FederSystem system, FederGoal.EdgeGap gap,
                                         FederPerturbation.Parameter parameter) {
        int surface = parameter.surface();
        if (parameter instanceof FederPerturbation.Separation)
            return surface == gap.surface() ? 1.0 : 0.0;
        if (surface != gap.surface() && surface != gap.surface() + 1)
            return 0.0;
        double sag = FederPerturbation.sagSensitivity(system.surfaces[surface],
                gap.height() * gap.height(), parameter);
        return surface == gap.surface() ? -sag : sag;
    }

    /** Smith's sine and cosine sums, with optional sensitivities to projected intercepts. */
    private static double mtf(Intercepts rays, FederGoal.GeometricMtf goal, double[] sensitivities) {
        double[] coordinates = goal.axis() == FederGoal.Axis.Y ? rays.y : rays.z;
        double origin = coordinates[goal.samples().get(0).ray()];
        double angularFrequency = 2 * Math.PI * goal.frequency();
        double cosine = 0.0, sine = 0.0, weight = 0.0;
        for (var sample : goal.samples()) {
            double phase = angularFrequency * (coordinates[sample.ray()] - origin);
            cosine += sample.weight() * Math.cos(phase);
            sine += sample.weight() * Math.sin(phase);
            weight += sample.weight();
        }
        double norm = Math.hypot(cosine, sine);
        double magnitude = norm / weight;
        // At numerical zero use the zero subgradient of the complex magnitude.
        if (sensitivities != null && magnitude > 8 * Math.ulp(1.0)) {
            for (int i = 0; i < sensitivities.length; i++) {
                var sample = goal.samples().get(i);
                double phase = angularFrequency * (coordinates[sample.ray()] - origin);
                sensitivities[i] = angularFrequency * (sample.weight() / weight)
                        * ((sine / norm) * Math.cos(phase) - (cosine / norm) * Math.sin(phase));
            }
        }
        return magnitude;
    }

    private record Spot(double y, double z, double centroidWeight, double totalWeight, double rms) {
    }

    private static Spot spot(Intercepts rays, FederGoal.SpotRms goal) {
        double y = 0.0, z = 0.0, centroidWeight = 0.0;
        for (var sample : goal.centroidSamples()) {
            y += sample.weight() * rays.y[sample.ray()];
            z += sample.weight() * rays.z[sample.ray()];
            centroidWeight += sample.weight();
        }
        y /= centroidWeight;
        z /= centroidWeight;
        double squared = 0.0, total = 0.0;
        for (var sample : goal.samples()) {
            double dy = rays.y[sample.ray()] - y;
            double dz = rays.z[sample.ray()] - z;
            squared += sample.weight() * (dy * dy + dz * dz);
            total += sample.weight();
        }
        return new Spot(y, z, centroidWeight, total, Math.sqrt(squared / total));
    }

    private static double spotDerivative(Intercepts rays, FederGoal.SpotRms goal,
                                         Spot spot, ImagePlaneRayDerivatives derivatives) {
        if (spot.rms() == 0.0)
            return 0.0; // Use the zero subgradient at a collapsed spot.
        double dy = 0.0, dz = 0.0;
        for (var sample : goal.centroidSamples()) {
            dy += sample.weight() * derivatives.y[sample.ray()];
            dz += sample.weight() * derivatives.z[sample.ray()];
        }
        dy /= spot.centroidWeight();
        dz /= spot.centroidWeight();
        double sum = 0.0;
        for (var sample : goal.samples()) {
            int i = sample.ray();
            sum += sample.weight() * ((rays.y[i] - spot.y()) * (derivatives.y[i] - dy)
                    + (rays.z[i] - spot.z()) * (derivatives.z[i] - dz));
        }
        return sum / (spot.totalWeight() * spot.rms());
    }
}
