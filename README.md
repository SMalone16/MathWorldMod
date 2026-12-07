# MathWorld — Beacon Campus

Paper 1.21.11 / Java 21 plugin for the Eaglercraft classroom server. No client mod required. The primary overworld's original spawn anchors a **200 × 200** protected MathWorld campus. The old dedicated flat world is no longer created. Eight color-coded plots (two per challenge) surround a beacon plaza and supply shed. Terrain is retained except for the plaza, arena pads, access paths, fence and gate approaches.

## Important installation / migration

- Back up your primary world, playerdata and plugin data before installing. This version deliberately constructs permanent infrastructure at the existing spawn; existing builds within its footprint can be overwritten. Test on a copy first.
- The first run records `campus.x/y/z` and builds the fence, plaza, paths and plots. Do not remove the stored anchor or set `campus.built` back to false in a live world without a backup. Subsequent starts reset challenge plots, not the entire campus.
- Set `spawn-protection=0` in `server.properties` and restart Paper so ordinary students can use building plots near spawn. MathWorld supplies its own protection.
- Preserve `plugins/MathWorld/vault/` and points ledger during migration. Old unresolved snapshots are restored on join; players still in the legacy world are moved to the beacon if that world is loaded. Do not delete old worlds or vault data until recovery is verified.
- The overworld's PvP gamerule starts false. Natural mobs and monsters remain enabled outside; peaceful difficulty is changed to normal if necessary. MathWorld cancels creature spawning and crossing into the campus, with a cleanup fallback. This does not disable natural outside survival.
- For players, only `/math spawn` is enabled, including players granted operator status by a classroom server. Console administration remains available. Trusted operators can opt into other commands outside the campus in config.

## Play — no commands required

Players spawn at the beacon plaza. Walk to a colored plot and through its marked south entrance to host; a guest rings the outside doorbell. Hosts right-click the **CONTROLS** button inside the plot to accept or decline requests, start rounds, submit, undo, access building supplies or leave. Requests expire after 30 seconds. All game rules and live feedback are shown in three vanilla boss bars (objective, measured progress, and next step), with action-bar notices and completion titles. No chat progress or chat command input is needed.

- **Blue Geometry:** build a solid rectangular prism with exact base area and volume. HUD compares measured base area and placed blocks to targets and flags gaps or floor contact. Host submits from CONTROLS.
- **Purple Fractions:** fill the 8 × 6 grid with the target fraction of blue wool. HUD reports blue cell count, the exact target and how many to add/undo. Host submits from CONTROLS.
- **Green Survival:** host selects Start. Each player has a 40-block travel budget (20 food points, one per two horizontal blocks). Right-click each resource block with the appropriate starter axe or pickaxe to collect it once without destroying the environment. Craft and build a closed rectangular shelter with floor, roof, closed door, standing space, crafting table and furnace. HUD reports shell progress, wood percentage against the required ratio, fixture checklist and personal hunger. No shed supplies or food refills.
- **Red Darts:** select solo practice or two-player match in CONTROLS. Guests ring the doorbell; host approves. Stand behind the yellow line and shoot the 12-sector board (inner ring ×1, outer ×2). Reach exactly zero from the configured target; three throws per turn, overshoot restores the turn-start score. HUD reports both scores, turn, throws, countdown and last calculation. Competitive lobby defaults to 45 seconds. Solo practice repeats turns.
- The central supply shed button and Geometry/Fractions controls open temporary supplies. Players cannot physically break blocks inside the campus, including their own placed blocks. Hosts can use **Undo last placement** to revise builds and recover the most recently placed block; natural/resource blocks are not removed.
- Eight four-block-wide linked fence-gate groups (two per side) toggle together and automatically close. Crossing the boundary restores normal inventory and survival state; reentry creates a fresh temporary inventory. `/math spawn` is an optional return shortcut to the beacon.

## Technical design

Inventory vault: per-UUID atomic YAML snapshot before replacing inventory, including inventory/armor/offhand, XP, location, health, hunger, mode and potion effects. Exit, disconnect, shutdown and next login restore snapshots. Campus inventory is discarded; provisional achievement points are kept separately and grant no survival items. In-progress matches are reset on restart. Abrupt disk/process failures and third-party plugin interference still require integration testing; never remove unresolved snapshots. Classroom usernames in offline mode are not secure identities.

Protection is based on a half-open, world-specific 200 × 200 region, not the entire overworld. The primary world is not flattened or regenerated. First-generation perimeter and paths are batched; plots are prepared one at a time. Challenge block edits are tracked for reset. HUD calculations are shared per plot where practical and updated once per second. The client uses vanilla inventory screens, boss bars, action bar, signs and titles; actual legacy Eaglercraft/ViaVersion rendering must be verified.

## Build and testing

`mvn -B clean verify` on Java 21 produces `target/MathWorld-0.1.0.jar`. CI publishes to `dist/MathWorld-0.1.0.jar` only after successful main builds. Unit tests include fraction/dart rules, connectivity, hunger, 200 × 200 bounds, gate positions, and progress matching.

Live classroom acceptance tests (not covered by arithmetic unit tests):
1. Fresh spawn, old-world migration, reboot, plaza and eight gate groups (each 4-wide), terrain access and spawn protection disabled. Verify natural mobs outside, no mobs within, no PvP, no block breaking.
2. Walk in/out via each gate; use /math spawn from inside and outside; check inventory, armor, XP, mode, reconnect, respawn and host departure. Confirm normal survival outside and no temporary supplies escaping.
3. Test 20 browser clients and simultaneous rounds; controls, supplies, acceptance/denial, expiration, host leaving, undo, completion titles and boss-bar rendering. Verify no required chat or commands.
4. Geometry: solid vs hollow/disconnected/wrong-base solutions and undo. Fractions: 18/48 for 3/8, overshoot and undo. Verify feedback matches submission.
5. Survival: 10 blocks costs 5 food points, right-click resources once per cell, shelter/furniture/door/wood ratio. Confirm solo and team feasibility within the travel budget.
6. Darts: verify board positions, miss, multiplier, bust, exact finish, incorrect turn, timeout, both modes and lobby requests. Confirm old browser rendering of bow/projectiles.
7. Test other plugins, external explosions/pistons and mob crossing, forced restart and inventory recovery on a disposable server before classroom deployment.

Known limits: fixed plot footprints; resource templates and survival travel budget require playtesting; no persistent match resume; no finalized reward items; legacy-client rendering and live server performance not yet verified.
