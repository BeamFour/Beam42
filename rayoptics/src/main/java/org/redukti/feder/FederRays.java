// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.feder;

import java.util.Arrays;

/**
 * A block of rays held as parallel arrays, one array per attribute.
 *
 * <p>No object per ray and none per segment. The reason is not only allocation: the
 * derivative recursion of Feder 1968 §VI builds its cumulative matrices from the image end
 * backwards, Eq. (6.8), and their elements are written in terms of the trace intermediates
 * at each surface, so a trace that means to be differentiated has to retain roughly twenty
 * numbers per ray per surface. That is the case where a segment object is the wrong shape.
 *
 * <p>The state here is what the trace carries between surfaces: the position relative to
 * the current surface's vertex and the direction after that surface. Intermediates needed
 * later by the derivatives are recorded separately, by {@link FederTrace}, so that a trace
 * run only to get ray coordinates does not pay for them.
 *
 * <p>Axes are Feder's: {@code x} along the optical axis, {@code y} and {@code z}
 * transverse.
 *
 * <p>A ray whose trace fails is marked invalid rather than removed, so that a block keeps
 * its indexing and a failure in one ray cannot disturb another. Values in an invalid lane
 * are not meaningful.
 */
public final class FederRays {

    /** Position at the current surface, in that surface's frame. */
    public final double[] x, y, z;
    /** Direction cosines after the current surface. */
    public final double[] dirX, dirY, dirZ;
    /** False once a ray has failed; its other values are then meaningless. */
    public final boolean[] valid;

    public final int size;

    public FederRays(int size) {
        this.size = size;
        this.x = new double[size];
        this.y = new double[size];
        this.z = new double[size];
        this.dirX = new double[size];
        this.dirY = new double[size];
        this.dirZ = new double[size];
        this.valid = new boolean[size];
        Arrays.fill(valid, true);
    }

    /** Sets one ray's starting position and direction. */
    public void set(int i, double px, double py, double pz,
                    double dirx, double diry, double dirz) {
        x[i] = px;
        y[i] = py;
        z[i] = pz;
        dirX[i] = dirx;
        dirY[i] = diry;
        dirZ[i] = dirz;
        valid[i] = true;
    }

    /** A single ray, which is the degenerate block and is useful for probes and tests. */
    public static FederRays of(double px, double py, double pz,
                               double dirx, double diry, double dirz) {
        FederRays rays = new FederRays(1);
        rays.set(0, px, py, pz, dirx, diry, dirz);
        return rays;
    }

    public void invalidate(int i) {
        valid[i] = false;
    }

    public int validCount() {
        int count = 0;
        for (boolean ok : valid)
            if (ok) count++;
        return count;
    }
}
