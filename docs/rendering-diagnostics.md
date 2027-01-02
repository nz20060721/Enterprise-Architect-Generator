# Visual diagnostics

`ea-gen render-check INPUT --json` returns an API v1 envelope. Read result.layout for counts, result.diagrams for per-view data and result.diagnostics for up to 100 examples. Each warning records a code, severity, diagramId, elementIds, representative x/y, message and suggestion. Coordinates may refer to a route start or node center. Source-only notices use (0,0). No quality score is assigned.

| Codes | Meaning |
| --- | --- |
| overlappingElements, outOfBounds | Intersecting unrelated boxes or placement outside a parent. Ancestors are excluded from sibling overlap checks. |
| textOverflow, clippedLabels | Estimated label width or baseline exceeds its node. These tests do not prove pixel-level readability. |
| connectorThroughNode, edgeIntersections | Unrelated node crossed or route pair intersects. Shared endpoints and sequence timelines are excluded. |
| invalidArrowDirection, invalidGeometry | Degenerate marker segment or very small shape. |
| missingFonts | JDK glyph coverage check when print fonts are requested. Viewer-side coverage is unknown. |
| hiddenElements, unsupportedElements | Hidden diagram links and custom occurrence styles or bend data that cannot be replayed. |
| missingEndpoints | Missing route endpoint. The input validators normally reject such references first. |

`--strict` turns warnings into INVALID_MODEL before file publication. Run again without strict for details. Invalid JSON, unknown constructs, corrupt projects and invalid coordinates can fail at input validation. The CLI preserves established error codes. The MCP result omits detailed arrays above 65,536 characters and marks truncation. Directory manifests retain the CLI report.

Use `--timings` to request nanosecond phase measurements. A diagram is limited to 2,500 nodes and 3,000 links. Selection totals are limited to 10,000 nodes, 15,000 links and 200,000 primitives. The parser still reads the complete source. JSON input is capped at 32 MiB. Use single-view selection on large projects. Directory files are staged in memory with a 64 MiB aggregate output guard. Multi-page PDF and single-file HTML retain selected scenes. No claim of streaming or transactional multi-file writes.
