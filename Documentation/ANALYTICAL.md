# Analytical derivatives

Donald P. Feder published three important papers that described how to implement
ray tracing and compute various aberrations. He also gave detailed formulas for calculating
derivatives for use by optimization programs in a merit function.

| Paper | Supplies |
| --- | --- |
| D. P. Feder, "Optical calculations with automatic computing machinery," J. Opt. Soc. Am. **41**, 630 (1951). [doi:10.1364/JOSA.41.000630](https://doi.org/10.1364/JOSA.41.000630) | The ray trace: transfer, refraction, the aspheric intersection iteration, and check formulas carried through the calculation. Also the paraxial equations and third-order coefficients. No derivatives. |
| D. P. Feder, "Calculation of an optical merit function and its derivatives with respect to the system parameters," J. Opt. Soc. Am. **47**, 913 (1957). [doi:10.1364/JOSA.47.000913](https://doi.org/10.1364/JOSA.47.000913) | The characteristic function `H` and how to compute it; its derivatives with respect to curvature, separation and index; the refocusing term; performance numbers for chromatic aberration, distortion and the boundary conditions; and a merit function combining them. Exact for meridian rays, approximate for skew. |
| D. P. Feder, "Differentiation of ray-tracing equations with respect to construction parameters of rotationally symmetric optics," J. Opt. Soc. Am. **58**, 1494 (1968). [doi:10.1364/JOSA.58.001494](https://doi.org/10.1364/JOSA.58.001494) | The same derivatives without the skew-ray approximation, extended to conics and general surfaces of revolution. Supersedes the 1957 derivative equations; the 1957 definitions stand. |

This project started out as an experiment to see if we could implement the methods
described by Feder, and get results that are comparable to the existing implementation in RayOptics.
We started out not knowing the answer, but I am pleased to report that the results are good.

We have implemented a new backend in the Optimizer that uses the analytical derivatives 
as described in [ANALYTICAL_EQUATIONS.md](ANALYTICAL_EQUATIONS.md).

Results from our testing is documented in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md).

This work was done with the help of Claude and Codex.

* Claude did the initial design and feasibility
* Codex extracted all the formulas from the original papers.
* Claude implemented the ray tracing, OPD/wave aberration and derivatives.
* Codex implemented the Optimizer backend, fixed defects and implemented 
  extensions required for geometric MTF and contrast optimization.
* We primarily used Claude Opus 5 and Codex Sol 6.2.

## Limitations

* The Feder backend supports even and radial polynomial aspheres. The
  [RADIAL extension](ANALYTICAL_EQUATIONS.md#radial-polynomial-aspheres-with-odd-and-even-powers)
  starts at A3. A1 and A2 must be zero.
* EVEN aspheres with an A2 (`r^2`) term are not supported.
* Ray aiming is not covered here, we rely on ray aiming computed by RayOptics.
* Feder's paper computes wave aberrations and its derivatives against an infinite reference sphere.
  Feder provides equations to convert wave aberrations to finite reference sphere but leaves out the
  derivatives. We compute the derivatives. Reference sphere and chief ray aiming comes from
  RayOptics.

## Summary of Results

* Ray tracing and computation of wave aberrations (after adjustment to finite object distance) shows
  very good agreement with RayOptics computation. 
* We also verified that the optimization backend produces comparable results; the analytical backend
  is faster to compute as expected.

## Main Use Case

The main use case is an alternative backend in the Optimizer.
RayOptics is used to define various parameters such as ray aiming. The model definition
including chief ray and reference sphere specs for each field becomes the input to
a parallel system that drives all the computations during optimization.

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

## Ray tracing using Feder's equations

We implement new ray tracing functions as described by Feder because the derivatives 
can then be computed as described.

## Overview of Feder's Definitions

### The trace (1951)

Feder defines transfer and refraction in a form where no quantity becomes indeterminate or infinite,
using curvatures rather than radii, and the nonspherical surfaces handled by iteration. Check
formulas are built into the calculation, which allows free self-validation.

### Coordinate frame

Each surface's vertex is the origin of its own frame.

The 1951 definitions state that the `T` vectors are
"intersection positions relative to the surface vertices", and the separation enters the
transfer equations as the shift between consecutive frames — 1951 Eq. (1)'s `t*X` and
Eq. (6)'s `- t`, and 1968 Eq. (1.6)'s

```
zeta_0 = x_0 - t_0                                  (1.6)
```

which converts the axial coordinate from surface 0's frame to surface 1's. The transverse
coordinates need no shift, because the system is centred.

`FederSurface` holds `t` as the separation to the next surface, matching
Feder's indexing, where `t_0` belongs to the transfer from surface 0 to surface 1.

The only frame change is the axis: Feder's optical axis is `x`, ray-optics' is `z`. The
`feder` package uses Feder's axes throughout so the code reads as the paper does, and the
swap happens once, in `FederSystem.fromModel`.

### The characteristic function (1957)

`H` is the optical path difference between the principal ray and an arbitrary ray, measured
on a sphere of **infinite** radius centred where the principal ray meets the focal plane. In
computational form, Eq. (8),

```
H = Sigma_p - Sigma + N'*[(y' - y_p')*Y' + z'*Z']
```

with `Sigma` the optical path along the ray, `Sigma_p` the same along the principal ray,
primes denoting the focal plane, and `(Y', Z')` the transverse direction cosines.

Equation (7) relates the derivatives of `H` to the transverse ray
aberrations. The published Par focal-plane rule is described under
[Paraxial calculations](#paraxial-calculations).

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
dPi/dp = W01 * d(sag)/dp      at u = y^2 + z^2 of the intersection
```

**The ray perturbation recursion** (Sections II–IV, VI-A/B) is the work. A recursion
propagated surface by surface, exactly as a ray is traced, yielding `dy'/dp`, `dz'/dp`,
`dY'/dp`, `dZ'/dp`. Everything that is not a pure path derivative depends on it.

## The merit function

The Feder backend uses the ray and optical path derivatives from the papers in
a weighted least-squares solve. Each residual is the goal value minus its
target, multiplied by the square root of its weight. MINPACK minimizes the
sum of squared residuals using the analytic Jacobian.

RayOptics supplies the starting ray launches and pupil samples. The solve
holds launch positions and directions, sample membership, and weights fixed.
Contrast also holds the shears and reference spheres fixed. See
[OPTIMIZER.md](OPTIMIZER.md) for trial settings.

Beam42 uses wavelength-weighted ray traces and the finite reference sphere
for contrast. The [OPD notes](OPD.md) describe the sphere construction, and
the [quadrature notes](GAUSSIAN_QUADRATURE.md) describe pupil sampling.

## Paraxial calculations

**Feder's published method.** The 1951 trace takes the entrance pupil plane
and ray coordinates on it as inputs. In the 1957 paper, Feder defines the
focal plane by the axial crossing of a real ray launched halfway from the
pupil centre to its rim (the Par ray). He also uses the sine condition on
that ray for his focal-length performance measure. Both calculations use
the real-ray trace.

**Beam42's implementation.** RayOptics supplies the starting paraxial pupil
data and aims the chief rays through the stop centre. Beam42's `FederParaxial`
trace computes effective focal length, f-number, and their analytic
derivatives for each trial geometry.

## Variables

| LensTool2 variable | Feder parameter |
| --- | --- |
| Surface radius | Curvature, the reciprocal of radius |
| Element thickness or air gap | Axial separation, including the gap to the image plane when selected |
| Conic constant | Feder's conic parameter `K = 1 + k` |
| Asphere coefficient | Even powers from `r^4` on EVEN surfaces, all powers from `r^3` on RADIAL surfaces |

The Java API also supports internal refractive-index variables for
single-wavelength geometric optimization. LensTool2 uses the prescription's
glass indices and exposes the geometry variables above.

## Goals

| LensTool2 Feder goal | Implementation |
| --- | --- |
| Geometric MTF | MTF from the weighted image intercepts at each requested field, frequency and orientation. The Jacobian differentiates the MTF sum through the intercepts. |
| Contrast | Paired OPD in waves at sheared pupil points on a finite reference sphere. Optional centering subtracts the reference-wavelength pupil-weighted mean. Optional balance uses the difference in weighted residual energy between orientations. |
| Effective focal length and f-number | Values and derivatives from the Feder paraxial trace. |
| Geometry penalties | Anchors for curvature, axial separation, and edge gap at a specified ray height. |

A numbered LensTool2 trial uses geometric MTF or contrast as its image-quality
goal. The Java API also provides weighted spot RMS about a centroid and
signed ray-intercept differences.

## Verification method

Validation uses Feder's internal trace checks, ray and OPD comparisons
with RayOptics, and finite differences of the analytic derivatives.
[ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md) records the comparisons,
including the shared-launch wide-angle OPD regression and optimizer trials.

## Data layout

The trace stores each ray attribute in a separate primitive array at each
surface. The backward derivative pass uses the retained intercepts,
directions, and other trace intermediates to build the cumulative matrices
of 1968 Eq. (6.8) without tracing again. A per-ray validity flag identifies
failed traces.

## Java API

Construct a `FederSystem` from `FederSurface` values or call
`FederSystem.fromModel(model, wavelength, start, coefficients)` for each
wavelength. Supply each launch as a position and direction in Feder's
coordinates, or capture it from a RayOptics trace using
`RayLaunch.fromRayOptics` with the same launch-plane distance `start`.
An `H` calculation also needs a meridional principal ray. Supply a Par ray
when calculating the Par focal shift.

**Outputs.**

| From | What |
| --- | --- |
| `FederSystem.trace` | per-surface records: position, direction, unit normal, `alpha`, `xi`, `xi'`, `g`, segment length, `u`, `l`, `f`, `F`; and the ray state at the focal plane |
| `FederWaveAberration` | the optical path `Sigma`, `H` in system units, the image-space index, the Par focal shift |
| `FederPathDerivatives` | `dPi/dp` for any of the five parameters |
| `FederPerturbation` / `FederCumulative` | `(D_p y, D_p z, D_p Y, D_p Z)` at the focal plane |
| `FederWaveAberrationDerivative` | `dH/dp`, and its three parts separately |

`H` is in system units, so divide by the wavelength in those units for waves.

`FederVariable` sets the physical change per unit solver coordinate.
`FederOptimizer.evaluate` returns weighted residuals and a column-major
analytic Jacobian. `solve` returns the accepted system, residuals,
coordinates, and MINPACK status. LensTool2 handles prescription writeback
for numbered trials.

In the 14 mm example at field 0.700, varying back focus alone reduced
weighted spot RMS from 2.02079 to 1.68263 micrometres on eleven fixed launches
from a 3-ring, 4-spoke pattern. The back-focus shift was -0.005705 mm,
and MINPACK returned status 1.
