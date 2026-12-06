# English dialogue editorial review (2026-10-11)

## Coverage and disposition

The October review covered all 5,605 entries in the frozen English inventory across the base dialogue pack and nine personality packs. Each entry was assigned once. The adjacent JSONL files contain the per-key `keep` and `rewrite` decisions and suggested wording.

| Review | Reviewed | Keep proposals | Rewrite proposals |
| --- | ---: | ---: | ---: |
| A (base, crabby, flirty, gloomy) | 2,769 | 2,285 | 484 |
| B (gloomy, greedy, introverted, odd, playful, relaxed, sensitive) | 2,768 | 772 | 1,996 |
| Primary (new Chat/Joke/Story/first keys) | 68 | 53 | 15 |
| **Total** | **5,605** | **3,110** | **2,495** |

From the two review shards, **1,256** proposed replacements were incorporated in the ten locales: base 75, crabby 15, flirty 223, gloomy 105, greedy 146, introverted 102, odd 154, playful 171, relaxed 113 and sensitive 152. The primary review additionally revised 15 of its 68 reserved keys. These counts refer to review decisions and do not include separately authored Task 2–3 lines or later small wording fixes.

The review left 1,224 proposals unapplied. Of these, 72 made lines too clipped, 322 targeted an unused legacy biome Chat pool, 375 needed gameplay context for location facts, and 455 in review B suggested brief rewrites without a clear improvement. **421** unreferenced old biome-Chat translations were removed across the ten English packs after checking the new event graph, Java references and personality language-pool lookup; those keys are excluded from the 1,256 revisions.

## Editorial decisions

- Preserve key identity, numbered pools and format placeholders for retained keys. Preserve personality distinctions and deliberate humor while reducing excessive narration, repetitive pet names, filler and misleading claims.
- Keep village-life Chat replies about village life. Cover local scenery in the Local Area topic or biome ambient entries, using neutral wording for villagers without a home.
- Avoid asserting real events without gameplay evidence (for instance, a house was repaired, a merchant is coming, or the villager recently saw something). Keep positive/negative reactions consistent with the player choice that produced them.
- The pass covered English only. The JSONL archive includes proposed wording that never reached the language files.

## Verification and limitations

The shard merge checked one-to-one review coverage, conflicts against the frozen inventory, JSON keys and placeholder preservation. The full `:common:test :fabric:build :neoforge:build` Gradle command succeeded after the large corpus merge; final focused checks and `git diff --check` are documented in the task handoff. Manual 1.21.1 playtesting remained open for biome tags, home chunk loading, every personality and age group, UI wrapping and all choice paths. Check the deferred location suggestions against the places villagers can actually describe.

The current biome condition schema requires a `values` array.
