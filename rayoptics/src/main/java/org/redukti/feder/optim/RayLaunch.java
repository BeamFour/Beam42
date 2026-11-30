// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder.optim;

import org.redukti.feder.FederRays;
import org.redukti.rayoptics.raytr.RayPkg;

/** An immutable ray on Feder's launch plane, with x along the optical axis. */
public record RayLaunch(double y, double z, double dirX, double dirY,
                        double dirZ) {
    public RayLaunch {
        double norm = dirX * dirX + dirY * dirY
                + dirZ * dirZ;
        if (!Double.isFinite(y) || !Double.isFinite(z) || !(dirX > 0.0)
                || !(Math.abs(norm - 1.0) <= 1e-12))
            throw new IllegalArgumentException("launch requires a finite position and forward unit direction");
    }

    /**
     * Captures a ray traced on the starting RayOptics model. The launch plane is
     * launchDistance before the first surface vertex, in model units.
     * Use the same distance as the initial Feder system's surface 0 separation.
     */
    public static RayLaunch fromRayOptics(RayPkg trace, double launchDistance) {
        if (trace == null || trace.ray.size() < 2 || !Double.isFinite(launchDistance))
            throw new IllegalArgumentException("a baseline trace to the first surface is required");
        var intercept = trace.ray.get(1).p;
        var incident = trace.ray.get(0).d;
        // along is the signed distance back along the ray to the launch plane.
        double along = (-launchDistance - intercept.z) / incident.z;
        // RayOptics axes to Feder's: the optical axis is z there and x here, so
        // Feder x <- RayOptics z, Feder y <- RayOptics y, Feder z <- RayOptics x.
        // The launch plane is the Feder x origin, so the axial coordinate is not carried.
        return new RayLaunch(intercept.y + along * incident.y,
                intercept.x + along * incident.x, incident.z, incident.y, incident.x);
    }

    public void place(FederRays rays, int lane) {
        rays.set(lane, 0.0, y, z, dirX, dirY, dirZ);
    }
}
