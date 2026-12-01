// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.optim;

import org.redukti.optim.OptimizationProblem.MtfTarget;
import org.redukti.optim.OptimizationProblem.Variable;
import org.redukti.spec.Prescription;
import org.redukti.spec.SurfaceType;
import org.redukti.spec.VigType;
import org.redukti.spec.WavelengthSet;

import java.util.*;

import static org.redukti.optim.OptimizationProblem.VariableKind.*;

/**
 * Builds the repetitive variables and goals used by an optical optimization.
 * Surface numbers are zero based, consistently with {@link VarRadius} and the
 * other optimization variable classes.
 */
public final class OptimizationBuilder {
    /**
     * Default strength for {@link #applyThicknessConstraints()} and {@link #applyCurvatureConstraints()}.
     *
     * <p>A single number suffices because {@link Constraint} residuals are fractions of
     * each parameter's starting value, so the per-parameter scaling is already handled: a
     * 0.1mm air gap and a 39mm back focus resist the same <em>proportional</em> change
     * equally. What this weight sets is only the global trade between optical performance
     * and preserving the layout.
     *
     * <p>Raising it does tighten the design - on a 15-element f/2 with every space free,
     * the worst thickness excursion fell from 39% to 11% to 3% at weights of 1, 10 and
     * 100. But the useful range is narrow: past the nominal value the optical cost
     * outruns the benefit and the constraints start to dominate the Jacobian, stalling
     * the solver. Both a badly aberrated starting design and a well corrected one
     * behaved best here.
     *
     * <p>For a one-off override on a particular surface, construct the constraint
     * directly through {@link #additionalGoals(GoalFactory...)} rather than shifting the
     * global weight.
     */
    public static final double NOMINAL_CONSTRAINT_WEIGHT = 1.0;

    /**
     * Default strength for {@link #contrastBalanceGoals(boolean[])}.
     *
     * <p>Much smaller than {@link #NOMINAL_CONSTRAINT_WEIGHT}, and for a concrete reason:
     * a balance residual is a difference of sums of squares, so it is large where a
     * per-sample contrast residual is small. Measured on the Leica 75/2 starting design at
     * 10/30/50 cyc/mm over 11 fields, the balance block at weight 1.0 came to 43.6 against
     * the contrast block's 52.6 - 83% of the optical merit from 33 residuals against
     * 14256. It would have run the solve.
     *
     * <p>0.1 puts it near 8% there, which is visible without dominating. It is a starting
     * point, not a normalization: unlike the constraints, nothing here adapts to the
     * design. Check the actual share on your own case before trusting it.
     */
    public static final double NOMINAL_BALANCE_WEIGHT = 0.1;

    private final Prescription prescription;
    private final OptimizationConfiguration configuration;
    private final List<Var> additionalVariables = new ArrayList<>();
    private final List<GoalFactory> additionalGoalFactories = new ArrayList<>();

    private OptimizationBuilder(Prescription prescription) {
        this(prescription, new OptimizationConfiguration());
    }

    OptimizationBuilder(Prescription prescription, OptimizationConfiguration configuration) {
        if (prescription == null)
            throw new IllegalArgumentException("prescription must not be null");
        if (prescription._surfaces == null)
            throw new IllegalArgumentException("prescription must be built before optimization");
        this.prescription = prescription;
        this.configuration = configuration.copy();
        // The prescription's own set, unless a caller or a trial asked for one.
        if (this.configuration.wavelengths == null)
            this.configuration.wavelengths = WavelengthSet.of(prescription);
    }

    public static OptimizationBuilder builder(Prescription prescription) {
        return new OptimizationBuilder(prescription);
    }

    /** The prescription this builder optimizes. */
    public Prescription prescription() {
        return prescription;
    }

    /** Free text describing the setup: written into a trial, and shown when it runs. */
    public OptimizationBuilder description(String description) {
        configuration.description = description;
        return this;
    }

    public String description() {
        return configuration.description;
    }

    /**
     * Where LensTool2 puts the output of a run of this setup as a trial, relative to the
     * prescription's file unless absolute. Only a trial uses it.
     */
    public OptimizationBuilder outdir(String outdir) {
        configuration.outdir = outdir;
        return this;
    }

    public String outdir() {
        return configuration.outdir;
    }

    // ------------------------------------------------------------------
    // Configuration - what gets evaluated, and how finely
    // ------------------------------------------------------------------

    public OptimizationBuilder fields(double... fields) {
        configuration.fields = copy(fields);
        return this;
    }

    /**
     * Frequencies, in cycles/mm, at which the geometric MTF is measured. Optional: left
     * unset, the MTF goals' own frequencies are used. Setting it adds frequencies that are
     * measured without being goals, which only has an effect when some MTF goal exists,
     * since otherwise no MTF is computed.
     */
    public OptimizationBuilder mtfFrequencies(int... frequencies) {
        configuration.mtfFrequencies = copy(frequencies);
        return this;
    }

    /**
     * The wavelengths to evaluate, and the weight each one carries. Every per-wavelength
     * residual's weight is its field and orientation weight times its wavelength weight,
     * and the analyses combine wavelengths with the same weights, so this is one decision
     * rather than two. The default is {@link WavelengthSet#standardFiveColor()}.
     *
     * <p>A prescription built for other wavelengths than these is a different design to
     * the one being optimized; build it from the same set.
     */
    public OptimizationBuilder wavelengths(WavelengthSet wavelengths) {
        if (wavelengths == null)
            throw new IllegalArgumentException("a wavelength set is required");
        configuration.wavelengths = wavelengths;
        return this;
    }

    /**
     * Which configuration of a multi-configuration prescription to optimize; zero based,
     * and zero for a single-configuration lens.
     *
     * <p>A zoom prescription carries a thickness per configuration on the varying spaces,
     * and its own focal length, f-number and angle of view. This selects all of them
     * together: the analysis builds the model for that configuration, thickness variables
     * read and write that configuration's value, and the paraxial anchors target that
     * configuration's focal length and f-number.
     *
     * <p>Configurations are optimized one at a time. Nothing here couples them, so a space
     * moved for one configuration is not reconciled against the others - that has to be
     * checked separately.
     */
    public OptimizationBuilder scenario(int scenario) {
        if (scenario < 0)
            throw new IllegalArgumentException("scenario must be non-negative, got " + scenario);
        configuration.scenario = scenario;
        return this;
    }

    /**
     * How each rebuilt model establishes vignetting. See {@link Analysis#vignetting(VigType)}
     * for the trade-offs; {@link VigType#Paraxial} in particular leaves the sagittal pupil
     * unvignetted and breaks on-axis rotational symmetry.
     */
    public OptimizationBuilder vignetting(VigType vigType) {
        configuration.vigType = vigType == null ? VigType.None : vigType;
        return this;
    }

    /**
     * Measure vignetting once at the start and hold it fixed for the run, so every
     * iteration is compared on the same pupil. See
     * {@link Analysis#freezing_vignetting(boolean)} for the trade-off.
     */
    public OptimizationBuilder freezeVignetting() {
        return freezeVignetting(true);
    }

    public OptimizationBuilder freezeVignetting(boolean freeze) {
        configuration.freezeVignetting = freeze;
        return this;
    }

    /**
     * Configure the ordinary Gaussian-quadrature spot pattern shared by spot and
     * geometric-MTF analyses. Contrast uses its separate sheared-pupil pattern.
     */
    public OptimizationBuilder gaussianQuadratureSampling(int rings, int spokes) {
        return gaussianQuadratureSampling(rings, spokes, 0.0);
    }

    /** Configure Gaussian quadrature for a concentric annular pupil. */
    public OptimizationBuilder gaussianQuadratureSampling(
            int rings, int spokes, double innerPupilRadius) {
        configuration.gaussianSampling(rings, spokes, innerPupilRadius);
        return this;
    }

    /**
     * Whether Gaussian-quadrature spot rays are rejected when they cross a physical
     * surface aperture. Disable this with frozen vignetting to optimize a fixed
     * factor-defined pupil, matching the usual Zemax GQ merit-function behaviour.
     * Grid and hexapolar sampling always retain physical aperture checking.
     */
    public OptimizationBuilder checkSpotApertures(boolean check) {
        configuration.checkSpotApertures = check;
        return this;
    }

    /**
     * Use hexapolar sampling for spot analysis even when no maximum-radius
     * goal requires it. The default is Gaussian quadrature.
     */
    public OptimizationBuilder hexapolarSampling() {
        return hexapolarSampling(64);
    }

    /**
     * Use hexapolar sampling with the requested number of pupil rings for
     * spot analysis even when no maximum-radius goal requires it.
     */
    public OptimizationBuilder hexapolarSampling(int numRays) {
        if (numRays < 1)
            throw new IllegalArgumentException("hexapolar spot rings must be at least 1");
        configuration.useHexapolarSpotPattern = true;
        configuration.hexapolarSpotRays = numRays;
        return this;
    }

    public OptimizationBuilder contrastSampling(int rings, int spokes) {
        if (rings < 1 || spokes < 3)
            throw new IllegalArgumentException("contrast sampling requires at least 1 ring and 3 spokes");
        configuration.contrastRings = rings;
        configuration.contrastSpokes = spokes;
        return this;
    }

    /**
     * Correct the contrast pupil shift so each sample realises the requested spatial
     * frequency in image space.
     *
     * <p>The shift is applied in entrance-pupil coordinates but derives from an
     * exit-pupil relation, so pupil aberration makes the realised frequency fall short,
     * increasingly with field - measured 8.5% low at full field tangential on an f/2
     * lens. Enabling this measures the shortfall per field, wavelength and direction and
     * scales the shift to compensate, which brought that case to within 0.1%.
     *
     * <p>Off by default because it changes every contrast residual.
     */
    public OptimizationBuilder calibrateContrastFrequency(boolean value) {
        configuration.calibrateContrastFrequency = value;
        return this;
    }

    /**
     * Iteratively aim each sheared contrast ray so its separation from the reference
     * ray is realised on the exit-pupil reference sphere. This directly accounts for
     * pupil aberration, including cross-axis displacement.
     *
     * <p>This is mutually exclusive with {@link #calibrateContrastFrequency(boolean)}.
     * Off by default because it changes the sampled rays and costs additional traces.
     */
    public OptimizationBuilder aimContrastAtExitPupil() {
        return aimContrastAtExitPupil(true);
    }

    public OptimizationBuilder aimContrastAtExitPupil(boolean value) {
        configuration.aimContrastAtExitPupil = value;
        return this;
    }

    /**
     * Subtract the constant part of each contrast block, so the residuals carry the
     * variance the OTF modulus depends on rather than the un-centred second moment.
     *
     * <p>A constant wavefront difference across the pupil is tilt, which displaces the
     * image and costs no MTF - but it is reducible, so leaving it in offers the solver
     * merit reduction that buys nothing. It is identically zero in the sagittal direction
     * by symmetry and reaches 57% of an outer-field tangential block on the Leica 75/2,
     * which biases the astigmatic focus split toward tangential.
     *
     * <p>Off by default because it changes every contrast residual. See
     * {@link ContrastAnalysis#center_residuals(ContrastAnalysisResult, int)}.
     */
    public OptimizationBuilder centerContrastResiduals(boolean value) {
        configuration.centerContrastResiduals = value;
        return this;
    }

    // ------------------------------------------------------------------
    // Variables - what the solver is allowed to change
    // ------------------------------------------------------------------

    public OptimizationBuilder varyCurvatures(int... surfaces) {
        configuration.curvatureSurfaces = copy(surfaces);
        configuration.allCurvatureSurfaces = false;
        configuration.curvatureExclusions = new int[0];
        return this;
    }

    /**
     * Vary every curved optical surface. Aperture/field stops and surfaces
     * whose radius is zero (and therefore intentionally flat) are excluded.
     */
    public OptimizationBuilder varyAllCurvatures() {
        return varyAllCurvaturesExcept();
    }

    /**
     * Vary every surface {@link #varyAllCurvatures()} would, apart from the listed ones.
     * Saves spelling out a long list when only a few surfaces are to stay as they are.
     */
    public OptimizationBuilder varyAllCurvaturesExcept(int... surfaces) {
        configuration.curvatureSurfaces = new int[0];
        configuration.allCurvatureSurfaces = true;
        configuration.curvatureExclusions = copy(surfaces);
        return this;
    }

    public OptimizationBuilder varyThicknesses(int... surfaces) {
        configuration.thicknessSurfaces = copy(surfaces);
        configuration.allThicknessSurfaces = false;
        configuration.thicknessExclusions = new int[0];
        return this;
    }

    /**
     * Vary every thickness, air spaces and element thicknesses alike. Surfaces with zero
     * thickness are excluded, being coincident rather than a space to open up.
     *
     * <p>The counterpart to {@link #varyAllCurvatures()}, and best paired with
     * {@link #applyThicknessConstraints(double)} - with every space free and nothing holding the
     * layout, the solver will collapse gaps and drive elements through one another.
     */
    public OptimizationBuilder varyAllThicknesses() {
        return varyAllThicknessesExcept();
    }

    /** Vary every thickness {@link #varyAllThicknesses()} would, apart from the listed surfaces'. */
    public OptimizationBuilder varyAllThicknessesExcept(int... surfaces) {
        configuration.thicknessSurfaces = new int[0];
        configuration.allThicknessSurfaces = true;
        configuration.thicknessExclusions = copy(surfaces);
        return this;
    }

    /** Thickness of a surface for the scenario this builder targets. */
    private double thicknessOf(int surface) {
        var definition = prescription._surfaces[surface];
        return definition._thickness_by_scenario != null
                ? definition._thickness_by_scenario[configuration.scenario]
                : definition._thickness;
    }

    /** Effective focal length this scenario is anchored to. */
    private double focalLengthOf() {
        return prescription._focal_length_by_scenario != null
                ? prescription._focal_length_by_scenario[configuration.scenario]
                : prescription._focal_length;
    }

    /** F-number this scenario is anchored to. */
    private double fNumberOf() {
        return prescription._f_number_by_scenario != null
                ? prescription._f_number_by_scenario[configuration.scenario]
                : prescription._fno;
    }

    /**
     * Reject a scenario the prescription does not define, rather than letting it surface
     * as an array index failure from somewhere inside the solve.
     */
    private void validateScenario() {
        if (configuration.scenario == 0) return;
        int available = scenarioCount();
        if (configuration.scenario >= available)
            throw new IllegalArgumentException("scenario " + configuration.scenario
                    + " requested but the prescription defines " + available
                    + (available == 1 ? " (it is not multi-configuration)" : ""));
    }

    /** Number of configurations the prescription defines; 1 when it is not a zoom. */
    private int scenarioCount() {
        int count = 1;
        if (prescription._focal_length_by_scenario != null)
            count = Math.max(count, prescription._focal_length_by_scenario.length);
        for (var surface : prescription._surfaces)
            if (surface._thickness_by_scenario != null)
                count = Math.max(count, surface._thickness_by_scenario.length);
        return count;
    }

    /**
     * Vary the conic constants and polynomial coefficients already present in the
     * prescription. Only nonzero terms become variables, so a spherical surface stays
     * spherical and an asphere does not gain orders it did not have.
     */
    public OptimizationBuilder varyExistingAspherics() {
        return varyExistingAspherics(true);
    }

    public OptimizationBuilder varyExistingAspherics(boolean include) {
        configuration.includeExistingAspherics = include;
        return this;
    }

    /**
     * Vary a surface's conic constant, making the surface an asphere if it is not one.
     * A surface given explicit terms, here or through
     * {@link #varyAsphericCoefficient(int, int)}, is left to them rather than to
     * {@link #varyExistingAspherics()}.
     */
    public OptimizationBuilder varyConic(int surface) {
        return addAsphericTerm(surface, -1, null);
    }

    /**
     * Vary one aspheric coefficient, {@code _coeffs[index]} of the surface: on an even
     * asphere the coefficient of r^(2(index+1)), so index 1 is A4; on a radial asphere the
     * coefficient of r^(index+1), so index 2 is A3. A spherical surface becomes an asphere of
     * the type the prescription already uses, even when it has none, and a coefficient the
     * surface does not have starts at zero.
     * <p>The variable is the coefficient times a scale, so the solver works with values of
     * order one. An existing coefficient is scaled by {@link #scalingFor(double)}; one
     * starting at zero by 10^round(log10 h^n), h being half the surface's diameter and n the
     * power of r, so that one unit moves the sag at the rim by about one lens unit.
     */
    public OptimizationBuilder varyAsphericCoefficient(int surface, int index) {
        return addAsphericTerm(surface, index, null);
    }

    /** Vary one aspheric coefficient, as {@link #varyAsphericCoefficient(int, int)}, with the given scale. */
    public OptimizationBuilder varyAsphericCoefficient(int surface, int index, double scale) {
        if (!Double.isFinite(scale) || scale <= 0.0)
            throw new IllegalArgumentException("the scale of an aspheric coefficient must be finite and positive");
        return addAsphericTerm(surface, index, scale);
    }

    private OptimizationBuilder addAsphericTerm(int surface, int index, Double scale) {
        if (surface < 0 || surface >= prescription._surfaces.length)
            throw new IllegalArgumentException("aspheric surface is out of range: " + surface);
        var definition = prescription._surfaces[surface];
        if (definition.is_aperture_stop() || definition.is_field_stop())
            throw new IllegalArgumentException("surface " + surface + " is a stop; it cannot be aspheric");
        for (AsphericTerm term : configuration.asphericTerms)
            if (term.surface() == surface && term.index() == index)
                throw new IllegalArgumentException((index < 0 ? "the conic constant"
                        : "coefficient " + index) + " of surface " + surface + " is varied twice");
        if (index >= 0) {
            powerOf(asphereTypeOf(surface), index);
            if (scale == null && coefficientOf(surface, index) == 0.0 && !(definition._diameter > 0.0))
                throw new IllegalArgumentException("surface " + surface + " has no diameter to derive a scale for coefficient "
                        + index + " from; give the coefficient a scale");
        }
        configuration.asphericTerms.add(new AsphericTerm(surface, index, scale));
        return this;
    }

    /** The surface's asphere type, or the one it will be made: the prescription's own, else even. */
    private int asphereTypeOf(int surface) {
        var definition = prescription._surfaces[surface];
        if (definition.is_aspheric())
            return definition._asph_type;
        if (prescription.has_radial_aspheric())
            return SurfaceType.ASPH_RADIAL;
        if (prescription.has_even_a2_aspheric())
            return SurfaceType.ASPH_EVEN_A2;
        return SurfaceType.ASPH_EVEN;
    }

    /** The power of r a coefficient multiplies, rejecting an index the asphere type does not have. */
    private static int powerOf(int asphereType, int index) {
        switch (asphereType) {
            case SurfaceType.ASPH_RADIAL -> {
                if (index >= 2)
                    return index + 1;
                throw new IllegalArgumentException("coefficient " + index
                        + " is not a term of a radial asphere, whose terms start at index 2, the A3 term");
            }
            case SurfaceType.ASPH_EVEN_A2 -> {
                return 2 * (index + 1);
            }
            default -> {
                if (index >= 1)
                    return 2 * (index + 1);
                throw new IllegalArgumentException("coefficient " + index
                        + " is not a term of an even asphere, whose terms start at index 1, the A4 term");
            }
        }
    }

    private double coefficientOf(int surface, int index) {
        double[] coefficients = prescription._surfaces[surface]._coeffs;
        return coefficients != null && index < coefficients.length ? coefficients[index] : 0.0;
    }

    private boolean hasExplicitAsphericTerms(int surface) {
        for (AsphericTerm term : configuration.asphericTerms)
            if (term.surface() == surface)
                return true;
        return false;
    }

    /** Adds caller-defined variables after the automatically generated variables. */
    public OptimizationBuilder additionalVariables(Var... variables) {
        if (variables == null)
            throw new IllegalArgumentException("additional variables must not be null");
        for (Var variable : variables) {
            if (variable == null)
                throw new IllegalArgumentException("additional variables must not contain null");
            if (variable._prescription != prescription)
                throw new IllegalArgumentException("additional variables must use this builder's prescription");
            additionalVariables.add(variable);
        }
        return this;
    }

    // ------------------------------------------------------------------
    // Goals - what the solver optimizes towards
    // ------------------------------------------------------------------

    public static MtfGoals mtf(int frequency, double[] sagittal, double[] tangential) {
        return new MtfGoals(frequency, sagittal, tangential, null, null);
    }

    /** Applies one weight per field to both sagittal and tangential goals. */
    public static MtfGoals mtf(int frequency, double[] sagittal, double[] tangential, double[] weights) {
        return new MtfGoals(frequency, sagittal, tangential, weights, weights);
    }

    public static MtfGoals mtf(int frequency, double[] sagittal, double[] tangential,
                               double[] sagittalWeights, double[] tangentialWeights) {
        return new MtfGoals(frequency, sagittal, tangential, sagittalWeights, tangentialWeights);
    }

    /** Contrast optimization at one frequency, with one directional weight per field. */
    public static ContrastGoals contrast(int frequency, double[] sagittalWeights,
                                         double[] tangentialWeights) {
        return new ContrastGoals(frequency, sagittalWeights, tangentialWeights);
    }

    /** Applies one weight per field to both contrast directions. */
    public static ContrastGoals contrast(int frequency, double[] weights) {
        return new ContrastGoals(frequency, weights, weights);
    }

    public OptimizationBuilder mtfGoals(MtfGoals... goals) {
        if (goals == null)
            throw new IllegalArgumentException("MTF goals must not be null");
        configuration.mtfGoals.addAll(Arrays.asList(goals));
        return this;
    }

    public OptimizationBuilder contrastGoals(ContrastGoals... goals) {
        if (goals == null)
            throw new IllegalArgumentException("contrast goals must not be null");
        configuration.contrastGoals.addAll(Arrays.asList(goals));
        return this;
    }

    /**
     * Hold sagittal and tangential contrast in balance at the selected fields, at the
     * nominal balance weight. One flag per configured field, in field order; a false adds
     * no explicit balance constraint there, which is usually what the outermost field
     * wants. The ordinary contrast residuals still constrain both meridians.
     *
     * <p>Applies to every configured contrast frequency, so this adds one residual per
     * enabled field per frequency. See {@link GoalContrastBalance} for what it measures
     * and why the contrast merit does not already care.
     *
     * <p>Two settings that surprise: the sagittal and tangential contrast weights set the
     * <em>ratio</em> this goal targets rather than merely prioritising a meridian, and on
     * axis it cannot balance anything - with unequal weights it quietly becomes an axial
     * contrast goal instead. Both are covered on {@link GoalContrastBalance}.
     */
    public OptimizationBuilder contrastBalanceGoals(boolean[] fields) {
        return contrastBalanceGoals(fields, NOMINAL_BALANCE_WEIGHT);
    }

    /**
     * Hold sagittal and tangential contrast in balance at the selected fields, at a chosen
     * weight.
     *
     * <p>The weight needs setting deliberately, because the scale is nothing like the
     * per-sample contrast residuals: a balance residual is a difference of sums of squares,
     * of order 0.1 to 3 waves squared on the test lenses, so a handful of them can outweigh
     * thousands of contrast residuals. See {@link #NOMINAL_BALANCE_WEIGHT} for the measured
     * example. Compare the two blocks' sum-of-squares contributions on your own case rather
     * than assuming the default is proportionate.
     *
     * @param fields one flag per configured field, in field order
     * @param weight relative strength
     */
    public OptimizationBuilder contrastBalanceGoals(boolean[] fields, double weight) {
        if (fields == null)
            throw new IllegalArgumentException("contrast balance field flags must not be null");
        if (!Double.isFinite(weight) || weight < 0.0)
            throw new IllegalArgumentException(
                    "contrast balance weight must be finite and non-negative");
        configuration.contrastBalanceFields = fields.clone();
        configuration.contrastBalanceWeight = weight;
        return this;
    }

    /**
     * One aggregate {@link GoalSpotRMS} per field, each aiming at a target RMS spot
     * radius in microns. To minimize spot size rather than hit a number, prefer
     * {@link #spotDeviationGoals(double...)}, which takes weights instead.
     */
    public OptimizationBuilder spotRmsGoals(double[] targets) {
        return spotRmsGoals(targets, null);
    }

    public OptimizationBuilder spotRmsGoals(double[] targets, double[] weights) {
        configuration.spotRmsGoals = new SpotGoals(targets, weights);
        return this;
    }

    /**
     * Minimize RMS spot radius through the individual signed X/Y ray deviations that
     * make it up, one {@link GoalSpotDeviation} per orientation per sampled ray.
     * Differentiating those exposes far more to the solver than one square-rooted
     * aggregate does.
     *
     * <p>These take <em>weights</em>, not targets - every residual aims at zero. One
     * weight per field is applied to every wavelength, sample and orientation.
     */
    public OptimizationBuilder spotDeviationGoals(double... fieldWeights) {
        configuration.addSpotDeviationGoals = true;
        configuration.spotDeviationXWeights = copy(fieldWeights);
        configuration.spotDeviationYWeights = copy(fieldWeights);
        return this;
    }

    /** Assign separate per-field weights to the signed X and Y spot deviations. */
    public OptimizationBuilder spotDeviationGoals(double[] xWeights, double[] yWeights) {
        configuration.addSpotDeviationGoals = true;
        configuration.spotDeviationXWeights = copy(xWeights);
        configuration.spotDeviationYWeights = copy(yWeights);
        return this;
    }

    public OptimizationBuilder spotMaxRadiusGoals(double[] targets) {
        return spotMaxRadiusGoals(targets, null);
    }

    public OptimizationBuilder spotMaxRadiusGoals(double[] targets, double[] weights) {
        configuration.spotMaxRadiusGoals = new SpotGoals(targets, weights);
        return this;
    }

    /**
     * Add the legacy ten-sample sagittal and tangential ray-aberration fans to
     * the merit function. They are disabled by default: dense contrast or spot
     * goals already provide enough residuals, and a failed fan edge ray should
     * not invalidate an otherwise usable merit function.
     */
    public OptimizationBuilder rayAberrationGoals() {
        return rayAberrationGoals(true);
    }

    public OptimizationBuilder rayAberrationGoals(boolean enabled) {
        configuration.addRayAberrationGoals = enabled;
        return this;
    }

    /**
     * Adds caller-defined goals after the automatically generated goals.
     * Factories receive the exact Analysis owned by the resulting setup.
     */
    public OptimizationBuilder additionalGoals(GoalFactory... factories) {
        if (factories == null)
            throw new IllegalArgumentException("additional goal factories must not be null");
        for (GoalFactory factory : factories) {
            if (factory == null)
                throw new IllegalArgumentException("additional goal factories must not contain null");
            additionalGoalFactories.add(factory);
        }
        return this;
    }

    /** Target a first-order quantity at weight 1; see {@link #paraxialGoal(int, double, double)}. */
    public OptimizationBuilder paraxialGoal(int paraxId, double target) {
        return paraxialGoal(paraxId, target, 1.0);
    }

    /**
     * Target a first-order quantity. Every setup already holds the effective focal length
     * and f-number at the prescription's values for the scenario, at weight 1; a goal for
     * either replaces that one rather than adding a second.
     * @param paraxId a {@link ParaxHelper} id, such as {@link ParaxHelper#Back_focal_length}
     */
    public OptimizationBuilder paraxialGoal(int paraxId, double target, double weight) {
        if (paraxId < 0 || paraxId >= ParaxHelper.Names.length)
            throw new IllegalArgumentException("unknown paraxial quantity: " + paraxId);
        if (!Double.isFinite(target))
            throw new IllegalArgumentException("paraxial target must be finite");
        if (!Double.isFinite(weight) || weight < 0.0)
            throw new IllegalArgumentException("paraxial weight must be finite and non-negative");
        for (ParaxialGoal goal : configuration.paraxialGoals)
            if (goal.paraxId() == paraxId)
                throw new IllegalArgumentException("there is already a goal for " + ParaxHelper.Names[paraxId]);
        configuration.paraxialGoals.add(new ParaxialGoal(paraxId, target, weight));
        return this;
    }

    // ------------------------------------------------------------------
    // Constraints - what holds the starting design together
    // ------------------------------------------------------------------

    /**
     * Hold the varied thicknesses near their starting values, at the nominal weight.
     *
     * <p>An optical merit function has no opinion about mechanical layout, so left alone
     * the solver will collapse air spaces and push elements through each other and
     * through the stop. This anchors each varied thickness to where it began: it is still
     * free to move, it just costs merit to do so.
     */
    public OptimizationBuilder applyThicknessConstraints() {
        return applyThicknessConstraints(NOMINAL_CONSTRAINT_WEIGHT);
    }

    /**
     * Hold the varied thicknesses near their starting values, at a chosen weight.
     *
     * @param weight relative strength; see {@link #NOMINAL_CONSTRAINT_WEIGHT} for why the
     *               nominal value is usually the right one
     */
    public OptimizationBuilder applyThicknessConstraints(double weight) {
        if (!Double.isFinite(weight) || weight < 0.0)
            throw new IllegalArgumentException("thickness constraint weight must be finite and non-negative");
        configuration.thicknessConstraintWeight = weight;
        return this;
    }

    /**
     * Hold the <em>edge</em> separation of each varied gap near its starting value, at the
     * nominal weight.
     *
     * <p>Complements {@link #applyThicknessConstraints()} rather than replacing it. That
     * one holds axial centre thickness, which two surfaces can honour while still crossing
     * away from the axis once curvature moves - the failure mode that produced overlapping
     * first and second surfaces on the Leica 75/2 with thickness constraints already in
     * place. Use both when curvatures and thicknesses are varied together.
     *
     * <p>Applies to the gap after a varied thickness <em>and</em> to both gaps beside a
     * surface with a varied radius, conic constant or aspheric coefficient; see
     * {@link RayOpticsOptimizationBackend}. A setup that varies no thickness at all is still covered.
     */
    public OptimizationBuilder applyEdgeThicknessConstraints() {
        return applyEdgeThicknessConstraints(NOMINAL_CONSTRAINT_WEIGHT);
    }

    /**
     * Hold the varied gaps near their starting edge separations, at a chosen weight.
     *
     * <p>Gaps whose starting edge separation is not positive and finite are skipped: a
     * fractional constraint cannot be formed around zero, and a design that already starts
     * with coincident or crossed surfaces has nothing useful to anchor to. See
     * {@link ConstraintEdgeThickness#is_constrainable(Analysis, int)}.
     *
     * @param weight relative strength; see {@link #NOMINAL_CONSTRAINT_WEIGHT}
     */
    public OptimizationBuilder applyEdgeThicknessConstraints(double weight) {
        if (!Double.isFinite(weight) || weight < 0.0)
            throw new IllegalArgumentException("edge thickness constraint weight must be finite and non-negative");
        configuration.edgeThicknessConstraintWeight = weight;
        return this;
    }

    /**
     * Hold the varied surfaces near their starting <em>curvatures</em>, at the nominal
     * weight.
     *
     * <p>Curvature, not radius: radius runs away towards infinity on a near-flat surface
     * for a negligible optical change, so a fractional radius constraint would barely
     * restrain it there while over-restraining a strongly curved one. See
     * {@link ConstraintCurvature}.
     */
    public OptimizationBuilder applyCurvatureConstraints() {
        return applyCurvatureConstraints(NOMINAL_CONSTRAINT_WEIGHT);
    }

    /**
     * Hold the varied surfaces near their starting curvatures, at a chosen weight.
     *
     * @param weight relative strength; see {@link #NOMINAL_CONSTRAINT_WEIGHT}
     */
    public OptimizationBuilder applyCurvatureConstraints(double weight) {
        if (!Double.isFinite(weight) || weight < 0.0)
            throw new IllegalArgumentException("curvature constraint weight must be finite and non-negative");
        configuration.curvatureConstraintWeight = weight;
        return this;
    }

    // ------------------------------------------------------------------
    // Build
    // ------------------------------------------------------------------

    public OptimizationSetup build() {
        return new RayOpticsOptimizationBackend(resolveProblem()).build();
    }

    /** Builds a fixed-launch Feder setup for a supported geometric MTF trial. */
    public FederOptimizationBackend.Setup buildFeder() {
        return FederOptimizationBackend.build(resolveProblem());
    }

    OptimizationProblem resolveProblem() {
        validate();
        return new OptimizationProblem(prescription, configuration, resolveVariables(), resolveMtfTargets(),
                anchor(ParaxHelper.Effective_focal_length, focalLengthOf()),
                anchor(ParaxHelper.Fno, fNumberOf()), additionalVariables, additionalGoalFactories);
    }

    private List<MtfTarget> resolveMtfTargets() {
        List<MtfTarget> result = new ArrayList<>();
        for (MtfGoals curve : configuration.mtfGoals) {
            for (int field = 0; field < configuration.fields.length; field++) {
                result.add(new MtfTarget(field, curve.frequency, true,
                        curve.sagittal[field] / 100.0, curve.sagittalWeights[field]));
                result.add(new MtfTarget(field, curve.frequency, false,
                        curve.tangential[field] / 100.0, curve.tangentialWeights[field]));
            }
        }
        return result;
    }

    private List<Variable> resolveVariables() {
        List<Variable> result = new ArrayList<>();
        if (configuration.allCurvatureSurfaces) {
            for (int surface = 0; surface < prescription._surfaces.length; surface++) {
                var definition = prescription._surfaces[surface];
                if (!definition.is_aperture_stop() && !definition.is_field_stop()
                        && definition._radius != 0.0
                        && !contains(configuration.curvatureExclusions, surface))
                    result.add(new Variable(RADIUS, surface));
            }
        } else {
            for (int surface : configuration.curvatureSurfaces)
                result.add(new Variable(RADIUS, surface));
        }
        if (configuration.allThicknessSurfaces) {
            for (int surface = 0; surface < prescription._surfaces.length; surface++) {
                // A zero thickness is a coincident surface, not a space to open up, and
                // it gives the fractional ConstraintThickness no base to work from.
                if (thicknessOf(surface) != 0.0 && !contains(configuration.thicknessExclusions, surface))
                    result.add(new Variable(THICKNESS, surface));
            }
        } else {
            for (int surface : configuration.thicknessSurfaces)
                result.add(new Variable(THICKNESS, surface));
        }
        if (configuration.includeExistingAspherics) {
            for (int surfaceId = 0; surfaceId < prescription._surfaces.length; surfaceId++) {
                if (hasExplicitAsphericTerms(surfaceId))
                    continue;
                var surface = prescription._surfaces[surfaceId];
                if (surface._k != 0.0)
                    result.add(new Variable(CONIC, surfaceId));
                if (surface._coeffs == null)
                    continue;
                for (int coefficient = 0; coefficient < surface._coeffs.length; coefficient++) {
                    double value = surface._coeffs[coefficient];
                    if (value != 0.0)
                        result.add(new Variable(ASPHERIC_COEFFICIENT, surfaceId, coefficient,
                                scalingFor(value)));
                }
            }
        }
        result.addAll(resolveExplicitAsphericVariables());
        return result;
    }

    /**
     * The variables for the explicitly varied aspheric terms. A spherical surface is made an
     * asphere, and a coefficient array too short for a term is extended with zeros, so the
     * variables have somewhere to read from and write to.
     */
    private List<Variable> resolveExplicitAsphericVariables() {
        List<Variable> result = new ArrayList<>();
        for (AsphericTerm term : configuration.asphericTerms) {
            var surface = prescription._surfaces[term.surface()];
            if (!surface.is_aspheric())
                surface._asph_type = asphereTypeOf(term.surface());
            if (surface._coeffs == null)
                surface._coeffs = new double[0];
            if (term.index() < 0) {
                result.add(new Variable(CONIC, term.surface()));
                continue;
            }
            if (surface._coeffs.length <= term.index())
                surface._coeffs = Arrays.copyOf(surface._coeffs, term.index() + 1);
            double value = surface._coeffs[term.index()];
            double scale;
            if (term.scale() != null)
                scale = term.scale();
            else if (value != 0.0)
                scale = scalingFor(value);
            else
                scale = Math.pow(10.0, Math.round(powerOf(surface._asph_type, term.index())
                        * Math.log10(surface._diameter / 2.0)));
            result.add(new Variable(ASPHERIC_COEFFICIENT, term.surface(), term.index(), scale));
        }
        return result;
    }

    private void validate() {
        if (configuration.fields == null || configuration.fields.length == 0)
            throw new IllegalArgumentException("at least one field is required");
        validateScenario();
        if (configuration.contrastBalanceFields != null) {
            if (configuration.contrastBalanceFields.length != configuration.fields.length)
                throw new IllegalArgumentException(
                        "contrast balance needs one flag per field: " + configuration.fields.length
                                + " fields but " + configuration.contrastBalanceFields.length + " flags");
            if (configuration.contrastGoals.isEmpty())
                throw new IllegalArgumentException(
                        "contrast balance goals require contrast goals to balance");
        }
        OptimizationValidation.range(configuration.fields, 1.0,
                () -> new IllegalArgumentException("fields must be finite values between 0 and 1"));
        if (configuration.fields[0] != 0.0)
            throw new IllegalArgumentException("the first field must be 0.0");

        if (configuration.mtfFrequencies == null || configuration.mtfFrequencies.length == 0)
            configuration.mtfFrequencies = configuration.mtfGoals.stream()
                    .mapToInt(curve -> curve.frequency).distinct().sorted().toArray();
        Set<Integer> frequencies = new HashSet<>();
        for (int frequency : configuration.mtfFrequencies) {
            OptimizationValidation.positiveUnique(frequency, frequencies,
                    () -> new IllegalArgumentException("MTF frequencies must be positive and unique"));
        }
        Set<Integer> goalFrequencies = new HashSet<>();
        for (MtfGoals curve : configuration.mtfGoals) {
            OptimizationValidation.frequency(curve.frequency, configuration.mtfFrequencies,
                    () -> new IllegalArgumentException("MTF goal frequency was not requested for measurement: " + curve.frequency));
            if (!goalFrequencies.add(curve.frequency))
                throw new IllegalArgumentException("duplicate MTF goal frequency: " + curve.frequency);
            curve.validate(configuration.fields.length);
        }
        Set<Integer> contrastFrequencies = new HashSet<>();
        for (ContrastGoals curve : configuration.contrastGoals) {
            if (curve == null)
                throw new IllegalArgumentException("contrast goals must not contain null");
            OptimizationValidation.positiveUnique(curve.frequency, contrastFrequencies,
                    () -> new IllegalArgumentException("contrast frequencies must be positive and unique"));
            curve.validate(configuration.fields.length);
        }
        if (configuration.spotRmsGoals != null)
            configuration.spotRmsGoals.validate(configuration.fields.length, "spot RMS");
        if (configuration.addSpotDeviationGoals) {
            MtfGoals.validateWeights(configuration.spotDeviationXWeights, configuration.fields.length,
                    "spot deviation X weights");
            MtfGoals.validateWeights(configuration.spotDeviationYWeights, configuration.fields.length,
                    "spot deviation Y weights");
            if (configuration.spotRmsGoals != null)
                throw new IllegalArgumentException(
                        "aggregate spot RMS goals and per-ray spot deviation goals cannot both be enabled");
            if (configuration.spotMaxRadiusGoals != null || configuration.useHexapolarSpotPattern)
                throw new IllegalArgumentException(
                        "spot deviation goals require Gaussian-quadrature spot sampling");
        }
        if (configuration.spotMaxRadiusGoals != null)
            configuration.spotMaxRadiusGoals.validate(configuration.fields.length, "spot maximum radius");
        validateSurfaces(configuration.curvatureSurfaces, "curvature");
        validateSurfaces(configuration.thicknessSurfaces, "thickness");
        validateSurfaces(configuration.curvatureExclusions, "excluded curvature");
        validateSurfaces(configuration.thicknessExclusions, "excluded thickness");
        validateWavelengths();
    }

    /**
     * The prescription carries the wavelengths into the optical model, and the goals take
     * their wavelength weights from it, so a prescription built for a different set than
     * the one configured would optimize a different design than the one requested.
     */
    private void validateWavelengths() {
        double[] wavelengths = configuration.wavelengths.wavelengths();
        double[] weights = configuration.wavelengths.weights();
        boolean same = prescription._wvls.length == wavelengths.length;
        for (int i = 0; same && i < wavelengths.length; i++)
            same = sameWavelength(prescription._wvls[i], wavelengths[i])
                    && prescription._wts[i] == weights[i];
        if (!same)
            throw new IllegalArgumentException(
                    "the prescription is built for wavelengths " + Arrays.toString(prescription._wvls)
                            + " weighted " + Arrays.toString(prescription._wts)
                            + ", but the optimization requests " + Arrays.toString(wavelengths)
                            + " weighted " + Arrays.toString(weights)
                            + "; build the prescription from the same wavelength set");
    }

    private void validateSurfaces(int[] surfaces, String kind) {
        Set<Integer> seen = new HashSet<>();
        for (int surface : surfaces) {
            if (surface < 0 || surface >= prescription._surfaces.length)
                throw new IllegalArgumentException(kind + " surface is out of range: " + surface);
            if (!seen.add(surface))
                throw new IllegalArgumentException("duplicate " + kind + " surface: " + surface);
        }
    }

    /** Normalizes an existing coefficient to a scaled value in [1, 10). */
    static double scalingFor(double value) {
        double magnitude = Math.abs(value);
        return Math.pow(10.0, -Math.floor(Math.log10(magnitude)));
    }

    private static boolean sameWavelength(double a, double b) {
        return Math.abs(a - b) < 1.0e-3;
    }

    /** A first-order goal: the given target and weight, or the prescription's value at weight 1. */
    private ParaxialGoal anchor(int paraxId, double prescribed) {
        for (ParaxialGoal goal : configuration.paraxialGoals)
            if (goal.paraxId() == paraxId)
                return goal;
        return new ParaxialGoal(paraxId, prescribed, 1.0);
    }

    private static boolean contains(int[] values, int value) {
        for (int v : values)
            if (v == value)
                return true;
        return false;
    }

    private static double[] copy(double[] values) {
        return values == null ? null : Arrays.copyOf(values, values.length);
    }

    private static int[] copy(int[] values) {
        return values == null ? null : Arrays.copyOf(values, values.length);
    }

    public static final class MtfGoals {
        final int frequency;
        final double[] sagittal;
        final double[] tangential;
        final double[] sagittalWeights;
        final double[] tangentialWeights;

        private MtfGoals(int frequency, double[] sagittal, double[] tangential,
                         double[] sagittalWeights, double[] tangentialWeights) {
            this.frequency = frequency;
            this.sagittal = copy(sagittal);
            this.tangential = copy(tangential);
            this.sagittalWeights = sagittalWeights == null ? unitWeights(sagittal) : copy(sagittalWeights);
            this.tangentialWeights = tangentialWeights == null ? unitWeights(tangential) : copy(tangentialWeights);
        }

        private void validate(int fieldCount) {
            validateTargets(sagittal, fieldCount, "sagittal targets");
            validateTargets(tangential, fieldCount, "tangential targets");
            validateWeights(sagittalWeights, fieldCount, "sagittal weights");
            validateWeights(tangentialWeights, fieldCount, "tangential weights");
        }

        private static double[] unitWeights(double[] targets) {
            if (targets == null)
                return null;
            double[] weights = new double[targets.length];
            Arrays.fill(weights, 1.0);
            return weights;
        }

        private static void validateTargets(double[] values, int count, String name) {
            OptimizationValidation.fieldCount(values, count,
                    () -> new IllegalArgumentException(name + " must contain one value per field"));
            OptimizationValidation.range(values, 100.0,
                    () -> new IllegalArgumentException(name + " must be percentages between 0 and 100"));
        }

        private static void validateWeights(double[] values, int count, String name) {
            OptimizationValidation.fieldCount(values, count,
                    () -> new IllegalArgumentException(name + " must contain one value per field"));
            OptimizationValidation.range(values, Double.POSITIVE_INFINITY,
                    () -> new IllegalArgumentException(name + " must be finite and non-negative"));
        }
    }

    public static final class ContrastGoals {
        final int frequency;
        final double[] sagittalWeights;
        final double[] tangentialWeights;

        private ContrastGoals(int frequency, double[] sagittalWeights, double[] tangentialWeights) {
            this.frequency = frequency;
            this.sagittalWeights = copy(sagittalWeights);
            this.tangentialWeights = copy(tangentialWeights);
        }

        private void validate(int fieldCount) {
            MtfGoals.validateWeights(sagittalWeights, fieldCount, "sagittal contrast weights");
            MtfGoals.validateWeights(tangentialWeights, fieldCount, "tangential contrast weights");
        }
    }

    static final class SpotGoals {
        final double[] targets;
        final double[] weights;

        SpotGoals(double[] targets, double[] weights) {
            this.targets = copy(targets);
            this.weights = weights == null ? unitWeights(targets) : copy(weights);
        }

        private void validate(int fieldCount, String name) {
            OptimizationValidation.fieldCount(targets, fieldCount,
                    () -> new IllegalArgumentException(name + " targets must contain one value per field"));
            OptimizationValidation.fieldCount(weights, fieldCount,
                    () -> new IllegalArgumentException(name + " weights must contain one value per field"));
            OptimizationValidation.range(targets, Double.POSITIVE_INFINITY,
                    () -> new IllegalArgumentException(name + " targets must be finite and non-negative"));
            OptimizationValidation.range(weights, Double.POSITIVE_INFINITY,
                    () -> new IllegalArgumentException(name + " weights must be finite and non-negative"));
        }

        private static double[] unitWeights(double[] targets) {
            if (targets == null)
                return null;
            double[] weights = new double[targets.length];
            Arrays.fill(weights, 1.0);
            return weights;
        }
    }

    /** An explicitly varied aspheric term: the conic constant when index is -1, else _coeffs[index]. */
    record AsphericTerm(int surface, int index, Double scale) {}

    /** A first-order goal on a {@link ParaxHelper} quantity. */
    record ParaxialGoal(int paraxId, double target, double weight) {}

    // ------------------------------------------------------------------
    // Writing - the setup as a [trial n] section
    // ------------------------------------------------------------------

    /**
     * This setup as a {@code [trial number]} section of a prescription file, which
     * {@link OptimizationTrial#read} reads back into an equivalent builder. Every setting
     * the trial's goals consult is written, its default included, so that a later change to a
     * default cannot change what a saved trial means; a setting nothing in the trial consults
     * is left out. Weights left out are 1, which is part of the format rather than a default. Variables and goals given as code, through
     * {@link #additionalVariables(Var...)} or {@link #additionalGoals(GoalFactory...)}, have
     * no written form, so a builder that uses them cannot be written.
     */
    public String toTrial(int number) {
        if (!additionalVariables.isEmpty() || !additionalGoalFactories.isEmpty())
            throw new IllegalStateException(
                    "variables and goals added as code have no written form, so this setup cannot be written as a trial");
        return configuration.toTrial(number);
    }

    @FunctionalInterface
    public interface GoalFactory {
        Goal create(Analysis analysis);
    }

    public static final class OptimizationSetup {
        private final Analysis analysis;
        private final Var[] variables;
        private final Goal[] goals;
        private final SolverTolerances tolerances;

        OptimizationSetup(Analysis analysis, Var[] variables, Goal[] goals,
                                  SolverTolerances tolerances) {
            this.analysis = analysis;
            this.variables = variables;
            this.goals = goals;
            this.tolerances = tolerances;
        }

        public Analysis analysis() { return analysis; }
        public Var[] variables() { return Arrays.copyOf(variables, variables.length); }
        public Goal[] goals() { return Arrays.copyOf(goals, goals.length); }

        public LMDerMeritFunction meritFunction(boolean useNative) {
            return new LMDerMeritFunction(analysis, variables, goals, useNative, tolerances);
        }
    }
}
