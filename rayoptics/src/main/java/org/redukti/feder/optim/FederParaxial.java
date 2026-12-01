// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederPerturbation;
import org.redukti.feder.FederSystem;

/** First-order limit of the centered Feder trace for a unit-height parallel ray. */
record FederParaxial(double reducedSlope, double slopeDerivative,
                     double stopHeight, double stopDerivative) {
    static FederParaxial trace(FederSystem system, int stop,
                               FederPerturbation.Parameter parameter) {
        double y = 1.0, q = 0.0;
        double dy = 0.0, dq = 0.0;
        double stopHeight = 0.0, stopDerivative = 0.0;
        int surface = parameter == null ? -1 : parameter.surface();
        // The image plane adds no power. Its spacing does not affect these goals.
        for (int i = 1; i < system.surfaces.length - 1; i++) {
            var previous = system.surfaces[i - 1];
            var current = system.surfaces[i];
            double dnBefore = parameter instanceof FederPerturbation.Index && surface == i - 1 ? 1 : 0;
            double dnAfter = parameter instanceof FederPerturbation.Index && surface == i ? 1 : 0;
            double dt = parameter instanceof FederPerturbation.Separation && surface == i - 1 ? 1 : 0;
            double dc = parameter instanceof FederPerturbation.Curvature && surface == i ? 1 : 0;
            double distance = previous.t / previous.n;
            y += distance * q;
            dy += distance * dq + (dt - distance * dnBefore) * q / previous.n;
            double indexChange = current.n - previous.n;
            double power = indexChange * current.c;
            double dPower = (dnAfter - dnBefore) * current.c + indexChange * dc;
            q -= power * y;
            dq -= power * dy + dPower * y;
            if (i == stop) {
                stopHeight = y;
                stopDerivative = dy;
            }
        }
        return new FederParaxial(q, dq, stopHeight, stopDerivative);
    }

    double focalLength(double imageIndex) {
        return -imageIndex / reducedSlope;
    }

    double fNumber(double marginalHeight) {
        return stopHeight == 0.0 ? Double.NaN
                : -Math.abs(stopHeight) / (2 * marginalHeight * reducedSlope);
    }

    double focalLengthDerivative(double imageIndex) {
        return -focalLength(imageIndex) * slopeDerivative / reducedSlope;
    }

    double fNumberDerivative(double marginalHeight) {
        return -Math.signum(stopHeight) * stopDerivative / (2 * marginalHeight * reducedSlope)
                - fNumber(marginalHeight) * slopeDerivative / reducedSlope;
    }
}
