# Analytical derivatives

Whether the optimizer's Jacobian can be computed in closed form instead of by finite
differences: for which variables, for which goals, and at what cost.

The approach is a self-contained implementation of Feder's three papers — trace,
characteristic function, derivatives — as new Beam42 code, rather than derivatives grafted
onto the existing ray trace. This is a feasibility and scope document. Nothing is
implemented yet beyond the one measurement recorded below.

## Why

Two reasons, in order of weight.

**Cost.** `buildJacobian` ([LMDerMeritFunction.java](../rayoptics/src/main/java/org/redukti/optim/LMDerMeritFunction.java))
evaluates `2n + 2` complete analyses per iteration: one base point, a forward and a
backward probe per variable, and one restoring evaluation. On a 30-variable run that is 62
of the 63 traces the solver spends per iteration. The Jacobian is not part of the
per-iteration cost, it is the per-iteration cost.

**Exactness.** The central difference carries truncation error, and the tolerant Jacobian
degrades a column to a one-sided difference, `O(h)`, whenever a probe ray fails.
[REVIEW.md](REVIEW.md) records a sweep in which `GeoMTF` jitters by ±0.008 against a true
change of ~0.0015 over a third of a Jacobian step, so its central-difference derivative is
close to random.

## The published chain

Everything implemented here is to correspond to a numbered equation in one of these papers,
named in the code at the point of use. They form a dependency chain, and each supplies what
the next differentiates.

| Paper | Supplies |
| --- | --- |
| D. P. Feder, "Optical calculations with automatic computing machinery," J. Opt. Soc. Am. **41**, 630 (1951). [doi:10.1364/JOSA.41.000630](https://doi.org/10.1364/JOSA.41.000630) | The ray trace: transfer, refraction, the aspheric intersection iteration, and check formulas carried through the calculation. Also the paraxial equations and third-order coefficients. No derivatives. |
| D. P. Feder, "Calculation of an optical merit function and its derivatives with respect to the system parameters," J. Opt. Soc. Am. **47**, 913 (1957). [doi:10.1364/JOSA.47.000913](https://doi.org/10.1364/JOSA.47.000913) | The characteristic function `H` and how to compute it; its derivatives with respect to curvature, separation and index; the refocusing term; performance numbers for chromatic aberration, distortion and the boundary conditions; and a merit function combining them. Exact for meridian rays, approximate for skew. |
| D. P. Feder, "Differentiation of ray-tracing equations with respect to construction parameters of rotationally symmetric optics," J. Opt. Soc. Am. **58**, 1494 (1968). [doi:10.1364/JOSA.58.001494](https://doi.org/10.1364/JOSA.58.001494) | The same derivatives without the skew-ray approximation, extended to conics and general surfaces of revolution. Supersedes the 1957 derivative equations; the 1957 definitions stand. |

## Why implement Feder's trace

The 1968 derivative recursion is written in Feder's own intermediate quantities and his
conic-plus-deformation surface form. Applied to another trace it has to be re-derived
against that trace's refraction and transfer equations, and then kept in step with them.
Implementing his trace removes that problem entirely: his derivative equations then apply
verbatim, and the pairing of trace and derivative is the one the papers verify.

It also removes the licensing and provenance problem. `RayTrace` and `EvenPolynomial` carry
upstream headers; a parallel Feder implementation is new Beam42 code that touches no ported
file.

The precedent exists in this repository's history: the archived `jfotoptix` module
implemented Feder's aspheric intersection — trace to the osculating sphere, then iterate
onto the asphere through tangent planes — with the equations referenced in the comments.

## What the papers define

### The trace (1951)

Transfer and refraction in a form where no quantity becomes indeterminate or infinite,
curvatures rather than radii, and the nonspherical surface handled by iteration. Check
formulas are built into the calculation, which is free self-validation: the implementation
can assert them rather than only comparing against our existing trace.

### The characteristic function (1957)

`H` is the optical path difference between the principal ray and an arbitrary ray, measured
on a sphere of **infinite** radius centred where the principal ray meets the focal plane. In
computational form, Eq. (8),

```
H = Sigma_p - Sigma + N'*[(y' - y_p')*Y' + z'*Z']
```

with `Sigma` the optical path along the ray, `Sigma_p` the same along the principal ray,
primes denoting the focal plane, and `(Y', Z')` the transverse direction cosines.

Two properties matter for us. By Hamilton's theorem, Eq. (7), `dH/dy' = N'(y' - y_p')` and
`dH/dz' = N'z'` — the derivatives of `H` are the lateral ray aberrations, so the wave and
geometric pictures come out of one computation. And the focal plane is fixed by a stated
rule: the **Par ray** is the axial ray entering the pupil at one-half the full aperture, the
Par focal plane is where it crosses the axis, and `H` is computed with `l' = 0` there. Using
the Par ray consistently avoids tracing paraxial rays at all.

### The derivatives (1957, 1968)

The 1957 paper splits the problem into the propagation of a disturbance through the system
and the local perturbation at the surface that changed, and notes that the term
`N'[(y' - y_p')dY' + z'dZ']`, which arises because the image ray's direction changes, is
usually the smaller one but may not be neglected. Refocusing is handled exactly by
differentiating the defining equation at `l' = 0`, Eqs. (53) and (101):

```
dH_bar = dH + (N'/X_p')*(1 - X'*X_p' - Y'*Y_p')*dl'
```

where `dl'` may be the variation of the Par focal plane, another rule, or an independent
variable adjusted to minimise the merit function. The last option is worth noting: it makes
focus a variable of the solve rather than a derived quantity.

The 1968 paper replaces the derivative equations with exact ones for skew rays and extends
them to conics and general surfaces of revolution. Its two halves differ in cost:

**The local optical-path derivative** (Sections V, VI-C) is free. The contributions of the
ray's own displacement cancel at every intermediate surface by Snell's law, so the path
change from perturbing a parameter is local, evaluated along the unperturbed ray, with no
perturbed trace. With `W01 = N0*X0 - N1*X1` and `X` the direction cosine along the axis, the
paper's per-parameter expressions are all one rule:

```
dPi/dp = W01 * d(sag)/dp      at u = x^2 + y^2 of the intersection
```

**The ray perturbation recursion** (Sections II–IV, VI-A/B) is the work. A recursion
propagated surface by surface, exactly as a ray is traced, yielding `dy'/dp`, `dz'/dp`,
`dY'/dp`, `dZ'/dp`. Everything that is not a pure path derivative depends on it.

### The merit function (1957)

Performance numbers, all zero for a perfect system: `H` over a set of rays for the
monochromatic performance; Conrady's D−d method on meridian rays for chromatic aberration;
distortion; and boundary conditions — vertex and edge thickness above a minimum, no negative
air separations, glasses restricted to the catalog, focal length within range.

One result is directly relevant to weighting. Expanding `H = a0*s0^2 + a1*s0^3 + ...` in the
aperture variable, Feder argues that weighting by `H/s0^n` admits only `n = 2`: for `n > 2`
the weighted value diverges as the ray approaches the principal ray, and for `n < 2` it goes
to zero. Whether that argument bears on our contrast and MTF weighting is a separate
question, but it is a published justification for an aperture weighting and we currently
have none.

## Where Feder and Beam42 differ

These are not defects on either side; they are places where the two will not agree
numerically, and each needs a decision before validation can mean anything.

| | Feder | Beam42 |
| --- | --- | --- |
| Reference sphere | Infinite radius, centred on the principal ray's focal-plane intersection | Finite radius, by the equally-inclined-chord construction ([OPD.md](OPD.md)) |
| Focal plane | Par ray, at half the full aperture | Paraxial image plane plus an explicit defocus |
| Chromatic | Conrady D−d on meridian rays | Every wavelength traced, weighted ([OPTIMIZER.md](OPTIMIZER.md)) |
| Pupil sampling | Rays chosen by the designer | Gaussian quadrature with vignetting weights ([GAUSSIAN_QUADRATURE.md](GAUSSIAN_QUADRATURE.md)) |
| Image metric | `H` and its performance numbers | Contrast, MTF, spot, ray aberration goals |

The reference-sphere difference is the one to settle first, because it decides whether
Feder's `H` can be compared against our OPD at all, or only through a known correction.

## What Feder does not cover

Rotationally symmetric systems of spherical, conic and even-deformation surfaces, with the
object at a finite distance or at infinity (Appendix I). That matches our prescriptions. Not
covered, and not needed: tilts and decentres, gradient index, diffractive surfaces.

Also not covered, and ours: the aperture and vignetting model, the pupil sampling, glass
catalogs and dispersion beyond an index per wavelength, and the MTF itself. Feder stops at
`H` and the performance numbers. An MTF goal on top of his aberrations is the geometric
real-OTF route of [HESHMATY_MANESH_METHOD.md](HESHMATY_MANESH_METHOD.md), which is a
function of the transverse intercepts and so is served by the same derivatives.

## Verified so far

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

### Parameter mapping

Feder's deformation term is `sum A(j) * u^j` with `u = y^2 + z^2` in his axes, so his `A(j)`
is `coefs[j-1]` of `EvenPolynomial`, his `K` is `ec = cc + 1`, and his `u` is `r^2`. No
change of variables is needed. The sag derivatives used above:

```
d(sag)/d(coefs[i]) = u^(i+1)
d(sag)/d(cv)       = u / (l*(1 + l))                   l = sqrt(1 - ec*cv^2*u)
d(sag)/d(cc)       = cv^3*u^2 / (2*l*(1 + l)^2)
```

the second and third reproducing the paper's `dPi/dc` and `dPi/dK` when multiplied by `W01`.

## Variables

| Variable | Derivative | Status |
| --- | --- | --- |
| `VarRadius` | `d(sag)/dcv`, then the recursion | sag part verified |
| `VarAsphK` | `d(sag)/dcc`, then the recursion | sag part verified |
| `VarAsphCoeff` | `d(sag)/d(coefs[i])`, then the recursion | sag part verified |
| `VarThickness` | `dPi/dt = N*X0`, then the recursion | neither part checked; a separation moves the whole downstream system, so it is a different family from a local surface displacement |

The index `N` is a parameter in Feder's treatment (`dPi/dN = L`) but is not a Beam42
variable, since glasses are chosen from catalogs rather than varied continuously.

## Goals

Ordered by what they require, not by value.

| Goal | What its value is | Needs |
| --- | --- | --- |
| `GoalParax` | A first-order quantity from the paraxial solve | The paraxial trace only. The 1951 paper gives its equations; differentiating a two-ray paraxial trace is elementary and involves no ray tracing. |
| `ConstraintCurvature`, `ConstraintThickness` | Functions of the parameters themselves | Nothing. Closed form already, and Feder's boundary conditions are the same quantities. |
| `ConstraintEdgeThickness` | A difference of two sags | `d(sag)/dp`. |
| `GoalSpotDeviation` | A scale times `sqrt(weight)` times one image-plane intercept | `dy'/dp` for that ray. Linear, so the chain rule is a multiplication. |
| `GoalRayAberration` | One transverse fan intercept | The same. |
| `GoalMTFProxy` | `sin(pi * freq * aberration)` for one fan sample | The same, times `cos(pi*freq*aberration) * pi * freq`. |
| `GoalSpotRMS` | Mean radius over the spot pattern | The same intercepts, summed with the pattern weights. |
| `GoalGeoMTF` | MTF from the spot pattern | The same, through the MTF sum. An aggregate, so one goal depends on every ray of its field. |
| `GoalContrast`, `GoalContrastBalance` | Differences of OPD at sheared pupil points on a finite reference sphere | `dPi/dp` for each of the pair, plus the derivative of the reference itself. Feder's Eq. (101) gives this for `H` on an infinite sphere; the finite-sphere version is ours to derive. |

The geometric goals reduce to one new quantity, the transverse ray derivatives. The OPD
goals need that and a treatment of the reference sphere.

One caveat against the noise argument for the MTF goals. [REVIEW.md](REVIEW.md) finds
`GeoMTF` badly conditioned under central differences. Part of that is a differencing
artefact and would be removed by an analytic derivative of the same formula at a fixed ray
set. Part is not: rays crossing aperture boundaries make the metric genuinely
discontinuous, and no analytic derivative repairs a discontinuity. Vignetting factors can be
frozen for a solve, which removes one source of that movement; whether it removes enough has
not been measured.

## Verification method

Three independent references, which is more than usual and should be used:

1. **Feder's own checks**, built into the 1951 trace equations and asserted in the
   implementation.
2. **The existing trace.** Feder's intercepts for the same ray must agree with `RayTrace`
   to trace tolerance. This validates the new trace before any derivative is attempted.
3. **The finite-difference Jacobian**, which is the reference for every analytic
   derivative, exactly as Feder validated his own.

Correctness of a derivative is established by the *scaling* of its discrepancy with step
size, not by the magnitude at one step. A correct derivative differs from the central
difference by rounding, which grows as the step shrinks; an incorrect one differs by a
step-independent amount. Report every new derivative as a step sweep, as the table above is.

## Stages

Each stage is independently useful and independently verifiable.

1. **Feder's trace** (1951), with his checks, validated against `RayTrace` intercepts.
   Spherical and conic first, the deformation iteration second.
2. **`H`** (1957, Eq. 8) with the Par focal plane, and a decision on the infinite-sphere
   difference from our OPD.
3. **The local path derivative** for profile parameters. Already verified against our
   trace; re-verify inside the new one, where it is a step rather than a probe.
4. **The perturbation recursion** (1968) for one variable and one surface type, checked
   against the finite-difference column by step sweep.
5. **`GoalSpotDeviation` end to end** with that one variable, on a lens whose goals are all
   spot deviations. First measurement of solve time against the current path.
6. **Extend the variable set** — conic, coefficients, then thickness.
7. **`GoalMTFProxy`**, which adds only the sine chain rule.
8. **The OPD goals**, which need the finite reference sphere worked out.

Stage 5 is where the cost claim is first testable, and a reasonable place to stop if it does
not pay.

## Open questions

- The reference sphere. Feder's `H` is an infinite-sphere OPD; ours is finite. Does the
  contrast residual, being a difference of two OPDs sharing one sphere and one principal
  ray, cancel the refocus and principal-ray terms? If so the OPD branch may need less of
  the recursion than it appears to.
- Focus as a variable. Eq. (101) allows `dl'` to be an independent variable adjusted to
  minimise the merit function, which is a different arrangement from our fixed defocus.
- Can an analytic column and a finite-difference column coexist in one Jacobian without the
  two disagreeing enough to spoil the step? A conditioning question, not a correctness one.
- Aperture crossings and ray failure. The current Jacobian survives a failed probe by
  halving the step and falling back to one side. An analytic derivative has no such mode,
  and a ray that fails has no derivative at all.
- Duplication. A second trace means two implementations of the same optics, which can drift.
  The 1951 checks and the cross-validation against `RayTrace` are the defence; a test that
  compares the two on every committed prescription would make the drift visible.

## Scope

This work is additive and Beam42's own: no ported file under `rayoptics/` is to be modified
to accommodate it, and the finite-difference Jacobian stays as the default and as the
reference for every analytic quantity. Anything added here has to be back-ported to the C++
port in the usual way.
