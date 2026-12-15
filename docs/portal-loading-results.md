# Portal loading measurements

[Setup, window definitions and findings](portal-loading.md). The first set compares the trace-only baseline (`8489995`) with the staged build (`5220f57`), before tuning nested presentation.

## Comparable portal-free controls

This descriptive subset uses every JVM whose **pre-demand** p99 was under 25 ms (1.5 target intervals). The cutoff was chosen after observing the noise in the first seven runs. It does not depend on the result of the opening. Load can still change during the replay. All trials, including the excluded outliers, appear in the next sections.

Included: before1, before2, before3, before4, before5, before7 and tuned4, tuned6, tuned7. Each cell gives the baseline / optimized median in ms except for frame counts.

| Scene | Home or load p50 | p95 | p99 | Worst | >33 | >50 | 2× | Excess | Reveal max | Settled p99 | Visible | Settle |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| home | 18.91 / 20.76 | 20.59 / 23.06 | 20.87 / 23.68 | 22.63 / 23.83 | 0.00 / 0 | 0.00 / 0 | 0.00 / 0 | 340.57 / 596.08 | — / — | — / — | — / — | — / — |
| cold-dense | 18.39 / 20.82 | 20.92 / 23.14 | 46.63 / 24.06 | 46.63 / 24.06 | 2.00 / 0 | 0.00 / 0 | 2.00 / 0 | 142.01 / 395.90 | 46.63 / 23.98 | 20.70 / 22.65 | 364.16 / 1081.35 | 737.38 / 1865.31 |
| return | 18.35 / 21.30 | 20.51 / 23.13 | 20.51 / 23.13 | 20.51 / 23.13 | 0.00 / 0 | 0.00 / 0 | 0.00 / 0 | 20.43 / 46.34 | 20.38 / 23.47 | 20.72 / 23.65 | 18.78 / 21.36 | 36.67 / 43.21 |
| evicted | 18.91 / 21.06 | 21.90 / 22.97 | 22.38 / 23.60 | 22.38 / 23.60 | 0.00 / 0 | 0.00 / 0 | 0.00 / 0 | 102.47 / 374.66 | 22.00 / 22.52 | 22.21 / 23.71 | 224.42 / 1032.36 | 640.88 / 1641.84 |
| fresh-empty | 18.82 / 20.79 | 22.11 / 23.83 | 22.42 / 30.46 | 22.42 / 30.46 | 0.00 / 0 | 0.00 / 0 | 0.00 / 0 | 154.40 / 260.25 | 21.58 / 22.73 | 22.15 / 23.69 | 424.73 / 517.91 | 845.81 / 1087.85 |
| fresh-nether | 19.37 / 20.89 | 23.22 / 26.40 | 31.40 / 31.59 | 31.40 / 31.59 | 0.50 / 0 | 0.00 / 0 | 0.50 / 0 | 316.41 / 379.59 | 21.51 / 24.96 | 22.18 / 23.73 | 813.73 / 961.79 | 1523.39 / 1657.83 |
| concurrent | 18.74 / 20.19 | 20.52 / 23.17 | 22.37 / 38.00 | 43.56 / 72.14 | 1.00 / 8 | 0.00 / 3 | 1.00 / 8 | 1111.13 / 1754.42 | 29.20 / 51.41 | 22.29 / 56.95 | 243.29 / 1020.06 | 9950.55 / 10415.59 |

## Frame times by scenario

Each cell is **baseline / optimized**. Times are milliseconds. Each side is the median of the individual trial statistics, including noisy runs. Worst denotes the median of run maxima, not the slowest frame across the experiment. Counts are frames per window. `2×` means over 33.33 ms. Settled rows use only openings with at least 30 consecutive quiet frames at the end.

| Scene | Window | p50 | p95 | p99 | Worst | >33 | >50 | 2× | Excess |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| home | whole | 19.02 / 20.76 | 20.62 / 33.64 | 20.97 / 50.18 | 24.28 / 65.78 | 0 / 8 | 0 / 2 | 0 / 8 | 343.01 / 645.79 |
| cold-dense | whole | 18.74 / 20.83 | 22.51 / 46.41 | 24.10 / 63.03 | 48.34 / 132.27 | 2 / 48 | 0 / 11 | 2 / 48 | 996.32 / 2583.71 |
| cold-dense | activation | 18.90 / 20.86 | 20.57 / 51.76 | 43.02 / 93.08 | 48.34 / 93.08 | 2 / 16 | 0 / 6 | 2 / 16 | 273.43 / 840.69 |
| cold-dense | reveal | 18.70 / 20.90 | 48.34 / 76.93 | 48.34 / 76.93 | 48.34 / 76.93 | 2 / 3 | 0 / 2 | 2 / 3 | 83.80 / 175.99 |
| cold-dense | loading | 18.53 / 20.84 | 20.92 / 51.76 | 48.34 / 73.08 | 48.34 / 93.08 | 2 / 18 | 0 / 7 | 2 / 18 | 147.23 / 1000.02 |
| cold-dense | settled | 18.97 / 20.56 | 20.45 / 30.70 | 20.75 / 47.93 | 20.76 / 49.92 | 0 / 6 | 0 / 0 | 0 / 6 | 259.61 / 574.70 |
| return | whole | 18.69 / 21.01 | 20.53 / 50.64 | 20.72 / 70.53 | 20.84 / 95.89 | 0 / 32 | 0 / 13 | 0 / 32 | 650.23 / 2064.90 |
| return | activation | 18.68 / 20.87 | 20.57 / 34.77 | 20.65 / 57.91 | 20.75 / 57.91 | 0 / 9 | 0 / 1 | 0 / 9 | 238.02 / 531.04 |
| return | reveal | 18.59 / 21.01 | 20.40 / 23.88 | 20.40 / 23.88 | 20.40 / 23.88 | 0 / 0 | 0 / 0 | 0 / 0 | 26.38 / 58.24 |
| return | loading | 18.49 / 21.30 | 20.74 / 23.31 | 20.74 / 23.31 | 20.74 / 23.31 | 0 / 0 | 0 / 0 | 0 / 0 | 21.53 / 46.34 |
| return | settled | 18.84 / 20.93 | 20.36 / 53.41 | 20.79 / 83.70 | 20.84 / 88.19 | 0 / 21 | 0 / 7 | 0 / 21 | 257.28 / 1271.34 |
| evicted | whole | 18.64 / 19.61 | 22.57 / 27.46 | 23.88 / 39.20 | 34.02 / 51.33 | 1 / 5 | 0 / 1 | 1 / 5 | 865.41 / 1533.43 |
| evicted | activation | 18.77 / 19.87 | 23.36 / 26.95 | 23.88 / 31.88 | 30.50 / 32.70 | 0 / 0 | 0 / 0 | 0 / 0 | 384.08 / 454.66 |
| evicted | reveal | 19.18 / 18.50 | 23.11 / 22.52 | 23.11 / 22.52 | 23.11 / 22.52 | 0 / 0 | 0 / 0 | 0 / 0 | 37.04 / 35.39 |
| evicted | loading | 19.06 / 19.87 | 22.05 / 26.95 | 23.11 / 32.70 | 23.11 / 32.70 | 0 / 0 | 0 / 0 | 0 / 0 | 110.25 / 374.66 |
| evicted | settled | 18.41 / 18.99 | 20.54 / 24.43 | 23.78 / 27.61 | 33.69 / 44.85 | 1 / 1 | 0 / 0 | 1 / 1 | 230.61 / 457.60 |
| fresh-empty | whole | 18.69 / 19.90 | 23.43 / 27.77 | 23.88 / 39.49 | 24.19 / 49.07 | 0 / 10 | 0 / 0 | 0 / 9 | 1409.85 / 1495.97 |
| fresh-empty | activation | 18.72 / 20.08 | 22.80 / 23.39 | 23.71 / 31.23 | 23.97 / 31.45 | 0 / 0 | 0 / 0 | 0 / 0 | 304.97 / 437.60 |
| fresh-empty | reveal | 19.29 / 18.43 | 22.65 / 24.97 | 22.65 / 24.97 | 22.65 / 24.97 | 0 / 0 | 0 / 0 | 0 / 0 | 29.09 / 47.65 |
| fresh-empty | loading | 18.86 / 20.20 | 23.43 / 24.08 | 23.97 / 31.45 | 23.97 / 31.45 | 0 / 0 | 0 / 0 | 0 / 0 | 203.21 / 277.84 |
| fresh-empty | settled | 19.34 / 18.75 | 23.26 / 23.47 | 23.53 / 31.34 | 23.66 / 31.67 | 0 / 0 | 0 / 0 | 0 / 0 | 495.54 / 513.98 |
| fresh-nether | whole | 19.04 / 19.74 | 23.20 / 35.76 | 24.09 / 77.00 | 46.16 / 101.25 | 1 / 33 | 0 / 12 | 1 / 32 | 2215.36 / 2636.01 |
| fresh-nether | activation | 19.75 / 20.73 | 23.28 / 54.99 | 26.49 / 101.25 | 29.32 / 101.25 | 0 / 9 | 0 / 5 | 0 / 9 | 425.34 / 789.57 |
| fresh-nether | reveal | 20.27 / 20.64 | 22.03 / 41.31 | 22.03 / 41.31 | 22.03 / 41.31 | 0 / 1 | 0 / 0 | 0 / 1 | 51.46 / 67.18 |
| fresh-nether | loading | 19.56 / 20.60 | 23.31 / 46.67 | 29.32 / 79.65 | 29.32 / 101.25 | 0 / 17 | 0 / 8 | 0 / 17 | 331.38 / 1170.92 |
| fresh-nether | settled | 19.00 / 19.47 | 22.98 / 29.07 | 23.60 / 45.41 | 37.56 / 51.08 | 1 / 5 | 0 / 1 | 1 / 5 | 294.02 / 536.97 |
| concurrent | whole | 18.84 / 19.73 | 23.02 / 26.08 | 24.02 / 44.06 | 39.03 / 76.24 | 1 / 17 | 0 / 4 | 1 / 17 | 1783.28 / 2372.42 |
| concurrent | activation | 18.78 / 19.93 | 20.70 / 22.51 | 24.19 / 24.89 | 39.03 / 61.02 | 1 / 1 | 0 / 1 | 1 / 1 | 262.68 / 428.18 |
| concurrent | reveal | 18.52 / 19.77 | 24.78 / 51.13 | 24.78 / 51.13 | 24.78 / 51.13 | 0 / 1 | 0 / 1 | 0 / 1 | 57.37 / 65.88 |
| concurrent | nested | 19.00 / 20.23 | 37.41 / 58.77 | 37.41 / 58.77 | 37.41 / 58.77 | 1 / 1 | 0 / 1 | 1 / 1 | 50.43 / 75.25 |
| concurrent | loading | 18.81 / 19.89 | 20.57 / 23.94 | 24.02 / 38.00 | 39.03 / 72.82 | 1 / 8 | 0 / 3 | 1 / 8 | 1138.57 / 1754.42 |
| concurrent | settled | 19.31 / 19.08 | 22.89 / 28.47 | 23.53 / 56.95 | 23.53 / 63.76 | 0 / 2 | 0 / 1 | 0 / 2 | 347.35 / 386.15 |

## Time to view and work per opening

Times are milliseconds from demand. Work counts are totals per opening. A dash means no measurement. A parenthesized count gives the number of trials with an observed settle on each side.

| Scene | Center | Submitted | Visible | Settled | Builds | Stale | Links | Static tiles | Materials | Solver steps |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| cold-dense | 326.98 / 893.82 | 326.98 / 1136.45 | 365.73 / 1156.11 | 739.84 / 2270.98 | 24 / 18 | 5 / 3 | 6 / 0 | 17 / 5 | 38 / 27 | 32 / 24 |
| return | 0.00 / 0.00 | 0.00 / 0.00 | 18.70 / 19.48 | 36.85 / 36.39 | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 |
| evicted | 224.66 / 778.84 | 224.66 / 1061.88 | 245.64 / 1077.11 | 672.66 / 1641.84 | 26 / 19 | 4 / 4 | 0 / 0 | 19 / 5 | 30 / 27 | 44 / 24 |
| fresh-empty | 299.61 / 515.85 | 404.44 / 605.06 | 424.38 / 621.74 | 853.69 / 1130.61 | 0 / 0 | 0 / 0 | 0 / 0 | 1 / 3 | 42 / 27 | 42 / 24 |
| fresh-nether | 664.29 / 1614.34 | 802.12 / 1770.09 | 821.86 / 1788.36 | 1496.93 / 2851.36 | 29 / 23 | 4 / 4 | 0 / 0 | 0 / 0 | 52 / 27 | 68 / 58 |
| concurrent | 199.96 / 219.82 | 199.96 / 999.30 | 222.36 / 1020.06 | 9960.94 / 9137.78 | 214 / 144 | 27 / 12 | 1 / 0 | 19 / 4 | 110 / 65 | 414 / 288 |

High-water marks are maxima across all runs. Upload includes vertex and index data plus 8,192 bytes per material brick. Resident and idle estimates are optimized-only. Idle measures the subsequent look-away interval.

| Scene | Dirty | Arrivals/frame | Sections | Bytes/frame | Index bytes/frame | Materials/frame | Tiles/frame | Resident MiB | Idle MiB |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| cold-dense | 24 / 27 | 4 / 12 | 27 / 27 | 1570640 / 262144 | 423120 / 196608 | 27 / 2 | 1 / 1 | 40.26 | 0.00 |
| return | 0 / 0 | 0 / 0 | 27 / 27 | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 | 38.26 | 9.21 |
| evicted | 22 / 26 | 4 / 12 | 27 / 27 | 1272064 / 262144 | 0 / 0 | 19 / 2 | 1 / 1 | 40.26 | 9.21 |
| fresh-empty | 4 / 8 | 4 / 4 | 27 / 27 | 221184 / 16384 | 0 / 0 | 27 / 2 | 1 / 1 | 30.05 | 0.00 |
| fresh-nether | 20 / 19 | 4 / 8 | 27 / 27 | 333568 / 125184 | 0 / 0 | 27 / 2 | 0 / 0 | 31.12 | 1.67 |
| concurrent | 42 / 43 | 12 / 6 | 54 / 54 | 1180288 / 262144 | 0 / 0 | 27 / 2 | 1 / 1 | 49.64 | — |

## Cold opening variability

One row per JVM. Machine CPU is the mean of JFR machine load samples in the cold opening. GC is the largest recorded stop-the-world pause there. The final two columns are the largest JVM direct buffer and heap samples over the whole recording. They exclude native GL allocations.

| Trial | Home p99 | Load p99 | Load max | Reveal max | Load >33 | Settled p99 | CPU % | GC ms | Direct MiB | Heap MiB |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| before1 | 20.77 | 44.92 | 44.92 | 44.92 | 2 | 20.65 | 10.46 | 0 | 11.10 | 1278.38 |
| before2 | 20.77 | 48.34 | 48.34 | 48.34 | 2 | 20.53 | 19.14 | 9.58 | 11.09 | 1867.67 |
| before3 | 20.97 | 43.40 | 43.40 | 43.40 | 2 | 20.75 | 10.46 | 0 | 11.19 | 2072.43 |
| before4 | 20.74 | 54.82 | 54.82 | 54.82 | 2 | 23.22 | 40.51 | 3.94 | 11.17 | 2183.74 |
| before5 | 21.04 | 65.99 | 65.99 | 65.99 | 2 | 20.63 | 20.75 | 2.21 | 11.17 | 1629.35 |
| before6 | 31.32 | 99.56 | 99.56 | 99.56 | 3 | 23.47 | 65.99 | 5.91 | 11.18 | 1986.30 |
| before7 | 24.33 | 43.71 | 43.71 | 43.71 | 2 | 24.10 | 35.70 | 0 | 11.20 | 2011.70 |
| tuned1 | 96.47 | 103.12 | 191.53 | 191.53 | 43 | 47.93 | 37.73 | 0 | 12.21 | 2200.32 |
| tuned2 | 71.56 | 137.29 | 277.52 | 277.52 | 33 | 54.68 | 61.32 | 0 | 12.14 | 1467.36 |
| tuned3 | 50.18 | 73.08 | 132.27 | 132.27 | 18 | 51.97 | 60.31 | 0 | 11.16 | 1929.33 |
| tuned4 | 20.74 | 20.70 | 20.83 | 19.50 | 0 | 20.58 | 13.07 | 0 | 11.31 | 1800.58 |
| tuned5 | 85.06 | 93.08 | 93.08 | 76.93 | 22 | 125.06 | 82.03 | 36.94 | 11.24 | 1408.50 |
| tuned6 | 24.31 | 24.06 | 24.06 | 23.98 | 0 | 22.65 | 50.10 | 11.22 | 11.31 | 1636.34 |
| tuned7 | 23.68 | 28.26 | 28.26 | 28.26 | 0 | 23.44 | 37.84 | 0 | 12.20 | 2130.76 |

Maximum frame time across *all* trials, including outliers, in milliseconds:

| Scene | Opening | Activation | Reveal | Loading | Settled |
|---|---:|---:|---:|---:|---:|
| home | 32.96 / 131.39 | — / — | — / — | — / — | — / — |
| cold-dense | 99.56 / 277.52 | 99.56 / 277.52 | 99.56 / 277.52 | 99.56 / 277.52 | 41.76 / 138.53 |
| return | 70.67 / 210.34 | 23.61 / 210.34 | 23.10 / 210.34 | 23.10 / 83.44 | 70.67 / 179.50 |
| evicted | 49.41 / 175.17 | 49.41 / 135.01 | 31.25 / 131.86 | 31.25 / 175.17 | 39.76 / 98.34 |
| fresh-empty | 260.48 / 151.21 | 35.05 / 64.07 | 24.14 / 47.23 | 35.05 / 64.07 | 260.48 / 60.17 |
| fresh-nether | 182.65 / 189.20 | 182.65 / 189.20 | 182.65 / 158.00 | 182.65 / 189.20 | 67.93 / 99.69 |
| concurrent | 197.46 / 175.61 | 153.45 / 98.98 | 120.79 / 61.02 | 153.45 / 175.61 | 197.46 / 128.73 |

## Integration checks

Single pairs, not estimates of typical performance. The two Voxy pairs are separate runs. The first uses no JFR. The LPV-off, dedicated and first Voxy pairs predate the final mask prime. The window is loading, with the same definition as above.

| Pair | Scene | p50 | p95 | p99 | Worst | >33 | >50 | 2× | Excess | Visible | Settle |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| noLpv1 | home | 18.69 / 18.90 | 20.55 / 20.50 | 20.70 / 20.85 | 20.75 / 21.91 | 0 / 0 | 0 / 0 | 0 / 0 | 317.92 / 320.03 | — / — | — / — |
| noLpv1 | cold-dense | 18.05 / 18.40 | 20.84 / 20.27 | 36.59 / 28.68 | 36.59 / 28.68 | 1 / 0 | 0 / 0 | 1 / 0 | 98.60 / 159.16 | 348.39 / 1046.90 | 716.75 / 1434.05 |
| noLpv1 | return | 17.96 / 17.34 | 20.22 / 20.41 | 20.22 / 20.41 | 20.22 / 20.41 | 0 / 0 | 0 / 0 | 0 / 0 | 17.80 / 13.60 | 19.31 / 19.65 | 37.09 / 36.69 |
| noLpv1 | evicted | 18.69 / 18.68 | 20.35 / 20.29 | 20.64 / 20.95 | 20.64 / 20.95 | 0 / 0 | 0 / 0 | 0 / 0 | 90.58 / 135.55 | 279.29 / 839.10 | 706.99 / 1158.26 |
| noLpv1 | fresh-empty | 18.98 / 18.67 | 20.50 / 20.35 | 20.69 / 21.14 | 20.69 / 21.14 | 0 / 0 | 0 / 0 | 0 / 0 | 80.76 / 85.70 | 410.95 / 416.77 | 614.89 / 671.32 |
| noLpv1 | fresh-nether | 19.05 / 18.37 | 21.78 / 23.01 | 33.99 / 45.08 | 33.99 / 45.08 | 1 / 2 | 0 / 0 | 1 / 2 | 184.30 / 216.72 | 622.85 / 928.78 | 1320.78 / 1462.31 |
| noLpv1 | concurrent | 18.47 / 18.34 | 20.46 / 20.41 | 20.74 / 21.88 | 51.36 / 33.09 | 2 / 1 | 1 / 0 | 2 / 0 | 1124.45 / 1028.53 | 301.24 / 744.90 | 10333.38 / 10141.53 |
| dedicated1 | home | 18.32 / 18.19 | 26.04 / 20.65 | 32.03 / 20.88 | 38.86 / 20.89 | 1 / 0 | 0 / 0 | 1 / 0 | 405.76 / 281.76 | — / — | — / — |
| dedicated1 | cold-dense | 18.62 / 17.95 | 39.65 / 22.80 | 120.09 / 42.34 | 120.09 / 62.51 | 3 / 3 | 2 / 1 | 3 / 2 | 361.52 / 254.73 | 677.26 / 1057.58 | 1017.81 / 1838.78 |
| dedicated1 | return | 16.91 / 17.95 | 26.82 / 20.75 | 26.82 / 20.75 | 26.82 / 20.75 | 0 / 0 | 0 / 0 | 0 / 0 | 25.03 / 18.75 | 11.52 / 19.60 | 25.24 / 37.27 |
| dedicated1 | evicted | 17.78 / 18.76 | 33.86 / 20.59 | 52.70 / 20.72 | 52.70 / 20.72 | 3 / 0 | 1 / 0 | 3 / 0 | 184.39 / 170.46 | 389.20 / 938.76 | 710.28 / 1501.61 |
| dedicated1 | fresh-empty | 17.88 / 18.21 | 20.48 / 20.37 | 20.94 / 20.55 | 20.94 / 20.55 | 0 / 0 | 0 / 0 | 0 / 0 | 84.29 / 113.05 | 413.66 / 529.31 | 816.98 / 1032.37 |
| dedicated1 | fresh-nether | 18.39 / 17.91 | 20.43 / 22.52 | 30.56 / 34.58 | 30.56 / 44.51 | 0 / 2 | 0 / 0 | 0 / 2 | 176.29 / 298.99 | 833.90 / 1622.78 | 1385.73 / 2547.58 |
| dedicated1 | concurrent | 18.03 / 18.08 | 26.33 / 21.06 | 39.67 / 41.03 | 128.67 / 75.03 | 15 / 15 | 3 / 1 | 15 / 15 | 1684.97 / 1444.13 | 344.08 / 925.46 | 12303.68 / 12316.59 |
| voxy1 | home | 18.78 / 18.40 | 20.28 / 20.31 | 20.65 / 20.47 | 20.72 / 20.50 | 0 / 0 | 0 / 0 | 0 / 0 | 305.10 / 293.35 | — / — | — / — |
| voxy1 | cold-dense | 18.01 / 17.97 | 19.91 / 31.69 | 20.72 / 78.48 | 305.67 / 518.02 | 2 / 18 | 1 / 9 | 2 / 18 | 919.06 / 1851.78 | 376.57 / 1047.61 | — / — |
| voxy1 | return | 18.22 / 17.84 | 19.98 / 32.59 | 22.47 / 62.68 | 70.84 / 181.26 | 3 / 14 | 1 / 5 | 3 / 13 | 607.80 / 1099.73 | 19.31 / 18.70 | — / — |
| voxy1 | evicted | 18.23 / 18.06 | 19.84 / 20.09 | 20.46 / 22.28 | 86.75 / 87.41 | 1 / 1 | 1 / 1 | 1 / 1 | 641.66 / 654.63 | 212.88 / 920.43 | — / — |
| voxy1 | fresh-empty | 18.16 / 18.23 | 20.08 / 19.81 | 20.35 / 20.15 | 41.62 / 20.38 | 1 / 0 | 0 / 0 | 1 / 0 | 625.60 / 613.45 | 430.66 / 420.35 | — / — |
| voxy1 | fresh-nether | 18.25 / 18.04 | 40.02 / 41.88 | 248.57 / 552.56 | 248.57 / 552.56 | 4 / 5 | 2 / 4 | 4 / 5 | 488.39 / 962.57 | 810.79 / 967.33 | 1584.48 / 2336.89 |
| voxy1 | concurrent | 18.09 / 17.88 | 19.78 / 19.45 | 20.10 / 19.93 | 70.26 / 75.43 | 4 / 2 | 3 / 2 | 4 / 2 | 1101.94 / 953.07 | 218.58 / 622.68 | — / — |
| voxy2 | home | 19.77 / 18.37 | 21.91 / 20.29 | 22.79 / 20.53 | 26.22 / 20.62 | 0 / 0 | 0 / 0 | 0 / 0 | 450.41 / 278.45 | — / — | — / — |
| voxy2 | cold-dense | 18.50 / 18.24 | 21.61 / 19.93 | 37.63 / 21.58 | 257.12 / 49.51 | 5 / 1 | 3 / 0 | 5 / 1 | 1260.78 / 730.66 | 462.86 / 1047.81 | — / — |
| voxy2 | return | 18.40 / 18.04 | 29.11 / 19.62 | 46.06 / 19.83 | 228.38 / 76.15 | 7 / 1 | 1 / 1 | 7 / 1 | 1113.76 / 517.57 | 18.94 / 17.66 | — / — |
| voxy2 | evicted | 18.08 / 17.96 | 19.70 / 24.15 | 20.15 / 40.26 | 98.91 / 179.34 | 1 / 8 | 1 / 2 | 1 / 8 | 633.34 / 928.19 | 370.33 / 1143.61 | — / — |
| voxy2 | fresh-empty | 18.12 / 17.90 | 19.90 / 19.65 | 20.51 / 20.05 | 23.27 / 20.24 | 0 / 0 | 0 / 0 | 0 / 0 | 607.06 / 529.39 | 424.38 / 422.18 | — / — |
| voxy2 | fresh-nether | 19.27 / 17.94 | 68.37 / 29.10 | 168.01 / 75.65 | 356.08 / 166.24 | 17 / 3 | 11 / 3 | 17 / 3 | 1309.91 / 437.11 | 1647.67 / 1284.01 | 2817.31 / 2071.17 |
| voxy2 | concurrent | 17.69 / 17.80 | 20.59 / 21.84 | 36.86 / 35.39 | 111.41 / 120.26 | 7 / 8 | 4 / 3 | 7 / 8 | 1206.73 / 1253.52 | 236.77 / 631.48 | — / — |

## Follow-up with the vessel changes

`pacedFinal1` through `pacedFinal3` used `df393d3` (production jar SHA-1 `8e20f5f045415b7d6ff065bebcb97bec8c366f91`) after integrating the rendering changes through `6622c7a`. The same replay, hardware, GLA, shader options and cap were used. These three runs include all samples and are separate from the original seven pairs. They are not a new baseline comparison. `--verify` passed on all three. Retained meshes peaked at 9,661,692 bytes during each long turn away and drained before reopening.

| Run | Home p99 | Cold loading p99 | Cold reveal max | Loading >33 | Cold settled p99 | First visible | Settle | First nested max | Cold machine CPU | Longest cold GC |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 32.71 | 34.01 | 138.56 | 3 | 53.93 | 1170.47 | 1947.80 | 23.06 | 89% | 11.30 |
| 2 | 23.55 | 24.51 | 29.32 | 0 | 23.19 | 1103.67 | 1883.05 | 55.61 | 49% | 0 |
| 3 | 28.83 | 29.71 | 29.71 | 0 | 56.34 | 1095.38 | 1849.02 | 73.87 | 52% | 17.78 |

The first run spent 105.25 ms in the first terrain draw, with only 2.49 ms in the root conditional-render call. The GPU interval was 144.89 ms. JFR sampled indexed drawing, with no overlapping GC. The second and third runs spent 40.72 ms and 54.87 ms starting conditional rendering around the first child, on a child and a root respectively. Their GPU intervals were 55.84 ms and 79.14 ms. The third run also had an 80 ms frame after the cold scene settled. The budget reduces bursts of work but cannot guarantee frame times.

3 trials. Medians of individual runs, maxima for peak columns. Times in ms.

| Scene | Window | p50 | p95 | p99 | worst | over33 | over50 | twice | excess |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| home | whole | 20.17 | 22.66 | 28.83 | 46.23 | 1 | 0 | 1 | 576.66 |
| cold-dense | whole | 20.08 | 23.74 | 34.34 | 80.02 | 6 | 2 | 6 | 1469.43 |
| cold-dense | activation | 20.30 | 23.00 | 25.55 | 29.71 | 0 | 0 | 0 | 400.61 |
| cold-dense | reveal | 20.00 | 29.71 | 29.71 | 29.71 | 0 | 0 | 0 | 55.76 |
| cold-dense | loading | 20.26 | 23.08 | 29.71 | 29.71 | 0 | 0 | 0 | 366.77 |
| cold-dense | settled | 19.14 | 28.31 | 53.93 | 58.15 | 4 | 2 | 4 | 447.27 |
| return | whole | 20.18 | 22.55 | 23.54 | 28.04 | 0 | 0 | 0 | 1111.84 |
| return | activation | 20.18 | 22.77 | 23.54 | 24.09 | 0 | 0 | 0 | 427.02 |
| return | reveal | 20.02 | 23.14 | 23.14 | 23.14 | 0 | 0 | 0 | 51.96 |
| return | loading | 17.90 | 23.14 | 23.14 | 23.14 | 0 | 0 | 0 | 26.52 |
| return | settled | 19.97 | 22.56 | 24.88 | 28.04 | 0 | 0 | 0 | 426.99 |
| evicted | whole | 20.16 | 22.46 | 23.85 | 24.62 | 0 | 0 | 0 | 1364.73 |
| evicted | activation | 20.33 | 22.25 | 23.42 | 24.62 | 0 | 0 | 0 | 390.93 |
| evicted | reveal | 20.30 | 22.09 | 22.09 | 22.09 | 0 | 0 | 0 | 46.14 |
| evicted | loading | 20.51 | 22.25 | 24.62 | 24.62 | 0 | 0 | 0 | 337.07 |
| evicted | settled | 20.21 | 21.83 | 23.06 | 23.14 | 0 | 0 | 0 | 424.89 |
| fresh-empty | whole | 20.78 | 22.31 | 23.57 | 36.80 | 1 | 0 | 1 | 1416.68 |
| fresh-empty | activation | 20.78 | 22.12 | 23.18 | 23.32 | 0 | 0 | 0 | 424.35 |
| fresh-empty | reveal | 20.08 | 22.27 | 22.27 | 22.27 | 0 | 0 | 0 | 52.87 |
| fresh-empty | loading | 20.78 | 22.27 | 23.18 | 23.18 | 0 | 0 | 0 | 228.65 |
| fresh-empty | settled | 20.81 | 22.71 | 24.03 | 33.99 | 1 | 0 | 1 | 495.26 |
| fresh-nether | whole | 20.67 | 22.97 | 23.86 | 46.26 | 4 | 0 | 4 | 2105.40 |
| fresh-nether | activation | 20.50 | 23.14 | 28.92 | 41.13 | 1 | 0 | 1 | 420.16 |
| fresh-nether | reveal | 20.44 | 21.78 | 21.78 | 21.78 | 0 | 0 | 0 | 41.92 |
| fresh-nether | loading | 20.44 | 23.47 | 41.13 | 41.13 | 1 | 0 | 1 | 402.38 |
| fresh-nether | settled | 20.48 | 22.66 | 23.39 | 23.78 | 0 | 0 | 0 | 489.29 |
| concurrent | whole | 20.35 | 22.64 | 27.90 | 55.61 | 3 | 1 | 3 | 2377.69 |
| concurrent | activation | 20.45 | 23.15 | 33.69 | 55.61 | 2 | 1 | 2 | 422.16 |
| concurrent | reveal | 20.46 | 33.52 | 33.52 | 33.52 | 1 | 0 | 1 | 54.85 |
| concurrent | nested | 20.10 | 55.61 | 55.61 | 55.61 | 1 | 1 | 1 | 79.27 |
| concurrent | loading | 20.31 | 22.59 | 26.59 | 55.61 | 2 | 1 | 2 | 1857.87 |
| concurrent | settled | 20.75 | 22.95 | 47.95 | 47.95 | 2 | 0 | 2 | 422.69 |

| Scene | Window | center_ms | views_ms | visible_ms | settle_ms | peak_dirty | peak_arrivals | peak_upload | peak_residentBytes | peak_retainedBytes | builds | stale | links | tiles | materials | steps |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| home | whole | n/a | n/a | n/a | n/a | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| cold-dense | whole | 765.61 | 1065.67 | 1103.67 | 1883.05 | 24 | 4 | 262144 | 42219904 | 0 | 19 | 4 | 0 | 5 | 27 | 24 |
| return | whole | 0.00 | 0.00 | 21.10 | 38.38 | 0 | 0 | 0 | 40118656 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| evicted | whole | 703.19 | 945.37 | 962.43 | 1604.13 | 23 | 4 | 262144 | 42219904 | 0 | 20 | 5 | 0 | 5 | 27 | 24 |
| fresh-empty | whole | 313.61 | 459.35 | 478.11 | 1030.07 | 8 | 4 | 16384 | 31506432 | 0 | 0 | 0 | 0 | 2 | 27 | 24 |
| fresh-nether | whole | 842.80 | 1204.33 | 1221.61 | 1888.01 | 19 | 4 | 124288 | 32627968 | 0 | 25 | 5 | 0 | 0 | 27 | 24 |
| concurrent | whole | 203.69 | 261.37 | 281.30 | 9736.92 | 46 | 4 | 262144 | 52048512 | 0 | 154 | 16 | 0 | 8 | 68 | 346 |
