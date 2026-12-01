# AI Noct Nikkor 58mm f1.2 Reverse Engineered
## Surface Data
Note that where glass types are shown the refractive index and abbe number is as per assigned glass type

| ID  | Radius | Thickness | Diameter | nd  | vd  | Glass Make | Glass |
| --- | ---    | ---       | ---      | --- | --- | ---        | ---   |
| 1 | 85.33825939559385 | 6.6288121835165805 | 50.4875 | 1.795 | 45.31 | Hikari | J-LASF017 |
| 2 | 0.0 | 0.10001489596838839 | 50.4875 |  |  |  |
| 3 | 34.35655532941347 | 9.672381257764545 | 44.832 | 1.8485 | 43.79 | Hikari | J-LASFH22 |
| 4 | 73.22540582838549 | 1.5510533822817905 | 44.832 |  |  |  |
| 5 | 126.12739098373478 | 2.9383592714293276 | 42.169 | 1.74 | 28.3 | Ohara | S-TIH3 |
| 6 | 23.314307613828483 | 8.054996786075789 | 32.12841 |  |  |  |
| 7 | AS | 7.721312193740477 | 31.227 |  |  |  |
| 8 | -23.59542850159417 | 1.5760732273527784 | 31.445 | 1.74077 | 27.79 | Ohara | S-TIH13 |
| 9 | 301.43113454837544 | 8.071103331102645 | 40.2 | 1.788 | 47.49 | Hoya | TAF4 |
| 10 | -38.022011676571545 | 0.14920467733318893 | 40.2 |  |  |  |
| 11 | -404.26628536526863 | 5.9462370420944035 | 39.5 | 1.7725 | 49.62 | Hikari | J-LASF016 |
| 12 | -54.52212455467882 | 0.0 | 39.5 |  |  |  |
| 13 | 206.36940637611028 | 3.953138941671847 | 38.275 | 1.795 | 45.31 | Hikari | J-LASF017 |
| 14 | -100.72230908995145 | 37.96735467958088 | 38.275 |  |  |  |
## Aspherical Data
| ID  | Type | k   | P1 | P2 | P3 | P4 | P5 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1| EVEN | -1.5701857123988074 | 0.0 | 3.9786328736096415E-7 | -6.863424532603982E-10 | 1.6390159435414466E-12 | -1.1542058933368195E-15 |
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
| effective_focal_length |58.027
| back_focal_length | 38.135
| optical_invariant | 8.857
| object_distance | 1.0E10
| image_distance | 38.135
| power | 0.017
| pp1_H | 48.189
| ppk_H' | -19.892
| ffl_F | -9.838
| fno | 1.222
| enp_dist_P | 33.896
| enp_radius | 23.751
| exp_dist_P' | -38.689
| exp_radius | 31.514
| m | -0
| red | -1.7233306598048156E8
| n_obj | 1
| n_img | 1
| img_ht | 21.638
| obj_ang | 20.45
| obj_na | 0
| img_na | -0.409|
## Spot Analysis
| Field | Spot Mean Radius (µm) | Spot Max Radius (µm) |
| ---   | ---              | ---             |
 | Field(x=0.0, y=0.0) | 13.233 | 53.817|
 | Field(x=0.0, y=0.1) | 17.35 | 126.269|
 | Field(x=0.0, y=0.2) | 30.738 | 209.211|
 | Field(x=0.0, y=0.3) | 32.849 | 212.782|
 | Field(x=0.0, y=0.4) | 36.14 | 211.893|
 | Field(x=0.0, y=0.5) | 37.361 | 223.95|
 | Field(x=0.0, y=0.6) | 38.844 | 236.542|
 | Field(x=0.0, y=0.7) | 40.923 | 271.512|
 | Field(x=0.0, y=0.8) | 45.426 | 308.403|
 | Field(x=0.0, y=0.9) | 53.529 | 351.249|
 | Field(x=0.0, y=1.0) | 66.257 | 409.517|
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
* [Zemax file](./Noct-Nikkor-58mmf1.2.zmx)

Generated from `Noct-Nikkor-58mmf1.2.txt`, status **Accepted**

Report / Zemax file generated using [Beam42](https://github.com/BeamFour/Beam42) on 2026-12-01
