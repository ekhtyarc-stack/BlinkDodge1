# BlinkDodge (Paper 26.2)

Ops choose a player; while it is on, anyone who hits (or shoots) that player does no damage and the player
blinks to a random safe spot about 4 blocks around the attacker, turned to face them. The teleport sound plays for everyone.

- `/target <player>` - choose who blinks (they must be online)
- `/target on` - start it (if no one was chosen, it uses you)
- `/target off` - stop it (hits land normally)
- `/target clear` - forget the target and turn it off
- `/target` - show the current target and whether it is on

Only ops can use `/target` (permission `blinkdodge.admin`). It starts OFF every time the server restarts.
config.yml: `distance`, `variation`, `cooldown-ms`, `effects`, `sound-for-everyone`, `sound-volume`.
