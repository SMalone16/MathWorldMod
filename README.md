# MathWorld — Beacon Challenges

Experimental Paper 1.21.11 / Java 21 plugin for the Eaglercraft classroom server. No client mod required. Eight colored plots (two of each challenge) live in a protected 200×200 hub around a beacon in the **dedicated** `mathworld_classroom` world. Existing survival spawn is untouched. Use only on a backed-up test server first; the reserved MathWorld world is regenerated on startup. Do not use the world name for other builds.

## Play
- `/math enter` saves your normal inventory and brings you to the hub; `/math exit` returns it and teleports back. Crossing the hub boundary also exits.
- The first player through a colored plot's center entrance hosts it. Other players ring its stone button outside; the host gets a chat request and uses `/math accept <name>` or `/math deny <name>`. Accepted players teleport in. Requests expire in 30 seconds; max four collaborators, two darts players. Host departure resets the plot; a guest departure during survival/darts aborts the attempt. Use `/math leave` to leave a plot.
- Supply shed button or `/math supplies`: free legacy-compatible building blocks; no dangerous blocks or storage. Supplies are not allowed in survival/darts.
- Blue geometry: build a solid rectangular prism on the ground with exact base area and volume. Purple fractions: fill the marked 8×6 grid with the target fraction of blue wool, then host submits with `/math submit`.
- Green survival: invite team then host `/math start`. Each player has 20 food points; one point per two horizontal blocks traveled. No refills. Harvest local logs and cobblestone; use starter tools. Construct a rectangular shell with a floor, roof, closed door, two-block-high standing space, crafting table and furnace. Wood fraction target is at least 2/4 or 3/4 of shell cells. Submit before anyone hits zero. Small compact layouts are prototype templates, not formally solved generators; tune after classroom tests.
- Red darts: `/math practice` starts solo; `/math compete` announces a ten-second two-player lobby. Other hub players `/math join <plot>` or ring bell; host approves. Shoot a bow from behind the yellow line at the 12-sector board. Inner ring ×1, outer ring ×2, no triple or separate bull. Exact target (default 61); three darts per turn, miss = 0, overshoot busts and restores the turn-start score; first to zero wins. Solo practice repeats turns. Turn timeout 30s, arrow timeout 5s. Score is server-authoritative based on hit block, not client UI.
- `/math points` shows provisional achievement points. These are **not a finalized reward economy** and grant no survival items.

## Technical design
Inventory vault: per-UUID atomic YAML snapshot before temporary inventory is installed, including inventory/armor/offhand, XP, location, health, hunger, mode and potion effects. No per-item tagging required. Temporary inventories are discarded wholesale. Reward ledger is a separate atomic YAML file keyed by UUID and attempt ID. Restore on exit, disconnect, shutdown and next login after an interruption. This is not a transactional Minecraft playerdata database: abrupt process/disk failures and disabling the plugin after a crash need manual recovery/testing. Keep the vault directory, never delete it or turn the plugin off while unresolved snapshots exist. The server's unauthenticated classroom usernames are not a secure identity system; restrict access and remove public auto-op before real rewards.
Session membership is managed on the main server thread. First entrant becomes host, requests expire, and only accepted members can edit. Protection is scoped to the reserved world. World generation is batched for the floor; plot reset restores tracked materials. On restart all plots reset; in-progress attempts are not resumed. Other plugins may override or interfere with protections; test MathWorld alone first.
UI uses chat and action bar, with vanilla blocks/buttons/signs for legacy browser clients. No custom client dependencies.

## Build and test
`mvn -B clean verify` (Java 21). Output `target/MathWorld-0.1.0.jar`. CI publishes to `dist/MathWorld-0.1.0.jar` only on successful main builds. Unit tests cover fraction arithmetic, connectivity, distance and darts. Live integration tests are still required:
1. Back up a test world and player data; verify inventory including armor/offhand/XP survives exit, logout, shutdown and forced restart. Try crafting, dragging, dropping, containers and crossing bounds. Confirm no reward duplication.
2. Test two simultaneous entrants, denied requests, expired requests, guest teleport, host leaving and 12 students across eight plots.
3. Geometry: exact prism vs hollow/disconnected/wrong-base solutions; fractions: 18/48 for 3/8; stacks outside grid rejected.
4. Survival: verify 10 blocks costs 5 food points, no refill, wood ratio and closed shelter; test whether a solo solution is possible in 40 blocks with starter tools.
5. Darts: verify all 24 cells/sectors visually match actual score, miss, bust, exact finish, wrong-turn shot, lobby timeout, logout and older browser client rendering.
6. Verify other plugins do not bypass protection and no existing world changes. Test crash recovery before classroom use.

## Known prototype limitations
Fixed plot layout and compact resource templates, limited safe block palette, rectangular rather than arbitrary shelters, no persistent match resume or competition queue, no scoreboard sidebar, no finalized reward items. Darts board rendering and translated bow projectiles require a live Eaglercraft test. No external services or telemetry.
