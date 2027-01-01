# MCB Builder

**A Minecraft 26.2 bot that builds schematics the way a patient survival player would.** Hand it a schematic and it
builds it from empty ground to a finished, cleaned-up build, unattended. It walks, jumps, climbs and sneaks, never
flies or airplaces, and acts only through keys and mouse clicks.

[**Download**](https://github.com/Owlhours/mcb-builder/releases/latest) · [Singleplayer mod](builder/README.md) ·
[Client mod](client/README.md) · [How it works](docs/METHOD.md) · [Before you build on it](docs/BUILDING-ON-IT.md) ·
[History](docs/HISTORY.md) · [Prompts](prompts.md)

![The bot partway through a stone castle: yellow scaffolding columns stand against the walls, and a row of supply chests sits in front](docs/media/hero-castle-scaffolding.webp)

Free, open source (MIT) and unofficial: you run it in your own copy of Minecraft: Java Edition.

## Results at a glance

| build size | completed | status |
|---|---|---|
| **Small** (under 10,000 blocks) | **698 / 703 (99 %)** | goal met (95 %+) |
| **Medium** (10,000 to 100,000 blocks) | **241 / 254 (94.9 %)** | close to the goal |
| **Big** (over 100,000 blocks) | 24 / 43 (56 %) | work in progress |

Measured on 1,000 builds drawn at random from a corpus of about 75,000 public schematics, with redstone machines and
blocks a survival player can't place filtered out (release 1.0.0, in a simulator that matched the real game; details
below and in [docs/METHOD.md](docs/METHOD.md)). Later releases were checked in the real game code on smaller sets, and the
1,000-build sample has not been re-run for them.

## What it does

![Timelapse: the castle rises from its foundations as scaffolding columns go up and come down](docs/media/castle-timelapse.webp)

- **Correct block states.** Every click is checked against Minecraft's own placement code first, so stairs, slabs,
  logs, doors and trapdoors come out facing the right way.
- **Its own scaffolding.** Pillars and bridges reach high or overhanging parts, and come down again at the end.
- **Never stuck for long.** It keeps a way back to its supplies, and digs itself out if it gets boxed in.
- **Restocking.** It plans trips to the supply containers for the blocks it needs next.
- **A self-check.** It judges the result against the schematic, section by section.

| | |
|---|---|
| ![Close up: scaffolding columns and ladders against a half-built stone wall](docs/media/scaffolding-closeup.webp) | ![A ring of floating islands on tall supports, built by the bot](docs/media/floating-islands.webp) |

**How well it builds.** In testing, release 1.0.0 completed **963 of 1,000** randomly drawn builds, and **89 %** of
builds over 10,000 blocks. That sample left out builds with redstone components and builds with blocks a survival
player can't place; on an unfiltered sample it was 929 / 1,000. These figures come from a simulator that matched
the real game tick for tick on the builds checked in both; [docs/METHOD.md](docs/METHOD.md) says how they were
measured. The 1,000-build sample has not been re-run for 1.1.0. Release 1.1.0 was measured in the real game code
(headless, repeatable runs, three sites) on smaller development sets: on a 130-build set it passes at least as often and
takes about half the game time of the first tree after 1.0.0 (12-02), and it does much better where temporary blocks
are limited or falls hurt (see [docs/HISTORY.md](docs/HISTORY.md), "1.1.0"). Release 1.2.0 adds survival behaviours
(eating, tools, a shelter at night, recovery after a death, silk touch) that act only in survival, with depot results
identical to 1.1.0 ("1.2.0"). Release 1.3.0 (builder 1.3.0, client 0.5.0) makes survival more reliable (fewer stuck or lost builds after deaths, fights
and hunger problems, supply stalls) and adds a record of what the survival runs did; depot results are unchanged ("1.3.0"). Release 1.4.0 (builder 1.4.0, client 0.6.0) catches more falls onto odd blocks, lets a stranded bot climb down, and finishes more of the last blocks exactly ("1.4.0"). The source here is ahead of that release: in
the client mod, big builds pass about twice as often (69 of 98 held-back builds over 100,000 blocks, 34 before, in the simulator and without mobs), and a
survival build fights mobs and hides at night instead of pausing ("Unreleased").

## Two mods

| | for | what it drives |
|---|---|---|
| [**builder**](builder/README.md) (`mcb-builder`) | singleplayer test worlds | a bot player named Builder, next to supply chests the mod sets up and fills for you |
| [**client**](client/README.md) (`mcb-client`) | your own character | your player, with supplies from containers you register, and safety stops that hand control back to you |

## What you need

- **Your own copy of Minecraft: Java Edition 26.2.** This repository contains no Minecraft code, assets or data.
- **Fabric Loader 0.19.5** or newer, and **Java 25**. The client mod also needs **Fabric API**.
- The jars are on the [releases page](https://github.com/Owlhours/mcb-builder/releases/latest), with a
  `SHA256SUMS` file to check them against (`sha256sum -c SHA256SUMS --ignore-missing`).

**Build it yourself:** run `builder/build.sh` or `client/build.sh` with a JDK 25. Minecraft 26.2 ships unobfuscated,
so the mods compile directly against the vanilla jars; the scripts download those from Mojang (and Fabric Loader,
Mixin and Fabric API from the Fabric Maven) into a local `.deps/` folder, check each against a pinned SHA-1, and
use them only to compile. They are never committed or redistributed. Every push is built by
[GitHub Actions](.github/workflows/ci.yml), which also runs `tools/check-public-tree.sh`: it fails if game files,
schematics or compiled code are anywhere in the repository or its history.

**Minecraft 26.3:** `MC=26.3 builder/build.sh` builds the singleplayer mod for 26.3. The client mod does not build for 26.3 at
the moment (Tactical View needs GLFW and Meteor Client).
Only the adapter knows the difference between the versions ([adapter/versions/](adapter/versions/README.md)); the
regression gate passes on 26.3 with its own expected results. The 26.3 jar has not yet been tried in a real game, and the released jars and every
measured number above are for 26.2.

## For developers

The planner is plain Java with no Minecraft classes (`core/`); everything that touches the game is in `adapter/`.
Four pieces can be taken on their own, each with a README and a runnable example:
the [schematic readers](core/src/mcb/schem/README.md), the [judge](core/src/mcb/build/README.md), the
[route search](core/src/mcb/bot/README.md) and the [placement oracle](adapter/README.md).

Before and after a change, run `tools/test.sh` (unit tests, no game needed), `gate/gate.sh` (31 test builds,
generated in code, built by the real bot in the headless game; every tick and count must match) and
`tools/client-check.sh` (the client mod's planner in the client's settings, against its recorded rows, plus
float, shortage and death checks). CI runs all three. Behaviours still under test are behind switches with defaults in `core/src/mcb/bot/Sw.java` (`MCB_<X>=off` turns
one off, `MCB_STOCK=1` turns them all off), listed with every other switch in [docs/SWITCHES.md](docs/SWITCHES.md); `MCB_DETRAND` makes headless runs repeatable
([adapter/README.md](adapter/README.md)). After a deliberate change of behaviour, re-record with
`gate/gate.sh --record` (per Minecraft version) and `tools/client-check.sh --record`. [docs/DESIGN.md](docs/DESIGN.md) explains
the layout and how "nothing changed" was checked when it was reorganised;
[docs/BUILDING-ON-IT.md](docs/BUILDING-ON-IT.md) what you are walking into.

## How it was made

The code was written by Claude agents in an automated loop against a fixed benchmark, over ten days in November 2026,
and then in a series of measured experiments in December 2026 (release 1.1.0), with a person setting the goals and
making the calls. The commit history is the real development history, and the
commits name the agent in a `Co-Authored-By` line. Changes were judged by measurement on held-out builds rather than
read line by line; [docs/BUILDING-ON-IT.md](docs/BUILDING-ON-IT.md) explains what that means for anyone reusing the
code, and [prompts.md](prompts.md) records what the owner asked for along the way.

## Licence

MIT, for this project's original work; see [LICENSE](LICENSE).

NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT. Minecraft is a trademark
of Mojang Synergies AB; its code and assets belong to Mojang and Microsoft under the
[Minecraft EULA](https://www.minecraft.net/en-us/eula).
