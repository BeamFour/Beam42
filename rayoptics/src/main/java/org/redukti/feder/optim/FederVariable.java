// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSurface;

import java.util.Arrays;
import java.util.Objects;

/** An independent Feder parameter and its change per unit solver coordinate. */
public record FederVariable(FederPerturbation.Parameter parameter, double scale) {
    public FederVariable {
        Objects.requireNonNull(parameter);
        if (!(scale > 0.0) || !Double.isFinite(scale))
            throw new IllegalArgumentException("variable scale must be positive and finite");
    }

    void validate(int image) {
        int s = parameter.surface();
        if (s < 0 || s >= image)
            throw new IllegalArgumentException("variable surface is outside the optical system");
        if (parameter instanceof FederPerturbation.Separation)
            return;
        if (s == 0 || (parameter instanceof FederPerturbation.Index && s == image - 1))
            throw new IllegalArgumentException("shape and index variables must be inside the lens");
        if (parameter instanceof FederPerturbation.Deformation d && d.j() < 2)
            throw new IllegalArgumentException("deformation order must be at least 2");
    }

    double value(FederSurface surface) {
        if (parameter instanceof FederPerturbation.Curvature) return surface.c;
        if (parameter instanceof FederPerturbation.Conic) return surface.k;
        if (parameter instanceof FederPerturbation.Separation) return surface.t;
        if (parameter instanceof FederPerturbation.Index) return surface.n;
        if (parameter instanceof FederPerturbation.OddDeformation d) {
            int i = (d.power() - 3) / 2;
            return i < surface.odd.length ? surface.odd[i] : 0.0;
        }
        int i = ((FederPerturbation.Deformation) parameter).j() - 2;
        return i < surface.a.length ? surface.a[i] : 0.0;
    }

    FederSurface withValue(FederSurface surface, double value) {
        double c = surface.c, k = surface.k, t = surface.t, n = surface.n;
        double[] a = surface.a, odd = surface.odd;
        if (parameter instanceof FederPerturbation.Curvature) c = value;
        else if (parameter instanceof FederPerturbation.Conic) k = value;
        else if (parameter instanceof FederPerturbation.Separation) t = value;
        else if (parameter instanceof FederPerturbation.Index) n = value;
        else if (parameter instanceof FederPerturbation.OddDeformation d) {
            int i = (d.power() - 3) / 2;
            odd = Arrays.copyOf(odd, Math.max(odd.length, i + 1));
            odd[i] = value;
        } else {
            int i = ((FederPerturbation.Deformation) parameter).j() - 2;
            a = Arrays.copyOf(a, Math.max(a.length, i + 1));
            a[i] = value;
        }
        return new FederSurface(c, k, a, odd, t, n);
    }
}
