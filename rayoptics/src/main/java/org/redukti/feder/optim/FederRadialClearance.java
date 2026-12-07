// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederSurface;
import org.redukti.feder.FederSystem;

/** Minimum axial clearance for one gap, over the common radial extent. */
public record FederRadialClearance(int surface, double radius, double minimum) {
    public FederRadialClearance {
        if (surface < 1 || !(radius > 0) || !Double.isFinite(radius * radius)
                || !(minimum > 0) || !Double.isFinite(minimum))
            throw new IllegalArgumentException("clearance requires an internal gap, positive radius and positive minimum");
    }

    /** Returns false for overlap, undefined sag, or an inconclusive interval bound. */
    public boolean allows(FederSystem system) {
        if (surface >= system.surfaces.length - 2)
            throw new IllegalArgumentException("clearance must lie between optical surfaces");
        var front = system.surfaces[surface];
        var back = system.surfaces[surface + 1];
        double end = radius * radius;
        return allows(front, back, 0.0, end, front.t, gap(front, back, end), 0);
    }

    private boolean allows(FederSurface front, FederSurface back, double lo, double hi,
                           double left, double right, int depth) {
        if (!Double.isFinite(left) || !Double.isFinite(right) || left <= minimum || right <= minimum)
            return false;
        // Bound d(gap)/du term by term, where u is squared radius.
        double frontLo = front.c / (2 * front.l(lo)), frontHi = front.c / (2 * front.l(hi));
        double backLo = back.c / (2 * back.l(lo)), backHi = back.c / (2 * back.l(hi));
        double lower = Math.min(backLo, backHi) - Math.max(frontLo, frontHi);
        double upper = Math.max(backLo, backHi) - Math.min(frontLo, frontHi);
        double loPower = lo, hiPower = hi;
        for (int i = 0; i < Math.max(front.a.length, back.a.length); i++) {
            double a = i < front.a.length ? front.a[i] : 0.0;
            double b = i < back.a.length ? back.a[i] : 0.0;
            double coefficient = (i + 2) * (b - a);
            lower += Math.min(coefficient * loPower, coefficient * hiPower);
            upper += Math.max(coefficient * loPower, coefficient * hiPower);
            loPower *= lo;
            hiPower *= hi;
        }
        loPower = Math.sqrt(lo);
        hiPower = Math.sqrt(hi);
        for (int i = 0; i < Math.max(front.odd.length, back.odd.length); i++) {
            double a = i < front.odd.length ? front.odd[i] : 0.0;
            double b = i < back.odd.length ? back.odd[i] : 0.0;
            double coefficient = (i + 1.5) * (b - a);
            lower += Math.min(coefficient * loPower, coefficient * hiPower);
            upper += Math.max(coefficient * loPower, coefficient * hiPower);
            loPower *= lo;
            hiPower *= hi;
        }
        if (!Double.isFinite(lower) || !Double.isFinite(upper))
            return false;
        if (lower >= 0 || upper <= 0
                || left + lower * (hi - lo) > minimum || right - upper * (hi - lo) > minimum)
            return true;
        if (depth == 20)
            return false;
        double mid = lo + 0.5 * (hi - lo);
        double center = gap(front, back, mid);
        return allows(front, back, lo, mid, left, center, depth + 1)
                && allows(front, back, mid, hi, center, right, depth + 1);
    }

    private static double gap(FederSurface front, FederSurface back, double u) {
        return front.t + back.sag(u) - front.sag(u);
    }
}
