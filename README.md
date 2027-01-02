# ModTether

**In-game mod manager and server mod synchronizer for Minecraft Java Edition.**

ModTether helps you match a server's declared mod requirements without losing your personal mods. Browse Modrinth, review exact versions and dependencies, manage installed mods, and save per-server profiles.

> **Beta:** use a backup or a separate launcher instance first. ModTether is not a guarantee that every mod or server is compatible.

## Download

Get an exact matching JAR from [GitHub Releases](https://github.com/MatheusFL99/ModTether/releases). Install **one** ModTether JAR per instance.

| Minecraft | Loader | Exact loader version | Java |
| --- | --- | --- | --- |
| 1.21.1 | NeoForge | 21.1.269 | 21 |
| 1.21.1 | NeoForge | 21.1.268 | 21 |
| 26.1.2 | NeoForge | 26.1.2.130 | 25 |
| 1.21.1 | Fabric | 0.20.1 | 21 |

The Fabric build does not require Fabric API. The manager runs on the client. Install the matching JAR on a dedicated server for synchronization. Ordinary Forge is not yet supported.

**Server visibility.** ModTether publishes a reference inventory in the public server status, including mod IDs, versions, available names and file hashes. Use `mod_id=exclude` in `config/mcmoddownloader.properties` to omit an ID. Only explicitly confirmed requirements are checked before login.

## Features

- Browse and download matching versions from Modrinth, including required dependencies.
- Compare declared server requirements before login, with a confirmation step before downloads.
- On NeoForge 1.21.1, match missing channels to the server's public ModTether inventory and review the exact file by SHA-512. Name search remains available if file identity is unavailable.
- Install, update, enable, disable, pin and remove mods; review file changes and restore backups.
- Store and exchange local server profiles, preserving personal mods by default.
- Check file hashes and apply file changes after Minecraft closes.
- English and Brazilian Portuguese UI.

## Guia em português

1. Baixe o JAR da combinação exata de Minecraft e loader.
2. Coloque-o na pasta `mods` da instância e abra o Minecraft.
3. Abra **Gerenciador** no menu principal. Confira a revisão antes de baixar ou alterar arquivos.
4. Para detectar diferenças antes do login, o administrador pode declarar os requisitos pelo ModTether. Servidores com esta versão também publicam um inventário de referência no status. Consulte o guia para excluir IDs dessa publicação.
5. No NeoForge 1.21.1, após uma rejeição por canais ausentes, o ModTether usa o inventário para mostrar a versão exata e localizar o arquivo pelo SHA-512. Se faltar essa informação, confira a versão com o administrador antes de usar a busca por nome.

Consulte o [guia completo](mod/README.md) para configurações, perfis, consentimento, backups e recuperação. O CurseForge permanece oculto nesta beta. Nem toda modificação é obrigatória nos dois lados; o administrador precisa confirmar as exigências. O inventário local não é enviado ao servidor de jogo. Consultas ao Modrinth podem enviar hashes de arquivos conforme o fluxo de revisão.

## Build and development

With Java 25 and Java 21 available (`JAVA_HOME` and `JDK21` on Windows):

```powershell
./mod/gradlew.bat -p mod --console=plain testMatrix build
```

See [technical documentation](docs/README.md), [release workflow](CONTRIBUTING.md) and [changelog](CHANGELOG.md). Historical laboratory instructions refer to the former name MC Mod Downloader and development JARs. Mod ID `mcmoddownloader`, config paths and profile schema stay unchanged.

This is an unofficial Minecraft mod, not affiliated with Mojang, Microsoft or Modrinth.

**License:** All Rights Reserved (unchanged from the existing mod metadata).
