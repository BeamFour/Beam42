# Olympus Zuiko 50mm F1.2
## Patent Information
| Country | Patent Number | Example | Year of Application | Inventors | Organisation | Link |
| ---     | ---           | ---     | ---                 | ---       | ---          | ---  |
|US | US4099843 | EX 6 | 1976 | Toshihiro Imai | Olympus Corp | [link](https://patents.google.com/patent/US4099843A/en) |
## Surface Data
Note that where glass types are shown the refractive index and abbe number is as per assigned glass type

| ID  | Radius | Thickness | Diameter | nd  | vd  | Glass Make | Glass |
| --- | ---    | ---       | ---      | --- | --- | ---        | ---   |
| 1 | 41.0855 | 5.11 | 41.82 | 1.83481 | 42.72 | Ohara | LAH55 |
| 2 | 189.501 | 0.095 | 41.82 |  |  |  |
| 3 | 27.4415 | 5.39 | 37.96 | 1.834 | 37.17 | Ohara | LAH60 |
| 4 | 40.705 | 1.44 | 34.22 |  |  |  |
| 5 | 63.1595 | 1.645 | 34.22 | 1.72825 | 28.46 | Ohara | PBH10 |
| 6 | 17.152 | 8.268 | 27.82 |  |  |  |
| 7 | AS | 8.707 | 27.475 |  |  |  |
| 8 | -16.4095 | 1.555 | 27.6 | 1.84666 | 23.89 | Ohara | PBH53 |
| 9 | -52.8845 | 5.745 | 34.36 | 1.6779 | 55.34 | Ohara | LAL12 |
| 10 | -23.831 | 0.095 | 36.08 |  |  |  |
| 11 | -81.7085 | 5.475 | 38.37 | 1.7725 | 49.6 | Ohara | LAH66 |
| 12 | -28.7585 | 0.095 | 38.37 |  |  |  |
| 13 | 87.025 | 2.91 | 34.87 | 1.79952 | 42.24 | Ohara | LAH52 |
| 14 | -217.749 | 37.21034 | 34.87 |  |  |  |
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
| effective_focal_length |49.988
| back_focal_length | 37.31
| optical_invariant | 8.844
| object_distance | 1.0E10
| image_distance | 37.31
| power | 0.02
| pp1_H | 47.883
| ppk_H' | -12.677
| ffl_F | -2.105
| fno | 1.2
| enp_dist_P | 27.321
| enp_radius | 20.835
| exp_dist_P' | -47.508
| exp_radius | 35.394
| m | -0
| red | -2.0004935149933323E8
| n_obj | 1
| n_img | 1
| img_ht | 21.219
| obj_ang | 23
| obj_na | 0
| img_na | -0.417|
## Spot Analysis
| Field | Spot Mean Radius (µm) | Spot Max Radius (µm) |
| ---   | ---              | ---             |
 | Field(x=0.0, y=0.0) | 30.162 | 109.963|
 | Field(x=0.0, y=0.1) | 33.956 | 108.445|
 | Field(x=0.0, y=0.2) | 56.055 | 227.332|
 | Field(x=0.0, y=0.3) | 74.742 | 279.935|
 | Field(x=0.0, y=0.4) | 86.545 | 278.478|
 | Field(x=0.0, y=0.5) | 93.455 | 325.832|
 | Field(x=0.0, y=0.6) | 99.114 | 406.22|
 | Field(x=0.0, y=0.7) | 106.774 | 498.681|
 | Field(x=0.0, y=0.8) | 114.14 | 542.667|
 | Field(x=0.0, y=0.9) | 118.795 | 534.759|
 | Field(x=0.0, y=1.0) | 113.619 | 456.052|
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
* [Zemax file](./US004099843_Example06.zmx)

Generated from `US004099843_Example06.txt`, status **TODO**

Report / Zemax file generated using [Beam42](https://github.com/BeamFour/Beam42) on 2026-12-21
