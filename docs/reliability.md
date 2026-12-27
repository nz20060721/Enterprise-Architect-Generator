# Reliability engineering notes

## Repository scale

The [measurements](repository-benchmarks.md) cover three bounded source trees. Gson produced the largest graph. Its generation peak exceeded analysis RSS and its layout warnings dominated the other cases. Sampled peaks cannot identify a particular allocation. Profile graph construction, staged readback and layout separately before changing the pipeline.

Analysis collects source text and parser output before resolving symbols. Keep the existing 1,000-file, 8 MiB, 500-classifier and 4,000-edge limits. A future per-file cache would need a content hash, relative module path, parser and contract versions, language and options. Invalidate reverse import and re-export dependencies after a move, deletion or signature change. Recompute affected calls and diagrams, and compare against a fresh full run. Existing sync previews operate on models and do not cache syntax.

A streaming parser could emit file-local records into a bounded store, then resolve against a cross-file symbol index. Atomic publication still needs complete references. For batched generation, first assign stable identities, then insert definitions and members before links and placements. Keep one transaction or disposable Jet copy and verify the whole graph before publication. These changes remain proposals.

## UML and XMI

The [structural subset](model-intelligence.md) maps supported classifiers, members and relations to UML and uses generator metadata for EA-specific identity and view information. Preserve IDs and resolve references before import. Validate external editors with a round trip comparing IDs, types, endpoints, containment, members and placements. Metadata removal, arbitrary profiles and unsupported behavior diagrams can lose information. The tested Eclipse UML2 5 path depends on the extensions. General UML/XMI conformance remains unverified.

## Supply chain

The [publisher](../.github/workflows/publish-release.yml) checks the tested source SHA and workflow artifacts and verifies release digests. SHA-256 detects mismatches against trusted checksums. Maven versions, parser wheels and Babel are pinned. Python build tools and action tags still move. Pin actions by reviewed commit and lock build tools with hashes before claiming reproducibility.

For a future release, generate a CycloneDX SBOM from resolved Maven dependencies, the SDK wheel and native components. Attach GitHub artifact attestations for the exact packaged bytes using workflow identity and verify the source repository and workflow before distribution. This needs a scoped publishing job with identity and attestation permissions. Provenance, SBOMs and platform signatures are not published by this change. Windows Authenticode and macOS signing and notarization need separate credentials and maintainer approval.
