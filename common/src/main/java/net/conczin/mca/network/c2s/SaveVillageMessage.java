package net.conczin.mca.network.c2s;

import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

public record SaveVillageMessage(int id, Field field, float value) implements HandleablePayload {
    public static final Type<SaveVillageMessage> TYPE = new Type<>(MCA.locate("edit_village_setting_v2"));
    public static final StreamCodec<FriendlyByteBuf, SaveVillageMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.INT, SaveVillageMessage::id,
            ByteBufCodecs.idMapper(Field::byId, Field::ordinal), SaveVillageMessage::field,
            ByteBufCodecs.FLOAT, SaveVillageMessage::value, SaveVillageMessage::new);

    public enum Field {
        TAXES(Rank.MERCHANT), POPULATION(Rank.NOBLE), MARRIAGE(Rank.MAYOR);
        private final Rank minimum;
        Field(Rank minimum) { this.minimum = minimum; }

        private static Field byId(int id) {
            return switch (id) {
                case 0 -> TAXES; case 1 -> POPULATION; case 2 -> MARRIAGE;
                default -> throw new IllegalArgumentException("Unknown village setting");
            };
        }

        public float get(Village village) {
            return switch (this) {
                case TAXES -> village.getTaxes();
                case POPULATION -> village.getPopulationThreshold();
                case MARRIAGE -> village.getMarriageThreshold();
            };
        }

        public void set(Village village, float value) {
            switch (this) {
                case TAXES -> village.setTaxes(value);
                case POPULATION -> village.setPopulationThreshold(value);
                case MARRIAGE -> village.setMarriageThreshold(value);
            }
        }
    }

    public static SaveVillageMessage change(Village source, Field field, float value) {
        return new SaveVillageMessage(source.getId(), field, value);
    }

    public void applyTo(Village village, Rank rank) {
        if (village == null || village.getId() != id || rank == null || !rank.isAtLeast(field.minimum)
                || !Float.isFinite(value)) return;
        field.set(village, Mth.clamp(value, 0.0f, 1.0f));
    }

    @Override
    public void handleServer(ServerPlayer player) {
        if (!ReportBuildingMessage.canUseBlueprint(player)) return;
        Village.findNearest(player).ifPresent(village -> applyTo(village, Tasks.getRank(village, player)));
    }

    @Override public CustomPacketPayload.Type<SaveVillageMessage> type() { return TYPE; }
}
