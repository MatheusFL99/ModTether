# Development and releases

## Git workflow

- Keep `main` releasable. Create scoped `feat/...`, `fix/...`, `docs/...` or `release/...` branches.
- Use Conventional Commits: `feat: ...`, `fix: ...`, `docs: ...`, `test: ...`, `refactor: ...`, `build: ...`, `ci: ...`, `chore: ...`. Keep commits focused; review and merge via PR after the platform matrix passes.
- Never commit credentials, local launchers, game worlds, caches, logs or downloaded third-party mod JARs. Preserve the internal mod ID and profile data unless a migration is explicitly planned.
- Use `mod/gradle.properties` as the single version source. For pre-release fixes advance `0.1.0-beta.1` to `0.1.0-beta.2`; use SemVer for new features, fixes and breaking changes once the public API is stable. Minecraft and loader versions are separate artifact classifiers in `mod/targets.json`.

## Release checklist

1. Update `modVersion` and CHANGELOG, add `docs/releases/v<VERSION>.md`, and update affected documentation. Never rewrite a published tag.
2. Build and test every enabled target: `./mod/gradlew.bat -p mod --console=plain testMatrix build` with Java 25 and 21. Verify each standalone JAR and use a disposable instance for gameplay checks. Record limitations.
3. Merge the release change into main (or establish main for the initial release). Create an annotated tag `git tag -a v<VERSION> -m "ModTether <VERSION>"` on that tested commit; push main, then the tag.
4. The platform matrix workflow builds every target and publishes the exact JARs and SHA-256 checksums only if all jobs pass and the tag matches the version. Tags with a SemVer prerelease suffix are GitHub prereleases; stable releases have no suffix. Failed builds do not publish. Retry the failed workflow, not a new tag.
5. Verify the release page, assets, checksums and tag. If a release already exists, do not overwrite it; use a new version for fixes.

No installation or publishing to Modrinth/CurseForge is implied by a GitHub release. Do not include test probes or other mods in distributables.
