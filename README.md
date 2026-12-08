# ArtifactDeath 1.0.0 (source)

Add-on for **TotemOfLife 2.1.1**, **NeptunesTrident 2.0.0** and **TotemOfHolding 1.0.2**. Nothing in those plugins is
modified: this plugin recognises their items (by the persistent-data keys they write) and takes over death handling.
Paper 1.21.4, Java 21. Build: `mvn package` -> `target/ArtifactDeath-1_0_0.jar`, put it in `plugins/` next to the others.

## What happens
* Artifacts are pulled out at `LOWEST` priority, before TotemOfLife (LOW), NeptunesTrident (HIGH) and TotemOfHolding (HIGH)
  look at the drops, so they never enter a Totem of Holding and never survive keep-inventory.
* A lethal hit on a carrier is cancelled -> he is left at half a heart, frozen in air, immune, no chat/commands/actions.
  Exception: holding a usable totem in hand (vanilla totem or a READY Totem of Life) = normal pop, no ritual.
* Totem: 4 totems rip out 1 s apart (pop particles + sound each, red/blue/green/yellow glow, fly out 1 block/s to a
  3-block orbit) -> spin up to 4 blocks/s -> spiral inward faster and faster -> visual explosion -> victim dies, one totem hovers,
  then glides slowly to the receiver and goes into his inventory.
* Trident: lightning at 0 s, +1.0 s, +0.7 s, +0.5 s, then 10 bolts at once as the victim dies; the trident flies up, re-appears
  and falls straight down 3 blocks in front of the receiver, then returns to his inventory like a loyalty trident.
* Both artifacts: totem part first, then the trident part, one death at the very end.
* Lightning uses `strikeLightningEffect` and the explosion is particles+sound only: no fire, no block damage, no damage.
* Receiver: kill-credit player -> else closest other online player -> else the victim gets it back on respawn.
* The final blow is `damage(1000, killer)` so other plugins (reputation, lives) still see a normal kill with credit.
* Neptune's HoldGuard rejects non-"chosen" holders, so the receiver is marked chosen with `/choosetrident` (config switch).
* Items for an offline receiver / dead victim are parked in `pending.yml` and delivered on join / respawn.
* Deaths without a damage event (`/kill`, `setHealth(0)`) can't be frozen: artifacts are still taken and flown to the receiver.
* Quitting mid-ritual finishes it instantly; stopping the server finishes rituals and parks the items.

All timings/speeds are in `config.yml`.
