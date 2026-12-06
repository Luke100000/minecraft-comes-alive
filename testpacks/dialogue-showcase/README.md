# MCA DialogueEvent showcase (Minecraft 1.21.1)

Install this optional test pack to try branching conversations without setting up rare gameplay prerequisites.

## Install in a disposable test world

1. Copy the contents of **datapack** into the world’s **datapacks/DialogueEvent Showcase/** folder. Put its pack.mcmeta directly in that folder.
2. Copy the contents of **resourcepack** into the client’s **resourcepacks/DialogueEvent Showcase Text/** folder. Enable it under **Options > Resource Packs**.
3. Enter the test world. Use **/datapack list enabled** to confirm the datapack. Enable the file pack if needed. Use **/reload** after changing event JSON and **F3+T** after changing translations.
4. Right-click an awake MCA villager, then press **Talk**.

| What to test | In-game steps | Expected result |
| --- | --- | --- |
| Highlighted + once | First Talk with a fresh villager/player pair | **You look like you have something to say...** is highlighted. Use **Finish & return to topics** after the two-line ending. The welcome then disappears for this pair. |
| Full conversation | In Talk, open **Personal Stories** and select **Ask about the old bridge** | Three opening passages, three reply choices and two ending passages for each choice. |
| Rewards | Complete the bridge with **No. Tell me what those days were like.** | Finishing the listening path grants +5 hearts. The neutral choice grants 0 and the dismissive choice costs 5. Closing early leaves hearts unchanged. |
| Choice history | Finish bridge with the **listen** reply | Follow-up **Ask about the bridge again** appears because it requires completion and that particular choice. |
| Latest choice | After 5 seconds, repeat and complete bridge with **dismiss** | The listening-dependent follow-up disappears. An abandoned replay must not replace completed choice history. |
| Cooldown | Complete bridge then immediately try to select it again | It returns after 100 game ticks, normally five seconds. Other events remain available. |
| Personal resume | Close midway, right-click same villager, press Talk | Select **Continue: We hadn't finished talking about the old bridge...** to resume the saved passage. |
| Pause expiry | Leave the unfinished story alone for 2400 ticks | Its continuation expires. Fresh topics remain selectable. |
| Topic replacement | Pause one story, then select another | The new event replaces the paused run and discards its pending rewards. |
| Night condition | Open Talk after **/time set midnight**, then again after **/time set noon** | **Ask about the stars tonight** appears only in the night menu. |
| Hearts condition | Reach 20 MCA relationship hearts with this villager | **Ask what matters to them** becomes available at 20 hearts. |
| Weighted ambient | In **Conversations**, select **Hear what's on their mind** or **Hear a different thought** and retry after cooldown | Two eligible two-line topics share priority 150, with weights 1 and 3. Short-run outcomes need not match the exact ratio. |
| Pair isolation | Repeat with another villager or authenticated player | Completion, last choice and cooldown are specific to each player-villager pair. |
| Registry reload | Pause, then server **/reload** | The continuation disappears and its pending actions are discarded. |
| Missing client text | Disable only this resource pack on a test client | Some text may display as translation keys. The server still controls eligibility and outcomes. |

For a short test, finish the highlighted welcome, finish the bridge with **listen** and open its follow-up. After five seconds, replay the bridge with **dismiss** and check that the follow-up disappears. Repeat with a second villager to check that histories are independent.

Use normal gameplay to test cure, mourning, raid, infirmary, prison and resurrection requirements. Check multiplayer, protocol validation and both loader GUIs in separate runs. See the [developer guide](../../docs/dialogue-system-guide.md#9-testing-and-troubleshooting).

To uninstall, disable or remove both packs. Saved history may persist, so use a fresh player–villager pair or a new test world to repeat the welcome. See [datapack guide](../../docs/dialogue-datapack-guide.md) for event authoring.
