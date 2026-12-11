package net.conczin.mca.network.s2c;

import net.conczin.mca.ClientProxy;
import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.UUID;

public record ChatAIContextResponse(ResourceKey<Level> dimension,
                                    boolean hasVillager, UUID villagerUuid, String villagerName, String villagerPrompt,
                                    String villagerNickname,
                                    String playerName, String playerPrompt, boolean hasVillage, int villageId,
                                    String villageName, String villagePrompt,
                                    String worldPrompt) implements HandleablePayload {
    public static final CustomPacketPayload.Type<ChatAIContextResponse> TYPE = new CustomPacketPayload.Type<>(MCA.locate("chat_ai_context_response"));
    public static final StreamCodec<FriendlyByteBuf, ChatAIContextResponse> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ChatAIContextResponse decode(FriendlyByteBuf buffer) {
            return new ChatAIContextResponse(
                    buffer.readResourceKey(Registries.DIMENSION),
                    buffer.readBoolean(), buffer.readUUID(), buffer.readUtf(), buffer.readUtf(),
                    buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readBoolean(), buffer.readVarInt(),
                    buffer.readUtf(), buffer.readUtf(), buffer.readUtf()
            );
        }

        @Override
        public void encode(FriendlyByteBuf buffer, ChatAIContextResponse context) {
            buffer.writeResourceKey(context.dimension());
            buffer.writeBoolean(context.hasVillager());
            buffer.writeUUID(context.villagerUuid());
            buffer.writeUtf(context.villagerName());
            buffer.writeUtf(context.villagerPrompt());
            buffer.writeUtf(context.villagerNickname);
            buffer.writeUtf(context.playerName());
            buffer.writeUtf(context.playerPrompt());
            buffer.writeBoolean(context.hasVillage());
            buffer.writeVarInt(context.villageId());
            buffer.writeUtf(context.villageName());
            buffer.writeUtf(context.villagePrompt());
            buffer.writeUtf(context.worldPrompt());
        }
    };

    /** New optional type, same body. Old v4 packets stay byte-for-byte compatible and default to read-only. */
    public record EditableWorld(ChatAIContextResponse context) implements HandleablePayload {
        public static final Type<EditableWorld> TYPE = new Type<>(MCA.locate("chat_ai_context_world_editable"));
        public static final StreamCodec<FriendlyByteBuf, EditableWorld> CODEC =
                STREAM_CODEC.map(EditableWorld::new, EditableWorld::context);
        @Override public Type<EditableWorld> type() { return TYPE; }
        @Override public void handle(Player player) {
            ClientProxy.getNetworkHandler().handleChatAIContextResponse(context, true);
        }
    }

    public HandleablePayload forWorldEditing(boolean serverAllowsEdit, boolean clientSupportsCapability) {
        return serverAllowsEdit && clientSupportsCapability ? new EditableWorld(this) : this;
    }

    @Override
    public void handle(Player player) {
        ClientProxy.getNetworkHandler().handleChatAIContextResponse(this, false);
    }

    @Override
    public CustomPacketPayload.Type<ChatAIContextResponse> type() {
        return TYPE;
    }
}
