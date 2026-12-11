package net.conczin.mca.fabric;

import net.conczin.mca.ClientProxyAbstractImpl;
import net.conczin.mca.Config;
import net.conczin.mca.KeyBindings;
import net.conczin.mca.MCAClient;
import net.conczin.mca.block.BlockEntityTypesMCA;
import net.conczin.mca.client.model.MCALayerDefinitions;
import net.conczin.mca.client.particle.InteractionParticle;
import net.conczin.mca.client.render.*;
import net.conczin.mca.client.resources.GeneratedEyeTextureReloadListener;
import net.conczin.mca.fabric.client.gui.FabricMCAScreens;
import net.conczin.mca.fabric.config.FabricConfigBootstrap;
import net.conczin.mca.fabric.config.FabricConfigSync;
import net.conczin.mca.fabric.resources.ApiIdentifiableReloadListener;
import net.conczin.mca.fabric.resources.FabricColorPaletteLoader;
import net.conczin.mca.fabric.resources.FabricReloadListener;
import net.conczin.mca.fabric.resources.FabricSupportersLoader;
import net.conczin.mca.network.Network;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ModelPredicatesMCA;
import net.conczin.mca.registry.ParticleTypesMCA;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityModelLayerRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.ZombieVillagerRenderer;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.world.entity.player.Player;

public final class MCAFabricClient extends ClientProxyAbstractImpl implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricConfigBootstrap.initializeClient();
        FabricConfigSync.initializeClient();

        Network.registerClientSender(new Network.ClientSender() {
            @Override public void sendToServer(net.conczin.mca.network.HandleablePayload payload) { ClientPlayNetworking.send(payload); }
            @Override public boolean canSend(net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> type) {
                return ClientPlayNetworking.canSend(type);
            }
        });
        MCALayerDefinitions.register((layer, supplier) ->
                EntityModelLayerRegistry.registerModelLayer(layer, supplier::get));

        if (Config.COMMON.useSquidwardModels.get()) {
            EntityRendererRegistry.register(EntitiesMCA.MALE_VILLAGER, VillagerRenderer::new);
            EntityRendererRegistry.register(EntitiesMCA.FEMALE_VILLAGER, VillagerRenderer::new);

            EntityRendererRegistry.register(EntitiesMCA.MALE_ZOMBIE_VILLAGER, ZombieVillagerRenderer::new);
            EntityRendererRegistry.register(EntitiesMCA.FEMALE_ZOMBIE_VILLAGER, ZombieVillagerRenderer::new);
        } else {
            EntityRendererRegistry.register(EntitiesMCA.MALE_VILLAGER, VillagerEntityMCARenderer::new);
            EntityRendererRegistry.register(EntitiesMCA.FEMALE_VILLAGER, VillagerEntityMCARenderer::new);

            EntityRendererRegistry.register(EntitiesMCA.MALE_ZOMBIE_VILLAGER, ZombieVillagerEntityMCARenderer::new);
            EntityRendererRegistry.register(EntitiesMCA.FEMALE_ZOMBIE_VILLAGER, ZombieVillagerEntityMCARenderer::new);
        }

        EntityRendererRegistry.register(EntitiesMCA.GRIM_REAPER, GrimReaperRenderer::new);
        EntityRendererRegistry.register(EntitiesMCA.CRIB, CribEntityRenderer::new);
        EntityRendererRegistry.register(EntitiesMCA.FISHING_BOBBER, MCAFishingBobberRenderer::new);

        ParticleFactoryRegistry.getInstance().register(ParticleTypesMCA.NEG_INTERACTION, InteractionParticle.Factory::new);
        ParticleFactoryRegistry.getInstance().register(ParticleTypesMCA.POS_INTERACTION, InteractionParticle.Factory::new);

        BlockEntityRenderers.register(BlockEntityTypesMCA.TOMBSTONE, TombstoneBlockEntityRenderer::new);

        // Register resource reload listeners
        ResourceManagerHelper managerHelper = ResourceManagerHelper.get(PackType.CLIENT_RESOURCES);
        managerHelper.registerReloadListener(new FabricMCAScreens());
        managerHelper.registerReloadListener(new FabricColorPaletteLoader());
        managerHelper.registerReloadListener(new FabricSupportersLoader());
        managerHelper.registerReloadListener(new ApiIdentifiableReloadListener());
        registerReloadListener(managerHelper, GeneratedEyeTextureReloadListener.ID, GeneratedEyeTextureReloadListener.INSTANCE);

        ModelPredicatesMCA.setup(ItemProperties::register);

        ClientPlayConnectionEvents.INIT.register((handler, client) ->
                MCAClient.clearConnectionState()
        );
        ClientPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                MCAClient.onLogin()
        );

        BlockRenderLayerMap.INSTANCE.putBlock(BlocksMCA.INFERNAL_FLAME, RenderType.cutout());

        ClientTickEvents.START_CLIENT_TICK.register(MCAClient::tickClient);

        KeyBindings.list.forEach(KeyBindingHelper::registerKeyBinding);
    }

    @Override
    public Player getClientPlayer() {
        return Minecraft.getInstance().player;
    }

    private static void registerReloadListener(ResourceManagerHelper managerHelper, ResourceLocation id, PreparableReloadListener listener) {
        managerHelper.registerReloadListener(new FabricReloadListener<>(id, listener));
    }
}
