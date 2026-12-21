## Surface Data
Note that where glass types are shown the refractive index and abbe number is as per assigned glass type

| ID  | Radius | Thickness | Diameter | nd  | vd  | Glass Make | Glass |
| --- | ---    | ---       | ---      | --- | --- | ---        | ---   |
| 1 | 33.79 | 4.5 | 30.82 | 1.78472 | 25.7 | Hoya | FD11 |
| 2 | 130.283 | 0.15 | 30.82 |  |  |  |
| 3 | 21.458 | 6.59 | 26.08 | 1.60311 | 60.69 | Hoya | BACD14 |
| 4 | 349.306 | 1.3 | 26.08 | 1.78472 | 25.72 | Hoya | FD110 |
| 5 | 14.989 | 6.97 | 19.78 |  |  |  |
| 6 | AS | 6.03 | 18.847 |  |  |  |
| 7 | -15.134 | 1.65 | 20.92 | 1.72825 | 28.46 | Ohara | PBH10 |
| 8 | -490.538 | 5.6 | 24.18 | 1.8061 | 40.95 | Ohara | LAH53 |
| 9 | -20.316 | 0.15 | 25.0 |  |  |  |
| 10 | 246.577 | 3.23 | 26.14 | 1.8061 | 40.95 | Ohara | LAH53 |
| 11 | -48.685 | 37.805 | 26.14 |  |  |  |
## Layouts
![Layout Elements](./layoutonly.svg)
![Layout](./layout.svg)
## Spot Diagrams
![Spot Diagram Field 0.0](./spot.svg)
![Spot Diagram Field 0.7](./spot-semi-skew.svg)
![Spot Diagram Field 1.0](./spot-skew.svg)
## Paraxial Parameters
| parameter | value |
| ---       | ---   |
| effective_focal_length |51.84
| back_focal_length | 37.856
| optical_invariant | 5.915
| object_distance | 1.0E10
| image_distance | 37.856
| power | 0.019
| pp1_H | 30.662
| ppk_H' | -13.984
| ffl_F | -21.178
| fno | 1.86
| enp_dist_P | 24.031
| enp_radius | 13.935
| exp_dist_P' | -21.538
| exp_radius | 15.979
| m | -0
| red | -1.9289949336647218E8
| n_obj | 1
| n_img | 1
| img_ht | 22.005
| obj_ang | 23
| obj_na | 0
| img_na | -0.269|
## Spot Analysis
| Field | Spot Mean Radius (µm) | Spot Max Radius (µm) |
| ---   | ---              | ---             |
 | Field(x=0.0, y=0.0) | 12.789 | 40.364|
 | Field(x=0.0, y=0.1) | 16.295 | 75.103|
 | Field(x=0.0, y=0.2) | 26.467 | 133.284|
 | Field(x=0.0, y=0.3) | 41.766 | 209.859|
 | Field(x=0.0, y=0.4) | 51.304 | 237.313|
 | Field(x=0.0, y=0.5) | 54.767 | 212.489|
 | Field(x=0.0, y=0.6) | 57.649 | 202.138|
 | Field(x=0.0, y=0.7) | 59.006 | 222.074|
 | Field(x=0.0, y=0.8) | 62.488 | 269.075|
 | Field(x=0.0, y=0.9) | 66.332 | 295.985|
 | Field(x=0.0, y=1.0) | 70.063 | 295.904|
## Polychromatic Geometric MTF
![Polychromatic Geometrical MTF](./mtf.svg)
* 10=red,30=blue,50=black cycles/mm
* Solid lines represent sagittal, dashed lines tangential
* To generate above, MTFs for wavelengths 587.5618(d), 486.1327(F), 656.2725(C) were calculated across 10 fields, and then averaged
## Polychromatic Geometric MTF (Weighted)
![Polychromatic Geometrical MTF Weighted](./mtf-w.svg)
* 10=red,30=blue,50=black cycles/mm
* Solid lines represent sagittal, dashed lines tangential
* To generate above, MTFs for wavelengths 587.5618(d) wt(1.0), 656.2725(C) wt(0.475), 546.074(e) wt(0.98), 486.1327(F) wt(0.49), 435.8343(g) wt(0.15) were calculated across 10 fields, and then combined using weighted average
## Resources
* [OpticalBench Compatible Data File, tab delimited](./prescription.txt)
* [Zemax file](./US004728179_ExampleMLP.zmx)

Generated from `US004728179_ExampleMLP.txt`, status **TODO**

Report / Zemax file generated using [Beam42](https://github.com/BeamFour/Beam42) on 2026-12-21
