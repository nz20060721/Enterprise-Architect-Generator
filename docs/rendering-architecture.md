# Rendering pipeline

1. RenderInput reads JSON through ModelInput or uses ProjectSnapshot and SharedRepository to retain the IR v2 placement graph. Extra EA member flags and connector hints are looked up by GUID. A SHA-256 comparison brackets snapshot acquisition.
2. RenderDiagram measures text by Unicode code point, builds a derived diagram with size hints, calls DiagramLayout or BehaviorLayout and computes container bounds. It never changes the model. Nested groups are limited to 64 levels.
3. RenderRouting clips lines against rectangle, ellipse or diamond boundaries, tries orthogonal alternatives, places labels and draws vector markers. Rounded corners, actors and perspective boxes use their rectangular envelopes. Crossings are checked during routing.
4. RenderScene contains ordered frame, connector, node and caption groups. Each group carries a model ID, kind, optional endpoints and drawables. Rectangles and ellipses share a box, paths represent open or closed point lists. Text keeps style and anchor information. Scene extents include marker and text geometry. IDs are encoded for SVG. Arbitrary path transforms, clipping masks and a standalone library API are future work.
5. RenderSvg serializes selectable text and escaped attributes. The HTML shell uses DOM text operations and no remote assets. RenderPrint walks the same scene using headless JDK font outlines, ImageIO and a small PDF path writer. RenderCommand owns selection, diagnostics aggregation and exclusive file creation.

## Self views

Run `python tools/render_examples.py` after packaging to compare all twelve SVGs with the reviewed output. Use `--publish-examples` only for an intentional refresh and inspect the diff. This also writes target/self.html. No source code is run by the analyzer.

The tool analyzes src/main/java to IR v2, selects model dependencies and projects small views. Architecture groups related types by a maintained mapping. Class views include up to three fields and three methods per type. The last diagram explicitly checks CLI, SDK and MCP call sites in source because syntax analysis alone cannot resolve subprocess calls. These are static views, not a runtime trace.

| View | Generated SVG |
| --- | --- |
| Project components | [Architecture](rendered/architecture.svg) |
| Core dependencies | [Core](rendered/core.svg) |
| Rendering | [Renderer](rendered/renderer.svg) |
| Database adapters | [Repositories](rendered/database.svg) |
| CLI, SDK and MCP | [Entry points](rendered/entrypoints.svg) |
