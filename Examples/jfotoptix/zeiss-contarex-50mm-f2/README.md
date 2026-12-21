# Carl Zeiss Contarex 50mm f2 Planar
## Patent Information
| Country | Patent Number | Example | Year of Application | Inventors | Organisation | Link |
| ---     | ---           | ---     | ---                 | ---       | ---          | ---  |
|US | US2927507 | EX 1 | 1957 | Berger Johannes | Carl Zeiss AG | [link](https://patents.google.com/patent/US2927507A/en) |
## Surface Data
Note that where glass types are shown the refractive index and abbe number is as per assigned glass type

| ID  | Radius | Thickness | Diameter | nd  | vd  | Glass Make | Glass |
| --- | ---    | ---       | ---      | --- | --- | ---        | ---   |
| 1 | 31.89125 | 3.2805 | 31.24 | 1.744 | 44.9 | Hoya | LAF2 |
| 2 | 72.431 | 0.0995 | 30.64 |  |  |  |
| 3 | 18.7246 | 5.567 | 25.22 | 1.62041 | 60.34 | Hoya | BACD16 |
| 4 | 0.0 | 1.0935 | 25.22 | 1.57501 | 41.31 | SUMITA | LF7 |
| 5 | 12.605 | 6.61075 | 18.66 |  |  |  |
| 6 | AS | 6.61075 | 16.514 |  |  |  |
| 7 | -15.5296 | 1.491 | 15.96 | 1.72825 | 28.32 | Hoya | E-FD10 |
| 8 | -703.76 | 5.7655 | 21.54 | 1.744 | 44.9 | Hoya | LAF2 |
| 9 | -20.8589 | 0.0995 | 21.54 |  |  |  |
| 10 | 693.7 | 4.2745 | 28.1 | 1.744 | 44.9 | Hoya | LAF2 |
| 11 | -39.0099 | 34.8937 | 28.62 |  |  |  |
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
| effective_focal_length |50
| back_focal_length | 35.005
| optical_invariant | 5.281
| object_distance | 1.0E10
| image_distance | 35.005
| power | 0.02
| pp1_H | 27.629
| ppk_H' | -14.995
| ffl_F | -22.371
| fno | 2.108
| enp_dist_P | 19.969
| enp_radius | 11.862
| exp_dist_P' | -23.93
| exp_radius | 14.009
| m | -0
| red | -1.9999829095464566E8
| n_obj | 1
| n_img | 1
| img_ht | 22.262
| obj_ang | 24
| obj_na | 0
| img_na | -0.237|
## Spot Analysis
| Field | Spot Mean Radius (µm) | Spot Max Radius (µm) |
| ---   | ---              | ---             |
 | Field(x=0.0, y=0.0) | 8.948 | 30.01|
 | Field(x=0.0, y=0.1) | 11.366 | 58.288|
 | Field(x=0.0, y=0.2) | 14.67 | 71.403|
 | Field(x=0.0, y=0.3) | 18.747 | 89.374|
 | Field(x=0.0, y=0.4) | 24.248 | 102.784|
 | Field(x=0.0, y=0.5) | 28.807 | 114.257|
 | Field(x=0.0, y=0.6) | 33.236 | 116.199|
 | Field(x=0.0, y=0.7) | 37.526 | 141.261|
 | Field(x=0.0, y=0.8) | 43.646 | 189.327|
 | Field(x=0.0, y=0.9) | 52.95 | 239.643|
 | Field(x=0.0, y=1.0) | 65.723 | 298.489|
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
* [Zemax file](./US002927507_Example01.zmx)

Generated from `US002927507_Example01.txt`, status **Candidate**

Report / Zemax file generated using [Beam42](https://github.com/BeamFour/Beam42) on 2026-12-21
