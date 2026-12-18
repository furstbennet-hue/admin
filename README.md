# AdminMode - Paper 26.2

`/admin` switches an operator between ADMIN MODE and PLAYER MODE. The operator status is never removed.
In player mode every command that a normal player (without operator status) could not use is hidden from the
command list and blocked. `/admin` again unblocks everything.

* "Normal player" = the default permissions of the server (what a player without operator status gets).
  Commands that check ranks themselves can be added to `blocked-commands` in the config (default: rank, smpcore).
* While in player mode the player has the metadata `adminmode.player-mode`, so other plugins can treat them as normal
  players (CmdGuard does, see its README).
* The state is saved in `plugins/AdminMode/playermode.yml`.

Build: `gradle build` (JDK 25) -> `build/libs/AdminMode-1.0.0.jar` into `plugins/`, or use GitHub Actions.
