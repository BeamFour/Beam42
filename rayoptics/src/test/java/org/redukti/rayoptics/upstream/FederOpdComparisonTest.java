// This code is part of Beam42 project (https://github.com/BeamFour/Beam42)
// Copyright 2025-2026 by Dibyendu Majumdar
// License GPL v3
package org.redukti.rayoptics.upstream;

import org.junit.jupiter.api.Test;
import org.redukti.rayoptics.analysis.WavefrontAberrationAnalysis;
import org.redukti.rayoptics.optical.OpticalModel;
import org.redukti.rayoptics.raytr.TraceOptions;
import org.redukti.rayoptics.seq.SurfaceData;
import org.redukti.rayoptics.specs.FieldSpec;
import org.redukti.rayoptics.specs.ImageKey;
import org.redukti.rayoptics.specs.PupilSpec;
import org.redukti.rayoptics.specs.ValueKey;
import org.redukti.rayoptics.specs.WvlSpec;
import org.redukti.rayoptics.specs.WvlWt;
import org.redukti.rayoptics.util.Pair;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FederOpdComparisonTest {
    @Test
    void usesReferenceGeometryWhenTheLastFanIsAtAnotherWavelength() {
        var model = new OpticalModel();
        var spec = model.optical_spec;
        spec.pupil = new PupilSpec(spec, new Pair<>(ImageKey.Image, ValueKey.Fnum), 4.0);
        spec.fov = new FieldSpec(spec, new Pair<>(ImageKey.Object, ValueKey.Angle),
                8.0, new double[]{0.0, 1.0}, true, false);
        double reference = 587.5618;
        double last = 486.1327;
        spec.wvls = new WvlSpec(new WvlWt[]{new WvlWt(reference, 1.0), new WvlWt(last, 1.0)}, 0);
        model.radius_mode = true;
        var sequence = model.seq_model;
        sequence.gaps.get(0).thi = 1e10;
        sequence.add_surface(new SurfaceData(50.0, 5.0).max_aperture(15.0).rindex(1.5168, 64.17));
        sequence.add_surface(new SurfaceData(-50.0, 48.0).max_aperture(15.0));
        sequence.do_apertures = false;
        model.update_model();

        int fieldIndex = 1;
        var fan = WavefrontAberrationAnalysis.eval_opd_fan(model, fieldIndex, 1, 9,
                false, new TraceOptions()).fans.get(0);
        assertEquals(last, spec.fov.fields[fieldIndex].chief_ray.chief_ray.wvl);
        var geometry = FederOpdComparison.referenceGeometry(model, fieldIndex);
        assertEquals(reference, geometry.chief_ray_pkg.chief_ray.wvl);
        double[] expected = fan.fan_y.stream().mapToDouble(Double::doubleValue).toArray();
        assertEquals(9, expected.length);
        assertArrayEquals(expected, FederOpdComparison.evaluate(model, fan, geometry, null), 1e-8);
    }
}
