# Analytical derivatives: results

The measurement and validation record for `org.redukti.feder`: what each stage was checked
against, what the checks found, and the reviews. New measurements belong here rather than
in the other two documents.

The design and scope are in [ANALYTICAL.md](ANALYTICAL.md); the formulas are in
[ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md).

## Stages 1 to 4: the core

### Stage 1: the trace

`org.redukti.feder` implements 1968 §I: [FederSurface](../rayoptics/src/main/java/org/redukti/feder/FederSurface.java)
for Eqs. (1.1)-(1.5), [FederTrace](../rayoptics/src/main/java/org/redukti/feder/FederTrace.java)
for (1.6)-(1.27) with the 1951 checks, [FederRays](../rayoptics/src/main/java/org/redukti/feder/FederRays.java)
for the ray block, and [FederSystem](../rayoptics/src/main/java/org/redukti/feder/FederSystem.java)
for the sequence and the conversion from a ray-optics model.

`FederTraceProbe` ([rayoptics/src/test/java/org/redukti/examples/FederTraceProbe.java](../rayoptics/src/test/java/org/redukti/examples/FederTraceProbe.java))
traces the primary test case and compares against `RayTrace` surface by surface. Each ray
starts on a plane 10 mm before the first surface, at the point where our own ray crosses it;
starting at the object is useless, since the infinite conjugate is modelled as 1e10 mm and
Feder's transfer would lose every digit to cancellation. Nothing else of our trace is used
as input.

31 surfaces, three of them aspheric (1, 20 and 28), nine rays over three fields and three
pupil zones. Worst disagreement over all surfaces and rays:

| | worst |
| --- | --- |
| position, mm | 7.2e-13 |
| direction cosines | 5.0e-15 |
| 1951 Eq. (10), point on the surface | 4.4e-15 |
| 1951 Eq. (11), unit direction | 4.0e-15 |
| Eq. (1.16) normal against Eq. (1.22) | 2.2e-16 |

Position agreement is 5e-15 relative on a 150 mm lens, so the two traces differ by rounding
and nothing else. The last row is the check predicted from the paper's own structure: on a
spherical surface the trace takes the simplified (1.22), and recomputing the normal through
the general (1.16) must agree — it does, to one or two units in the last place, which
confirms the general path as well as the fast one.

The upstream test's model carries the same three aspheres as the prescription, so agreement
here plus that test's nine traces gives agreement with upstream ray-optics by transitivity.

### Stage 2: H

[FederWaveAberration](../rayoptics/src/main/java/org/redukti/feder/FederWaveAberration.java)
implements the optical path and `H`: the start term `p0'` of 1957 Eq. (19), the path
accumulation of 1957 Eq. (47) and 1968 Eq. (5.1), `H` itself from 1968 Eq. (6.10), and the
Par focal plane of 1957 §A.

There is no reference implementation to compare against, since `H` is an infinite-sphere
measure and our OPD is not. What constrains it is a set of invariants, asserted in
`FederWaveAberrationTest` ([rayoptics/src/test/java/org/redukti/feder/FederWaveAberrationTest.java](../rayoptics/src/test/java/org/redukti/feder/FederWaveAberrationTest.java)),
six tests, all passing:

| Invariant | Why it bites |
| --- | --- |
| Plane surfaces in one medium give `H = 0`, at every field | A plane wavefront stays plane and the infinite-radius reference sphere *is* that plane. Not trivially zero in the arithmetic: the paths to a flat focal plane differ between rays by exactly what the image-plane term of Eq. (6.10) removes. |
| A plane-parallel plate in collimated light gives `H = 0` | The same, with an index change, so the path sum is exercised. |
| `H` is unchanged when the launch plane moves | Moving it back by `s` adds `s/X0` to the *geometric* segment and changes the launch term by `-N0*(s/X0)*(1 - X0^2)`; the net *optical* shift is `N0*s*X0`, common to the rays of one field, so `H` must not notice. This is the test of the `p0'` term: without it the path is measured from a plane rather than a wavefront and the invariance fails. |
| Plane surfaces in a medium of index 1.5 give `H = 0` | Eq. (47) is stated for a unit first index, so its launch term is geometric and must be weighted like any other segment. Unweighted it gave `H = 0.05` mm where zero is required. |
| On axis, `H` is even in the pupil height | Nothing enforces it: paths, intercepts and the image-plane term are all signed and per ray. |
| `H = 0` for the principal ray against itself | By construction. |
| The Par ray reaches the axis near the focal plane | Sanity on the focus rule. |

On the primary test case, `H` in waves at 587.6 nm, vignetting off so the corner rays are
ones a real aperture would remove:

```
                 pupil 0.0    0.3     0.5    0.707    0.85     1.0
  field 0.000          0   -0.057  -0.108  -0.307  -0.569  -0.551
  field 0.707          0    0.475   0.667   0.534   1.819   7.326
  field 1.000          0   -0.088  -0.629  -0.717   6.465  49.291
```

The Par focal plane comes out at +1.7 µm from the model image plane, and moving there
flattens the axial wavefront, from 0.57 waves peak to 0.28. That is a useful check on the
rule's interpretation: "one-half the full aperture" means half the largest ray height, and
taking it to mean the full height instead puts the Par plane at -2.3 µm and makes the axial
wavefront worse. The sign of the improvement is what tells the two readings apart.

Feder calls the Par plane "a good choice" for a lens whose spherical aberration is primary
plus secondary. This one has three aspheres, and the rule still improves the axial focus,
but it is a rule and not a minimisation; Eq. (53) allows `dl'` to be treated as a variable
instead, which is the option to reach for if focus ever needs to be solved rather than set.

### Stage 3: the local path derivatives

[FederPathDerivatives](../rayoptics/src/main/java/org/redukti/feder/FederPathDerivatives.java)
implements all five of Eq. (6.13) — curvature, conic, each deformation coefficient,
separation and index — together with the shared factor `W01 = N0*X0 - N1*X1`. They cost
nothing beyond the trace that has already run, which is the whole point of §V.

`FederDerivativeProbe` ([rayoptics/src/test/java/org/redukti/examples/FederDerivativeProbe.java](../rayoptics/src/test/java/org/redukti/examples/FederDerivativeProbe.java))
compares each against a central difference of the same trace on the primary test case,
across four surfaces — a sphere, a sphere in glass, and two aspheres — and three rays, 91
comparisons in all, none skipped. The quantity differenced is the path *less* its
image-plane term, since Eq. (5.13) gives `dSigma = N'*(Y'*dy' + Z'*dz') + dPi` and (6.13)
predicts `dPi` alone.

| path step | median relative error | worst |
| --- | --- | --- |
| 1e-9 mm | 1.3e-05 | 1.2e-04 |
| 1e-7 mm | 1.6e-07 | 9.8e-07 |
| 1e-5 mm | 2.0e-09 | 1.0e-05 |

The median scales as `1/h`, which is rounding in the path sum. A wrong expression would sit
at a step-independent floor instead, so the scaling is the result and the magnitude at any
one step is not.

Locked as regression tests in `FederPathDerivativesTest`
([rayoptics/src/test/java/org/redukti/feder/FederPathDerivativesTest.java](../rayoptics/src/test/java/org/redukti/feder/FederPathDerivativesTest.java)),
on a synthetic conic-plus-deformation singlet so the suite carries no file dependency. One
of the two tests asserts that the image-plane term is *not* negligible, so the comparison
cannot pass for the wrong reason: differencing the raw path gives something of the same
order as the answer and often of the opposite sign.

### What stage 3 does and does not give

`dPi` is still not the derivative of anything the optimizer can use. Eq. (6.12) needs
`dY'/dp`, `dZ'/dp` and `dy_P'/dp` as well, and the probe obtains the equivalent by
retracing — the cost this work exists to remove. Stage 4, the perturbation recursion with
Tables I and II, is what replaces that.

What stage 3 does establish is that the local half is right inside Feder's own trace, for
every parameter kind including the separation and the index, which the earlier `FederProbe`
measurement against our trace did not cover.

### Stage 4: the perturbation recursion

[FederPerturbation](../rayoptics/src/main/java/org/redukti/feder/FederPerturbation.java)
propagates `(D_p y, D_p z, D_p Y, D_p Z)` surface by surface, Eqs. (6.1)-(6.4), with the
matrix elements of Table I and the direct terms of Table II. Both matrices of Eq. (6.2) are
the identity in half, so the code carries eight coefficients each rather than two 4x4
blocks.

This is the **forward** form: one pass per parameter, which is what the paper recommends
when intermediate results are wanted. The cumulative matrices of Eqs. (6.8)-(6.9) — one
backward pass serving every parameter — are the form that pays for a whole Jacobian and are
not implemented yet. When they are, the two must agree, which is a free check.

`FederRecursionProbe` ([rayoptics/src/test/java/org/redukti/examples/FederRecursionProbe.java](../rayoptics/src/test/java/org/redukti/examples/FederRecursionProbe.java))
compares all four components against central differences of a retraced perturbed system, on
the primary test case: four surfaces, five parameter kinds, four rays of which two are skew,
354 comparisons.

| relative step | median | worst |
| --- | --- | --- |
| 1e-2 | 1.7e-07 | 8.7e-04 |
| 1e-3 | 3.1e-09 | 3.3e-03 |
| 1e-4 | 4.4e-10 | 8.6e-02 |
| 1e-6 | 4.4e-09 | 1.0e+00 |
| 1e-8 | 4.4e-07 | 1.0e+00 |

The median has an optimum at 1e-4 and rises both ways, truncation on one side and rounding
on the other, which is what a correct derivative does. The worst entries improve
monotonically as the step grows and are all high-order deformation coefficients: on surface
20 those are of order 1e-17, so a relative step perturbs the trace below its own precision
and the difference is noise. No systematic error behaves that way.

Locked in `FederPerturbationTest`
([rayoptics/src/test/java/org/redukti/feder/FederPerturbationTest.java](../rayoptics/src/test/java/org/redukti/feder/FederPerturbationTest.java)),
on a synthetic system whose coefficients a difference can resolve, with steps sized by their
predicted effect rather than by the parameter's own magnitude.

### Two bugs stage 4 produced, both instructive

**Table I is transposed if read carelessly.** Its entries are "the derivative of the column
quantity with respect to the row quantity", and the refraction block's off-diagonal pairs
were read the wrong way round, giving `dY1/dz1` where `dZ1/dy1` belonged. The entries are
individually plausible, so nothing looked wrong.

It was invisible to every meridional ray. With `z = 0` and `Z = 0` throughout, those
elements multiply zero and half of Table I is never evaluated. **Skew rays are not an
embellishment of this test, they are the only thing that reaches those elements**, and the
test now asserts that a skew ray's `D_p z` and `D_p Z` are genuinely non-zero so the
coverage cannot quietly lapse.

**The spherical fast path left `F` at zero.** Eqs. (1.22)-(1.23) skip Eq. (1.15), so the
trace never computed `F = 2*A' + c/l` on a spherical surface — correct for tracing, wrong
for Table I, which needs `F` at every surface. The effect was a uniformly wrong recursion
at most surfaces. A specialisation that is valid for one purpose is not automatically valid
for another, and there is now a test asserting `F = c/l` on a spherical surface.

Both errors showed the same way: discrepancies of order one, uniform across parameters,
which says the propagation rather than the direct terms. That diagnostic is worth
remembering — a wrong Table II entry would have moved one parameter, not all of them.


`FederProbe` ([rayoptics/src/test/java/org/redukti/examples/FederProbe.java](../rayoptics/src/test/java/org/redukti/examples/FederProbe.java))
checks the local path derivative against a finite difference of the *existing* trace on the
Otus ML 50mm prescription, which has three even-polynomial aspheres. Each perturbed trace
reuses the same `pt0` and `dir0`, so the ray is unperturbed at the object as the derivation
assumes, and `dPi` is recovered by subtracting the image-plane term of Eq. 5.13.

120 comparisons: three surfaces, four rays, and for each surface the curvature, the conic
and every polynomial coefficient. The step is sized to move the surface a fixed distance at
the ray's intersection radius, so the difference is equally conditioned for a curvature and
for a 16th-order coefficient.

| surface displacement | median relative error | worst |
| --- | --- | --- |
| 1e-9 mm | 8.9e-06 | 6.2e-05 |
| 1e-7 mm | 9.3e-08 | 5.2e-07 |
| 1e-5 mm | 2.4e-09 | 3.0e-07 |

The error scales as `1/h`, which identifies it as rounding in the path sum rather than a
defect in the formula; a wrong formula would show a step-independent error floor.

Two details worth keeping. The image-plane term is not a correction but a leading term —
for the axial ray at pupil 0.5 on surface 11, `dSigma/dcv = +42.25` while
`dPi/dcv = -39.38`, the intercept term contributing `+81.63`. And the rule holds for a
coefficient whose current value is zero, which is the case when a solve introduces a new
aspheric term.

This result is independent of the decision to implement Feder's trace: it says the local
path derivative is correct for our geometry, which was the premise of the whole exercise.

## Stages 1-4 review

**Recorded** 2026-11-29 01:57 UTC (Europe/London)

**Branch and commit range** `analytic`, from `dc160ebf8b4e44cb22649c34f46ff1485fced4a4`
through `93d1c5b8001330c829183269714683542955350e`, inclusive. The last reviewed commit,
`perturbations per Feder`, was committed on 2026-11-29 at 01:49:50 UTC.

### Findings

1. **High. The model adapter can silently drop aspheric deformation.**
   [FederSystem.fromModel](../rayoptics/src/main/java/org/redukti/feder/FederSystem.java)
   converts an `EvenPolynomial` surface to the base conic if the coefficient array is
   missing, too short, or has a null entry for that surface. The trace and its derivatives
   can agree while describing a different lens. Require an explicit coefficient entry for
   each `EvenPolynomial` surface, or obtain the coefficients from the model.
2. **High. A failed ray can produce a finite image sample.**
   In a total internal reflection check, the trace set `valid=false`.
   [FederWaveAberration.atImage](../rayoptics/src/main/java/org/redukti/feder/FederWaveAberration.java)
   returned the launch coordinates with an optical path of zero, and
   [FederPerturbation.propagate](../rayoptics/src/main/java/org/redukti/feder/FederPerturbation.java)
   returned four NaNs. Give callers a consistent way to identify failed rays before
   collecting image data or Jacobian rows.
3. **Medium. The incoming wavefront term assumes a unit object-space index.**
   Feder's 1957 Eq. (47) assumes `N0 = 1`. The adapter accepts the model's object-space
   index, but `opticalPath()` adds the geometric launch term without multiplying it by
   `N0`. Two parallel rays in a uniform medium with `N0 = 1.5` produced
   `H = 0.30 mm`, where a plane wavefront should give zero. Weight the launch term by
   `N0` and include its derivative if `N0` is varied, or restrict the calculation to
   unit object-space index.

The stage 2 launch-plane explanation also needs a geometric distinction. Moving the
launch plane axially back by `s` adds `s/X0` to the geometric ray segment. Including the
change in the index-weighted launch term gives a net optical-path shift of `N0*s*X0`,
common to the rays of one field.

### Verification

All 12 Feder unit tests passed. The 31-surface trace probe reproduced the maximum
differences of `7.23e-13 mm` in position and `5.00e-15` in direction cosines. The
wave-aberration probe reproduced the reported values. The stage 4 probe reproduced a
median relative error of `4.4e-9` over 354 comparisons at a relative step of `1e-6`. The
worst error was `1.0` for high-order coefficient perturbations too small for the finite
difference to resolve.

The review covers the forward perturbation recursion. Cumulative matrices are now done (see
*Stage 4 completed*) and so is end-to-end
validation of `dH/dp` (see *Stage 6*). Refocusing, Eq. (53), remains unimplemented.

### Response to the stages 1-4 review

All three findings were reproduced and fixed. Each was a case where the trace and every
derivative of it stay self-consistent while the result is wrong, which is why none of the
existing comparisons could see them.

1. **The adapter could drop aspheric deformation.** `fromModel` now rejects an
   `EvenPolynomial` surface for which no coefficient array was supplied, and — the part that
   matters more — it checks the converted shape against the model's own profile at four
   radii across the aperture. That catches the whole class: a missing array, a short one,
   one indexed from the wrong end, the conic constant passed where `K` is wanted. Verified
   on the primary test case, and `FederGuardsTest` asserts both that a correct conversion
   agrees and that dropping the deformation is detectable, so the guard cannot be vacuous.
2. **A failed ray yielded finite-looking data.** `atImage` and `propagate` now throw rather
   than returning the contents of a failed lane or the NaNs the matrices make of it. The
   contract is that callers test `FederRays.valid` first. A Jacobian row built from a
   failed ray is worse than an exception.
3. **The launch term assumed a unit object-space index.** Confirmed exactly as reported: a
   plane-surface system in a medium of index 1.5 gave `H = 0.05` mm where a plane wavefront
   requires zero. `opticalPath` now weights the launch term by the object-space index, and
   there is a test for it. The related gap in `dPi/dN` for the launch space is rejected
   rather than answered; see *Where Eq. (47) does not reach* in [ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md).

The review's correction to the launch-plane explanation is taken: the geometric segment
changes by `s/X0` and the net optical shift is `N0*s*X0`. The stage 2 table says so now.

Tests went from 12 to 18. The scope note stands: cumulative matrices and end-to-end
`dH/dp` including refocusing remain unverified, and are the next two stages.

## Stage 4 completed: the cumulative matrices

[FederCumulative](../rayoptics/src/main/java/org/redukti/feder/FederCumulative.java)
implements Eqs. (6.8) and (6.9): one backward pass accumulates `C_i` and `C_i'`, after which
each parameter is one to three matrix-vector products — one for a separation, Eq. (4.13),
two for an index, Eq. (4.12), three for a shape parameter, Eq. (4.14).

Both forms share the direct terms of Table II, which were extracted from
`FederPerturbation` for the purpose. That makes their agreement a test of the matrices and
the order they are assembled in, which is where (6.8) and (6.9) can be mis-transcribed while
every individual expression still looks right, and it needs no finite differences at all.

Over every parameter of the whole lens — 131 of them on the primary test case — the two
agree to **4.6e-14**, and the forward form is already validated against finite differences,
so the cumulative form inherits that.

### What the cumulative form is worth

| | one ray, all 131 parameters |
| --- | --- |
| forward recursion, one pass per parameter | 0.26 ms |
| cumulative matrices | 0.10 ms |

2.5x, which is less than the operation count implies: the forward form should be O(L) per
parameter against O(L) once plus O(1) each. Most of the time in both goes on constructing
`T` and `R` at each surface and on allocation, not on the products, so the asymptotic
argument does not show through at this size. The ratio would grow with more parameters per
surface and with the allocation removed.

The more useful observation is that the absolute numbers are small either way. Neither form
retraces anything, which was the entire objective; which of the two is used is an
optimisation, not a correctness matter. The remaining inefficiency — a fresh array per
matrix product and per direct term — is worth removing when the Jacobian is assembled over
a ray block rather than one ray, not before.

### Two edge cases the cumulative form exposed

**The focal plane had a placeholder index.** `fromModel` gave the last surface an index of
1.0 because the model leaves it null, whatever the medium before it. For an air image space
that is right by accident; for an immersed one it makes `nu != 1` at the focal plane, so
rays would bend there and `R_last` would stop being the identity that Eq. (6.8) relies on.
It now takes the index of the space before it. No effect on the primary test case, which is
why nothing caught it.

**`C_last'` is not one of Feder's matrices.** His `C_i'` is `C_(i+1)*T_i`, and there is no
transfer out of the focal plane, yet Eq. (4.12) refers to `C_(i+1)'` for the index of the
space that ends there. What it means in that position is that a direction perturbation
introduced at the focal plane arrives unchanged, so identity is correct — and holds only
because `nu = 1` on a locating plane, which is the previous point.

## Stage 6: dH/dp

[FederWaveAberrationDerivative](../rayoptics/src/main/java/org/redukti/feder/FederWaveAberrationDerivative.java)
assembles Eq. (6.12): the two local path terms from Eq. (6.13), and the three image-plane
terms from the recursion. Nothing is retraced. `parts()` returns the three groups
separately, since Feder notes the direction term is usually the smallest yet "apt to be
larger than dH itself".

Validated against a central difference of `H` itself, which is the end-to-end check: every
earlier stage feeds in, so a fault anywhere shows here. On the primary test case, four
surfaces including two aspheres, every parameter kind, four rays of a ten-ray bundle with
the chief ray as lane 0, 120 comparisons:

| dH step | median | worst |
| --- | --- | --- |
| 1e-6 mm | 2.3e-08 | 1.6e-07 |
| 1e-7 mm | 2.3e-07 | 1.7e-06 |
| 1e-8 mm | 2.2e-06 | 1.6e-05 |
| 1e-9 mm | 2.1e-05 | 1.7e-04 |

Exactly proportional to `1/h` across four decades, which is rounding in `H` — itself a small
difference of large path sums, so intrinsically awkward to difference. Locked in
`FederWaveAberrationDerivativeTest`, which also asserts that `dH/dp` is zero for the
principal ray against itself and that the direction term is not negligible.

### What it costs against retracing

| one block of 130 parameters over 10 rays | |
| --- | --- |
| analytic, Eq. (6.12) | 0.30 ms |
| by retracing and differencing `H` | 5.79 ms |

**19x**, and the ratio grows with the parameter count, since the analytic side traces once
regardless. This is the measurement the whole exercise was for.

## Assessment after stages 1-6

**What is done.** Feder's chain is complete and each link is validated independently, which
matters more than any single number:

| Link | Validated against |
| --- | --- |
| Trace, 1968 §I | nine upstream-verified traces, surface by surface, to rounding |
| `H`, Eq. (6.10) | invariants: a system that cannot aberrate must give exactly zero |
| `dPi/dp`, Eq. (6.13) | finite differences, 91 comparisons, step sweep |
| Recursion, §IV with Tables I-II | finite differences, 354 comparisons, skew rays included |
| Cumulative matrices, Eqs. (6.8)-(6.9) | the forward form, 131 parameters, 4.6e-14, no differences involved |
| `dH/dp`, Eq. (6.12) | finite differences of `H`, 120 comparisons, clean `1/h` over four decades |

**What it means.** The cost claim is measured rather than argued: 19x against retracing for a
130-parameter block, growing with the parameter count.

The caveat is as important as the number. That 19x is for `dH/dp`, and **our goals are not
`H`**. The contrast goals use a finite reference sphere; `H` is an infinite-sphere measure
and deliberately a different quantity. The headline figure does not transfer to the
optimizer as it stands.

The more useful conclusion is that **stage 4 alone already serves the geometric goals**. The
recursion produces `dy'/dp` and `dz'/dp`, and `GoalSpotDeviation`, `GoalRayAberration`,
`GoalMTFProxy` and `GoalSpotRMS` are explicit functions of exactly those. None of them needs
`H` or `dH/dp`. The OPD branch needs `H`; the geometric branch needed only the recursion.

**What is still missing.** Three parameters are refused rather than guessed: the launch-space
index, the image-space index, and the `r^2` deformation term the 1968 series lacks. None is a
variable here. Two things do bear on an optimizer:

- `dL/dp` is not carried by the state vector, so the chromatic and mechanical-interference
  performance numbers cannot yet be differentiated. Table II gives its direct terms and
  Eq. (6.5) its propagation, so this is plumbing rather than derivation.
- **The principal ray is assumed fixed.** Eq. (6.12) holds every launch constant, the
  principal ray included. Our analyses re-aim the chief ray through the stop each iteration,
  which is a dependence the equation does not describe. The size of that term is unmeasured
  and is the thing most worth knowing before an analytic Jacobian is trusted in a solve.

## H against our own OPD

`H` is a wave aberration and can be plotted as one. Measured against our existing OPD on the
primary test case, both in waves at 587.6 nm, vignetting off:

```
field 0.000        H        ours      difference
  pupil 1.000   -0.55122   -0.55117    -0.00006
        0.850   -0.56845   -0.56844    -0.00002
        0.707   -0.30702   -0.30704    +0.00001
        0.500   -0.10839   -0.10838    -0.00002

field 0.707
        0.707   +0.53403   +0.53391    +0.00011
        0.850   +1.81925   +1.81030    +0.00894
        1.000   +7.32592   +7.26101    +0.06491
       -0.850   -9.08951   -9.66360    +0.57409
       -1.000 -104.87898 -135.89582   +31.01684
```

The comparison uses meridional pupil samples at one wavelength, with aperture checks and
vignetting disabled. At full field and pupil `+0.707`, `H = -0.71662` waves and the
RayOptics OPD is `-0.72288` waves. Small `H` alone does not predict the size of the
difference.

### The correction measured

The exact correction accounts for nearly all of the large discrepancies on the
Nikkor test case. The residual is measured `H - OPD_RayOptics` minus `N'*C`.

| Field | Pupil | Measured difference, waves | Exact correction, waves | Residual, waves |
| --- | --- | --- | --- | --- |
| 0.707 | -1.000 | 31.01684 | 31.01702 | -1.77e-4 |
| 0.707 | -0.850 | 0.57409 | 0.57423 | -1.41e-4 |
| 0.707 | +1.000 | 0.06491 | 0.06489 | +2.12e-5 |
| 1.000 | -0.850 | 70.51400 | 70.51418 | -1.74e-4 |
| 1.000 | -0.250 | 0.00136 | 0.00140 | -3.94e-5 |

The full-field `-0.250` sample also shows why a fixed miss-distance threshold does
not establish agreement to `1e-4` waves. Its miss distance is `0.0090 mm`, and its
measured difference is `0.00136` waves. The correction depends on `q`, `R`, and the
conversion to waves.

#### What the residual is

The form of `C` above is exact, so there are no higher-order terms left to include:
`q/(R + S)` is identically `R - sqrt(R^2 - q)`. The residual is therefore not a
truncation, and it is not an error in the correction either. Fitting it against the
normalized pupil radius over the meridional cut gives

```
residual(waves) = A*rho^2 + B(field)*rho
```

| Field | `A`, waves | `B`, waves | Max fit error, waves |
| --- | ---: | ---: | ---: |
| 0.000 | -7.8148e-5 | 0 | 3.0e-9 |
| 0.500 | -7.8139e-5 | 7.0763e-5 | 5.7e-9 |
| 0.707 | -7.8144e-5 | 9.9303e-5 | 4.7e-8 |

`A` is the same at every field to five figures, `B` is zero on axis and grows with
field, and the two terms together account for the residual to `5e-8` waves across
measured differences spanning 0 to 31 waves. **The residual is a pure defocus plus a
pure tilt, both independent of the aberration**, which is what confirms the
correction: a defect in it would scale with `q`, and this does not.

A defocus and a tilt are what a displaced reference point produces, and a displaced
reference point was the first explanation offered here. It was wrong. The residual is
a launch-side term, identified and eliminated under
[Upstream OPD fans](#upstream-opd-fans) below: `A` is the sag of the incoming
wavefront, which the model's finite object distance makes a sphere where Eq. (47)
assumes a plane, and `B` is the first-order part of the same sag off axis. Correcting
the start term for it takes this residual to `3e-9` waves, so nothing image-side is
left to attribute.

For the contrast goals the residual is harmless either way. They use OPD differences
between sheared pupil points, where a residual of this size contributes about `1e-4`
waves times the shear as a fraction of the pupil, so of order `1e-6` waves. It would
matter only to an absolute wavefront comparison at the `1e-5` level, which is not what
either quantity is used for.

### Wide-angle check (14 mm example)

`FederOpdComparisonProbe` was run on US 2026/0235852 Example 1, the 14.42 mm
f/1.45 prescription with a 104.8-degree full field. The comparison used its
infinity configuration at 587.5618 nm, the nominal image plane, and eleven
meridional pupil samples per field. Vignetting remapping was disabled for both
runs. The second run enabled physical aperture checks in RayOptics.

| Normalized field | Sphere radius, mm | Max absolute raw difference, waves | Max absolute corrected residual, waves | Samples passing apertures |
| --- | ---: | ---: | ---: | ---: |
| 0 | 99.3985 | 0.00018 | 2.10e-6 | 11/11 |
| 0.500 | 97.6150 | 0.15459 | 1.34e-5 | 10/11 |
| 0.707 | 95.6496 | 0.78771 | 1.78e-5 | 9/11 |
| 0.850 | 93.8128 | 3.40209 | 2.06e-5 | 9/11 |
| 1.000 | 91.5698 | 36.16780 | 2.33e-5 | 7/11 |

The maxima use all 55 samples with aperture checks off. At full field and
pupil `+1.000`, Feder's `H` is 161.39085 waves and RayOptics OPD is 125.22305
waves. The exact correction is 36.16778 waves. That ray is clipped with
aperture checks on. The largest raw difference among the 46 transmitted
samples is 0.00166 waves at full field and pupil `-0.850`. The largest
corrected residual among those samples is 2.06e-5 waves.

The finite-sphere correction explains the large edge-of-pupil differences on
this wide-angle design as well as on the 58 mm example. This comparison
covers OPD values along the meridional pupil cut.

#### Gaussian quadrature at field 0.700

The same prescription was checked at normalized field 0.700 using the
RayOptics Gaussian quadrature generator with three rings and four spokes.
The normalized radii were 0.335711, 0.707107 and 0.941965. The two spokes
along pupil `x` give six skew rays. All six passed the physical aperture
checks. The reference sphere radius was 95.7296 mm at 587.5618 nm.

| Samples | Passed apertures | Max absolute raw difference, waves | Max absolute corrected residual, waves |
| --- | ---: | ---: | ---: |
| Skew spokes | 6/6 | 9.0e-5 | 1.87e-6 |
| Meridional spokes | 5/6 | 1.4e-4 | 1.65e-5 |
| All spokes with aperture checks off | 12/12 traced | 0.13476 | 1.65e-5 |

The only clipped sample was on the outer ring of the positive meridional
spoke. With aperture checks off, its 0.13476-wave difference was accounted
for by a 0.13475-wave correction. The two skew spokes agreed with each
other to the reported precision. These results check OPD values at the
quadrature nodes. They do not measure quadrature convergence or validate
the derivatives of the sheared OPD pairs used by the contrast goals.

Run `FederOpdComparisonProbe` with the prescription path, `true` for
aperture checks, and `0.7` as the third argument to reproduce this check.

## Upstream OPD fans

The generated tests in `org.redukti.rayoptics.upstream` assert OPD fans whose values were
captured from upstream ray-optics, to a relative `1e-6`. Reproducing those fans through
Feder's trace and characteristic function therefore measures Feder against an independent
reference rather than against our own OPD code. Five lenses carry OPD fans; each pins 126
values, being 3 fields x 2 fan directions x 21 pupil samples at one wavelength.

`FederUpstreamOpdProbe` reads each test's model, takes the launches and the reference
sphere from the same `eval_opd_fan` call the test asserts, and computes
`FederWaveAberration.finiteSphereOpd` for every fan point. The launches come from
RayOptics' pupil aiming on purpose: what is being compared is the wave aberration
calculation, not the aiming.

Agreement after correcting the start term for the incoming wavefront's curvature, in
waves at 587.5618 nm:

| Lens | Surfaces | Fan P-V range, waves | Max abs difference, waves |
| --- | ---: | ---: | ---: |
| US 4,123,144 Ex. 8, Summicron R 50 mm f/2 | 12 | 1.46 to 7.62 | 1.7e-10 |
| Nikkor Z 58 mm f/0.95 Ex. 1 | 31 | 1.31 to 5.46 | 2.6e-09 |
| JP 2026-105585 Ex. 1 | 27 | 0.77 to 15.22 | 2.5e-09 |

That is agreement to rounding, over 378 pupil samples, on fans spanning 15 waves.

Two of the five lenses cannot be compared, both because their surfaces are outside
Feder's form rather than because the calculation disagrees:

* **US 4,717,245 Ex. 2 (Canon EF 50 mm f/1.0L).** Two surfaces are flat-based even
  polynomials whose `r^2` coefficient carries the curvature: `0.007358` and `-0.007396`,
  equivalent to radii near 68 mm. Feder's deformation series starts at `r^4`, so the term
  has nowhere to go, and folding it into the base conic is exact only as a power series,
  not for a truncated coefficient set. See
  [the limits section of ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md). Admitting a
  `j = 1` term would cover it: the trace equations use only `A(u)` and its first two
  derivatives and are indifferent to where the series starts.
* **JP 2018-189733 Ex. 1 (Sigma 14-24 mm).** Five `RadialPolynomial` surfaces with
  nonzero odd-power terms, `r^3` upwards. Feder's surface admits even powers only, so
  this one is outside it altogether.

### The start term and the model's object distance

Without the correction the three comparable lenses agree to between `8.7e-6` and `7.8e-5`
waves. That residual is the same one measured under
[H against our own OPD](#what-the-residual-is), and it is a launch-side term.

A model at infinity writes a large but finite object distance, `1e10` mm in all five of
these. The incoming wavefront is then a sphere of that radius, where 1957 Eqs. (45) to (47)
assume a plane. Feder gives the finite-object form in Appendix I, Eq. (1.32), which replaces
`p0'` with a path term `L_-1` measured from the object point and reduces identically to
Eq. (45) as the object distance goes to infinity. It is transcribed in
[ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md).

Using Eq. (1.32) is what takes the agreement above from `1e-5` to `1e-9`. The size of the
term at the outermost start point equals the observed maximum difference to every digit the
probe prints, in all 18 fans, which is what identifies it rather than merely bounding it.
On the Nikkor at field 0 both read `7.815e-5` waves, from a 30.3 mm start height at
`D = 1e10` mm.

This was first derived here as a second-order correction, `s^2/(2 D)` subtracted from
`T.Q`, before Appendix I was noticed. The two agree to `5e-11` waves on these lenses, so
the measurements above are unchanged by the switch, and the assertions did not move. Two
reasons to keep Feder's anyway: it is exact rather than truncated at `s^4/D^3`, and it is
conditioned for exactly this case. Computing `L_-1` from its own definition — the object
to start-point distance, less the distance to the launch-plane origin — returns zero
on axis at `D = 1e10` mm,
because the two lengths agree to more digits than a double carries, while the rationalized
form of Eq. (1.32) returns the correct `4.5e-8` mm. Published form, published reason.

Which of the two is the better number depends on what the prescription means. The
prescriptions mean infinity, and Feder's plane start term is the infinity limit, so the
uncorrected `H` is arguably the more faithful of the two and the `1e-5` waves is
RayOptics tracing the `1e10` mm stand-in. The correction is what makes the comparison
measure the same object either way.

### Larger stand-ins for infinity

Zemax substitutes `1e20` mm for an infinite object distance. Substituting it here does
not work: the chief ray cannot be aimed at that distance on any of the three lenses, and
`Double.POSITIVE_INFINITY` fails earlier still, in the first-order calculation.

Sweeping the distance on the Nikkor confirms the mechanism a second way, by scaling.
The sag term is proportional to `1/D` over five decades, field 0:

| Object distance, mm | Predicted edge sag, waves | Observed max difference, waves |
| ---: | ---: | ---: |
| 1e10 | 7.815e-05 | 7.815e-05 |
| 1e11 | 7.815e-06 | 7.815e-06 |
| 1e13 | 7.815e-08 | 7.790e-08 |
| 1e14 | 7.815e-09 | 7.845e-09 |
| 1e15 | 7.815e-10 | 9.724e-10 |
| 1e16 | 7.815e-11 | 2.870e-10 |

The last row is the rounding floor, not a failure of the prediction. Our own OPD moves
the same way: on axis it shifts by `7.8e-5` waves between `1e10` mm and anything beyond
`1e13` mm, and then stops, which is the sag term being removed rather than any aberration
changing. Both calculations therefore agree that the term is real and that `1e10` mm costs
`7.8e-5` waves.

RayOptics' setup degrades faster than the term shrinks. Maximum change in our own OPD
against the `1e10` mm values, in waves, for the three convertible lenses:

| Object distance, mm | Axial field | Off-axis fields | Setup |
| ---: | ---: | ---: | --- |
| 1e11 | 1.3e-5 to 7.0e-5 | 4.6e-6 to 5.9e-5 | all three lenses |
| 1e12 | 1.4e-5 to 2.6e-5 | 1.5e-5 to 4.3e-4 | Nikkor fails |
| 1e13 | 1.4e-5 to 7.8e-5 | 0.027 to 167 | all three lenses |
| 1e16 | 5.6e-5 to 1.1e-4 | 0.047 to 128 | rays start to be lost |
| 1e18 | 1.8e-3 to 3.5e-3 | 1.3 to 15.2 | Summicron fails |
| 1e20 | - | - | all three fail to aim |
| infinite | - | - | all three fail in first order |

The off-axis columns from `1e13` on are not a change in the lens; they are the aiming and
reference-sphere construction losing precision, because a field angle at object distance
`D` puts the object point `D*tan(theta)` off axis, `3.6e19` mm at `1e20`. No solver
tolerance recovers that in double precision. The axial field survives to about `1e16` mm
because its object point stays on the axis.

So the usable ceiling here is `1e11` mm for all fields, which buys one decade, and about
`1e16` mm if only the axial field is wanted. Adopting `1e20` would mean handling an object
at infinity as infinity rather than as a larger number: aiming through the entrance pupil
with the field direction, not from an object point. That is a change to RayOptics' aiming,
not to Feder's equations, which already take the infinity limit.

Note also that the generated upstream values are specific to `1e10` mm. The axial fans
move by `7.8e-5` waves, above the relative `1e-6` they are asserted to, so changing the
stand-in means regenerating them.

The production launch path is unchanged: `FederWaveAberration.startTerm` implements
Eq. (47) as published, and the optimizer's absolute OPDs carry the same `1e-5` wave term.
Because the launches are frozen for a solve, it enters as a fixed pupil-dependent offset
of that size, and the contrast goals see it only through pupil-point differences.

Run `FederUpstreamOpdProbe` with no arguments for all five, or with test class names for a
subset.

### The assertions

`JavaTestWriter` emits a `feder_opd_fans` method alongside `aberration_fans`, asserting the
same OPD literals against `FederOpdComparison.evaluate`. Three of the five lenses carry it, 126
assertions each; the Canon and the Sigma carry a comment naming the surfaces that put them
outside Feder's form. Only the reference wavelength is asserted, because `trace_fan` centres
every wavelength's sphere on the central one's image point, which is not the chief ray's own
intercept at any other wavelength.

The tolerance is the `1e-6` the ray data uses, and for the same reason: Feder is traced from
the same iterated launches, so it cannot agree with upstream more tightly than they do. That
is loose against the measured `1e-9`, but it is not slack. Replacing the finite-object start
term with Eq. (47)'s plane form fails all three lenses at the first assertion, by the
predicted sag: on the Nikkor `2.9030674` against `2.9029893`, a difference of `7.8e-5`.

The test helper takes launches from the supplied fan and receives the reference-band chief ray
and sphere explicitly. `referenceGeometry` recovers that pair even when the fan trace leaves
another wavelength on the field. The comparison requires zero defocus and a meridional field.
The multiband regression puts the reference wavelength first and checks its off-axis
fan against RayOptics within `1e-8` waves after the last band has been traced.

Regenerating is `generate_upstream_test.sh` with
`--only-d-line --dont-use-glass-types --vig-type set-vig`. Note that the Sigma 14-24 is
**not** regenerable without an upstream sync: its fan and ray values moved under upstream's
issue #225 changes, and it carries hand-widened tolerances that a regeneration would
discard. It was left alone, so it will pick up its skip comment whenever those fixtures are
next refreshed deliberately.

### Wide-angle check: Canon RF 14 mm f/1.4, US 2026/0235852 Example 1

The infinity configuration uses the patent's f/1.45 and 104.8° full field.
The upstream fixture uses the d line, prescription index and Abbe values,
and set-vig. It checks 21 OPD samples per orientation at field fractions
0, 0.707 and 1.0, including both fans at the 52.4° half-field.

At the outer field, Java RayOptics and Feder both differ from Python upstream
by up to about 1.7e-6 waves. The fixture uses a scaled tolerance of 2e-6 for
those upstream OPD checks and 5e-6 for outer-field ray y and z intercepts.
The shared-launch comparison with Java RayOptics uses the same reference
sphere. Before correcting the object distance, the maximum absolute OPD
differences were 7.63e-10 waves on axis,
5.60e-7 waves at field fraction 0.707, and 9.91e-7 waves at full field.
The test now uses an absolute tolerance of 1e-8 waves for all six fans.

For the full-field sagittal sample at pupil `-1`, the signed Feder minus
Java RayOptics difference at the nominal object distance of `1e10` mm was
`9.906e-7` waves. The object-side contribution was `9.882e-7` waves,
the internal optical path contribution was `2.35e-9` waves, and the
image-side sphere contribution was `8.1e-11` waves. The object-side
comparison uses Feder's finite launch term plus the path to the first
surface and RayOptics' entrance equally inclined chord correction.

Retracing at object distances of `1e9`, `1e11`, and `1e12` mm gave
object-side differences of approximately `9.88e-6`, `9.88e-8`, and
`9.88e-9` waves. Moving Feder's launch plane from 10 to 30 mm ahead of
the first vertex changed the total difference at `1e10` mm by
`1.3e-10` waves. The sweep localizes the discrepancy to object-side
handling of the finite stand-in for infinity.

For wide-angle fields treated as infinite, RayOptics rotates the finite
object point about the entrance pupil into the incident direction. The
nominal object gap therefore differs from the axial distance to that
rotated point. In a diagnostic run at `1e10` mm, using
`objectGap * chief.dirX() - launchDistance` in Feder's finite launch term
reduced the maximum shared-launch OPD difference from `5.60e-7` to
`2.82e-9` waves at field fraction 0.707 and from `9.91e-7` to
`2.37e-9` waves at full field. Both orientations were included.
The on-axis maximum stayed at `7.63e-10` waves. This projected distance
is an approximation for the large nominal gap used in this fixture.

The comparison now transforms the traced chief-ray object point into the
first surface's frame and measures its axial distance to Feder's launch
plane. This supplies the object distance used by the trace directly,
including the wide-angle shift.

## Fixed-launch optimizer: Noctilux Trial 3

Use the starting prescription in
[US 3,459,468 Example 1](../Examples/jfotoptix/leica-m-noctilux-50mm-f1.2/US003459468_Example01.txt)
and the settings in its `[trial 3]` block. The first and last optical
surfaces start with zero aspheric coefficients. Set up the goals and
variables explicitly in a test under `org.redukti.feder.optim`. A trial
parser or optimizer builder is unnecessary for this test.

| Trial 3 target | Field 0 | 0.2 | 0.4 | 0.6 | 0.8 | 1.0 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Spot RMS, micrometres | 10 | 10 | 20 | 30 | 45 | 50 |
| Sagittal MTF at 10 cycles/mm, % | 81 | 80 | 75 | 75 | 60 | 40 |
| Tangential MTF at 10 cycles/mm, % | 81 | 60 | 55 | 65 | 60 | 40 |
| Sagittal MTF at 20 cycles/mm, % | 52 | 40 | 40 | 40 | 45 | 25 |
| Tangential MTF at 20 cycles/mm, % | 52 | 30 | 25 | 10 | 34 | 20 |

Trial 3 uses unit spot-goal weights, 6-ring by 12-spoke Gaussian spot
sampling, spot aperture checks and edge-gap penalties. Ray-aberration goals
are disabled. The existing builder adds effective focal length and f-number
anchors even though the trial does not list them explicitly.

1. **Capture the baseline.** Load the unoptimized prescription and record the
   existing trial's baseline residuals, wavelengths, weights, pupil settings
   and viable samples without running the solve. Capture each physical ray
   launch and its sample weight once. Enable aperture checks during capture.
   Keep the accepted sample set, launches and image plane fixed during the
   Feder solve. Use the same launches and image plane for baseline
   RayOptics/Feder comparisons.
2. **Start with six spot RMS goals.** At the reference wavelength, build one
   goal per field from the captured samples and the targets above. Convert
   the targets from micrometres to system units. Begin with a small subset
   of the trial variables, for example the curvatures and fourth-order
   coefficients on the first and last optical surfaces. This fits the six
   residuals available to MINPACK. Compare the baseline RMS values against
   RayOptics using the same samples, weights and reference point. Check the
   analytic Jacobian against central differences at the baseline and
   accepted design.
3. **Add direct geometric MTF and the remaining trial residuals.** Use the
   normalized cosine and sine sums in W. J. Smith, *Modern Optical Engineering*,
   3rd ed. (2000), Sec. 11.9, Eqs. (11.35)–(11.36). Apply the sums to projected
   Feder ray intercepts with their Gaussian quadrature weights. Evaluate the
   magnitude at 10 and 20 cycles/mm in both directions, without a histogram,
   FFT or frequency interpolation. Convert the trial's percentage targets to
   fractions. Compare the direct and existing RayOptics estimators on identical
   intercepts and weights, and check the direct values with a denser pupil
   pattern before using the trial's 6-by-12 pattern in a solve. Differentiate
   the sums through the intercepts at fixed weights and check each Jacobian row
   against central differences. The magnitude derivative is singular at zero
   OTF, so handle that case explicitly. For the polychromatic comparison,
   match the existing wavelength weighting and reference-wavelength centroid.
   Implement the focal-length,
   f-number and edge-gap residuals using the existing goal semantics and
   weights. For each eligible affected gap, the edge penalty anchors the
   separation at the smaller of the two bounding semi-diameters to its
   positive starting value.
4. **Expand to the full trial variables.** Use all eligible curvatures and
   the conic and four polynomial terms on each of the two aspheres.
   Keep centre thicknesses and back focus fixed. Confirm the surface
   mapping from prescription indices 0 and 10 to Feder surfaces 1 and 11.
   Coefficient slots 1 through 4 map to `A(2)` through `A(5)`. The
   old coefficient scale multiplies the physical value, so the Feder
   change per solver unit is its reciprocal. Use curvature coordinates
   with appropriate scales and account for the reciprocal radius mapping
   when comparing steps or Jacobians against the existing optimizer.
5. **Round-trip and re-evaluate.** Write the accepted geometry to a copy
   of the prescription and rebuild both models to check the round-trip.
   Compare the starting and accepted designs first on the frozen launches,
   then with fresh RayOptics aiming, vignetting and aperture checks.
   Report spot RMS, sagittal and tangential MTF, focal length, f-number,
   edge gaps and transmitted sample counts. Report the fit to the trial
   targets separately from absolute improvement, since a target residual
   can increase when a quantity moves past its target.

### Step 1 results: starting prescription and fixed launches

`FederNoctiluxBaselineTest` uses the committed prescription in its infinity
configuration, with SetPupil, zero added defocus, and physical aperture checks.
It evaluates the existing spot and geometric MTF analyses, then captures
each transmitted sample's launch and replays it in Feder at the same
wavelength. This step evaluates the starting design without running a solve.

The wavelengths are 587.5618, 486.1327 and 656.2725 nm, with equal weights.
SetPupil gives a working f-number of 1.23438 and the paraxial EFL is
52.89876 mm. The edge-gap anchors have zero residual at the starting geometry.

| Field | Passing samples by wavelength, out of 72 | RMS, µm | RMS minus target, µm | MTF residuals at 10 sag / tan | MTF residuals at 20 sag / tan |
| --- | --- | ---: | ---: | --- | --- |
| 0.0 | 72 / 72 / 72 | 269.36 | +259.36 | -0.75561 / -0.75561 | -0.41761 / -0.41761 |
| 0.2 | 72 / 72 / 72 | 274.73 | +264.73 | -0.77365 / -0.51093 | -0.24037 / -0.16287 |
| 0.4 | 72 / 72 / 72 | 278.27 | +258.27 | -0.59668 / -0.43666 | -0.22630 / -0.22778 |
| 0.6 | 72 / 72 / 72 | 296.83 | +266.83 | -0.53839 / -0.39848 | -0.34152 / +0.02240 |
| 0.8 | 68 / 68 / 68 | 370.40 | +325.40 | -0.42425 / -0.51634 | -0.19390 / -0.20168 |
| 1.0 | 66 / 63 / 66 | 368.67 | +318.67 | -0.26728 / -0.33096 | -0.18224 / -0.06537 |

The table uses the existing polychromatic spot and MTF values. Maximum
transverse intercept disagreement was 2.65e-13 mm across the 1,263 passing
rays. The starting RMS is well above all six targets, and the aperture
checks remove samples at fields 0.8 and 1.0. Use those captured subsets
when comparing fixed-launch runs. Step 2 starts with the 587.5618 nm
launches and compares monochromatic RMS on those same rays.

### Step 2 results: monochromatic spot RMS solve

The test uses 422 fixed launches at 587.5618 nm and six unit-weight RMS
targets. It varies curvature and `A(2)` on Feder surfaces 1 and 11,
with scales of `1e-3 mm^-1` and `1e-6 mm^-3` per solver coordinate.
The image plane stays fixed. Starting RMS agrees with RayOptics within
`1e-10 mm` on the same weighted samples and centroid convention.

| Field | Target, µm | Starting RMS, µm | Accepted RMS, µm |
| --- | ---: | ---: | ---: |
| 0.0 | 10 | 270.17 | 19.84 |
| 0.2 | 10 | 275.45 | 18.86 |
| 0.4 | 20 | 278.61 | 30.60 |
| 0.6 | 30 | 296.54 | 30.10 |
| 0.8 | 45 | 369.28 | 54.18 |
| 1.0 | 50 | 369.78 | 89.44 |

MINPACK returned status 1. The sum of squared residuals fell from
`0.483487` to `0.00192725 mm²`. With central differences at a step of
`1e-6` in solver coordinates, the maximum absolute error across the
24 Jacobian entries was `2.81e-9` at the start and `7.10e-9` at the
accepted point, in mm per solver coordinate. A step of `1e-5` exceeded
the test tolerance at the accepted point.

The accepted RMS is lower at all six fields and remains above the targets.
These figures describe the fixed-launch, spot-only solve. Fresh aiming,
aperture transmission and the full trial merit are checked in later steps.

### Step 3 results: direct geometric MTF

`FederGoal.GeometricMtf` evaluates Smith's normalized cosine and sine sums
on the weighted intercepts. Its Jacobian differentiates through the projected
intercepts. It uses zero sensitivity when the OTF magnitude is within eight
ulps of zero on the unit scale. The goal uses Feder Z for sagittal and Y for
tangential in this test.

At 587.5618 nm, all 24 values agreed within `1e-10` with direct sums on
the same RayOptics samples. On the 6-by-12 pattern the existing histogram
and FFT estimator differed from the direct sum by up to 0.04690 MTF
(4.69 percentage points). The maximum absolute error across 96 Jacobian
entries was `1.75e-6` per solver coordinate against central differences
with a step of `1e-7`.

| Starting design sample | 6 by 12 | 24 by 48 | 36 by 72 |
| --- | ---: | ---: | ---: |
| Field 0, sagittal at 20 cycles/mm | 0.24819 | 0.00306 | 0.05302 |
| Field 0.6, tangential at 10 cycles/mm | 0.36792 | 0.01991 | 0.01569 |
| Field 0.4, tangential at 20 cycles/mm | 0.03335 | 0.07832 | 0.01292 |

Physical aperture checks were enabled for all three patterns. The
6-by-12 spot pattern is too coarse for the starting design's MTF goals.
Even the two denser patterns differ by up to 0.06541 MTF. Establish pupil
sampling convergence for the MTF evaluation before using these goals in
a solve. This commit-sized step covers the monochromatic MTF goal and its
validation. The first-order anchors, edge-gap residuals and
polychromatic goals remain separate work.

### Step 3 follow-up: MTF pupil sampling convergence

The dense sweep uses direct sums on RayOptics intercepts at 587.5618 nm.
It keeps the trial's field setup, vignetting and physical aperture checks.
The maximum change is taken over the six fields, two frequencies and two
orientations.

| Gaussian rings by spokes | Nominal rays per field | Max absolute MTF change from preceding pattern |
| --- | ---: | ---: |
| 24 by 48 | 1,152 | |
| 36 by 72 | 2,592 | 0.06540708 |
| 48 by 96 | 4,608 | 0.04681298 |
| 64 by 128 | 8,192 | 0.01895016 |
| 96 by 192 | 18,432 | 0.00147624 |
| 128 by 256 | 32,768 | 0.00022176 |
| 192 by 384 | 73,728 | 0.00018433 |
| 256 by 512 | 131,072 | 0.00011834 |

The 96-by-192 pattern is within 0.000525 MTF of the finest tested pattern
across all 24 targets, using the sum of the three subsequent changes as
an upper bound. This is 0.053 percentage points. It is a candidate for the
starting design, with convergence still to be checked on the accepted
design. The outer fields continue to show small changes on refinement.
The spot goals can keep their own 6-by-12 sample set. The dense assessment
does not establish the runtime or memory cost of an MTF solve.

Reproduce the sweep by running the `main` method of
`org.redukti.feder.optim.FederNoctiluxBaselineTest` after compiling the
tests. The dense sweep runs separately from the routine test suite.

### MTF sampling on the accepted spot-only design

Repeat the sweep on the four-variable design from step 2. At each density,
capture launches and aperture-passing weights from the original RayOptics
prescription and replay them through the accepted Feder system. This
measures the same fixed-launch objective as the solve. All captured rays
traced successfully. The aperture mask and ray aiming remain those of
the original prescription.

| Gaussian rings by spokes | Max absolute MTF change from preceding pattern |
| --- | ---: |
| 6 by 12 | |
| 12 by 24 | 0.21225854 |
| 24 by 48 | 0.02652733 |
| 36 by 72 | 0.00214152 |
| 48 by 96 | 0.00088873 |
| 64 by 128 | 0.00089736 |
| 96 by 192 | 0.00052476 |
| 128 by 256 | 0.00031371 |
| 192 by 384 | 0.00012537 |
| 256 by 512 | 0.00014534 |

The largest changes still occur at the outer fields. The 96-by-192
pattern is within 0.000585 MTF of the finest tested pattern on the
accepted design, using the sum of the subsequent changes as an upper
bound. It remains a candidate for an MTF solve from the original design.
The tighter spot also makes 36 by 72 a candidate for an exploratory
warm-start solve, with up to 0.002896 MTF difference from the finest
pattern by the same bound. Check any MTF-optimized design on a denser
pattern before assessing its merit.

Run the same dense-sweep entry point with the argument `accepted` and
the test runtime classpath to reproduce these figures.

### Step 3 follow-up: monochromatic MTF solve

The `mtf-solve` mode starts from the accepted step 2 spot design and
varies the same four surface parameters. It fits the 24 trial 3 MTF
targets at unit weight, using 14,894 passing rays from the 36-by-72
pattern at 587.5618 nm. Aperture checks are applied to the original
RayOptics prescription when capturing launches. Each evaluation
uses those launches and weights.

| Evaluation pattern | Starting sum of squares | Accepted sum of squares |
| --- | ---: | ---: |
| 36 by 72 | 0.979971 | 0.633270 |
| 96 by 192 | 0.980073 | 0.632984 |
| 128 by 256 | | 0.632790 |

MINPACK returned status 1 in 2.3 seconds in one run. The accepted
Jacobian differed from central differences by at most `7.45e-7`
per solver coordinate, with step `1e-7`. At the accepted design,
the largest difference from 128 by 256 was 0.001455 MTF on the solve
grid and 0.000417 on 96 by 192.

| Field | Sagittal 10 | Tangential 10 | Sagittal 20 | Tangential 20 |
| --- | ---: | ---: | ---: | ---: |
| 0.0 | 0.80482 | 0.80482 | 0.48778 | 0.48778 |
| 0.2 | 0.77755 | 0.72011 | 0.51738 | 0.34889 |
| 0.4 | 0.64460 | 0.60296 | 0.21182 | 0.30028 |
| 0.6 | 0.50735 | 0.47364 | 0.04041 | 0.31493 |
| 0.8 | 0.44653 | 0.46699 | 0.02755 | 0.26999 |
| 1.0 | 0.44429 | 0.19267 | 0.28069 | 0.09171 |

The table uses the 128-by-256 replay. The reduced target error survives
the denser sampling check, though several targets remain far away.
This is an MTF-only solve after the spot warm start. Spot RMS,
first-order anchors and edge gaps are outside its merit. The replay
retains the original aiming and aperture mask.

### Step 3 follow-up: edge-gap residuals

`FederGoal.EdgeGap.anchored` captures the positive initial gap at a fixed
radial height. It evaluates `g = t + sag_next - sag_this` and uses the
existing optimizer's fractional residual, `sqrt(w) * (g/g_initial - 1)`.
The Jacobian differentiates sag at fixed height on both surfaces and
adds the derivative of the axial separation. An undefined sag rejects
the trial through the Feder optimizer's existing penalty path.

The four-variable Noctilux setup affects two internal gaps. The anchor
heights use the smaller of the adjacent prescription semi-diameters.

| Gap after Feder surface | Height, mm | Starting gap, mm | Effective weight for unit input weight |
| --- | ---: | ---: | ---: |
| 1 | 26.600 | 2.01733288 | 0.24572247 |
| 10 | 16.170 | 1.52059480 | 0.43248694 |

The initial gaps agree with the RayOptics profile geometry within
`1e-12 mm`. Both residuals are zero initially. Central differences at
a perturbed point check a combined edge-gap and MTF Jacobian, including
curvature, conic, asphere and separation columns. The maximum absolute
error across that matrix was `1.72e-6` per solver coordinate.
The edge residual is a soft anchor.

### Step 3 follow-up: first-order anchors

`FederGoal.EffectiveFocalLength` and `FederGoal.FNumber` use the
reference-wavelength prescription and the same weighted target-error
residual as the old paraxial goals. The first-order trace starts with a
unit-height parallel ray. At each surface it translates by
`y += t*q/n` and refracts by `q -= (n_after - n_before)*c*y`, where
`q = n*u` is the reduced slope. EFL is `-n_img/q_final`. For an
object at infinity, f-number is `-|y_stop|/(2*h_stop*q_final)`,
where `h_stop` is the fixed height of the axial marginal ray at the
stop. The Jacobian differentiates both updates and the resulting ratios.
Conic, higher-order aspheric coefficients and the final image spacing
have zero first-order sensitivity.

For Trial 3, `h_stop` comes from the starting RayOptics axial paraxial
ray. The corresponding entrance pupil may change when the design
changes. The traced image-quality rays keep their original launches.
This gives the f-number residual a geometry derivative, whereas the old
optimizer's frozen SetPupil mode holds its working f-number constant.
The Noctilux baseline agrees with RayOptics within `1e-10 mm` for EFL
and `6e-9` for f-number. The RayOptics model uses a large finite object
distance as a proxy for infinity.

The test evaluates the first-order anchors together with edge gaps and
MTF. Trial 3 starts at `52.898758662 mm` and `f/1.234379939`, with
targets of `50 mm` and `f/1.2`. The stop is surface 6 and the
captured marginal height is `12.580155047 mm`. At a perturbed trial,
the maximum absolute Jacobian error against central differences was
`1.06e-6` per solver coordinate across all rows. All 32 Feder tests
passed.

### Step 3 follow-up: polychromatic image-quality goals

The optimizer traces one fixed launch block per wavelength with common
trial geometry and the wavelength's own refractive indices. Goal ray indices
run consecutively through the blocks. The first block supplies the
paraxial anchors and the system returned by the solver. Multi-wavelength
index variables would require a dispersion model.

For spot RMS, use the reference-wavelength subset to compute the centroid
at each trial, then accumulate the squared distances of all transmitted
samples with their original pupil weights. The Jacobian includes the
motion of the reference centroid. For geometric MTF, normalize the pupil
weights within each wavelength and use equal spectral weights, matching
the current RayOptics histogram calculation. Sum the complex OTFs about a
common origin and take the magnitude after summation. This preserves lateral
colour in both metrics.

The Trial 3 test uses all 1,263 transmitted launches across three wavelengths
and six fields. The largest starting RMS difference from RayOptics was
`3.17e-15 mm`. Direct MTF agreed with a separate complex sum on RayOptics
intercepts within `3.36e-13`. The largest difference from the histogram/FFT
MTF was `0.0451` in MTF fraction. Across the 30 RMS and MTF rows, the
largest absolute Jacobian errors against central differences were
`9.31e-7` at the start and `1.28e-6` at a perturbed point.

On the RayOptics intercepts, the maximum direct polychromatic MTF change
was `0.2228` from 6×12 to 24×48 and `0.0492` from 24×48 to 36×72.
The 6×12 pattern remains useful for checking values and derivatives on
identical rays. Assess the full solve on a denser pattern and check its
sensitivity to sample density.

### Step 4: full Trial 3 solve

The `trial3-solve` mode in `FederNoctiluxBaselineTest` runs the combined
least-squares solve outside the routine test suite. It starts from the
committed prescription and varies 20 parameters. Ten are curvatures
(Feder surfaces 1–5 and 7–11), with a step scale of `1e-3 mm^-1` per solver
coordinate. The remaining ten are the conic and `A(2)` through `A(5)`
on Feder surfaces 1 and 11. The conic scale is 1 and the coefficient
scales are `1e-6`, `1e-9`, `1e-11` and `1e-14`, the reciprocals of
the Trial 3 prescription scales. All axial separations are fixed.

The merit uses the six polychromatic spot RMS targets, 24 polychromatic
MTF targets, both paraxial anchors and the positive starting edge gaps.
RMS is computed in millimetres and has weight `1e6` to reproduce the
old unit-weight residual in micrometres. MTF residuals are fractions.
The 6×12 solve starts at the original design with tolerance `1e-5`.
Two independent refinements at 24×48 and 36×72 start at 98% of the
coarse solution's displacement, both with tolerance `1e-3`. A 24×48
restart at the full coarse displacement returned status 2 without a
step. Each solve keeps its own captured launches
and aperture mask. A 48×96 pattern captured from the original design
evaluates both refined geometries. All coordinates and targets remain
relative to the original prescription.

| Solve pattern | Starting merit on solve grid | Returned merit on solve grid | MINPACK status | Returned merit on 48×96 |
| --- | ---: | ---: | ---: | ---: |
| 6×12 | 482707.07 | 54.86 | 5 | 51.49 |
| 24×48 | 76.89 | 59.72 | 2 | 60.49 |
| 36×72 | 77.14 | 77.14 | 2 | 77.82 |

Merit is the sum of 42 squared residuals. The original design scores
`475863.49` on 48×96. Status 5 indicates the evaluation limit. Status 2
indicates the step tolerance, and the 36×72 run returned its restart
point. The largest MTF difference between the dense outcomes on 48×96
was `0.0898`. The full Jacobian was checked against central differences
with step `1e-6`. The largest absolute difference was `1.05e-4`
in weighted residual units per solver coordinate.

The 36×72 outcome gave 11.36–55.29 µm RMS over the six fields on 48×96,
with EFL `50.8692 mm` and `f/1.20843`. The minimum gaps at the anchor
heights were `-0.1389`, `-0.0978` and `-0.0992 mm` for the 6×12, 24×48
and 36×72 outcomes, respectively. The 36×72 overlap was after surface 8.
The fractional edge residuals are soft penalties and permit overlap.

| Fraction of coarse displacement | Merit on 48×96 | Minimum gap at anchor heights, mm |
| --- | ---: | ---: |
| 0.80 | 5396.96 | 0.2497 |
| 0.85 | 2495.89 | 0.1541 |
| 0.90 | 903.48 | 0.0576 |
| 0.95 | 216.82 | -0.0401 |

The 90% point gives the lowest merit among the tested displacements
with positive gaps at every anchor height. It is a starting point for
a geometry-constrained solve. Clearance across the full radial extent
still needs checking before choosing a prescription for round-trip
validation. All 33 routine Feder tests passed.

### Step 4 follow-up: radial clearance

`FederRadialClearance` checks the gap `t + sag_next - sag_this` from
the axis to the smaller adjacent semi-diameter. It bounds the derivative
of the gap with respect to squared radius on each interval and subdivides
where the bound is inconclusive. A trial is rejected if the gap reaches
the specified floor, a sag is undefined, or the bound remains inconclusive
at the subdivision limit. This check runs before ray tracing. The original
fractional edge residuals stay in the merit.

The `trial3-clearance` mode uses a `0.05 mm` floor for all ten gaps. It
starts from 90% of the coarse displacement and solves on 24×48 fixed
launches. MINPACK returned status 2 at tolerance `1e-4`. The merit
fell from `902.52` to `77.87` on the solve grid and from `903.48` to
`78.39` on the 48×96 fixed-launch replay. The original design scores
`475863.49` on the replay grid. The accepted geometry passed the full
radial checks and its smallest gap measured at an anchor height was
`0.05002 mm`.

The largest accepted Jacobian difference from central differences was
`3.26e-5` in weighted residual units per solver coordinate. All 34
Feder tests passed, including a gap with positive endpoint clearance
and an overlap at an interior radius. Use the guarded result for the
prescription round-trip and fresh RayOptics evaluation in step 5.

### Step 5: prescription round-trip and fresh RayOptics trace

Run `FederNoctiluxBaselineTest trial3-round-trip <output>` from the
repository root with the test classpath. It repeats the guarded solve,
writes the [Feder prescription](../Examples/jfotoptix/leica-m-noctilux-50mm-f1.2/US003459468_Example01-feder-trial3.txt)
to a new file, and reloads it through the OpticalBench importer. The
rebuilt Feder geometry and refractive indices agree across all three
wavelengths, and the 42 frozen-launch residuals agree within `1e-8`.
The minimum edge gap is `0.05002 mm` after surface 8, at a radius of
`18.46 mm`.

The fresh evaluation rebuilds each model with SetPupil vignetting and
chief-ray aiming, then traces a 48x96 Gaussian grid per field and wavelength
with aperture checks enabled. All three prescriptions use the same
equal-weight d/F/C bands for this comparison. The historical baseline
is the [accepted Trial 3 prescription](../Examples/jfotoptix/leica-m-noctilux-50mm-f1.2/US003459468_Example01-trial3.txt).
The target SSE below contains only the six RMS residuals in micrometres
and the 24 geometric MTF residuals as fractions.

| Evaluation | Spot/MTF target SSE | RMS range, µm | EFL, mm | f-number | Minimum edge gap, mm |
| --- | ---: | ---: | ---: | ---: | ---: |
| Frozen patent | 475855.08 | 268.08–367.27 | 52.89876 | 1.23438 | 1.52059 |
| Frozen Feder round-trip | 76.30 | 8.73–56.69 | 51.00021 | 1.20849 | 0.05002 |
| Fresh patent | 475855.08 | 268.08–367.27 | 52.89876 | 1.23438 | 1.52059 |
| Fresh historical Trial 3 | 2450.22 | 21.76–94.29 | 52.83076 | 1.23880 | 1.60190 |
| Fresh Feder round-trip | 184.74 | 7.25–60.86 | 51.00021 | 1.23729 | 0.05002 |

| Field | Historical RMS, µm | Feder RMS, µm | Historical MTF | Feder MTF | Historical transmitted | Feder transmitted |
| --- | ---: | ---: | --- | --- | --- | --- |
| 0.0 | 23.19 | 7.25 | .634/.634/.378/.378 | .951/.951/.831/.831 | 4608/4608/4416 | 4608/4608/4416 |
| 0.2 | 21.76 | 12.03 | .627/.698/.396/.402 | .880/.862/.645/.590 | 4514/4602/4450 | 4516/4598/4458 |
| 0.4 | 30.82 | 21.43 | .575/.529/.310/.231 | .552/.716/.013/.383 | 4474/4543/4429 | 4474/4541/4436 |
| 0.6 | 32.43 | 30.78 | .490/.462/.148/.254 | .075/.632/.182/.123 | 4576/4590/4556 | 4538/4554/4520 |
| 0.8 | 52.24 | 37.89 | .439/.437/.082/.249 | .144/.411/.026/.015 | 4252/4214/4256 | 4390/4352/4394 |
| 1.0 | 94.29 | 60.86 | .370/.116/.245/.049 | .393/.222/.166/.121 | 4064/3917/4128 | 4146/4020/4194 |

MTF columns are sagittal and tangential at 10 cycles/mm, then sagittal
and tangential at 20 cycles/mm. Counts are in d/F/C order, out of 4608
samples per band. The probe prints all per-gap and per-field values.

The fresh Feder result reduces RMS at all six fields relative to the historical
Trial 3 result. Sagittal MTF at field 0.6 drops from 0.490 to 0.075 at
10 cycles/mm. Fresh aiming and pupil setup increase the Feder target SSE
from 76.30 to 184.74. The fixed stop-height f-number anchor used in the
solve reports f/1.20849, while the rebuilt RayOptics model reports f/1.23729.

### Noctilux Trial 3 with MTF as the only optical goal

Run `FederNoctiluxBaselineTest trial3-mtf-only <output>` with the test
classpath. Both guarded solves use the same 90% restart from the
original 6x12 RMS-plus-MTF warm-up. The 24x48 rerun removes the six
spot RMS rows and retains the 24 MTF rows, paraxial anchors, fractional
edge penalties and 0.05 mm radial clearance floor. RMS is measured
during evaluation. The guarded solve returned MINPACK status 2 and
reduced its total SSE from 3.65923 to 0.48669.

| Design | Frozen 48x96 MTF SSE | Fresh 48x96 MTF SSE | Fresh spot RMS range, µm |
| --- | ---: | ---: | ---: |
| Patent start | 5.60468 | 5.60468 | 268.08–367.27 |
| Historical Trial 3 | | 0.68211 | 21.76–94.29 |
| Feder RMS and MTF | 1.63280 | 1.76533 | 7.25–60.86 |
| Feder MTF only | 0.37901 | 0.35130 | 15.67–83.39 |

The [MTF-only prescription](../Examples/jfotoptix/leica-m-noctilux-50mm-f1.2/US003459468_Example01-feder-trial3-mtf-only.txt)
reproduced the frozen residuals after reloading. The fresh model
measured 50.12506 mm EFL and f/1.21264. The smallest edge gap was
1.51663 mm after surface 8. Fresh sagittal MTF at field 0.6 and
10 cycles/mm rose from 0.07475 to 0.64734 against a target of 0.75.
Fresh RMS increased at all six fields relative to the combined solve.

## Noct Nikkor 58 mm f/1.2, version 5 Trial 6

`FederNoctNikkorTrialTest` calls `OptimizationBuilder.buildFeder()` on the
parsed Trial 6 definition. The backend builds the analytic setup directly
from the resolved trial. It uses all 66 geometric MTF targets at 10, 20 and
40 cycles/mm, the fractional curvature, thickness and edge penalties,
and the builder's EFL and f-number anchors. The MTF sum combines the
five traced wavelengths equally, as the optimizer's geometric FFT goal
does. Feder uses direct Fourier sums on fixed Gaussian launches. The
f-number anchor holds the starting stop-ray height fixed.

| Evaluation | Starting MTF SSE | Solved MTF SSE |
| --- | ---: | ---: |
| Frozen 12x24 solve grid | 4.15657 | 0.13710 |
| Frozen 20x40 replay | 4.21058 | 0.14626 |
| Fresh RayOptics 32x64, direct | 4.23861 | 0.16305 |
| Fresh RayOptics trial sampling, histogram/FFT | 4.08666 | 0.16638 |

MINPACK returned status 1. Total weighted SSE on 12x24 fell from
4.15661 to 0.18436. An independent 8x16 solve reached 0.19233 on the
fresh 32x64 direct metric. The 12x24 result keeps the fresh f-number
at f/1.20000 and moves EFL from 58.00660 to 58.02717 mm. The minimum
anchored edge gap is 1.22907 mm. The gap after prescription surface 12
starts and stays at zero on axis. This trial uses soft edge penalties.

Run `FederNoctNikkorTrialTest <output>` with the test classpath from the
repository root to repeat the solve. The
[Feder result](../Examples/jfotoptix/nikkor-58mm-f1.2/version5/Noct-Nikkor-58mmf1.2-feder-trial6.txt)
was reloaded for the fresh evaluations. The routine test checks every
Jacobian column against central differences on a 4x8 grid.

## Refreshing launches during geometric MTF optimization

Run `org.redukti.feder.optim.FederRefreshProbe nikkor` or
`org.redukti.feder.optim.FederRefreshProbe noctilux` from the repository root
with the test classpath. Each refresh permits 16 residual evaluations
in a fixed-launch solve, then tries the displacement on a newly aimed
and vignetted bundle. If fresh total SSE fails to improve, the probe
halves the displacement up to six times. It keeps the original geometry
penalties and paraxial anchors. Both final designs are scored after a
fresh 32x64 trace. Timings exclude the starting setup and final report.

The Noct Nikkor starts from the version 5 prescription and solves on
12x24 rays. The Noctilux uses the same backed-off warm start as the
earlier guarded Trial 3 comparison, with 24x48 rays and a 0.05 mm radial
clearance floor. The Noctilux one-shot solve holds the original
prescription's launches fixed, as in the earlier run.

| Lens and method | Fresh MTF SSE | Fresh total SSE | EFL, mm | f-number | Minimum anchored edge, mm | Solve time, s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Noct Nikkor one-shot | 0.16305 | 0.21032 | 58.02717 | 1.20000 | 1.22907 | 10.45 |
| Noct Nikkor refreshed | 0.25204 | 0.35069 | 58.02050 | 1.20000 | 1.22303 | 24.76 |
| Noctilux one-shot | 0.35053 | 0.46225 | 50.12506 | 1.21264 | 1.51663 | 3.37 |
| Noctilux refreshed | 0.27330 | 0.34714 | 50.05404 | 1.20457 | 1.50363 | 24.65 |

The Noct Nikkor accepted seven updates and stopped when backtracking
could find no further improvement on its solve grid. The Noctilux
accepted all twelve updates and reached the probe's iteration limit.
The earlier Noctilux warm-up is excluded from both reported times.

Note: the code changes for this were discarded (including the probe), so this feature is not 
available.

## Cosina Voigtlander APO-Lanthar 28 mm f/2, Trial 1 contrast

`org.redukti.feder.optim.FederContrastTrialProbe <prescription>`
checks the calibrated 6x12 contrast samples at fields 0, 0.3, 0.7 and
1.0 in d/F/C. Pass `frozen` as the second argument to use
`vignetting set-vig frozen` with the original committed prescription.
The table records that run. The committed SetPupil run gave comparable
errors.

| Frequency, cycles/mm | Valid pairs | OPD error with per-band chief centre, waves | OPD error with shared image centre, waves | Derivative error, waves per solver coordinate |
| --- | ---: | ---: | ---: | ---: |
| 10 | 1728 | 0.182108 | 8.76e-7 | 2.98e-6 |
| 30 | 1728 | 0.543302 | 2.55e-6 | 3.72e-6 |
| 50 | 1728 | 0.899390 | 4.12e-6 | 3.10e-6 |

Errors are maximum absolute differences. RayOptics centres each
wavelength's reference sphere on the d-line image point. The original
Feder finite-sphere helper centres it on each wavelength's own chief
intercept. Using the RayOptics centre and each band's sphere radius
recovers the paired OPD values.

The probe checks one curvature, separation, conic constant and quartic
asphere coefficient against central differences. The pupil launches,
sphere centre, and sphere radius stay fixed. The derivative of the
chief-ray optical path cancels between the two rays of a pair.
The Feder backend assembles the weighted contrast residuals using the
trial's wavelength, orientation, field and quadrature weights. It
captures the calibrated shear, launch and sphere for each sample once.
With the frozen-vignetting Trial 1 setup, 58 variables and 5,184 pairs
gave MINPACK status 1. The contrast-only SSE was 8741.85643 before and
0.23795 after the fixed-launch solve. Recalibrating and retracing with
RayOptics gave 8741.85582 before and 0.21453 after. The solve took
15.5 seconds, excluding setup and the RayOptics recheck. Trial geometry
and paraxial penalties were active in the solve.

Pass `solve` to the probe for this comparison. LensTool2 can run the
trial with `--optimize 1 --optimize-backend feder`.

With the finite-object launch terms enabled in the optimizer, the starting
contrast SSE was 8741.85582498 in Feder and 8741.85582496 in RayOptics.
The fixed-launch solve reached 0.23794858 with MINPACK status 1.

## Leica 75 mm f/2 Mandler, Trial 1 contrast balance

LensTool2 ran both backends on Trial 1 of the committed starting
prescription. Two further runs used Feder with all orientation and
field weights set to 1, or with the tuned weights and balance removed.
The uniform run retained the configured balance weight of 4. All four
runs returned status 1.

| Solve settings | 40 cycles/mm at field 0.7 (sag/tan) | 40 cycles/mm at field 0.8 (sag/tan) | Retraced Trial 1 total SSE | End-to-end time, s |
| --- | --- | --- | ---: | ---: |
| RayOptics, tuned | 0.530 / 0.389 | 0.538 / 0.370 | 8.64747 | 128 |
| Feder, tuned | 0.609 / 0.608 | 0.623 / 0.524 | 8.28975 | 17 |
| Feder, uniform | 0.378 / 0.773 | 0.406 / 0.795 | 12.70741 | 13 |
| Feder, tuned without balance | 0.459 / 0.675 | 0.456 / 0.556 | 8.70367 | 16 |

MTF is from the ordinary LensTool2 geometric report (equal-weight d/F/C).
The retraced SSE uses the original tuned Trial 1 merit, including its
balance and geometry anchors, for every design. The starting SSE was
804.16334. Timings include reporting and come from one run of each setup.

The broad 0.7–0.8 sagittal dip persists with uniform weights and balance.
On this lens the tuned weights and balance together raise sagittal MTF
in that region. At field 1.0, excluded from the balance goal, the tuned
Feder solution still gives 0.605 sagittal and 0.257 tangential at
40 cycles/mm.

### Contrast centering

Both Feder probe runs used the trial's tuned weights and contrast balance.
The centered run enabled `goal contrast centering yes`. The table reports
the sum of squares of the contrast-pair rows.

| Centering | Feder initial | RayOptics initial | Feder final | RayOptics reevaluation of Feder result |
| --- | ---: | ---: | ---: | ---: |
| Off | 113.602368 | 113.601813 | 5.176989 | 6.033666 |
| On | 111.003581 | 111.003067 | 5.036970 | 5.510003 |

The initial relative difference between backends was below 5 parts per
million in both runs.
