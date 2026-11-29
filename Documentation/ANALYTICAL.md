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

**Decision: the per-surface frame.** Rays are transformed into the frame of the surface
being traced, so the vertex separation `t` of the printed transfer equations is zero and
the optical axis is z rather than Feder's x. The archived `jfotoptix` implementation made
the same choice and kept `t` in the expressions for readability, letting the compiler
eliminate it; that convention is worth repeating, since it is what makes the code checkable
against the paper.

With `t = 0`, the 1951 transfer equations (1) to (6) reduce to

```
e    = -(P . D)                      (1)
M1z  = z + e*Z                       (2)
M1^2 = (P . P) - e^2                 (3)
xi   = sqrt(Z^2 - c*(c*M1^2 - 2*M1z))      (4)  unchanged
L    = e + (c*M1^2 - 2*M1z)/(Z + xi)       (5)  unchanged
P1   = P + L*D                       (6)
```

so (1), (2), (3) and (6) lose terms and (4) and (5) stand as printed. Each departure from
the printed form is to be noted where it occurs.

**The trap this creates.** In Feder's global frame `t` appears *only* in the transfer
equations, which is why the 1968 paper can say that `dr/dt` comes from the transfer
partial alone and every other partial with respect to `t` vanishes. Zeroing `t` does not
remove the separation as a parameter — it moves it into the frame transform. The thickness
derivative is therefore taken at the transform step, not in the transfer equation. It is
the same quantity, `dPi/dt = N*X0`, in a different place in the code, and getting this
wrong yields a plausible but incorrect `VarThickness` column.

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

Marked **[transcribed]** where the printed form is legible, **[inferred]** where it is not
and the form below is reconstructed from the surrounding text and physics. Every inferred
equation needs checking against the page before it is implemented; they are collected in
*Items needing the printed page* at the end.

### Which trace to implement

**1968 §I-C**, not 1951 §B/§C and not 1957 §C. The 1968 paper carries its own complete
ray-tracing summary, Eqs. (1.6)–(1.24), and it is the better target for four reasons:

1. It covers the conic plus deformation surface directly. The 1951 equations have no conic
   at all and the 1957 recast does not add one, so either would need generalising by us —
   which defeats the point of following a published formulation.
2. It is the formulation the 1968 derivative equations differentiate. That pairing was the
   whole reason for implementing Feder's trace rather than differentiating ours, so using a
   different trace of his would reintroduce the problem in a smaller form.
3. The conic intersection is closed form, `L0 = D/[B + (B^2 - C*D)^(1/2)]`, with iteration
   needed only for the deformation. The 1951 treatment iterates for the whole asphere.
4. §I-C-(2) gives an explicit spherical simplification — `K = 1`, all `A(j) = 0`, after which
   `C = c1`, Eqs. (1.12)–(1.15) drop out, (1.16) is replaced by the simple normal
   `(1 - c*x1, -c*y1, -c*z1)` and (1.17) is unnecessary because `xi1 = (B^2 - C*D)^(1/2)`.
   That is both a fast path for spherical surfaces and a free cross-check: a surface with
   `K = 1` and zero coefficients must trace identically down both paths.

The 1951 and 1957 equations keep their place: 1951 as the derivation the 1968 summary omits
"to save space", and as the source of the two checks; 1957 as the definition of `H`, the
merit function and the structure of the derivatives. They are recorded below because the
derivations are what make the 1968 summary checkable.

### Conventions

Feder's optical axis is **x**; ours is **z**. The mapping is `x -> z`, `y -> y`, `z -> x`, so
his `s^2 = y^2 + z^2` is our `r^2 = x^2 + y^2`. Equations below are given in **Feder's axes**,
as printed, so that validation is line by line; the axis swap is applied once, in the code.

In the per-surface frame `t = 0`, as decided above. `t` is retained in the expressions for
readability.

| Symbol | Meaning |
| --- | --- |
| `(X, Y, Z)` | ray direction cosines, `X` along the axis |
| `(x, y, z)` | ray coordinates at the point of incidence |
| `c` | surface curvature |
| `t` | vertex separation from the previous surface (zero in our frame) |
| `N` | refractive index |
| `mu` | index ratio across the surface, `mu_1 = N/N_1`: the index *before* over the index *after* |
| `O^2` | `l^2 + m^2 + n^2` for the aspheric normal, which is not unity |
| `xi`, `xi'` | cosines of the angles of incidence and refraction |
| `L` | ray length between the two surfaces |
| `M` | vector from the surface vertex, perpendicular to the incident ray, terminating on it |
| `Sigma` | optical path from object to image plane; `Sigma_p` the same for the principal ray |
| `Pi` | the local change of optical path produced by perturbing a parameter |
| `H` | the characteristic function |

### Transfer — 1951 §B, Eqs (1)–(6) [transcribed]

```
e    = t*X - (x*X + y*Y + z*Z)                      (1)
M1x  = x + e*X - t                                  (2)
M1^2 = x^2 + y^2 + z^2 - e^2 + t^2 - 2*t*x          (3)
xi1  = [X^2 - c1*(c1*M1^2 - 2*M1x)]^(1/2)           (4)
L    = e + (c1*M1^2 - 2*M1x)/(X + xi1)              (5)
x1   = x + L*X - t,   y1 = y + L*Y,   z1 = z + L*Z  (6)
```

With `t = 0`, (1), (2), (3) and (6) lose terms; (4) and (5) stand as printed.

### Refraction — 1951 §C, Eqs (7)–(9) [transcribed]

```
xi1' = [1 - mu1^2*(1 - xi1^2)]^(1/2)                (7)
g1   = xi1' - mu1*xi1                               (8)
X1   = mu1*X - g1*c1*x1 + g1                        (9)
Y1   = mu1*Y - g1*c1*y1                             (9)
Z1   = mu1*Z - g1*c1*z1                             (9)
```

Eq. (9) is `mu*D + g*n`, with `n = (1 - c*x1, -c*y1, -c*z1)` the surface normal direction
numbers. The aspheric case below is the same equation with different direction numbers,
which is worth preserving in the implementation as one routine.

A locating plane — the entrance pupil, a focal plane — is an ordinary surface with `c = 0`
and `mu = 1`.

### Checks — 1951 Eqs (10)–(11) [transcribed]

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

### Surface forms

Spherical and even-deformation, 1951 §E Eq. (12) [transcribed]:

```
x = [1 - (1 - c^2*s^2)^(1/2)]/c + [A2*s^2 + A4*s^4 + ...] = f   (12)
```

with the first term always evaluated in the equivalent form

```
c*s^2 / [1 + (1 - c^2*s^2)^(1/2)]
```

which the paper requires because the printed form becomes indeterminate as `c` approaches
zero. Note the deformation series starts at `A2*s^2`, which is `coefs[0]` of
`EvenPolynomial`.

The conic term is not in the 1951 form at all: that paper represents a conic through the
deformation series. It arrives in 1968 Eqs. (1.1)–(1.3). The combined form our prescriptions
need is

```
u = y^2 + z^2                                       (1.1)
l = (1 - c^2*K*u)^(1/2)                             (1.2)
x = c*u/(1 + l) + sum_j A(j)*u^j                    (1.4)-(1.5)
```

1968 Eq. (1.3) also gives the identity `c*u/(1 + l) = (1 - l)/(c*K)`. The left form is the one
to use, for the same reason as the 1951 rationalisation: it stays finite as `c` approaches
zero, while the right has `c*K` in the denominator.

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
converts. The archived `jfotoptix` `Asphere` did the same thing, taking `K` in its
constructor and passing `k - 1` to its base.

Where the prescription supplies it: `[aspherical data]` row column 2 is the conic constant
(`AsphericalData.get_cc()` returns `data(1)`), so the Nikkor's `0` is a sphere, `K = 1`.

**The 1951 equations are the `K = 1` case.** Eqs. (12)–(15) as printed have no `K`, so taking
them literally would make conics unrepresentable. They must be implemented in their
`K`-generalised form, which is the single substitution `l = (1 - c^2*K*u)^(1/2)` — the
derivation of (13)–(15) uses only `K*c^2*u = 1 - l^2` and so carries over unchanged. This is
a departure from the printed 1951 form and is to be noted at the point of use, as the
traceability rule requires.

One further mapping detail, since it is easy to get wrong in the other direction: for an
`Even` asphere the importer offsets the coefficients by one, so the file's first coefficient
lands in `coefs[1]`, the `r^4` term, leaving `coefs[0]` zero; for `EvenA2` it does not.
Either way `A(j) = coefs[j-1]`, with `A(1)` the `u^1` term, but the file column is not the
array index.

### Aspheric intersection — 1951 §E [transcribed, with gaps]

Iterative. One step, from a point `(x0, y0, z0)` on the ray:

1. Intersect the ray with a nearby sphere of curvature `c` by Eqs. (1)–(6). The paper notes
   this sphere need not be the osculating sphere, and that an asphere can be imagined whose
   osculating sphere the ray never meets.
2. Compute `xbar0 = f(y0, z0)` by Eq. (12). The point `(xbar0, y0, z0)` lies on the asphere
   but not on the ray.
3. Normal direction numbers, after multiplying through by `(1 - c^2*s^2)^(1/2)`:

```
l = (1 - c^2*s^2)^(1/2)                                       (13)  [transcribed]
m = -y*[c + l*(2*A2 + 4*A4*s^2 + ...)]                        (14)  [transcribed]
n = -z*[c + l*(2*A2 + 4*A4*s^2 + ...)]                        (15)  [transcribed]
```

before scaling, the normal is proportional to `(1, -df/dy, -df/dz)` with
`-df/dy = -y*{c*(1 - c^2*s^2)^(-1/2) + 2*A2 + 4*A4*s^2 + ...}` and likewise in `z`; (13)–(15)
are that normal multiplied through by `(1 - c^2*s^2)^(1/2)`, which removes the negative
power.

4. Intersect the ray with the tangent plane at that point:

```
l0*(x - xbar0) + m0*(y - y0) + n0*(z - z0) = 0           [transcribed, unnumbered]
(x - x0)/X = (y - y0)/Y = (z - z0)/Z                     [transcribed, unnumbered]

x1 = G0*X + x0,  y1 = G0*Y + y0,  z1 = G0*Z + z0
G0 = l0*(xbar0 - x0) / (X*l0 + Y*m0 + Z*n0)              [transcribed]
```

5. Repeat with `(x1, y1, z1)` until `x_K` and `xbar_K` coincide. The paper reports about four
   iterations for seven-place accuracy "with even the wildest aspherics".

### Aspheric refraction — 1951 §E [transcribed]

Differs from the spherical case only because the normal is not a unit vector:

```
O^2     = l^2 + m^2 + n^2,   not 1
xibar1  = X*l + Y*m + Z*n
xibar1' = [O^2*(1 - mu1^2) + mu1^2*xibar1^2]^(1/2)
gbar1   = (xibar1' - mu1*xibar1)/O^2

X1 = mu1*X + gbar1*l
Y1 = mu1*Y + gbar1*m
Z1 = mu1*Z + gbar1*n
```

The bars mark these as distinct from the spherical quantities. `(l, m, n)` are the direction
numbers from the final iteration, and the `(x, y, z)` of that last iteration are the ones
used in transferring to the next surface.

Setting `O^2 = 1` reduces `xibar1'` to Eq. (7) and `gbar1` to Eq. (8), so the spherical and
aspheric refractions are one equation. That gives a free test: a surface whose deformation
coefficients are all zero must refract identically down both paths.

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

### Local path derivatives — 1968 §VI-C [transcribed]

With `W01 = N0*X0 - N1*X1`:

```
dPi/dN     = L
dPi/dt     = N*X0
dPi/dc     = W01*u / [l*(1 + l)]
dPi/dK     = W01*c*f^2 / (2*l)          f the conic sag; see note
dPi/dA(j)  = W01*u^j,    j = 1, 2, ...
```

Every one of these is `W01` times the axial displacement of the surface at the ray's own
intersection radius, which is how they were verified; see *Verified so far*. The `dPi/dK`
line came through the scan garbled and the form above is what reproduces the finite
difference — it is consistent with `W01 * d(sag)/dK` using `d(sag)/dK = c^3*u^2/(2*l*(1+l)^2)`,
but the printed form should be confirmed.

### Note on two different `K`s

The 1968 paper's `K` is `1 + k`, as above. The 1951 paper's aspheric contribution to the
image error coefficients (p. 635) uses `K` for the **fourth-order deformation coefficient**,
in the expansion `x = c*s^2/2 + (c^3/8 + K)*s^4 + ...`. The two are unrelated, and neither is
the conic constant. Three meanings for one letter across two papers and the modern
convention, so every use in the code states which it is.

### Items needing the printed page

The 1951 and 1957 equations above are confirmed against the papers. What remains is the
block that matters most, since it is now the implementation target:

1. **1968 §I, Eqs. (1.1)–(1.24)** — the surface definition and the whole ray-tracing
   summary. The scan is poor through this section and the shape is all I can read reliably:
   the transfer `zeta0`, `B`, `C`, `D`, `L0` and the intercepts; `u1` and `l1`; the
   deformation slope and Eqs. (1.12)–(1.15); the normal components (1.16); `W1`; and the
   refraction (1.24). In particular `C` reads as `c1*(K1*X0^2 + Y0^2 + Z0^2)`, which the
   spherical simplification `C = c1` corroborates, but the remaining terms of `B` and `D`
   and all of (1.12)–(1.17) need the page.
2. **1968 `dPi/dK`**, the printed form. The substance is settled, since the form in use
   reproduces the finite difference; it is the printed expression that is wanted for the
   record.

Item 1 blocks stage 1. Nothing is to be implemented from my reconstruction of it.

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
| `VarThickness` | `dPi/dt = N*X0`, then the recursion | neither part checked; a separation moves the whole downstream system, so it is a different family from a local surface displacement, and in the per-surface frame its derivative is taken at the frame transform |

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

1. **Feder's trace** (1968 §I-C), with the 1951 checks, validated surface by surface against
   the nine reference traces of the primary test case. The spherical simplification of
   §I-C-(2) first, then the conic, then the deformation — the Nikkor exercises all three,
   with one asphere on surface 1 and 29 spherical surfaces.
2. **`H`** (1957, Eq. 8) on the infinite sphere with the Par focal plane, as published.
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

- the per-surface frame, so `t = 0` in the transfer equations;
- the axis swap, Feder's `x` to our `z`;
- the indeterminacy-avoiding variants, 1951 Eq. (12)'s spherical term and 1968 Eq. (1.3)'s
  conic term;
- the `K`-generalisation of the 1951 aspheric equations (12)–(15);
- `K = cc + 1` at the prescription boundary.
