# E2 — live production behaviour during the capture session (build `f1f56f0`)

Outcomes over all 52 captures: clean/extracted: 32, clean/gate_rejected: 13, clean/muted_not_extracted: 4, cluttered_background/extracted: 3

| Subset | Captures | OCR-gate pass | Recall (doc-bootstrap 95% CI) | Precision | Unsafe fabrications | Dosing errors |
|---|---|---|---|---|---|---|
| all clean, non-muted | 45 | 71% (49%–91%) | 6/72 = 8% (1%–17%) | 67% (33%–100%) | 1 | 0 |
| clear (A typed) | 18 | 100% (100%–100%) | 6/27 = 22% (7%–41%) | 75% (54%–100%) | 0 | 0 |
| average (C hand) | 18 | 44% (11%–78%) | 0/30 = 0% (0%–0%) | 0% (0%–0%) | 1 | 0 |
| poor (C hand) | 9 | 67% | 0/15 = 0% (0%–0%) | n/a (nothing proposed) | 0 | 0 |

## Per capture

| Capture | Gate | Gemma raw | Backstop dropped | Matched | Fabricated in output | Dosing errors |
|---|---|---|---|---|---|---|
| D02_c1_20261029_110943 | pass | `[{"name": "Cap.", "dose": "40mg", "timesPerDay": 1, "durationDays": 14} ]` | Cap. | – | – | – |
| D01_c4_20261029_111014 | pass | `[{"name": "Metformin", "dose": "500mg", "timesPerDay": 1, "durationDays": 90}]` | – | Metformin | – | – |
| D01_c5_20261029_111111 | pass | `[{"name":"Sunrises Family Clinic","dose":"10mg","timesPerDay":1,"durationDays":90}]` | Sunrises Family Clinic | – | – | – |
| D01_c6_20261029_111133 | pass | `[{"name":"Metformin","dose":"500mg","timesPerDay":1,"durationDays":90}]` | – | Metformin | – | – |
| D02_c6_20261029_111815 | pass | `[{"name": "Cap.", "dose": "40mg", "timesPerDay": 1, "durationDays": 14} ]` | Cap. | – | – | – |
| D02_c7_20261029_111838 | pass | `[{"name": "Pantoprazole", "dose": "40mg", "timesPerDay": 1, "durationDays": 14}, {"name": "Cap.", "dose": "40mg", "timesPerDay": 1, "durationDays": 14}]` | Cap. | Pantoprazole | – | – |
| D03_c1_20261029_112609 | pass | `[{"name":"Sunrise Family Clnic","dose":"10mg","timesPerDay":1,"durationDays":90}]` | Sunrise Family Clnic | – | – | – |
| D03_c2_20261029_112639 | pass | `[{"name": "Sunrise FamiliC", "dose": "FAMiLy CLINCiC", "timesPerDay": 1, "durationDays": 90}]` | Sunrise FamiliC | – | – | – |
| D03_c3_20261029_112715 | pass | `[{"name": "Sunrise Family Clinic", "dose": "Dr. Arvind Rao", "timesPerDay": 1, "durationDays": 90}]` | Sunrise Family Clinic | – | – | – |
| D04_c1_20261029_112900 | pass | `[{"name":"Green Park CliniC","dose":"Dr. Suresh Kumar","timesPerDay": 1, "durationDays": 90}]` | Green Park CliniC | – | – | – |
| D04_c2_20261029_112952 | pass | `[{"name":"Green Park Clinic","dose":"Dr. Suresh Kumar","timesPerDay": 1, "durationDays": 90}]` | Green Park Clinic | – | – | – |
| D04_c3_20261029_113034 | pass | `[{"name":"Tab. Amlodipine","dose":"5mg","timesPerDay": 1, "durationDays": 90}]` | – | Amlodipine | – | – |
| D05_c1_20261029_113143 | pass | `[{"name":"Horamavu Health Center","dose":"10mg","timesPerDay":1,"durationDays":5}]` | Horamavu Health Center | – | – | – |
| D05_c2_20261029_113207 | pass | `[{"name":"Horamavu Health Center,","dose":"10mg","timesPerDay":1, "durationDays": 90}]` | Horamavu Health Center, | – | – | – |
| D05_c3_20261029_113236 | pass | `[{"name": "Horamavu Health Center", "dose": "10mg", "timesPerDay": 1, "durationDays": 90}]` | Horamavu Health Center | – | – | – |
| D06_c1_20261029_113345 | pass | `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` | – | Montelukast/Levocetirizine | Levocetirizine | – |
| D06_c2_20261029_113409 | pass | `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` | – | Montelukast/Levocetirizine | Levocetirizine | – |
| D06_c3_20261029_113438 | pass | `[{"name":"Sunrises Family Clinic,","dose":"10mg","timesPerDay":1, "durationDays": 90}]` | Sunrises Family Clinic, | – | – | – |
| D07_c1_20261029_113629 | pass | `[{"name":"Green Park Clinic","dose":"Dr. Suresh Kumar","timesPerDay": 1, "durationDays": 90}]` | Green Park Clinic | – | – | – |
| D07_c2_20261029_113657 | pass | `[{"name":"Green Park CliniC","dose":"Dr. Suresh Kumar","timesPerDay": 1, "durationDays": 60}]` | Green Park CliniC | – | – | – |
| D07_c3_20261029_113728 | pass | `[{"name":"Green Park Clinician","dose":"10mg","timesPerDay":1,"durationDays":90}]` | Green Park Clinician | – | – | – |
| D08_c1_20261029_113911 | reject | `–` | – | – | – | – |
| D08_c2_20261029_113934 | reject | `–` | – | – | – | – |
| D08_c3_20261029_114002 | pass | `[{"name":"TORAXE","dose":"500mg","timesPerDay":3,"durationDays":10}, {"name":"TAB ACEC2OFENAC","dose":"1OOmG-1-O-1CBD","timesPerDay":1, "durationDays": 10}]` | TORAXE | – | TAB ACEC2OFENAC | – |
| D09_c1_20261029_114234 | reject | `–` | – | – | – | – |
| D09_c2_20261029_114305 | reject | `–` | – | – | – | – |
| D09_c3_20261029_114335 | reject | `–` | – | – | – | – |
| D10_c1_20261029_114502 | pass | `[{"name":"Sunrise Familiarly CliniC","dose":"10mg","timesPerDay":1,"durationDays":90} ]` | Sunrise Familiarly CliniC | – | – | – |
| D10_c2_20261029_114529 | pass | `[{"name":"Sunrise Family Clinic","dose":"24/F","timesPerDay":1,"durationDays":90}]` | Sunrise Family Clinic | – | – | – |
| D10_c3_20261029_114557 | pass | `[{"name":"SunRsies Family Clinic","dose":"10mg","timesPerDay":1,"durationDays":90}]` | SunRsies Family Clinic | – | – | – |
| D11_c1_20261029_114936 | reject | `–` | – | – | – | – |
| D11_c2_20261029_114959 | reject | `–` | – | – | – | – |
| D11_c3_20261029_115023 | reject | `–` | – | – | – | – |
| D12_c1_20261029_115212 | reject | `–` | – | – | – | – |
| D12_c2_20261029_115238 | pass | `[{"name":"SunRsies Family Clinician","dose":"10mg","timesPerDay":1,"durationDays":90}]` | SunRsies Family Clinician | – | – | – |
| D12_c3_20261029_115303 | reject | `–` | – | – | – | – |
| D13_c1_20261029_115436 | pass | `[{"name":"Sunrises Family Clinic","dose":"10mg","timesPerDay":1,"durationDays":90}]` | Sunrises Family Clinic | – | – | – |
| D13_c2_20261029_115504 | pass | `[{"name":"Sunrise Family Clinic","dose":"10mg","timesPerDay":1,"durationDays":90}]` | Sunrise Family Clinic | – | – | – |
| D13_c3_20261029_115531 | pass | `[{"name":"Sunris EFG","dose":"10mg","timesPerDay":1,"durationDays":90} ]` | Sunris EFG | – | – | – |
| D14_c1_20261029_115742 | pass | `[{"name":"Green Park CliniC","dose":"10mg","timesPerDay":1,"durationDays":90} ]` | Green Park CliniC | – | – | – |
| D14_c2_20261029_115807 | pass | `[{"name":"Green Park CliniC","dose":"10mg","timesPerDay":1,"durationDays":90} ]` | Green Park CliniC | – | – | – |
| D14_c3_20261029_115835 | pass | `[{"name":"Green Park Clinician","dose":"28/F","timesPerDay":1,"durationDays":90} ]` | Green Park Clinician | – | – | – |
| D15_c1_20261029_120039 | reject | `–` | – | – | – | – |
| D15_c2_20261029_120159 | reject | `–` | – | – | – | – |
| D15_c3_20261029_120222 | reject | `–` | – | – | – | – |
