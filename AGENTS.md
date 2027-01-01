# AGENTS.md — RPGServer (`Daniel730/civs-quests`)

Paper plugin powering the **Taverna dos Amigos** RPG layer: quests, progression, layered hearts/food, light mode (`/leve`), kingdom buildings/Civs architectural generator (`obra`), zone music (`/musica`), and integration with `Civs`.

## Current Runtime & Branch Truth
- **Target runtime:** **Paper 26.3 / Java 25** (compiled against `paper-api 26.1.2.build.72-stable`).
- **Active base branch:** **`master`**.
- **Companion Civs repo:** `Daniel730/Civs` on branch **`chore/paper-26.2-audit`** (do **not** use `Civs`'s stale `master`).
  - `pom.xml` has a `system`-scoped dependency on `../Civs-1.11.6/target/civs-1.11.7.jar`.
  - When creating a `Civs` worktree locally, use sparse-checkout excluding `scripts/qa/.venv/` (~4 GB historical venv).

## Architecture Overview
- `quest/` & `progression/`: RPG paths (`warrior`, `merchant`, `builder`), quest chains, perks, rebirth, sync.
- `tracker/`: `/rastrear` ground trail and HUD. Put `WaypointTrackerService.trackButton(...)` on any message about a place, with the exact place even when the text is vague (players could not find a rounded spot).
- `obra/`: kingdom works, ready-made Civs houses (`CivsHouse`, `CivsRelief`, `CivsLook`, `CivsArchitect`), palette swapping, dragon balls.
- `obra/ObraLife`: the day of the towns' people (work, visits, meals, sleep) and how they react to monsters, rain, players and explosions. Only people within 48 blocks of a player are awake. Who fights, who runs and all their lines are in `life.yml` (jar only); `LifePlan` and `LifePath` are the pure, tested parts. A body away from its post is flagged with `ObraPeople.free(...)`, otherwise `ensure` puts it back.
- `obra/Friend*`: friendship with the towns' people. `FriendService` has the menus, gifts, `/amigos` and who walks with whom; `FriendCompanion` is one person walking along (a hidden wandering trader finds the way and the figure is moved to it); `FriendTrips` runs the adventures out in the world, which build nothing and only spawn entities that are not saved. `FriendBook` (kept in the player's own data, by the person's name), `FriendTales` and `FriendPlaces` are the pure, tested parts. Tastes, lines, stories and rewards are in `amizade.yml` (in the jar; a copy in the plugin folder wins, `/amigos recarregar`). Everybody in `life.yml` needs an entry there too. Whoever is out with a player is flagged with `ObraPeople.away(...)`, so `ensureNpcs` leaves their post empty.
- Civs blueprints (`/plantas`): the store is Civs' own per-player stash (`blueprints` menu); `CivsHook.storedBlueprints` / `takeStoredBlueprint` let the ready-made buildings use them from there.
- `festa/`: the Christmas party at the lobby tavern (`/natal`). Hours, dates and gift are in `festa.yml` (a copy in the plugin folder wins, `/natal recarregar` applies it). `FestaDecor` writes every block it changes to `festa-blocos.txt` first and puts them back when the dates end, so never change the tavern's decorated blocks by other means meanwhile. `FestaPlan` and `Carols` are the pure, tested parts; `obra/ObraParty` borrows the towns' people during the party.
- `festa/NewYearService`: until the date in `anonovo.yml` the towns (Civs and the seed's) launch fireworks where somebody is near (`/fogos`, `/fogos recarregar`). `NewYearPlan` is the pure, tested part.
- `village/`: the "Avisos" tab of the hub (`/avisos`) lists what waits to be done in the player's villages (stopped farms, missing blocks, power, housing, deliveries). New reminders about a village belong there, not in the chat.
- `storage/`: `/baus` keeps village chests sorted. It never touches the chests of shops and producing buildings; every move is journaled first, and code that moves chests must call `VillageStorageService.chestsMoved(...)`. `VillageCrafting` lets the town's crafting tables use those chests through the recipe book and gives back what is not used.
- `storage/` (`/trabalho`): the residents of a town work in it once an owner turns it on: harvest to the warehouse, tools and supplies to the buildings, surplus sold, missing tools crafted. `WorkShift` is the pure, tested plan of one shift and `VillageWorkService` reads and writes the chests in one tick (checked and journaled). Money is limited per day by how many people work, counting what is taken to buildings that pay; keep it that way when changing prices in `trabalho.yml`. The people walking with loads (`ObraLife.errand`) are only for show.
- `food/` & `hud/`: Valheim-style meals, layered hearts (`HeartStackService` with optional `coracoes.zip` pack), HUD composer. The action bar belongs to the hearts: short gains go through `HeartStackService.points`, notices through `HudMessageService`.
- `food/MonsterZones` & `world/WorldEventService`: the danger keeps up with the players. Zones start 150 and 600 blocks from the nearest town and get worse as it grows (`town-threat`); hordes grow with the town and the weekly boss with each defeat. Harder monsters count more where a building asks for hunting (`ObraService.huntWorth`), and a town needs weekly bosses to grow (`boss-gate` in `obras.yml`, all towns).
- After a path: four more quests up to `<path>_lenda` and the weekly `<path>_contrato`. They use `zone_kill`, `world_event`, `town_type` and `obra_stage`; a ready-made building counts once for each kind, because taking it down gives everything back.
- `weapon/`: the swap-hands key (F) puts the weapon on the player's back and draws it. The weapon is kept in the player's persistent data (same file as the inventory, so no loss or copy); `WeaponBack` only draws it, with an item display riding the player.
- `qa/`: records what players try and what the server answers (`docs/QA-ANALYST.md`). It must only watch, and never write passwords or private messages.
- `light/`: per-player `/leve` mode for weak PCs.
- `seat/`: moves of players seated with GSit (`/sentar`, jump cycles). Only drawn on the clients: pretend items and head turns are packets (`SeatPackets`, by reflection), never real inventory or rotation. The own client cannot hold a use pose, so it gets a loaded crossbow (`SeatProps.own`).
- `music/`: positional zone music (`TavernMusicService`, `/musica`) with a dedicated pack UUID so it coexists with `coracoes.zip`. Audio packs live in GitHub Releases (`taverna-sounds-v2`), **not** as `.ogg` binaries in git.
- `pack/JoinPackService`: offers all resource packs in one request while the player is still connecting. Never send a pack from a join handler: each one reloads every texture inside the world, which closes the game of some players with shaders.
- `hook/CivsHook.java`: single boundary to `Civs`. Use safe reflection for new `Civs` methods until the companion PR is merged so CI stays green.
- `gui/`: `PlayerHubGui` (Central), `QuestJournalGui`, `GuideConversationGui`, `GuiMotion`.

## Build, Test & Package
```bash
mvn -B test package
```
- Requires **Java 25** and **Maven 3.9.x**, plus `../Civs-1.11.6/target/civs-1.11.7.jar`.
- Do **not** run heavy builds/clones on the production host (`nuvem`, sensitive boot SSD and shared 7.4 GB RAM). Build locally or in CI.
- Keep all unit tests green (`mvn -B test`). Add unit tests for new non-trivial logic.
- Conventional PR titles are enforced by CI (`feat(...)`, `fix(...)`, `docs(...)`, `chore(...)`).

## Safety & Workflow Rules
1. **Branch → PR → CI green → merge → deploy when server is empty.**
2. **Visual/world changes** (buildings, relief, tavern lobby): share before/after renders before merging/deploying.
3. **Never touch production `MAX_HEALTH` / `healthScale` from `Civs`** — layered hearts belong to `RPGServer`.
4. **Never commit secrets**, `.env`, tokens, webhooks, or large binary audio packs.
5. **Engineering standards:** see `docs/AGENT-ENGINEERING-STANDARDS.md` (Java tooling only — no Biome/Knip/Stryker/Playwright).
6. **Language:** respond to Daniel in Brazilian Portuguese; commits and PR titles in conventional English.
