// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederCumulative;
import org.redukti.feder.FederRays;
import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;
import org.redukti.feder.FederTrace;
import org.redukti.mathlib.MinPack;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/**
 * Single-wavelength least squares with fixed launches and analytic Feder derivatives.
 * Launch indices can identify rays from multiple fields. Each goal selects its own rays.
 */
public final class FederOptimizer {
    private final FederSurface[] baseline;
    private final List<RayLaunch> launches;
    private final List<FederVariable> variables;
    private final List<FederGoal> goals;

    public FederOptimizer(FederSystem system, List<RayLaunch> launches,
                          List<FederVariable> variables, List<FederGoal> goals) {
        this.launches = List.copyOf(launches);
        this.variables = List.copyOf(variables);
        this.goals = List.copyOf(goals);
        if (launches.isEmpty() || variables.isEmpty() || goals.size() < variables.size())
            throw new IllegalArgumentException("provide launches and at least as many goals as variables");
        baseline = Arrays.stream(system.surfaces)
                .map(s -> new FederSurface(s.c, s.k, s.a, s.t, s.n))
                .toArray(FederSurface[]::new);
        int image = baseline.length - 1;
        if (baseline[0].c != 0 || baseline[0].a.length != 0
                || baseline[image].c != 0 || baseline[image].a.length != 0
                || baseline[image].n != baseline[image - 1].n)
            throw new IllegalArgumentException("the first and last surfaces must be locating planes");
        var parameters = new HashSet<>();
        for (FederVariable variable : this.variables) {
            variable.validate(image);
            if (!parameters.add(variable.parameter()))
                throw new IllegalArgumentException("duplicate optimization parameter: " + variable.parameter());
        }
        for (FederGoal goal : this.goals) {
            if (goal instanceof FederGoal.SpotRms spot) {
                for (var sample : spot.samples())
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
            } else if (goal instanceof FederGoal.RayAberration aberration) {
                checkRay(aberration.ray());
                checkRay(aberration.referenceRay());
            }
        }
    }

    private void checkRay(int ray) {
        if (ray >= launches.size())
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

    /** Evaluates the analytic Jacobian at an explicit trial point. */
    public Evaluation evaluate(double[] coordinates) {
        Trial trial = requireTrace(coordinates);
        double[] jacobian = new double[goals.size() * variables.size()];
        jacobian(trial, jacobian, goals.size());
        return new Evaluation(trial.residuals(), jacobian);
    }

    /** Solves the configured goals and returns the accepted system for inspection. */
    public Result solve(double tolerance) {
        if (!(tolerance > 0.0) || !Double.isFinite(tolerance))
            throw new IllegalArgumentException("solver tolerance must be positive and finite");
        int m = goals.size(), n = variables.size();
        double[] x = initialCoordinates();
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

            @Override
            public boolean hasJacobian() {
                return true;
            }

            @Override
            public int apply(int rows, int columns, double[] coordinates, double[] fvec,
                             double[] fjac, int ldfjac, int iflag) {
                if (!Arrays.equals(lastCoordinates, coordinates)) {
                    lastTrial = trace(coordinates);
                    lastCoordinates = coordinates.clone();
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
        double[] workspace = new double[5 * n + m];
        int status = MinPack.lmder1(function, m, n, x, fvec, fjac, m, tolerance,
                new int[n], workspace, workspace.length);
        Trial accepted = requireTrace(x);
        FederSurface[] surfaces = Arrays.stream(accepted.system().surfaces)
                .map(s -> new FederSurface(s.c, s.k, s.a, s.t, s.n))
                .toArray(FederSurface[]::new);
        return new Result(new FederSystem(surfaces), x, accepted.residuals(), status);
    }

    private record Trial(FederSystem system, FederRays rays, List<FederTrace.Surface> records,
                         double[] residuals) {
    }

    private Trial requireTrace(double[] coordinates) {
        Trial trial = trace(coordinates);
        if (trial == null)
            throw new IllegalArgumentException("trial failed to trace fixed launches or evaluate goals");
        return trial;
    }

    private Trial trace(double[] coordinates) {
        if (coordinates.length != variables.size())
            throw new IllegalArgumentException("wrong number of solver coordinates");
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
        FederSystem system = new FederSystem(surfaces);
        FederRays rays = new FederRays(launches.size());
        for (int i = 0; i < launches.size(); i++)
            launches.get(i).place(rays, i);
        var records = system.trace(rays);
        for (int i = 0; i < rays.size; i++) {
            if (!rays.valid[i] || !Double.isFinite(rays.y[i]) || !Double.isFinite(rays.z[i]))
                return null;
        }
        double[] residuals = residuals(system, rays);
        for (double residual : residuals)
            if (!Double.isFinite(residual))
                return null;
        return new Trial(system, rays, records, residuals);
    }

    private double[] residuals(FederSystem system, FederRays rays) {
        double[] residuals = new double[goals.size()];
        for (int i = 0; i < goals.size(); i++) {
            FederGoal goal = goals.get(i);
            double value;
            if (goal instanceof FederGoal.SpotRms spot) {
                value = spot(rays, spot).rms();
            } else if (goal instanceof FederGoal.GeometricMtf mtf) {
                value = mtf(rays, mtf, null);
            } else if (goal instanceof FederGoal.EdgeGap gap) {
                value = FederGoal.EdgeGap.gapAt(system, gap.surface(), gap.height());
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
        FederRays rays = trial.rays();
        FederCumulative[] cumulative = new FederCumulative[rays.size];
        for (int i = 0; i < rays.size; i++) {
            for (int s = 1; s < trial.records().size(); s++) {
                var record = trial.records().get(s);
                if (record.xi[i] == 0.0 || record.xiPrime[i] == 0.0)
                    throw new IllegalStateException("singular ray derivative at surface " + s);
            }
            cumulative[i] = FederCumulative.of(trial.system(), trial.records(), i);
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

        double[][] derivatives = new double[rays.size][];
        for (int j = 0; j < variables.size(); j++) {
            FederVariable variable = variables.get(j);
            for (int i = 0; i < rays.size; i++)
                derivatives[i] = cumulative[i].derivative(variable.parameter());
            for (int i = 0; i < goals.size(); i++) {
                FederGoal goal = goals.get(i);
                double derivative;
                if (goal instanceof FederGoal.SpotRms spot) {
                    derivative = spotDerivative(rays, spot, spots[i], derivatives);
                } else if (goal instanceof FederGoal.GeometricMtf mtf) {
                    int axis = mtf.axis() == FederGoal.Axis.Y ? 0 : 1;
                    derivative = 0.0;
                    for (int k = 0; k < mtf.samples().size(); k++)
                        derivative += mtfSensitivities[i][k]
                                * derivatives[mtf.samples().get(k).ray()][axis];
                } else if (goal instanceof FederGoal.EdgeGap gap) {
                    derivative = edgeDerivative(trial.system(), gap, variable.parameter());
                } else if (goal instanceof FederGoal.EffectiveFocalLength) {
                    derivative = FederParaxial.trace(trial.system(), -1, variable.parameter())
                            .focalLengthDerivative(imageIndex(trial.system()));
                } else if (goal instanceof FederGoal.FNumber fNumber) {
                    derivative = FederParaxial.trace(trial.system(), fNumber.stopSurface(), variable.parameter())
                            .fNumberDerivative(fNumber.stopHeight());
                } else {
                    var aberration = (FederGoal.RayAberration) goal;
                    int axis = aberration.axis() == FederGoal.Axis.Y ? 0 : 1;
                    derivative = derivatives[aberration.ray()][axis]
                            - derivatives[aberration.referenceRay()][axis];
                }
                double scaled = Math.sqrt(goal.weight()) * variable.scale() * derivative;
                if (!Double.isFinite(scaled))
                    throw new IllegalStateException("non-finite Feder Jacobian entry");
                jacobian[i + j * stride] = scaled;
            }
        }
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
    private static double mtf(FederRays rays, FederGoal.GeometricMtf goal, double[] sensitivities) {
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

    private record Spot(double y, double z, double totalWeight, double rms) {
    }

    private static Spot spot(FederRays rays, FederGoal.SpotRms goal) {
        double y = 0.0, z = 0.0, total = 0.0;
        for (var sample : goal.samples()) {
            y += sample.weight() * rays.y[sample.ray()];
            z += sample.weight() * rays.z[sample.ray()];
            total += sample.weight();
        }
        y /= total;
        z /= total;
        double squared = 0.0;
        for (var sample : goal.samples()) {
            double dy = rays.y[sample.ray()] - y;
            double dz = rays.z[sample.ray()] - z;
            squared += sample.weight() * (dy * dy + dz * dz);
        }
        return new Spot(y, z, total, Math.sqrt(squared / total));
    }

    private static double spotDerivative(FederRays rays, FederGoal.SpotRms goal,
                                         Spot spot, double[][] derivatives) {
        if (spot.rms() == 0.0)
            return 0.0; // Use the zero subgradient at a collapsed spot.
        double sum = 0.0;
        // The centroid derivative cancels because the weighted offsets sum to zero.
        for (var sample : goal.samples()) {
            int i = sample.ray();
            sum += sample.weight() * ((rays.y[i] - spot.y()) * derivatives[i][0]
                    + (rays.z[i] - spot.z()) * derivatives[i][1]);
        }
        return sum / (spot.totalWeight() * spot.rms());
    }
}
