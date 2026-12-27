# Contributing

Open an issue with a small synthetic reproducer. Use a feature branch and a pull request against `main`. Read [AGENTS.md](AGENTS.md) for model invariants and [parser setup](docs/code-to-model.md) for trusted dependencies.

Run `mvn -Dea.native.fixtures=target/native-fixtures clean verify` with JDK 17. Check `python tools/compatibility.py --check` and exercise the [installed SDK](docs/python-sdk.md). Include relevant tests and update both READMEs for user-facing changes. Describe the tested backend and any unverified client operations.

Use original examples. Keep EA templates, generated projects, credentials and third-party checkouts private. Wait for all six CI jobs before merging. Report security issues privately as described in [SECURITY.md](SECURITY.md).
