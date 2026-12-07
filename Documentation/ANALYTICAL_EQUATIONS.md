# Feder's equations, as implemented

Every formula the `org.redukti.feder` packages implement, transcribed from the papers and
tagged with its number, so that the code and this document can both be checked against the
printed page. Nothing here is reconstructed.

The design and scope are in [ANALYTICAL.md](ANALYTICAL.md). The measurements that validate
these formulas are in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md).

## Which trace to implement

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

## Conventions

Feder's optical axis is **x**; ours is **z**. The mapping is `x -> z`, `y -> y`, `z -> x`, so
his `s^2 = y^2 + z^2` is our `r^2 = x^2 + y^2`. Equations below are given in **Feder's axes**,
as printed, so that validation is line by line; the axis swap is applied once, in the code.

Positions are relative to the current surface's vertex and `t` is the separation to the
next, as the papers have it; see *Coordinate frame* in [ANALYTICAL.md](ANALYTICAL.md).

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

## The surface and the trace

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

## The optical path and H

### Optical path and H — 1957 §B, §C

```
H = Sigma_p - Sigma + N'*[(y' - y_p')*Y' + z'*Z']              (8)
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

#### Finite object distance — 1957 Appendix I

Eqs. (45) to (47) above are for an object at infinity. Appendix I gives the modifications
for a finite object distance. `alpha^-1` is the **signed** object distance from the pupil
plane, so `alpha` is negative for a real object in front of it, and `beta = H0*alpha` is
the field-angle tangent for object height `H0`.

```
X0^-2 = 1 + (beta - alpha*y0)^2 + alpha^2*z0^2                       (1.30)
Y0    = (beta - alpha*y0)*X0
Z0    = -alpha*z0*X0

p0'   = y0*Y0 + z0*Z0                                                (1.31)

Sigma = N0*L_-1 + sum_{K=0..F} N_K*L_K                               (1.32)
L_-1  = [2*beta*y0 - alpha*(y0^2 + z0^2)] / [X0^-1 + (1 + beta^2)^(1/2)]
```

An object at infinity has `alpha = 0`.

Three things to note about this group.

`L_-1` replaces `p0'` in the path sum rather than adding to it. At `alpha = 0` the two are
identical: the numerator becomes `2*beta*y0`, the denominator `2*(1 + beta^2)^(1/2)`, and
the quotient is `y0*Y0`, which is Eq. (45). Eq. (1.31) carries a `z0*Z0` term that Eq. (45)
does not, because `Z0` vanishes with `alpha`.

`L_-1` is the geometric distance from the object point to this ray's start point, less
the distance from the object to the launch-plane origin. That constant cancels in `H`.
Verified against that definition
directly: at an object distance of 1e3 mm the two agree to 1e-14 relative.

The rationalized denominator is the point of the form, not a tidying. At an object distance
of 1e10 mm the two path lengths being differenced agree to more digits than a double
carries, so computing `L_-1` from its definition returns **zero** on axis where Eq. (1.32)
returns the correct 4.5e-8 mm.

`FederWaveAberration.startTerms(rays, chief, objectDistance)` implements Eq. (1.32), taking
`beta` from the principal ray by inverting Eq. (1.30). The implementation requires
`x0 = 0`, as Appendix I does.

For RayOptics contrast optimization, Beam42 measures the axial distance
from the traced object point to the launch plane and evaluates Eq. (1.32)
for each captured launch. The object point can differ by field and
wavelength. These geometric launch terms are fixed during the solve, so
their derivatives with respect to the supported geometry variables are zero.

The 1957 paper writes the index ratio as `nu`; 1951 writes it as `mu`. Same quantity.

This block is superseded for implementation by 1968 §I-C, but it is the derivation that
makes the 1968 summary checkable, and `Sigma`, `H` and the path accumulation come from here.

Hamilton's theorem, which we are not using but which links the two pictures:

```
dH/dy' = N'*(y' - y_p'),    dH/dz' = N'*z'                     (7)   
```

### Derivatives of H — 1957 §§A–D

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

## Derivatives with respect to the parameters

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
how they were verified; see *Stages 1 to 4* in [ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md). Note `dPi/dK1` uses `f1`, which (1.18) has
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

## The finite reference sphere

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

### What this gives the contrast goals

**Beam42 extension to 1968 Eq. (6.12).** The finite-radius OPD comes from Feder's
1957 Eq. (4). Its analytic derivative combines Feder's derivative of `H` with the
chain rule for the finite-radius correction, including the radius derivative when supplied.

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

**Beam42 extension for the RayOptics reference sphere.**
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

### Shared image centre for polychromatic contrast

**Beam42 extension to 1957 Eq. (4) and 1968 Eq. (6.12).** To match RayOptics,
the contrast backend uses the reference-wavelength transverse image centre for
all wavelengths in a field, with a separate sphere radius for each wavelength.
The backend captures this geometry at setup and holds it fixed during the solve.

For each ray, use `y = y' - y_c` and `z = z' - z_c` for the supplied image
centre `(y_c, z_c)`. Compute `a = y*Y' + z*Z'`, `q = y^2 + z^2 - a^2`,
and `C = q/(R + sqrt(R^2 - q))` as above. With `Sigma` the optical path to
the image plane, `FederOptimizer.contrastPath` evaluates
`F = -Sigma + N'*(a - C)`. The pair's OPD in waves is
`(F_partner - F_reference)/lambda`. Any common optical path offset cancels.

For fixed launches, centre, radius and image-space index,
`FederOptimizer.contrastDerivative` uses
`dF/dp = -local + N'*(y*dY'/dp + z*dZ'/dp - dC/dp)`, where `local` is
the sum of direct optical path perturbations from 1968 Eq. (6.13).
The projected intercept motion in `da/dp` cancels the corresponding term
in `dSigma/dp`. The correction derivative is
`dC/dp = (y*dy/dp + z*dz/dp - a*da/dp)/sqrt(R^2 - q)`.

### Reference-wavelength contrast centering

**Beam42 merit-function extension using the paired OPD above.** Feder's ray
equations supply each raw paired OPD `D[b,i]` in waves. For each field, spatial
frequency and shear orientation, compute the mean from the reference band
`ref` using only its pupil quadrature weights `q_i`. Recompute this mean at
each trial and subtract it from every band in the block before applying the
merit weight `w[b,i]`.

```
mu = sum_i(q_i * D[ref,i]) / sum_i(q_i)
r[b,i] = sqrt(w[b,i]) * (D[b,i] - mu)
dmu/dp = sum_i(q_i * dD[ref,i]/dp) / sum_i(q_i)
dr[b,i]/dp = sqrt(w[b,i]) * (dD[b,i]/dp - dmu/dp)
```

The quadrature and merit weights are fixed during the solve. The reference
samples determine the offset even when their spectral merit weight is zero.
The common subtraction preserves differences between wavelengths. Contrast
balance consumes the centered, weighted rows and their derivatives.
`FederOptimizer.contrastOffsets` applies the same weighted mean to the raw
OPDs and to each analytic Jacobian column.

## Radial polynomial aspheres with odd and even powers

The Feder backend extends the 1968 transfer and refraction equations to
a conic plus a polynomial in $r=\sqrt{y^2+z^2}$. See Feder (1968),
[doi:10.1364/JOSA.58.001494](https://doi.org/10.1364/JOSA.58.001494).

### Coefficient convention

$A_n$ multiplies $r^n$. Feder's even deformation coefficient $A^{(j)}$
therefore corresponds to $A_{2j}$, since $u=r^2$. LensTool2's full RADIAL
coefficient array starts at $A_1$, but the documented Optical Bench RADIAL
input starts at $A_3$ and inserts zeros for $A_1$ and $A_2$. EVEN A2
supplies a quadratic coefficient explicitly. See
[LensTool2's coefficient ordering](LENSTOOL2.md#aspheric-coefficient-ordering-in-the-outputs).

### Intersection and local perturbation

Write the sag as $s(r)=s_{\mathrm{conic}}(r)+\sum_n A_n r^n$.
In the receiving surface's frame, the ray is
$\mathbf P(L)=\mathbf P_0+L\mathbf Q$ with $\mathbf Q=(X,Y,Z)$.
The intersection solves $g(L)=x(L)-s(r(L))=0$. With $B=s_r/r$ for $r>0$,

$$
g'(L)=X-B(yY+zZ),\qquad
L_{\mathrm{next}}=L+\frac{s(r)-x}{X-B(yY+zZ)}.
$$

The conic intersection supplies the initial estimate, as in Feder's
deformation iteration. For the unit surface normal $\boldsymbol\epsilon$
and incidence cosine $\xi=\boldsymbol\epsilon\cdot\mathbf Q$,
$1/g'=\epsilon_x/\xi$. Holding the incoming ray fixed, the direct
coefficient perturbation is

$$
\frac{\partial L}{\partial A_n}=\frac{r^n}{g'(L)},\qquad
\frac{\partial\mathbf P}{\partial A_n}=\mathbf Q\frac{r^n}{g'(L)}.
$$

The intersection derivative is singular at grazing incidence, where $g'=0$.

### Surface slope and normal derivatives

Keep the existing conic terms. For $r>0$, the polynomial adds:

| Quantity | Polynomial contribution |
| --- | --- |
| Sag $s$ | $\sum_n A_n r^n$ |
| Normal slope $B=s_r/r$ | $\sum_n n A_n r^{n-2}$ |
| Feder's $G=(1/r)\,dB/dr$ | $\sum_n n(n-2) A_n r^{n-4}$ |
| Direct sag sensitivity at fixed intercept | $\partial s/\partial A_n=r^n$ |
| Direct slope sensitivity at fixed intercept | $\partial B/\partial A_n=n r^{n-2}$ |

Let $\mathbf v=(y,z)$ and let $\mathsf H_s$ be the Hessian of the sag with
respect to $\mathbf v$. The unnormalized normal is
$\mathbf m=(1,-\nabla_\perp s)$, and its total coefficient derivative
includes both the motion of the intercept and the direct change of slope:

$$
D_{A_n}\mathbf m=
\left(0,-\mathsf H_s D_{A_n}\mathbf v-nr^{n-2}\mathbf v\right),\qquad
D_{A_n}\boldsymbol\epsilon=
\frac{(I-\boldsymbol\epsilon\boldsymbol\epsilon^{\mathsf T})
D_{A_n}\mathbf m}{\|\mathbf m\|}.
$$

For $n=2j$, the direct sag and slope sensitivities become $u^j$ and
$2j u^{j-1}$, matching the existing even-polynomial formulas. The local
shape perturbation still has three contributions: transfer into the
surface, refraction at it, and transfer out. The cumulative assembly of
1968 Eq. (6.9) uses those contributions in the usual way.

### Optical-axis limits

An $A_3r^3$ term gives a contribution to $G$ proportional to $1/r$,
while its contributions to the sag Hessian tend to zero. The refraction
matrix evaluates the odd contribution as $(Gu)e_i e_j$ for transverse
components $i,j$, with zero used on the axis. For
$\mathbf e=\mathbf v/r$ and $r>0$, one polynomial term gives

$$
\nabla_\perp^2(A_n r^n)
=nA_n r^{n-2}\left[I+(n-2)\mathbf e\mathbf e^{\mathsf T}\right].
$$

At $r=0$ the limit is zero for $n\ge3$ and $2A_2I$ for the quadratic
term. Supporting $A_2$ also changes the vertex curvature used in
paraxial calculations from $c$ to $c+2A_2$. A nonzero $A_1r$ produces a
cusp with no unique vertex normal. At $A_1=0$, varying $A_1$ still has no
defined on-axis normal sensitivity. The Feder RADIAL implementation starts
at $A_3$.

The optical-path derivative uses $W_{01}r^n$ in Eq. (6.13). The
optimizer uses the same sag sensitivity for edge gaps. The existing
even-power terms retain their original representation and evaluation.

## Limits of the published formulas

### Note on two different `K`s

The 1968 paper's `K` is `1 + k`, as above. The 1951 paper's aspheric contribution to the
image error coefficients (p. 635) uses `K` for the **fourth-order deformation coefficient**,
in the expansion `x = c*s^2/2 + (c^3/8 + K)*s^4 + ...`. The two are unrelated, and neither is
the conic constant. Three meanings for one letter across two papers and the modern
convention, so every use in the code states which it is.

### Where Eq. (47) does not reach

Eq. (47) is stated "with the first index equal to unity". Two consequences, both handled
rather than assumed away:

- **Beam42 extension to 1957 Eq. (47) and 1968 Eq. (5.1).**
  `FederWaveAberration.opticalPath` multiplies the geometric launch term by the
  fixed launch-space index. At unit index this reduces to Feder's expression.
- `dPi/dN = L` of Eq. (6.13) is then incomplete for the **launch space only**, since the
  path from the incoming wavefront is weighted by that same index and so carries a `p0'`
  term the expression omits. `FederPathDerivatives.wrtIndex` rejects surface 0 rather than
  returning the shorter answer. Every other space is unaffected.

The object distance is **not** a third such gap, though it was taken for one here at first.
Eqs. (45) to (47) are stated for an object at infinity, but Feder gives the finite-object
form in Appendix I, transcribed above as
[Eqs. (1.30) to (1.32)](#finite-object-distance--1957-appendix-i). It is exact
and better conditioned than the second-order correction that stood here before it was
found. That matters in practice because a model standing an infinite conjugate off as a
large number — `1e10` mm, in ray-optics — does have a curved incoming wavefront, worth
`7.8e-5` waves at the edge of an f/0.95 pupil; using Eq. (1.32) is what takes agreement
with ray-optics' own OPD from `1e-5` to `1e-9` waves. See
[ANALYTICAL_RESULTS.md](ANALYTICAL_RESULTS.md).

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

### What is not reproduced here

The cited equations have been checked against the three papers. Two blocks are
referred to rather than reproduced, because they are large tables and the implementation
will transcribe them cell by cell with the citation attached:

- **1968 Table I** — every element of the transfer and refraction matrices `T` and `R`.
- **1968 Table II** — the direct perturbation terms for `N0`, `t0`, `c1`, `K1` and `A1(j)`,
  including the `a_i`, `b_i`, `d_i`, `M` and `V` factors.

Also not reproduced, and not needed: the 1957 merit-function performance numbers beyond
`H` (chromatic by Conrady D−d, distortion, mechanical interference, glass choice), the 1951
third-order coefficient apparatus, and 1968 §§II–III in their unreduced form, which are the
derivations behind Tables I and II.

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
