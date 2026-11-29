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

## Equations

The equations as they will be implemented, each tagged with its paper and number so the
code and this section can both be checked against the printed page. Every step in the
`feder` package carries the same tag at the point of use.

All equations below are transcribed from the papers. None is reconstructed.

### Which trace to implement

**1968 §I**, not 1951 §B/§C and not 1957 §C. The 1968 paper carries its own complete
ray-tracing summary, Eqs. (1.1)–(1.30), and it is the right target for five reasons:

1. It covers the conic plus deformation surface directly. The 1951 equations have no conic
   at all and the 1957 recast does not add one, so either would need generalising by us —
   which defeats the point of following a published formulation.
2. It is the formulation the 1968 derivative equations differentiate. That pairing was the
   whole reason for implementing Feder's trace rather than differentiating ours.
3. The conic intersection is closed form, Eq. (1.10); the iteration in (1.12)–(1.21)
   corrects only for the deformation. The 1951 treatment iterates for the whole asphere.
4. Its surface normal is a **unit** vector, normalised in Eq. (1.16), so refraction is the
   plain `nu*Q + g*eps` of Eq. (1.27). The 1951 aspheric case carries unnormalised direction
   numbers and needs the `O^2` corrections, which disappear here.
5. §I-(2) gives an explicit spherical simplification — `K = 1`, all `A(j) = 0`, after which
   `C = c1`, Eqs. (1.12)–(1.15) drop out, (1.16) becomes `(1 - c*x1, -c*y1, -c*z1)`, and
   (1.17) is unnecessary because `xi1 = (B^2 - C*D)^(1/2)` falls out of the transfer
   discriminant. That is both a fast path and a free cross-check: a surface with `K = 1` and
   zero coefficients must trace identically down both paths.

The 1951 and 1957 equations keep their place: 1951 as the derivation the 1968 summary omits
"to save space", and as the source of the two checks; 1957 as the definition of `H`, the
merit function and the structure of the derivatives.

### Conventions

Feder's optical axis is **x**; ours is **z**. The mapping is `x -> z`, `y -> y`, `z -> x`, so
his `s^2 = y^2 + z^2` is our `r^2 = x^2 + y^2`. Equations below are given in **Feder's axes**,
as printed, so that validation is line by line; the axis swap is applied once, in the code.

Positions are relative to the current surface's vertex and `t` is the separation to the
next, as the papers have it; see *Coordinate frame*.

| Symbol | Meaning |
| --- | --- |
| `(X, Y, Z)` | ray direction cosines, `X` along the axis |
| `(x, y, z)` | ray coordinates at the point of incidence |
| `c` | surface curvature |
| `t` | vertex separation from the previous surface (zero in our frame) |
| `N` | refractive index |
| `nu` | index ratio across the surface, `nu_1 = N_0/N_1`, Eq. (1.24). 1951 writes it `mu` |
| `xi`, `xi'` | cosines of the angles of incidence and refraction, `Q . eps` before and after |
| `eps` | **unit** surface normal, Eq. (1.16) |
| `alpha` | `eps x Q`, Eq. (1.28); `alpha' = nu*alpha` is Snell in vector form |
| `K` | `1 + conic constant`; `K = 1` is a sphere, Eq. (1.2) |
| `u` | `y^2 + z^2`, the squared aperture radius, Eq. (1.1) |
| `l` | `(1 - c^2*K*u)^(1/2)`, Eq. (1.2) |
| `f` | the conic sag, Eq. (1.3) |
| `A`, `A(j)` | the deformation sum and its coefficients, Eq. (1.4); **`j` starts at 2** |
| `F` | `2*A' + c/l`, the auxiliary surface slope, Eq. (1.15). Also the surface count — Feder reuses the letter |
| `G` | `4*A'' + K*c^3/l^3`, Eq. (3.11) |
| `L` | ray length between the two surfaces |
| `Sigma` | optical path from object to image plane, Eq. (5.1); `Sigma_P` the same for the chief ray |
| `Pi` | the local change of optical path produced by perturbing a parameter |
| `H` | the characteristic function, Eq. (6.10) |
| `T`, `R` | the 4x4 transfer and refraction perturbation matrices, Eq. (6.2) |
| `C_i` | the cumulative perturbation matrices, Eq. (6.8) |

### The surface — 1968 Eqs. (1.1)–(1.5)

```
u = y^2 + z^2                                       (1.1)
l = (1 - c^2*K*u)^(1/2)                             (1.2)
f = (1 - l)/(c*K) = c*u/(1 + l)                     (1.3)
A = sum_{j=2..n} A(j)*u^j                           (1.4)
x = f + A                                           (1.5)
```

The two forms of (1.3) are identical; the right-hand one is the one to compute, since the
left has `c*K` in the denominator and fails as either approaches zero.

**The deformation series starts at `j = 2`**, so its first term is `A(2)*u^2 = A(2)*r^4`.
There is no `u^1` term in the 1968 form — see *The deformation series* below, which has
consequences for which of our prescriptions are in scope.

### Transfer — 1968 Eqs. (1.6)–(1.11)

```
zeta0 = x0 - t0                                                   (1.6)
B     = X0 - c1*(K1*zeta0*X0 + y0*Y0 + z0*Z0)                     (1.7)
C     = c1*(K1*X0^2 + Y0^2 + Z0^2)                                (1.8)
D     = c1*(K1*zeta0^2 + y0^2 + z0^2) - 2*zeta0                   (1.9)
L0    = D/[B + (B^2 - C*D)^(1/2)]                                 (1.10)
x1 = zeta0 + L0*X0,  y1 = y0 + L0*Y0,  z1 = z0 + L0*Z0            (1.11)
```

This lands the ray on the **conic**, in closed form. Eq. (1.6) is the frame shift: `zeta0`
is the incoming ray's axial coordinate re-expressed about the next surface's vertex, which
is why nothing outside these equations has to move the ray between frames.

### Deformation correction — 1968 Eqs. (1.12)–(1.21)

```
u1  = y1^2 + z1^2                                                 (1.12)
l1  = (1 - c1^2*K1*u1)^(1/2)                                      (1.13)
A1' = sum_{j=2..n} j*A1(j)*u1^(j-1)                               (1.14)
F1  = 2*A1' + c1/l1                                               (1.15)

eps1x = (1 + F1^2*u1)^(-1/2)                                      (1.16)
eps1y = -F1*eps1x*y1
eps1z = -F1*eps1x*z1

xi1 = X0*eps1x + Y0*eps1y + Z0*eps1z                              (1.17)

f1  = c1*u1/(1 + l1)                                              (1.18)
A1  = sum_{j=2..n} A1(j)*u1^j                                     (1.19)
x1* = f1 + A1                                                     (1.20)
dL  = (x1* - x1)*eps1x/xi1                                        (1.21)
```

Then replace `L0` by `L0 + dL` and repeat (1.11)–(1.21) to tolerance. Eq. (1.16) normalises,
so `eps` is a unit normal throughout.

### Refraction — 1968 Eqs. (1.22)–(1.30)

Spherical specialisation first: for `K1 = 1` and every `A1(j) = 0`, `C = c1` in (1.8) and

```
eps1x = 1 - c1*x1,  eps1y = -c1*y1,  eps1z = -c1*z1               (1.22)
xi1   = (B^2 - C*D)^(1/2)                                         (1.23)
```

with (1.12)–(1.15) and (1.17) not needed at all. `eps` is still a unit vector, since the
sphere equation `c*T^2 = 2*x` makes `|eps|^2 = 1 - 2*c*x1 + c^2*T^2 = 1`.

Then, for both cases:

```
nu1  = N0/N1                                                      (1.24)
xi1' = [1 - nu1^2*(1 - xi1^2)]^(1/2)                              (1.25)
g1   = xi1' - nu1*xi1                                             (1.26)
X1 = nu1*X0 + g1*eps1x
Y1 = nu1*Y0 + g1*eps1y                                            (1.27)
Z1 = nu1*Z0 + g1*eps1z
```

Eqs. (1.28)–(1.30) define `alpha = eps x Q` and record that `alpha' = nu*alpha` — Snell's law
in vector form — with the orthogonality relations. `alpha` is not needed to trace, but the
perturbation matrices are written in terms of it, so it is computed alongside, Eq. (6.4):

```
alpha1x = eps1y*Z0 - eps1z*Y0
alpha1y = eps1z*X0 - eps1x*Z0
alpha1z = eps1x*Y0 - eps1y*X0
```

A locating plane — the entrance pupil, a focal plane — is an ordinary surface with `c = 0`
and `nu = 1`.

### Useful identities — 1968 Eqs. (2.6)–(2.8)

```
l^2 + c^2*K*u = 1,    c*K*f + l = 1,    c*K*f^2 - 2*f + c*u = 0   (2.6)
df = (c/(2*l))*du + (u/[l*(1 + l)])*dc + (c*f^2/(2*l))*dK         (2.7)
dA = sum j*A(j)*u^(j-1)*du + sum u^j*dA(j)                        (2.8)
```

(2.7) is where every sag derivative comes from, and it is why the `dPi` expressions in
(6.13) take the form they do.

### Checks — 1951 Eqs (10)–(11)

```
c1*(x1^2 + y1^2 + z1^2) - 2*x1 = 0                  (10)
X1^2 + Y1^2 + Z1^2 = 1                              (11)
```

(10) states that the point of incidence lies on the surface, (11) that the refracted
direction is still a unit vector. Both hold at every surface and cost nothing, so the
implementation asserts them rather than only comparing against our trace.

The paper also gives a scaling bound: with `R` at least `|T|` for every surface, `mu` at
most 2 everywhere, and `U` the largest surface separation, no number in the computation
exceeds `max{(R + U)^2, 4, c_max}`. Useful as a sanity check on units rather than as a
constraint we need.

### The deformation series

Feder's deformation sum runs from `j = 2`, so `A(j)` multiplies `u^j = r^(2j)` and the first
term is `r^4`. `EvenPolynomial` stores `coefs[i]` against `r^(2(i+1))`, so

```
A(j) = coefs[j-1],   j = 2 .. n        A(2) -> coefs[1] -> r^4
```

and **`coefs[0]`, the `r^2` term, has no counterpart in the 1968 form.**

That matters for scope. The importer offsets `Even` aspheres by one, so `coefs[0]` is zero
for them and the 1968 form covers them exactly — which is the case for both the primary test
case and the Otus. `EvenA2` prescriptions do populate `coefs[0]`, and the repository has
real ones: the Canon EF 50mm f/1.0L family. Those are **out of scope** for the published
form.

Extending the series to `j = 1` is a one-line change and the derivative expressions carry
over unaltered, since every one of them is generic in `u^j` — (1.14), (1.19), (2.8), (6.13)
and Table II all read the same with the lower limit changed. But it is a departure from the
printed form, so it is to be flagged where it occurs, and left until an `EvenA2` lens is
actually needed.

The 1951 paper does have a `u^1` term: its series is `A2*s^2 + A4*s^4 + ...`, starting at
`s^2`. So the two Feder papers differ here, and 1951's `A2` is `coefs[0]`, not `A(2)`.

#### The conic constant convention

**Feder's `K` is not the conic constant.** It is `1 + k` — ray-optics `ec`, not `cc`:

| Surface | Feder `K` | conic constant `cc` |
| --- | --- | --- |
| hyperboloid | `< 0` | `< -1` |
| paraboloid | `0` | `-1` |
| ellipsoid about the major axis | `0 < K < 1` | `-1 < cc < 0` |
| sphere | `1` | `0` |
| ellipsoid about the minor axis | `> 1` | `> 0` |

Modern practice, our prescriptions and `EvenPolynomial.cc` all state the conic constant, so
the conversion is `K = cc + 1`, applied **once at construction** and nowhere else. The
`feder` package holds `K` internally so that the equations read as printed; the boundary
converts. The archived `jfotoptix` `Asphere` did the same, taking `K` in its constructor and
passing `k - 1` to its base.

Where the prescription supplies it: `[aspherical data]` row column 2 is the conic constant
(`AsphericalData.get_cc()` returns `data(1)`), so the Nikkor's `0` is a sphere, `K = 1`.

### Superseded: the 1951 surface and aspheric treatment

Recorded because it is the derivation the 1968 summary omits, not because it is to be
implemented. The 1951 surface, Eq. (12), is a sphere plus deformation with no conic:

```
x = [1 - (1 - c^2*s^2)^(1/2)]/c + [A2*s^2 + A4*s^4 + ...] = f    (12)
```

the first term to be evaluated as `c*s^2/[1 + (1 - c^2*s^2)^(1/2)]`, which is the same
rationalisation 1968 Eq. (1.3) applies to the conic.

Its aspheric intersection iterates the *whole* surface rather than correcting a conic: find
the intersection with a nearby sphere, evaluate `xbar0 = f(y0, z0)`, build the tangent plane
at `(xbar0, y0, z0)`, intersect the ray with it at
`G0 = l0*(xbar0 - x0)/(X*l0 + Y*m0 + Z*n0)`, and repeat — about four iterations for
seven-place accuracy "with even the wildest aspherics". Its normal is left unnormalised,
Eqs. (13)–(15),

```
l = (1 - c^2*s^2)^(1/2)
m = -y*[c + l*(2*A2 + 4*A4*s^2 + ...)]
n = -z*[c + l*(2*A2 + 4*A4*s^2 + ...)]
```

which forces the refraction to carry `O^2 = l^2 + m^2 + n^2`:
`xibar1' = [O^2*(1 - mu1^2) + mu1^2*xibar1^2]^(1/2)`, `gbar1 = (xibar1' - mu1*xibar1)/O^2`,
`X1 = mu1*X + gbar1*l`. The 1968 treatment normalises in Eq. (1.16) and all of that
disappears — one of the reasons for preferring it.

### Optical path and H — 1957 §B, §C

```
H = Sigma_p - Sigma + N'*[(y' - y_p')*Y' + z'*Z']              (8)   [transcribed]
```

with the equivalent defining form `H = lim (Sigma_p* - Sigma*)` as the reference sphere
radius goes to infinity, Eq. (6).

The computational form is `H = Sigma_P - Sigma + N'*(v' - y_P'*Y')` with
`v' = v_(F+1) = y'*Y' + z'*Z'`, which is Eq. (8) with the two `y'Y'` terms collected.

For an object at infinity with a first index of unity, the path is accumulated as

```
p0'   = x0*X0 + y0*Y0 + z0*Z0,  generally;  = y0*Y0 at the pupil, where x0 = Z0 = 0   (45)
u0    = y0^2 + z0^2                                                                   (46)
Sigma = p0' + sum_{K=0..F} N_K*L_K                                                    (47)
```

`y0`, `z0` are on the entrance pupil plane, `F` is the number of refracting surfaces, and
`Sigma` is the path from the wave front at the pupil to the focal plane. The reduction of
(45) to `y0*Y0` is a consequence of the setup, not an identity: at an infinite object the
whole bundle shares one direction, the field is taken in the `y` meridian so `Z0 = 0`, and
the pupil plane is the reference so `x0 = 0`.

The `p0'` term is what makes an infinite object well defined, and our `op_delta` has no
equivalent of it — one concrete reason `H` and our OPD are different quantities.

§C also recasts the transfer into intermediates carried as `(X0, Y0, p0', u0, x0, y0)`:

```
e0    = t0*X0 - p0'              zeta0 = x0 - t0
v0'   = p0' - x0*X0              M1x   = zeta0 + e0*X0
M1^2  = (zeta0 + e0)*(zeta0 - e0) + u0
A1    = c1*M1^2 - 2*M1x          xi1^2 = X0^2 - c1*A1
p1    = A1/(X0 + xi1)            L0    = e0 + p1
x1    = zeta0 + L0*X0            y1    = y0 + L0*Y0
v1    = p1 - x1*X0               u1    = u0 + L0*(v0' + v1)
xi1'^2 = (nu1*xi1 + nu1)*(nu1*xi1 - nu1) + 1
g1    = xi1' - nu1*xi1           p1'   = nu1*p1 - g1*x1
X1    = xi1' + c1*p1'            Y1    = nu1*Y0 - g1*c1*y1
```

Two things to note. The `xi1'^2` line is Eq. (7) factored to avoid cancellation, since
`(nu*xi + nu)(nu*xi - nu) + 1 = 1 - nu^2*(1 - xi^2)`; it is the form to compute. And the
sequence carries six quantities with no `z` or `Z`, which makes it the **meridian** sequence
— the general equations above it retain both. The squared aperture radius propagates by
`u1 = u0 + L0*(v0' + v1)` rather than from `z`, which is why `z` can be dropped.

The 1957 paper writes the index ratio as `nu`; 1951 writes it as `mu`. Same quantity.

This block is superseded for implementation by 1968 §I-C, but it is the derivation that
makes the 1968 summary checkable, and `Sigma`, `H` and the path accumulation come from here.

Hamilton's theorem, which we are not using but which links the two pictures:

```
dH/dy' = N'*(y' - y_p'),    dH/dz' = N'*z'                     (7)   [transcribed]
```

### Derivatives of H — 1957 §§A–D [transcribed]

```
dH = dSigma_p - dSigma + N'*[(y' - y_p')*dY' + z'*dZ']
                       + N'*[(dy' - dy_p')*Y' + Z'*dz']        (49)
dSigma   = dPi   + N'*[Y'*dy' + Z'*dz']                        (50)
dSigma_p = dPi_p + N'*[Y_p'*dy_p']                             (51)
dH = dPi_p - dPi + N'*[(y' - y_p')*dY' + z'*dZ']
                 + N'*(Y_p' - Y')*dy_p'                        (52)
```

Eq. (52) is the working form with the focal plane held fixed. The paper notes that the
`dY'`, `dZ'` term is usually the smallest but "may not be neglected", and that although it is
smaller than the other terms it is apt to be larger than `dH` itself, so an error in it is
serious.

Refocusing, exact, by differentiating the defining equation at `l' = 0`:

```
dH_bar = dH + N'*dl'*[1 - X'*X_p' - Y'*Y_p']/X_p'              (53)
```

and in the summary form that the 1968 paper refers to, the same term appears as
`+ (N'/X_p')*(1 - X'*X_p' - Y'*Y_p')*dl'` in Eq. (101).

### Local path derivatives — 1968 Eq. (6.13)

With `W01 = N0*X0 - N1*X1`:

```
dPi/dN0     = L0
dPi/dt0     = N0*X0
dPi/dc1     = W01*u1/[l1*(1 + l1)]
dPi/dK1     = W01*c1*f1^2/(2*l1)
dPi/dA1(j)  = W01*u1^j,       j = 2 .. n
```

Every one is `W01` times the corresponding term of (2.7) or (2.8) — the axial displacement of
the surface at the ray's own intersection radius — which is both why they take this form and
how they were verified; see *Verified so far*. Note `dPi/dK1` uses `f1`, which (1.18) has
already computed, rather than the expanded `c^3*u^2/[2*l*(1+l)^2]`.

The full `dSigma`, Eq. (5.12), sums these over the system and reduces for a plane focal
surface, where `eps_(F+1) = (1, 0, 0)`, `alpha_(F+1),z = Y_F` and `alpha_(F+1),y = -Z_F`, to
Eq. (5.13), `dSigma = N'*(Y'*dy' + Z'*dz') + dPi`.

### The perturbation recursion — 1968 §IV and §VI

The quantity propagated is `D_p r = (D_p y, D_p z, D_p Y, D_p Z)`, and it advances by two
4x4 matrices per surface, Eqs. (6.1)–(6.3):

```
D_p r_(i+1)  = T_i * D_p r_i'    + d_p h_(i+1)
D_p r_(i+1)' = R_(i+1) * D_p r_(i+1) + d_p theta_(i+1)
```

`T_i` carries the transfer and is the identity in its lower half; `R_(i+1)` carries the
refraction and is the identity in its upper half. `d_p h` and `d_p theta` are the *direct*
terms — the perturbation introduced at the surface whose parameter is being varied — and are
zero elsewhere.

For a whole system the products collapse into cumulative matrices, Eq. (6.8):

```
C_(F+1) = I,    C_i' = C_(i+1)*T_i,    C_i = C_i'*R_i
```

after which each parameter's derivative at the image is a short sum, Eq. (6.9): one product
for `t_i`, two for `N_i`, three for each of `c_i`, `K_i` and `A_i(j)`. Table III lists which
products go with which parameter.

**The matrix elements are tabulated, not left to be derived.** Table I gives every entry of
`T` and `R` in closed form, in terms of `eps`, `alpha`, `xi`, `g`, `F`, `G` and the
collecting factors

```
a = eps1x*eps0y - eps0x*eps1y      b = eps1x*eps0z - eps0x*eps1z
q = eps0x*xi1                      r = X0*xi1         s = X0*xi1'
J = (F1^3 - G1)*eps1x^2*X1
```

Table II gives the direct terms `d_p h` and `d_p theta` for `N0`, `t0`, `c1`, `K1` and
`A1(j)`, the three shape parameters sharing a column through the factors

```
         c1                K1                 A1(j)
S_p  u1/[l1*(1+l1)]   c1*f1^2/(2*l1)          u1^j
B_p      l1^-3        c1^3*u1/(2*l1^3)      2*j*u1^(j-1)
```

This matters for the plan: §IV and §VI are a transcription exercise, not a derivation. The
work is in getting roughly fifty tabulated expressions right, which the finite-difference
Jacobian can check one at a time.

Two intermediate derivatives the tables are built on, for orientation: `G1 = 4*A1'' + K1*c1^3/l1^3`
with `A1'' = sum j*(j-1)*A1(j)*u1^(j-2)`, Eqs. (3.10)–(3.11), and the index-ratio
differential `dnu1/nu1 = dN0/N0 - dN1/N1`, Eq. (3.18).

### Derivative of H — 1968 Eq. (6.12)

```
dH/dp = dPi_P/dp - dPi/dp
        + N'*[(y' - y_P')*dY'/dp + z'*dZ'/dp + (Y_P' - Y')*dy_P'/dp]
```

at a fixed image plane, with refocusing added by 1957 Eq. (53)/(101) as above. This is the
bridge: `dPi` from (6.13) is free, and `dY'/dp`, `dZ'/dp`, `dy_P'/dp` are what the recursion
supplies. The chief ray contributes through both `dPi_P` and `dy_P'`, so it is differentiated
alongside every other ray rather than treated as fixed.

### Note on two different `K`s

The 1968 paper's `K` is `1 + k`, as above. The 1951 paper's aspheric contribution to the
image error coefficients (p. 635) uses `K` for the **fourth-order deformation coefficient**,
in the expansion `x = c*s^2/2 + (c^3/8 + K)*s^4 + ...`. The two are unrelated, and neither is
the conic constant. Three meanings for one letter across two papers and the modern
convention, so every use in the code states which it is.

### What is not reproduced here

Nothing above is reconstructed; all three papers' equations are confirmed. Two blocks are
referred to rather than reproduced, because they are large tables and the implementation
will transcribe them cell by cell with the citation attached:

- **1968 Table I** — every element of the transfer and refraction matrices `T` and `R`.
- **1968 Table II** — the direct perturbation terms for `N0`, `t0`, `c1`, `K1` and `A1(j)`,
  including the `a_i`, `b_i`, `d_i`, `M` and `V` factors.

Also not reproduced, and not needed: the 1957 merit-function performance numbers beyond
`H` (chromatic by Conrady D−d, distortion, mechanical interference, glass choice), the 1951
third-order coefficient apparatus, and 1968 §§II–III in their unreduced form, which are the
derivations behind Tables I and II.

### Where Eq. (47) does not reach

Eq. (47) is stated "with the first index equal to unity". Two consequences, both handled
rather than assumed away:

- The launch term is a geometric distance and must be weighted by the index of the space it
  crosses. `opticalPath` does that explicitly; in air the factor is one and the two
  readings coincide, which is why it went unnoticed.
- `dPi/dN = L` of Eq. (6.13) is then incomplete for the **launch space only**, since the
  path from the incoming wavefront is weighted by that same index and so carries a `p0'`
  term the expression omits. `FederPathDerivatives.wrtIndex` rejects surface 0 rather than
  returning the shorter answer. Every other space is unaffected.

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

## Verified so far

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
| `VarAsphCoeff` | `d(sag)/d(coefs[i])`, then the recursion | sag part verified. `coefs[i]` is `A(i+1)`, so `coefs[0]` — the `r^2` term — is outside the published series; see *The deformation series* |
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

1. **Feder's trace** (1968 §I) — **done**, see *Stage 1: the trace*. Validated surface by surface against
   the nine reference traces of the primary test case. The spherical specialisation
   (1.22)–(1.23) first, then the conic (1.6)–(1.11), then the deformation iteration
   (1.12)–(1.21) — the Nikkor exercises all three, with one asphere on surface 1 and 29
   spherical surfaces, and a sphere traced through the general path must agree with the
   specialisation exactly.
2. **`H`** — **done**, see *Stage 2: H*. On the infinite sphere with the Par focal plane, as
   published, with `Sigma` accumulated by Eq. (5.1) and the `p0'` term of 1957 Eq. (47) for
   the infinite object.
3. **The local path derivative**, Eq. (6.13) — **done**, see *Stage 3*. Already verified
   against our trace; re-verify inside the new one, where it is a step rather than a probe.
4. **The perturbation recursion**, Eqs. (6.1)–(6.9) with Tables I–III — **done**, both the
   forward form and the cumulative matrices; see *Stage 4* and *Stage 4 completed*. For one variable and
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

## Next optimizer test: Noctilux trial 3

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

`FederNoctNikkorTrialTest` translates the parsed Trial 6 variables and
goals into Feder. It uses all 66 geometric MTF targets at 10, 20 and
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

### Stage 4 completed: the cumulative matrices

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

### Stage 6: dH/dp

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

### A third end-medium gap

`N'` stands in Eq. (6.10) as a constant, so Eq. (6.12) has no term for varying it: the
image-space index would come out short by `(dN'/dp)*[(y' - y_P')*Y' + z'*Z']`. It was the
one parameter whose finite difference disagreed, by 1.4%, and it is now refused rather than
answered short.

That makes three places where the formulation holds something fixed at the ends of the
system: the launch-space index in Eq. (6.13), the image-space index in Eq. (6.12), and the
`r^2` deformation term the 1968 series does not have. None is a variable in this project —
the outer media are air and glasses come from catalogs — but each would have been a silent
error rather than a loud one.

### Assessment after stages 1-6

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

### How to use it, as it stands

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

### H against our own OPD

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

### Finite-sphere correction

Feder's 1957 Eq. (4) gives the finite-radius wave aberration. Eq. (6) defines its
infinite-radius limit `H`. For a sphere centred on the chief-ray intercept, the
same incoming wavefront, and the corresponding intersection on the object-facing
side of the sphere, the relation is

```
a = (y' - y_P')*Y' + (z' - z_P')*Z'
q = (y' - y_P')^2 + (z' - z_P')^2 - a^2
S = sqrt(R^2 - q)
C = R - S = q/(R + S)
OPD_R = H - N'*C
```

Here `q` is the squared perpendicular distance from the image centre to the ray, and
`R` is the sphere radius. The two intercepts must be evaluated on the same image
plane. Feder's meridional chief-ray convention gives `z_P' = 0`. The rationalized
form of `C` avoids subtracting two nearly equal lengths. For `q/R^2 << 1`,
`C = q/(2*R) + q^2/(8*R^3) + ...`.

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

A defocus and a tilt are what a displaced reference point produces. At `f/0.98` the
image-space numerical aperture is 0.5102, so a wave of defocus is about 4.5 um and
the measured `A` corresponds to an axial offset of

```
dz = 2*lambda*A/NA^2 = 3.5e-7 mm
```

about a third of a nanometre. The tilt at field 0.707 corresponds to a transverse
offset of `lambda*B/NA`, about 0.11 nm. Neither is physical; they are the accumulated
difference between locating the image point as `image_pt` in the final surface's frame
plus the image thickness, and propagating to the focal plane through the Feder trace.
The sensitivity is what makes sub-nanometre bookkeeping visible: at this aperture a
nanometre is 2e-4 waves.

For the contrast goals this is harmless. They use OPD differences between sheared
pupil points, where a residual of this size contributes about `1e-4` waves times the
shear as a fraction of the pupil, so of order `1e-6` waves. It would matter only to an
absolute wavefront comparison at the `1e-5` level, which is not what either quantity
is used for.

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

### What this gives the contrast goals

For `q < R^2`, differentiating the exact correction with respect to a construction
parameter `p` gives

```
d(OPD_R)/dp = dH/dp - C*dN'/dp
              - N'*[(dq/dp)/(2*S) - (C/S)*dR/dp]
```

The coefficient `-C/S` equals `1 - R/S`. Using `C/S` avoids cancellation when the
ray passes close to the image centre. The `dN'/dp` term vanishes for the current
fixed image-space index. Feder's Eq. (6.12) supplies the fixed-launch
`dH/dp` at fixed image-space index. The image intercept and direction derivatives
give `dq/dp` by the chain rule. The `dR/dp` term must follow RayOptics' construction
of the reference sphere from the chief-ray exit-pupil point to the image centre.
When the goal changes focus or re-aims rays through the stop, the derivative must
also include those changes.

The correction supplies a way to use Feder's derivatives for finite-sphere OPD.
The comparison checks aberration values on the sampled rays. A small correction
in waves does not establish a small derivative error. To assess the contrast
Jacobian, compare the analytic derivative of the OPD difference between each pair
of sheared pupil samples against a finite difference of that same RayOptics
quantity, with matching ray aiming, focus and reference-sphere updates. The
reported speedup for `dH/dp` has yet to be measured for these goals.

### Reference-sphere radius derivative

RayOptics constructs the sphere in the image-gap frame. Let `B` and `u` be the
chief-ray intercept and outgoing unit direction after the last optical surface,
and `I` the image centre including defocus. A dot denotes differentiation with
respect to the construction parameter.

```
E = B + s*u
v = I - E
R = norm(v)
dR/dp = (v/R) dot (I_dot - B_dot - s_dot*u - s*u_dot)
```

For `abs(u.y) >= 1e-14`, RayOptics uses `s = -B.y/u.y`, so
`s_dot = -(B_dot.y + s*u_dot.y)/u.y`. Obtain the transverse intercept and
direction derivatives from Feder's recursion at the last optical surface.
Recover the axial intercept derivative from the surface sag, including its
direct dependence on the parameter, and recover the axial direction derivative
from the unit-direction constraint. Express these derivatives in the image-gap
frame. The derivative of `I` includes image-plane motion and any chosen refocus.

For `abs(u.y) < 1e-14`, RayOptics uses the paraxial exit-pupil distance
`exp_dist` for `s`. Its derivative comes from the paraxial calculation.
The axial chief ray supplies no axis-crossing distance in this branch.

`FederWaveAberrationDerivative.referenceSphereRadiusDerivative` evaluates this
construction from the supplied chief-ray and image-centre data. It accepts the
paraxial distance and its derivative for the fallback branch. One result serves
every ray sharing the sphere for that parameter. Pass it to
`finiteSphereOpdDerivative`, or pass zero when holding the radius fixed.
`FederWaveAberration.finiteSphereCorrection` returns the optical path correction
to subtract from `H`, and `finiteSphereOpd` returns the corrected value.

Validate the radius derivative by rebuilding the RayOptics sphere at
`p + step` and `p - step` with the same aiming and focus policy. Compare
the central difference of the two radii with the analytic result.

### Feder's parameter set, and what else he differentiates

**For `H`, the set is complete.** The 1957 paper states the problem as the derivatives of
`H` with respect to "the system parameters (c, t, N)". The 1968 paper adds the conic and the
deformation series, and its Eq. (6.9) and Table II enumerate exactly five columns: `N`, `t`,
`c`, `K`, `A(j)`. All five are implemented, with the two end-media cases refused for the
reasons above. Nothing in either paper's treatment of `H` is missing.

**Glass is two continuous parameters, not a catalog choice.** Feder varies the index `N` and
the dispersion `D = delta N` freely, then keeps them inside the region where real glasses
exist with a boundary performance number, 1957 §"Glass choice": `N <= 1.9`, and `D` between
`D_min = 0.0225*N - 0.0262` and `D_max = 0.0785*N - 0.1093`, each violation penalised
cubically. That is the model-glass approach — optimise a fictitious glass, then substitute
the nearest real one.

The division of labour is worth noting. `N` is a parameter of `H`, and `dPi/dN = L`.
**`D` is not a parameter of `H` at all**: it appears only in the chromatic performance
number, which is Conrady's D-d method, `C = sum D*L - sum D*L_P`, so

```
dC/dD = L - L_P
```

the difference of ray lengths in that medium. No recursion is involved. Our optimizer picks
glasses from catalogs rather than varying them, so this is a capability Feder's scheme has
and ours does not, rather than a gap in what is implemented.

**The other performance numbers are differentiated too, and from quantities we already
have.** This is the useful part, because it reaches the constraints our optimizer does use:

| Performance number | Derivative | Needs |
| --- | --- | --- |
| Focal length, `f' = -y0/Y'` on the Par ray | `df'/f' = -dY'/Y'` | the Par ray's `dY'/dp` |
| Distortion, `E = F'/f' - 1`, `F' = y_P'*X0/Y0` | `dE = (1+E)*(dF'/F' - df'/f')`, `dF'/F' = [dy_P' + (Y_P'/X_P')*dl']/y_P'` | the principal ray's `dy_P'/dp` |
| Chromatic, `C = sum D*L - sum D*L_P` | `dC = sum D*dL - sum D*dL_P` | `dL/dp`, Table II's `L` row |
| Mechanical interference, `N*L >= delta` | `d(phi_B) = -3*N*(delta - N*L)^2*dL/w^3` | the same `dL/dp` |

Every one of those is the recursion's output or one row of Table II away from it. In
particular a focal-length constraint costs almost nothing beyond what stage 4 produces —
though note it is the sine-condition focal length on the Par ray, not the paraxial `efl`
that `GoalParax` reports. Same role, different quantity.

**Refocusing is reachable after all.** 1957 §"Focal length and distortion" supplies `dl'`
for the Par rule,

```
Y'*dl' = (y'/X')*(dY'/Y') - X'*dy'
```

with `dy'` and `dY'` from the recursion applied to the Par ray. Eq. (53) then gives the
refocused `dH`. Earlier notes here described refocusing as unimplemented and implied it
needed something not available; it needs only this and the recursion.

**What is not differentiated anywhere in the three papers:** `dL/dp` itself is listed in
Table II as a row but is not carried by the state vector of Eq. (6.3), so the three
performance numbers above that need it would require adding it — a fifth component, or a
separate scalar recursion. That is the one piece of plumbing the table implies and the
recursion as published does not provide.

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
   rather than answered; see *Where Eq. (47) does not reach*.

The review's correction to the launch-plane explanation is taken: the geometric segment
changes by `s/X0` and the net optical shift is `N0*s*X0`. The stage 2 table says so now.

Tests went from 12 to 18. The scope note stands: cumulative matrices and end-to-end
`dH/dp` including refocusing remain unverified, and are the next two stages.
