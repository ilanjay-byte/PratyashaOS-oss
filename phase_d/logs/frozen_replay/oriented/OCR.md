# OCR-level effect of rotated-box crops (build `099e403`, 49 clean captures)

Flag off (axis-aligned) re-OCR on this build identical to the capture-time text: **49/49**.

Drug names recoverable from the OCR text (calibrate_threshold.name_in_ocr; combination products need every component), and OCR-gate pass at τ 0.87:

| Subset | Names, axis-aligned | Names, rotated (95% CI of Δ) | Gate pass, axis | Gate pass, rotated |
|---|---|---|---|---|
| all | 42/76 | 65/76 (+23; Δ 4%–55%) | 36/49 | 40/49 |
| A typed, clear | 28/31 | 31/31 (+3; Δ 0%–23%) | 22/22 | 22/22 |
| C hand, average | 13/30 | 19/30 (+6; Δ -27%–64%) | 8/18 | 13/18 |
| C hand, poor | 1/15 | 15/15 (+14; Δ 89%–100%) | 6/9 | 5/9 |
| C hand, all | 14/45 | 34/45 (+20; Δ 0%–77%) | 14/27 | 18/27 |

## Per capture (where anything differs)

| Capture | Names axis | Names rotated | Conf axis | Conf rotated |
|---|---|---|---|---|
| D03_c1_20261029_112609 | – | Azithromycin, Cetirizine | 0.884 | 0.949 |
| D06_c3_20261029_113438 | – | Montelukast/Levocetirizine | 0.907 | 0.964 |
| D08_c1_20261029_113911 | Shelcal, Aceclofenac | Shelcal, Aceclofenac | 0.866 | 0.878 |
| D08_c2_20261029_113934 | Shelcal, Aceclofenac | Shelcal, Aceclofenac | 0.851 | 0.880 |
| D08_c3_20261029_114002 | Shelcal | Shelcal, Aceclofenac | 0.875 | 0.881 |
| D09_c1_20261029_114234 | Pantoprazole, Amoxicillin | Amoxicillin | 0.866 | 0.868 |
| D09_c2_20261029_114305 | Pantoprazole, Amoxicillin | – | 0.857 | 0.874 |
| D10_c2_20261029_114529 | – | – | 0.886 | 0.864 |
| D11_c1_20261029_114936 | – | AVAS, Metformin, Losartan | 0.860 | 0.864 |
| D11_c2_20261029_114959 | Losartan | AVAS, Metformin, Losartan | 0.854 | 0.873 |
| D11_c3_20261029_115023 | – | AVAS, Metformin, Losartan | 0.863 | 0.860 |
| D12_c1_20261029_115212 | Naproxen | Naproxen | 0.836 | 0.901 |
| D12_c3_20261029_115303 | Naproxen | Naproxen | 0.850 | 0.896 |
| D13_c1_20261029_115436 | – | Azithromycin | 0.900 | 0.895 |
| D13_c2_20261029_115504 | – | Azithromycin | 0.900 | 0.886 |
| D13_c3_20261029_115531 | – | Azithromycin | 0.882 | 0.891 |
| D14_c1_20261029_115742 | – | Nitrofurantoin | 0.872 | 0.875 |
| D14_c2_20261029_115807 | – | Nitrofurantoin | 0.887 | 0.868 |
| D14_c3_20261029_115835 | – | Nitrofurantoin | 0.886 | 0.871 |
| D15_c1_20261029_120039 | – | Metformin, AVAS, Amlodipine | 0.824 | 0.847 |
| D15_c2_20261029_120159 | AVAS | Metformin, AVAS, Amlodipine | 0.802 | 0.852 |
| D15_c3_20261029_120222 | – | Metformin, AVAS, Amlodipine | 0.824 | 0.848 |
