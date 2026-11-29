# Analytical derivatives

Whether the optimizer's Jacobian can be computed in closed form instead of by finite
differences: for which variables, for which goals, and at what cost.

The approach is a self-contained implementation of Feder's three papers - trace,
characteristic function, derivatives - as new Beam42 code, rather than derivatives grafted
onto the existing ray trace. This document covers the purpose, the scope, how the code is
used, and what remains to do.

The formulas are in [ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md), which is the
reference the code cites equation by equation. The measurements, stage results and reviews
are in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md).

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

### Coordinate frame

**The per-surface frame, which is what the papers already use.** Each surface's vertex is
the origin of its own frame: the 1951 definitions state that the `T` vectors are
"intersection positions relative to the surface vertices", and the separation enters the
transfer equations as the shift between consecutive frames — 1951 Eq. (1)'s `t*X` and
Eq. (6)'s `- t`, and 1968 Eq. (1.6)'s

```
zeta_0 = x_0 - t_0                                  (1.6)
```

which converts the axial coordinate from surface 0's frame to surface 1's. The transverse
coordinates need no shift, because the system is centred.

So there is nothing to decide and nothing to deviate from: `t` stays in the equations, where
the paper puts it, and the implementation carries positions relative to the current
surface's vertex. `FederSurface` holds `t` as the separation to the next surface, matching
Feder's indexing, where `t_0` belongs to the transfer from surface 0 to surface 1.

The only frame change is the axis: Feder's optical axis is `x`, ray-optics' is `z`. The
`feder` package uses Feder's axes throughout so the code reads as the paper does, and the
swap happens once, in `FederSystem.fromModel`.

**An earlier version of this section said the opposite** — that the per-surface frame means
`t = 0` in the transfer equations, with the separation moved into an external transform and
the thickness derivative taken there. That is the arrangement the archived `jfotoptix`
code used, because its surrounding framework supported tilts and decentres and so
transformed each ray into the surface frame before calling the intersection routine. It is a
legitimate decomposition, but it is not Feder's, and with a centred system there is no
reason for it: setting `t = 0` would be the departure from print, not the default. It would
also relocate `dPi/dt = N*X0` and Table II's `t_0` column away from the equations they are
written against, which is a needless way to introduce an error.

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

**Decision: `H` is implemented as published**, on the infinite sphere, with the Par focal
plane. It is therefore a different quantity from our OPD and the two are not expected to
agree; our OPD is not the validation target for `H`. What validates `H` is the trace
underneath it, the paper's own checks, and the finite difference of `H` against its
analytic derivative.

## Paraxial calculations

Feder avoids paraxial rays for two specific purposes, but not for everything.

**Avoided.** The focal plane is set by the Par ray, and the paper states that using it
consistently avoids the necessity of tracing paraxial rays. Focal length likewise comes from
the sine condition applied to the Par ray (1957, §C), with `F' = y_p'*X0/Y0` the effective
focal length for the principal ray. Neither needs a paraxial trace.

**Not avoided.** A ray is specified by its coordinates on the **entrance pupil plane**:
`u0 = s0^2 = y0^2 + z0^2` is the square of the semiaperture for the ray in question, with
`y0`, `z0` measured there. The 1951 paper carries that plane as an ordinary dummy surface
with `c = 0` and `mu = 1`, which the trace handles like any other. So the pupil's **position
and radius are inputs** — the designer's in 1951, the paraxial solve's here, which is
`fod.enp_dist` and `fod.enp_radius`. The Par ray, being the axial ray at one-half the full
aperture, depends on the radius too.

So three things come from the existing paraxial solve:

1. **The entrance pupil plane**, position and radius, as the locating plane rays are
   specified on and the Par ray is scaled against.
2. **The principal ray.** It has to pass through the centre of the stop, which requires
   iteration in any formulation. The papers do not appear to supply an aiming algorithm —
   this is not established, only unfound. Until it is, take the aim from our own aimed chief
   ray, which the primary test case asserts (`chief_ray_aiming`).
3. **`GoalParax`.** First-order goals are ours and outside Feder's scheme; his focal-length
   performance number is a different quantity. They keep using `ParaxHelper`.

None of this requires implementing paraxial equations in the `feder` package: the pupil plane
and the aim are scalar inputs, taken from the model that already computes them.

The 1951 first-order equations are small enough to revisit that judgement later if there is
a reason. They are two recurrences,

```
u  = c*(1 - mu)*y + mu*u_-1,     mu = N_-1/N
y1 = y - t*u
```

with the invariant `I = N*(u*y_p - u_p*y)`, which is what the paper's third-order
coefficients are built on. Implementing them would duplicate `ParaxHelper` for the first-
order data we already have; the reason to do it would be Feder's own image error
coefficients, which the primary test case could cross-check through `seidel_coefficients`.
Not needed for `H`, and not planned.

A third option exists if an independent paraxial check is ever wanted: the archived
`jfotoptix` branch has a `parax` package whose `YNUTrace` implements the y-n-u trace from
Smith's *Modern Optical Engineering* §2.6 and MIL-HDBK-141 §5.9, with the equations cited
per line, alongside `ParaxialFirstOrderInfo` and a `fastparax` variant. It is the same
recurrence as Feder's in different notation — Smith's `n'u' = -y*C*(n' - n) + n*u` against
Feder's `N*u = c*(N - N_-1)*y + N_-1*u_-1` — and the apparent sign disagreement on the
curvature term is a convention difference, not an error: the 1951 paper defines `u` positive
when the ray slopes *downward* left to right, the opposite of the usual choice. Worth
knowing before comparing any paraxial numbers across the two.

## Primary test case

`Examples/jfotoptix/nikkor-58mm-z-f0.95/nikkor-z-58mmf0.95_ex1.txt` — Nikkor Z 58mm f/0.95,
30 surfaces, one even-polynomial asphere on surface 1, stop at surface 14, F/0.98 and a
19.98° half field. Committed and unmodified.

Its reference data is
[NikkorZ58mmf095Ex1UpstreamTest](../rayoptics/src/test/java/org/redukti/rayoptics/upstream/NikkorZ58mmf095Ex1UpstreamTest.java),
3673 assertions captured from upstream ray-optics, which is what makes it the right choice:
the numbers are externally verified rather than self-consistent. The parts that matter here:

| Assertion group | Use |
| --- | --- |
| `ray_trace_f{0,1,2}_p{0,1,2}` | Nine complete traces, per surface: intersection point, direction cosines after the interface, surface normal, distance to the next surface, and `op_delta`. Surface-by-surface validation of the Feder trace. |
| `chief_ray_aiming` | The aim offsets for the three fields, which fix the principal rays. |
| `first_order_data`, `paraxial_rays` | The paraxial quantities the bridge above depends on. |
| `vignetting_factors` | Not part of Feder's scheme; relevant only when goals are added. |
| `aberration_fans`, `seidel_coefficients` | Independent checks on the aberrations once `H` exists. |

Note the object is modelled at 1e10 mm rather than at infinity, and `op_delta` excludes the
object segment, so a path sum compared against it must do the same.

## What Feder does not cover

Rotationally symmetric systems of spherical, conic and even-deformation surfaces, with the
object at a finite distance or at infinity (1957 Appendix I). That matches our prescriptions
with one exception: the deformation series starts at `r^4`, so an asphere with an `r^2` term
is outside it. The primary test case and the Otus are unaffected; the Canon EF 50mm f/1.0L
family in `Examples/` is not. Not covered, and not needed: tilts and decentres, gradient
index, diffractive surfaces.

Also not covered, and ours: the aperture and vignetting model, the pupil sampling, glass
catalogs and dispersion beyond an index per wavelength, and the MTF itself. Feder stops at
`H` and the performance numbers. An MTF goal on top of his aberrations is the geometric
real-OTF route of [HESHMATY_MANESH_METHOD.md](HESHMATY_MANESH_METHOD.md), which is a
function of the transverse intercepts and so is served by the same derivatives.

## Variables

| Variable | Derivative | Status |
| --- | --- | --- |
| `VarRadius` | `d(sag)/dcv`, then the recursion | sag part verified |
| `VarAsphK` | `d(sag)/dcc`, then the recursion | sag part verified |
| `VarAsphCoeff` | `d(sag)/d(coefs[i])`, then the recursion | sag part verified. `coefs[i]` is `A(i+1)`, so `coefs[0]` — the `r^2` term — is outside the published series; see *The deformation series* in [ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md) |
| `VarThickness` | `dPi/dt = N*X0`, then the recursion | neither part checked; a separation moves the whole downstream system, so it is a different family from a local surface displacement. `t` appears only in the transfer equations, which is why 1968 Eq. (4.13) needs a single product |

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
| `GoalContrast`, `GoalContrastBalance` | Differences of OPD at sheared pupil points on a finite reference sphere | `dPi/dp` for each of the pair, plus the derivative of the reference itself. Use the finite-sphere correction to Feder's `H` and verify the derivative of the paired OPD difference. |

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
2. **The existing trace**, through the primary test case above. Feder's intercepts for the
   same ray must agree with the nine upstream-verified traces to trace tolerance. This
   validates the new trace before any derivative is attempted.
3. **The finite-difference Jacobian**, which is the reference for every analytic
   derivative, exactly as Feder validated his own.

Correctness of a derivative is established by the *scaling* of its discrepancy with step
size, not by the magnitude at one step. A correct derivative differs from the central
difference by rounding, which grows as the step shrinks; an incorrect one differs by a
step-independent amount. Report every new derivative as a step sweep, as the table above is.

## Stages

Each stage is independently useful and independently verifiable.

1. **Feder's trace** (1968 §I) — **done**, see *Stage 1* in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md). Validated surface by surface against
   the nine reference traces of the primary test case. The spherical specialisation
   (1.22)–(1.23) first, then the conic (1.6)–(1.11), then the deformation iteration
   (1.12)–(1.21) — the Nikkor exercises all three, with one asphere on surface 1 and 29
   spherical surfaces, and a sphere traced through the general path must agree with the
   specialisation exactly.
2. **`H`** — **done**, see *Stage 2* in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md). On the infinite sphere with the Par focal plane, as
   published, with `Sigma` accumulated by Eq. (5.1) and the `p0'` term of 1957 Eq. (47) for
   the infinite object.
3. **The local path derivative**, Eq. (6.13) — **done**, see *Stage 3* in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md). Already verified
   against our trace; re-verify inside the new one, where it is a step rather than a probe.
4. **The perturbation recursion**, Eqs. (6.1)–(6.9) with Tables I–III — **done**, both the
   forward form and the cumulative matrices; see *Stage 4* in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md) and *Stage 4 completed*. For one variable and
   one surface type, checked against the finite-difference column by step sweep. This is
   transcription of tabulated expressions rather than derivation, so the risk is clerical:
   roughly fifty cells, each independently checkable.
5. **`GoalSpotDeviation` end to end** with that one variable, on a lens whose goals are all
   spot deviations. First measurement of solve time against the current path.
6. **Extend the variable set** — conic, coefficients, then thickness.
7. **`GoalMTFProxy`**, which adds only the sine chain rule.
8. **The OPD goals**, which need the finite-sphere derivative and validation against the paired RayOptics OPD.

Stage 5 is where the cost claim is first testable, and a reasonable place to stop if it does
not pay.

## Open questions

- How the contrast goals reach `H`. They are differences of OPD on our finite sphere, and
  `H` is on an infinite one, so either the goals are re-expressed in terms of `H` or the
  derivative is carried across the difference between the two references. A related
  question stands either way: being a difference of two OPDs that share one sphere and one
  principal ray, does the residual cancel the refocus and principal-ray terms? If so the
  OPD branch may need less of the recursion than it appears to.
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

## Data layout

No per-ray or per-segment objects. Rays are held as parallel primitive arrays, one array
per attribute, indexed by ray.

### Why, specifically

The usual argument is allocation, and that applies — `RayPkg` plus a `RaySeg` per surface
means 31 objects per ray on the primary test case, and the Jacobian traces tens of thousands
of rays per iteration. But there is a second reason particular to this work:
**the derivative recursion needs the trace intermediates at every surface, after the trace
has finished.**

Eq. (6.8) builds the cumulative matrices from the image end backwards,
`C_i' = C_(i+1)*T_i` and `C_i = C_i'*R_i`, and Table I writes the elements of `T_i` and `R_i`
in terms of `eps`, `alpha`, `xi`, `xi'`, `g`, `F`, `G`, `X1`, `y1` and `z1` at that surface.
So the forward trace must *retain* those per surface rather than discard them, or the
backward pass pays for a second trace. That is around twenty doubles per ray per surface,
which is exactly the case where an object per segment is the wrong shape and a flat array is
the right one.

### The shape

Per surface, a set of `double[nRays]` arrays — position, direction, unit normal, `alpha`,
`xi`, `xi'`, `g`, `L`, `u`, `l`, `f`, `F`, `G` — rather than a three-dimensional array or a
single flat block with computed offsets. Two reasons:

- **Traceability.** `y1[k] = y0[k] + L0[k]*Y0[k]` reads as Eq. (1.11). The same line written
  against a flat block with an attribute opcode and index arithmetic does not, and the
  requirement that every step be checkable against the printed page outranks a marginal
  cache gain.
- **Vectorisation.** With the inner loop over rays at a fixed surface, the surface's
  constants — `c`, `K`, the coefficients, the indices — are loop invariant, and the loop
  body is straight-line arithmetic over `double[]`, which the JIT can vectorise. The
  opposite nesting cannot.

**Block over rays.** Retaining twenty doubles per ray per surface for 30 surfaces and 15,000
rays is roughly 70 MB, which is pointless when rays are independent. Process them in blocks
of a few hundred so the working set stays cache-resident and memory is bounded by the block,
not the bundle.

### Open questions on the layout

- **The deformation iteration.** Eqs. (1.12)–(1.21) iterate per ray with a data-dependent
  count. Surface-at-a-time processing then either runs every ray to the worst-case count —
  cheap enough, since the paper reports about four iterations — or carries a mask. Not yet
  decided; measure before choosing.
- **Failed rays.** A missed surface or total internal reflection must not corrupt the other
  lanes. A validity mask per ray, with failed lanes computing unused values, is the
  straightforward answer, and it also gives the Jacobian the per-ray validity it already
  needs.
- **What not to store.** `alpha` is `eps x Q` and could be recomputed in the backward pass
  instead of retained, trading three doubles per ray per surface for a cross product. Decide
  by measurement, not in advance.

### Licence boundary

The project's BeamFour-derived module, `beam42/`, holds its ray data as
`dRays[kray][jsurf][iattrib]` with attribute opcodes and parallel `isRayOK[]`-style masks.
**That module is GPL-2.0 only**, which is why it is segregated from the rest of the project,
and the `feder` package is GPL-3.

The general technique — parallel primitive arrays instead of objects — is not anyone's
property and is adopted freely. What must not happen is porting or transliterating code from
`beam42/`, or reproducing its attribute-opcode scheme and array shapes as a design to be
copied. The layout above is derived from what Feder's equations carry, which is why it is
indexed by named attribute rather than by opcode. If a question arises that seems to want an
answer from `beam42/`, it wants the author's decision first.

## Scope

This work is additive and Beam42's own: no ported file under `rayoptics/` is to be modified
to accommodate it, and the finite-difference Jacobian stays as the default and as the
reference for every analytic quantity. Anything added here has to be back-ported to the C++
port in the usual way.

### Package

`org.redukti.feder`, beside the other Beam42 packages rather than under
`org.redukti.rayoptics`, which is the ported tree.

### What is reused, and what is new

**Reused as is.** `Prescription` and `SurfaceType` ([org.redukti.spec](../rayoptics/src/main/java/org/redukti/spec/Prescription.java))
are Beam42's own and carry the prescription, the surface list, the aspheric data and the
glass names. `Glass` and `Medium` are *ported* — they carry the upstream header — so the
`feder` package may call them but must not change them. The dependency is narrow: an index
at a wavelength, one `double` per medium per wavelength, resolved once before a trace.

**New in `feder`.** Its own surfaces and sequence, independent of
`org.redukti.rayoptics.elem` and `seq`. The reason is not avoidance of the upstream types
but that Feder's trace needs different state: curvature and conic rather than a profile
object, the deformation coefficients as his `A(j)`, the per-surface frame separation, and
the index on each side as a plain number. Building that on the upstream `Interface` and
`Gap` would mean either adapting them or working around them.

**Deliberately absent.** Decentres and tilts, non-rotationally-symmetric surfaces, gradient
index, diffractive surfaces, and any surface type beyond spherical and the conic-plus-even-
deformation asphere. A photographic lens of the kind in the primary test case needs none of
them, and the symmetry is what makes Feder's equations and his derivatives valid.

### Traceability

Every step in the package names the paper and the equation it implements, in the form the
*Equations* section uses. Where the implementation departs from the printed form, the
departure is stated at the point it occurs rather than left to be inferred. The known
departures:

- the axis swap, Feder's `x` to our `z`, done once in `FederSystem.fromModel`;
- 1968 Eq. (1.3) evaluated as `c*u/(1 + l)` rather than `(1 - l)/(c*K)`, which the paper
  gives as the same quantity but which divides by `c*K`;
- `K = cc + 1` at the prescription boundary, in `FederSurface.ofConicConstant`;
- 1951 Eq. (10) generalised from its spherical form to `x - f - A = 0`, which is 1968
  Eq. (2.2), so that the check applies to a deformed surface as well.

## How to use it, as it stands

**Inputs.** The prescription is not sufficient on its own. Three things are needed:

1. **A system.** `FederSystem.fromModel(model, wavelength, start, coefficients)` takes a
   ray-optics `OpticalModel`, one wavelength, the distance from the start plane to the first
   surface, and the deformation coefficients per surface — the last because
   `EvenPolynomial.coefs` is not reachable from outside its own package. The shape of every
   surface is checked against the model's profile. A system can equally be built by hand
   from `FederSurface`, which needs no model at all.
2. **Ray launches**, as a position on the start plane and a direction. For an object at
   infinity the direction is common to a field and the position is the pupil coordinate.
   Nothing in the package computes these.
3. **Two rays that have to be identified in advance.** The **principal ray** must be lane 0
   for `H`, and must lie in the meridian, since Eq. (6.10) assumes `z_P' = 0`. Finding it
   means aiming at the stop centre, which the papers do not supply. The **Par ray** is the
   axial ray at half the semi-aperture, which needs the pupil radius.

So in practice the inputs are the prescription, a wavelength, and — from the paraxial solve
— the entrance pupil position and radius and the chief-ray aim. `fod.enp_dist`,
`fod.enp_radius` and `Field.aim_info` supply all three.

**There is no launch layer yet.** Every probe bridges by tracing the ray with our own
`Trace.trace_safe`, taking its intercept on the first surface and walking back to the start
plane. That is deliberate for validation — it guarantees the two implementations see the
same ray — but it is not how the package would be used in anger, and it is the clearest
gap in usability.

**Outputs.**

| From | What |
| --- | --- |
| `FederSystem.trace` | per-surface records: position, direction, unit normal, `alpha`, `xi`, `xi'`, `g`, segment length, `u`, `l`, `f`, `F`; and the ray state at the focal plane |
| `FederWaveAberration` | the optical path `Sigma`, `H` in system units, the image-space index, the Par focal shift |
| `FederPathDerivatives` | `dPi/dp` for any of the five parameters |
| `FederPerturbation` / `FederCumulative` | `(D_p y, D_p z, D_p Y, D_p Z)` at the focal plane |
| `FederWaveAberrationDerivative` | `dH/dp`, and its three parts separately |

`H` is in system units, so divide by the wavelength in those units for waves.

## Fixed-launch Feder optimizer

`org.redukti.feder.optim` provides a separate Java API for single-wavelength
geometric optimization. Frozen vignetting in the existing optimizer preserves
the pupil remapping and, with SetPupil, the pupil value. The rebuilt model can
still change the ray starts. The Feder optimizer holds each launch position and
direction on its launch plane for the whole solve.

Build the starting system with `FederSystem.fromModel`, trace the selected pupil
samples once with the starting RayOptics model, and capture the resulting rays
with `RayLaunch.fromRayOptics`. Supply the same launch-plane distance to both
calls. Use the same baseline wavelength and choose the working image plane
before building the optimizer. Launch indices identify the samples and their
reference rays. A single solve can use launches from several fields.

`FederVariable` identifies a surface parameter and its physical change per unit
solver coordinate. Initial coordinates are zero offsets from the starting
system. `FederGoal.SpotRms` measures weighted radius about the spot centroid.
`FederGoal.RayAberration` measures a signed intercept difference from the
selected reference ray along a Feder transverse axis. Targets use system
units. RayOptics x maps to Feder z, and RayOptics y maps to Feder y.

`FederOptimizer.evaluate` returns weighted residuals and a column-major
analytic Jacobian. `solve` uses MINPACK and returns the accepted Feder system,
residuals, solver coordinates and status. The starting prescription is left
intact. The image plane moves only if its preceding separation is a variable.
A trial with a failed trace receives a penalty. The solve keeps the chosen
sample set and does not recompute aperture clipping, aiming or vignetting.
Contrast and prescription writeback are future work. Polychromatic spot
RMS and geometric MTF are covered below.

For the 14 mm example at field 0.700, the eleven aperture-passing rays from the
3-ring, 4-spoke pattern gave a starting weighted RMS of 2.02079 micrometres in
both traces. Varying only back focus reduced the fixed-launch RMS to 1.68263
micrometres with a -0.005705 mm shift. MINPACK returned status 1.
