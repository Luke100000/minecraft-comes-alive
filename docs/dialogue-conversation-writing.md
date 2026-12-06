# Writing natural MCA conversations

For event syntax and setup, see the [DialogueEvent authoring guide](dialogue-authoring.md) and [datapack guide](dialogue-datapack-guide.md).

## Give the player a real answer

Read every path as a conversation, including the selected player line:

> Villager: "Are you thinking of staying here?"
>
> Player: "I'm still looking around."
>
> Villager: "Fair enough. No need to rush a decision like that."

Write each villager reply as an answer to the player’s selected line. Give the player a way to answer a direct question. Two to four exchanges are often enough for an optional topic. A greeting, a polite refusal or a goodbye can end after one reply.

Use existing `DialogueEvent` nodes, `next` edges, `choices`, conditions and outcomes. The event graph must remain acyclic. Translation keys ending `/1` or `/2` are generally variants of the same line. Use separate keys for successive turns.

## Keep claims grounded in the game

Villagers can discuss their biome, a nearby building, a relationship or a completed player advancement when the event checks that fact. Check that the village has an inn before bringing it up. Use recorded story history when the speaker remembers an earlier conversation.

For Prison and Infirmary topics, `mca:in_building` gives you the villager’s current location. Keep those lines about the building or what the speaker can observe there. Being inside gives you no basis for calling the speaker a prisoner or patient. Use `mca:profession` for dialogue about being a Guard or Outlaw. A home or work anchor from `mca:building_assignment` only establishes the assigned location.

A successful structure search needs its actual coordinates. Keep `%2$s` in every matching personality override. Preserve name tokens such as `%Supporter%` or `%supporter%` and any other required arguments. For a failed lookup, say the villager has no useful lead.

A villager can sound reserved or irritable when answering an ordinary question. Reserve friendship penalties for choices the event establishes as hurtful. In family, command and hiring conversations, leave the eligibility rules, once-only effects and gameplay actions intact.

Use completion requirements for callbacks to finished stories. An unfinished run can supply its own continuation while it remains paused.

## Let personality affect the tone

A crabby villager might give a blunt answer, then soften it for someone they trust. An introverted villager might hesitate before sharing something personal. Let the subject and relationship shape the reply. A playful villager can make a pun when it fits the topic. A detail about the place often does more for the line than a recurring catchphrase.

Use Humanizer 4.0 to spot filler and repeated phrasing. Check branches, conditions, remembered events and format arguments against the actual resources.

## Review an event as a whole

Follow every reachable player choice from its first line to its outcome. Read conditional paths with their matching village, relationship, personality and player progression states. Check alternate English variants and personality overrides, preserving the meaning of the selected event.

The [dialogue review inventory](dialogue-review-inventory.md) lists candidates from the November 2026 audit. Run the resource tests for missing nodes, duplicate keys and lost placeholders, then read the conversations aloud and play through them in game.
