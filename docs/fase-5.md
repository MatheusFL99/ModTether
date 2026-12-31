# F5 — Seleção de fonte em Explorar

**V14 pendente.** A partir da [F6](fase-6.md), o CurseForge e o seletor de fontes ficam ocultos no gerenciador, mesmo com chave configurada. O Modrinth permanece disponível. O relato abaixo documenta a implementação preservada da F5 e seu ensaio isolado. Consulte as [decisões técnicas](harness/mc-mod-downloader.md).

## Comportamento preservado no laboratório

- A fonte inicial é o Modrinth. O botão em Explorar alterna o catálogo consultado. A troca conserva o texto e a fila. Sem chave de API, o CurseForge exibe instruções e desabilita a busca.
- Uma versão com distribuição restrita ou incerta mostra a página oficial. O botão de verificação só aparece para uma candidata com permissão explícita, URL aceita e SHA-1. O jogador escolhe se deseja consultar o Modrinth com esse hash.
- Para automatizar a instalação, o Modrinth precisa confirmar um arquivo primário compatível e publicado com mesmo SHA-1, nome e tamanho. O download do arquivo escolhido usa a URL recebida do CurseForge. O SHA-512 do Modrinth e o SHA-1 do CurseForge são conferidos sobre os bytes recebidos. As dependências são resolvidas pelo catálogo do Modrinth e conferidas nos metadados dos JARs.
- A fila mantém uma escolha por projeto correspondente no Modrinth e pede confirmação para trocar a origem. Recusa o mesmo SHA-512 em projetos distintos e o mesmo projeto do CurseForge com identidades conflitantes. O lote também recusa arquivos já instalados mesmo se renomeados. A verificação de IDs internos continua protegendo a instância antes do agendamento.
- A origem é visível na seleção, nos detalhes da fila e na revisão. O recibo registra a origem por arquivo. Após reiniciar, a tela de histórico mostra nomes e hashes. Atualizações e servidores continuam no Modrinth.

## Verificações de 30/12/2026

Com Java 21, PowerShell 7 e caches preparados, execute na raiz do repositório.

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test --tests '*CurseForgeTest' --tests '*DownloadQueueTest' --tests '*InstallationTest' --tests '*ModrinthTest'
./mod/gradlew.bat -p mod --offline --console=plain test build
```

Os 62 casos focados passaram. Os [testes do adaptador](../mod/src/test/java/dev/mcmoddownloader/install/CurseForgeTest.java) usam respostas simuladas. Os cinco casos em [MultipleSources](../mod/src/test/java/dev/mcmoddownloader/install/InstallationTest.java) exercitam fila e recibo misto, autorização revogada inclusive na repetição, identidade alterada ou ambígua, transferência corrompida e JAR local renomeado. O lote permitido foi preparado em diretório temporário, sem agendar a troca. Resultados gerais no [histórico](historico.md).

### Ensaio gráfico

Use uma instância vazia de laboratório, com sessão gráfica e acesso ao Modrinth. O Gradle opera com o cache local. Para observar o aviso de chave ausente, execute sem a variável do CurseForge. Comece com o diretório indicado ainda inexistente.

```powershell
New-Item -ItemType Directory build/f5/client
Set-Content -LiteralPath build/f5/client/options.txt -Value 'lang:pt_br','onboardAccessibility:false','tutorialStep:none' -Encoding utf8NoBOM
./mod/gradlew.bat -p mod --offline --console=plain -PsourcesSmoke runClient
```

Para repetir em inglês, altere somente a linha de idioma da instância de teste para `lang:en_us` e execute o último comando novamente. Exija o marcador `F5 smoke: provider switch, manual restriction, Create match and back OK` e o encerramento normal.

O [ensaio](../mod/src/smoke/java/dev/mcmoddownloader/client/SourcesSmoke.java) abre o gerenciador, testa o seletor em 320 × 240 e injeta dois descritores simulados diretamente na tela de arquivos. Confere a orientação manual, a verificação de Create 6.0.10 no Modrinth real (`LNytGWDc / UjX6dr61`) e a volta à tela anterior. Nenhum desses descritores é usado para baixar arquivos.

### Pendente para concluir V14

Falta exercitar pesquisa e listagem autenticadas no CurseForge, distribuição permitida e restrita reais, confirmação de substituição entre fontes, transferência pelo CDN, reinício e inventário final. A máquina de laboratório não tinha chave configurada. Um arquivo publicado em apenas um catálogo ou com identificação divergente pode exigir obtenção manual. Não há pesquisa agregada ou dedução de equivalência por título.
