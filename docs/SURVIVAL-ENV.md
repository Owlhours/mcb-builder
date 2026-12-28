# The survival env: versions

Survival rows carry `surv_env`. Rows of different versions never go into one A/B: `abcheck.py` refuses to pair them.
Rows without the column are version 1.

| version | from | what changed | why |
|---|---|---|---|
| 1 | 1.2.0 (12-07) | The hut holds the exact bill of materials (plus the `MCB_SURV_SLACK` kit slack), 256 loose blocks and 64 scaffolding, "capped as the capped env". | An agent-made carry-over from the capped env. |
| 2 | 12-10 (owner) | One bundle: scaffolding 6,912 pieces (`MCB_SURV_SCAF`) and loose temporary blocks 6,912 (`MCB_SURV_LOOSE`), each two double chests: effectively unlimited; no death cap (only the 48 h clock ends a run; deaths are still counted). Site picker filters unchanged. The capped env (256 + 64) is unchanged; it stays the stress env for temporary blocks. | Owner: "a few double chests of shulkers of scaffolding blocks is effectively infinite"; census answers 12-10 (loose blocks and deaths too). Temporary blocks were 44.9 % of survival bad cells. |
| 3 | 12-10 (coordinator) | Env 2 + `MCBX_DETSHUFFLE=1` (a model change in the detrand agent: vanilla's unseeded `Collections.shuffle` calls reseeded from the world seed per boot), on the F7 speed env. An env-3 run refuses to start without the switch. Rows add `detshuffle` and `bot_commit`. | The two small43 builds that did not repeat at the same site and seed (32cf56c4, c6f8a627) repeat byte for byte with it. |

**Why a fixed stock, not a restock.** Over 645 survival rows the most temporary pieces any run had standing at once
was 788, and the most it never got back was 140. Two double chests are about 9x that peak. A refill the bot does not
see would leave its picture of the chests stale: it would never go back for scaffolding it believes is gone.

**Checking the claim in every row:**
- `scaf_min_avail`: the lowest number of scaffolding pieces the bot could still get (its inventory plus the hut
  chests), sampled every 100 ticks and at the end.
- `scaf_zero_samples` / `scaf_zero_tick`: samples at 0, and the first such tick.

A run reaching 0 would show the stock is not effectively unlimited for that build.

**Side effect:** the extra chests make the hut longer, so it can sit in another place beside the box. That is part of
env 2.

`hut_loose` records the loose-block stock. `MCB_SURV_ENV=1` gives version 1 (for re-taking old baselines).

- 12-11 (owner R069): `MCB_HARNESS_FALLS=1` (fall damage per client tick) joins the survival env with the next3 null; the `surv_env` marker then ends in `+falls` (e.g. `3+logoff+falls`), and abcheck refuses to pair it with rows without it.

- 12-11 (owner): the hut starts with `MCB_SURV_SPARE` = 4 empty double chests for put-backs (marker `+spare4`); sized from the most debris taken in over a run in the q0e3 traces (191 stacks).

- `MCB_SURV_PORCH=1` (default off) ends the hut's plank path one block outside the build's box (marker `+porch`). Without it the
  path's last row lies in the box, so up to three cells of its floor are planks, or a hole where the hut stands lower.
