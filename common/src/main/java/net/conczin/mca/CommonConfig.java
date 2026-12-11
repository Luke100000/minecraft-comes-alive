package net.conczin.mca;

import net.conczin.mca.config.ConfigSchema;
import net.conczin.mca.config.ConfigValue;

public final class CommonConfig {
    public final ConfigValue<Boolean> useSquidwardModels;
    public final ConfigValue<String> _read_this_before_using_villager_ai;
    public final ConfigValue<String> villagerChatAIEndpoint;
    public final ConfigValue<String> villagerChatAIToken;
    public final ConfigValue<String> villagerChatAISystemPrompt;
    public final ConfigValue<Boolean> villagerChatAIFuseSystemPrompt;
    public final ConfigValue<Boolean> villagerChatAIUseLongTermMemory;
    public final ConfigValue<Boolean> villagerChatAIUseSharedLongTermMemory;
    public final ConfigValue<Boolean> villagerChatAIIncludeSessionInformation;
    public final ConfigValue<String> inworldAIToken;

    CommonConfig(ConfigSchema.Builder builder) {
        builder.translation("mca.configuration.section.villager_behavior").push("villager_behavior");
        useSquidwardModels = builder

                .comment("Use the vanilla villager model on this client. This setting only affects rendering.")
                .translation("mca.configuration.useSquidwardModels")
                .gameRestart()
                .define("useSquidwardModels", false);
        builder.pop();

        builder.translation("mca.configuration.section.ai").push("ai");
        _read_this_before_using_villager_ai = builder

                .translation("mca.configuration._read_this_before_using_villager_ai")
                .define("_read_this_before_using_villager_ai", "https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations");
        villagerChatAIEndpoint = builder

                .comment("Chat completion endpoint for villager AI chat requests.")
                .translation("mca.configuration.villagerChatAIEndpoint")
                .define("villagerChatAIEndpoint", "https://api.conczin.net/v1/mca/chat");
        villagerChatAIToken = builder

                .comment("Optional API token.")
                .translation("mca.configuration.villagerChatAIToken")
                .define("villagerChatAIToken", "");
        villagerChatAISystemPrompt = builder

                .comment("System prompt used to guide global villager AI behavior.")
                .translation("mca.configuration.villagerChatAISystemPrompt")
                .define("villagerChatAISystemPrompt", "");
        villagerChatAIFuseSystemPrompt = builder

                .comment("Prepends the system prompt to the user message for endpoints that ignore the system role.")
                .translation("mca.configuration.villagerChatAIFuseSystemPrompt")
                .define("villagerChatAIFuseSystemPrompt", false);
        villagerChatAIUseLongTermMemory = builder

                .comment("If true, AI uses long-term memory for persistent conversations.")
                .translation("mca.configuration.villagerChatAIUseLongTermMemory")
                .define("villagerChatAIUseLongTermMemory", false);
        villagerChatAIUseSharedLongTermMemory = builder

                .comment("If false, villager will have separate memories per player.")
                .translation("mca.configuration.villagerChatAIUseSharedLongTermMemory")
                .define("villagerChatAIUseSharedLongTermMemory", false);
        villagerChatAIIncludeSessionInformation = builder

                .comment("If true, session-specific information is included in AI requests. Only relevant if writing a custom backend.")
                .translation("mca.configuration.villagerChatAIIncludeSessionInformation")
                .define("villagerChatAIIncludeSessionInformation", false);
        inworldAIToken = builder

                .comment("Inworld API token.")
                .translation("mca.configuration.inworldAIToken")
                .define("inworldAIToken", "");
        builder.pop();
    }
}
