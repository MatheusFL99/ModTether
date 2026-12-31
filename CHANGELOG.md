# Changelog

All notable changes are documented here. Versions follow [Semantic Versioning](https://semver.org/); pre-release builds use beta.N until the first stable release.

## [0.1.0-beta.2] - 2026-12-31

### Fixed
- Recognize the NeoForge 1.21.1/FML 4 metadata formats and compatible Jar-in-Jar layouts used by large modpacks.
- Resolve simple additive server synchronization using the actual loaded NeoForge inventory when retained mod archives are transformed or contain libraries.
- Check every retained file hash and existing dependency constraint; reject unsupported changes to discovery, replacement or load order in this compatibility path.
- Query retained Modrinth files in batches and allow space-containing names for already-present files without relaxing the safe download destination rules.

### Validation
- Create+ Beta 2 lab: dedicated server boot and save; actual client setup, reviewed Ultimate Factory download, SHA-512 verification, post-exit installation, unchanged original archives and matching inventory after restart.
- This does not establish universal modpack compatibility or a real-world login. Complex additions or replacements can still require manual review.

## [0.1.0-beta.1] - 2026-12-31

First public beta of ModTether (formerly MC Mod Downloader).

### Added
- In-game Modrinth catalog, download queue, installed-mod management and update checks.
- Server requirement comparison before login, reviewed downloads and verified post-exit installation with backup/rollback.
- Per-server profiles, switching, import/export and loader-specific compatibility.
- Dedicated artifacts for the four supported Minecraft/loader combinations.
- Brazilian Portuguese and English interfaces, platform CI and release process.

### Limitations
- Exact matching loader versions only; ordinary Forge is under evaluation.
- CurseForge intentionally hidden pending independent validation.
- Prior local functional checks do not guarantee compatibility with all modpacks or authenticated servers.

[0.1.0-beta.2]: https://github.com/MatheusFL99/ModTether/releases/tag/v0.1.0-beta.2
[0.1.0-beta.1]: https://github.com/MatheusFL99/ModTether/releases/tag/v0.1.0-beta.1
