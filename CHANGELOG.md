# Changelog

All notable changes are documented here. Versions follow [Semantic Versioning](https://semver.org/); pre-release builds use beta.N until the first stable release.

## [0.1.0-beta.4] - 2027-01-02

### Added
- Publish a bounded, optional server reference inventory with mod IDs, exact loaded versions and available SHA-512 hashes. Keep it separate from administrator-declared requirements; exclude protected or explicitly excluded, optional, client-only and server-only IDs.
- On NeoForge 1.21.1, match missing-channel rejections to the inventory from the same connection attempt and offer direct installation review of the exact file. If no exact file identity is available, retain the previous name-search flow.
- Show observed missing mods and their exact reference versions separately from administrator requirements in the Servers manager.

### Fixed
- Match Modrinth names containing colons and plus signs, including Create: Tracks+.
- Allow reviewed additive downloads in large FML 4 modpacks using the verified startup inventory, while retaining strict checks for replacements and existing files.

### Validation
- Create+ Beta 2 local lab: two independent clients recovered Create Tracks+ 1.0.6b7 through direct rejection recovery and the manager queue. Each preserved all 177 original JARs, verified the exact SHA-512 and joined the local world after reopening.
- The reference inventory does not make every server mod mandatory. Players still review and confirm downloads. Channel recovery is specific to NeoForge 1.21.1.

## [0.1.0-beta.3] - 2027-01-01

### Added
- Recover missing client mods from NeoForge 1.21.1 channel rejections. Search Modrinth, choose a version and review the installation without leaving the game.
- Offer to restart the same Prism Launcher instance after a verified installation when the original launcher is available.

### Fixed
- Keep compatible Modrinth releases visible when older filenames contain spaces. Validate nested dependencies against the loaded NeoForge 1.21.1 inventory for additive installs.
- Keep Mod manager beside the visible Mods button when Better ModList replaces NeoForge's button or the pack restores its width after initialization.
- Restart the verified Prism executable after a successful installation even when the original launcher exits with Minecraft. Reject a modified binary or changed live process identity.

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

[0.1.0-beta.4]: docs/releases/v0.1.0-beta.4.md
[0.1.0-beta.3]: docs/releases/v0.1.0-beta.3.md
[0.1.0-beta.2]: https://github.com/MatheusFL99/ModTether/releases/tag/v0.1.0-beta.2
[0.1.0-beta.1]: https://github.com/MatheusFL99/ModTether/releases/tag/v0.1.0-beta.1
