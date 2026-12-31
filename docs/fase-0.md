# F0 — Consulta antes do login com Create 6.0.10

Em 29/12/2026 o cliente real sem Create identificou a versão exigida **antes de iniciar o login** em duas execuções. No controle sem anúncio, reconheceu que não havia informação. Deixamos o login prosseguir nos três casos para observar a rejeição original. A prova atende à pergunta de viabilidade de [F0](roteiro.md). R01 e R02 ainda precisam de integração com a tela de conexão e de uma política geral de classificação.

## Evidência observada

Windows, Temurin 21.0.13.1+2, Gradle 9.2.1, ModDevGradle 2.0.151, Minecraft Java 1.21.1 e NeoForge 21.1.269 nos dois lados. O cliente tinha somente o mod experimental e a plataforma. O servidor dedicado carregou adicionalmente Create 6.0.10, Flywheel 1.0.6 e Ponder 1.0.82+mc1.21.1 a partir de um único arquivo em `mods/`.

| Execução | Consulta no cliente | Início da conexão | Rejeição do NeoForge | Canais ausentes |
| --- | --- | --- | --- | --- |
| Anúncio ativo | 10:44:26 · MISSING 6.0.10 | 10:47:21 | 10:47:21 | 114 Create e 3 Ponder |
| Controle | 13:30:53 · UNSUPPORTED | 13:30:58 | 13:30:59 | 114 Create e 3 Ponder |
| Repetição | 13:32:13 · MISSING 6.0.10 | 13:32:17 | 13:32:18 | 114 Create e 3 Ponder |

Horários locais. A primeira inicialização aguardou a tela de acessibilidade. Esses intervalos incluem o carregamento do jogo e não medem latência da consulta. O primeiro mundo plano teve um aviso de erro de configuração de camadas e iniciou normalmente. O erro não reapareceu no controle ou na repetição com o mundo salvo.

O servidor registrou a desconexão em `ServerConfigurationPacketListenerImpl`. O cliente abriu `ModMismatchDisconnectedScreen` com canais obrigatórios ausentes, entre eles `create:toolbox_dispose_all` e `ponder:clientbound_config`. O controle manteve a instrumentação e o Create, desativando apenas a publicação. Não foi testado um servidor vanilla nem uma entrada bem-sucedida no mundo.

## Experimento e decisão

1. [Probe.java](../poc/src/main/java/f0/Probe.java) lê a versão interna via `ModList` no evento de início do servidor. A classificação bilateral do Create foi configurada explicitamente para este experimento. O servidor anuncia `F0/1 create=6.0.10` na descrição temporária do status (MOTD).
2. [ClientProbe.java](../poc/src/main/java/f0/ClientProbe.java) consulta o status durante a inicialização do cliente, antes do Quick Play. [Preflight.java](../poc/src/main/java/f0/Preflight.java) usa o protocolo de status 767 pela porta do próprio jogo e compara a versão com o inventário ativo. Sem marcador, registra ausência de suporte. Falhas de transporte ou marcador inválido produzem erro. Nenhum inventário é enviado.
3. O login de controle segue normalmente até a negociação de canais. O evento de registro das tarefas normais de configuração não apareceu nos logs. A inspeção do patch de `ServerConfigurationPacketListenerImpl` no [userdev 21.1.269](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.269/neoforge-21.1.269-userdev.jar) mostra que a negociação começa antes dessas tarefas. Em [NetworkRegistry e NetworkComponentNegotiator](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.269/neoforge-21.1.269-sources.jar), canais obrigatórios ausentes causam desconexão. [Documentação das tarefas de configuração](https://docs.neoforged.net/docs/1.21.1/networking/configuration-tasks/).

**Decisão para o próximo protótipo** — consultar requisitos antes do login ao clicar em Entrar. Preservar o MOTD original. Avaliar uma extensão versionada do status, com limites de tamanho e tempo, detecção de suporte, tratamento de proxies e nova consulta se os requisitos mudarem. O marcador de laboratório é público, pode ser falsificado, só representa um mod e não autoriza instalações. A porta, o endereço e a versão do protocolo são fixos apenas nesta prova.

## Identificação do arquivo e obrigatoriedade

O [arquivo oficial](https://modrinth.com/mod/create/version/6.0.10%2Bmc1.21.1) foi obtido do CDN do Modrinth. O SHA-512 calculado localmente coincidiu com o publicado e a [consulta reversa](https://docs.modrinth.com/api/operations/versionfromhash/) retornou o mesmo projeto e versão.

| Campo | Valor |
| --- | --- |
| Projeto, versão e arquivo no Modrinth | `LNytGWDc`, `UjX6dr61`, `V876RuGl` |
| Nome e tamanho | `create-1.21.1-6.0.10.jar` · 19.123.767 bytes |
| Versão publicada e interna | `6.0.10+mc1.21.1` e `6.0.10` |
| SHA-512 | `11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b` |

O [projeto na API v2](https://api.modrinth.com/v2/project/LNytGWDc) retornou `client_side=optional` e `server_side=required`. A [versão](https://api.modrinth.com/v2/version/UjX6dr61) listou zero dependências externas. O JAR exige Minecraft 1.21.1 e NeoForge a partir de 21.1.219. Seu `META-INF/neoforge.mods.toml` declara Ponder obrigatório nos dois lados e Flywheel no cliente. Ambos estão embutidos, assim como Registrate. A inspeção de `AllPackets` e de `NeoForgeNetworkHelper` no Ponder embutido mostrou registro de canais com versão. A rejeição real confirma a exigência do cliente nesta combinação.

**Política proposta para R02** — usar evidência bilateral confirmada e rastreável para a versão e o loader em questão. Excluir itens opcionais, exclusivos de um lado ou inconclusivos. Exigir revisão administrativa quando os sinais divergirem. Não deduzir obrigatoriedade só pela presença no servidor, por uma etiqueta do catálogo, pelo namespace do canal ou pelo campo de lado de uma dependência. Resolver o arquivo que contém o mod antes de sugerir downloads para evitar pedir Ponder em duplicidade.

## Pesquisa no Prism Launcher

Leitura estática na revisão `40dc36e340238f6966c5f343d2ecd05712079fbc`. Nenhuma conta ou chave do Prism foi utilizada.

- [ResourceAPI](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/modplatform/ResourceAPI.h#L80) separa busca, versões e dependências por provedor. [ModrinthAPI](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/modplatform/modrinth/ModrinthAPI.cpp#L105) aplica facetas e identifica arquivos por hash individual ou em lote.
- [ModrinthPackIndex](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/modplatform/modrinth/ModrinthPackIndex.cpp#L215) distingue tipos de dependência e escolhe arquivo por preferência ou indicador primário. Para sincronizar, fixar a identidade do arquivo pelo hash, mesmo quando houver vários arquivos na mesma versão.
- [FlameAPI](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/modplatform/flame/FlameAPI.cpp#L259) filtra o CurseForge por jogo e loader. [EnsureMetadataTask](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/modplatform/EnsureMetadataTask.cpp#L352) usa correspondências exatas de fingerprint. Usar o fingerprint para busca e validar o conteúdo separadamente. Não houve consulta autenticada ao CurseForge.
- [ResourceDownloadTask](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/ResourceDownloadTask.cpp#L69) admite verificação por hash. [BlockedModsDialog](https://github.com/PrismLauncher/PrismLauncher/blob/40dc36e340238f6966c5f343d2ecd05712079fbc/launcher/ui/dialogs/BlockedModsDialog.cpp#L126) orienta obtenção manual. Preservar as restrições do provedor e nunca aceitar um JAR entregue pelo servidor.

## Troca de arquivos e validação

O [teste de troca](../poc/Test-FileSwap.ps1) passou nos cinco casos de colisão, bloqueio exclusivo, aplicação após liberação, restauração após falha injetada e nova tentativa. A revisão identificou uma colisão de destino. A correção impede mover a versão antiga se o destino já existir e registra se a transação instalou o arquivo novo. A revisão posterior não apontou pendências nesse escopo.

O teste usou texto fictício e um bloqueio no próprio processo. Ainda falta validar o encerramento real da JVM, recuperação de queda abrupta e lotes de vários mods. Nenhuma troca foi feita numa instalação do jogador. Os [15 testes Java](../poc/src/probe/java/f0/ProbeTest.java) exercitam a política explícita, versões e leitura de pacotes. A classificação de outros mods não foi demonstrada em jogo.

Consulte as [instruções de reprodução](../poc/README.md) e o [plano de validação](validacao.md). Os logs brutos ficam fora do Git em `build/f0/`.
