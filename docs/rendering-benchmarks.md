# Windows rendering measurements

Run `python tools/render_benchmark.py` with psutil installed and a packaged JAR. Each row is one cold process on Windows x64, Oracle JDK 17.0.6, 768 MiB maximum Java heap. Timings include JVM startup, JSON validation and SVG file output. Peak resident memory is sampled at approximately 10 ms intervals. Output bytes exclude the manifest. Concurrent verification activity and sampling affect the numbers.

| Nodes | Views | Links | Wall ms | Peak MiB | SVG bytes | Layout ms | Routing ms | Checks ms |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 1 | 9 | 435 | 85.7 | 8497 | 19.74 | 9.12 | 0.14 |
| 50 | 1 | 49 | 466 | 93.1 | 43304 | 23.67 | 11.36 | 0.8 |
| 50 | 2 | 48 | 454 | 94.3 | 43060 | 26.1 | 9.94 | 0.48 |
| 100 | 1 | 99 | 538 | 103.5 | 87380 | 31.8 | 15.73 | 1.41 |
| 100 | 4 | 96 | 518 | 94.6 | 86120 | 30.49 | 12.37 | 0.69 |
| 500 | 1 | 499 | 684 | 132.4 | 446677 | 51.75 | 66.99 | 17.05 |
| 500 | 20 | 480 | 621 | 126.8 | 433382 | 40.91 | 21.8 | 3.17 |
| 1000 | 1 | 999 | 860 | 230.5 | 901527 | 96.71 | 148.29 | 28.15 |
| 1000 | 40 | 960 | 736 | 146.6 | 869042 | 52.44 | 25.94 | 6.0 |

Each view is an independent dependency chain. Split runs use 25 nodes per view, so they contain fewer relationships. Layout includes text sizing, placement and node construction. Routing includes markers, labels, crossing and through-node checks. Checks covers remaining box comparisons and canvas fitting. These figures do not predict a densely connected repository or a multi-page print export. Prioritize spatial indexing and routing around labels for larger graphs.
