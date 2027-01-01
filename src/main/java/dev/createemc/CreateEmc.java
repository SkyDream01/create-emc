package dev.createemc;

import com.simibubi.create.AllCreativeModeTabs;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.crate.CraftingPreviewPayload;
import dev.createemc.backpack.*;
import dev.createemc.crate.CrateBlock;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateMenu;
import dev.createemc.crate.SetTargetPayload;
import dev.createemc.crate.StockPayload;
import dev.createemc.emc.Knowledge;
import dev.createemc.energy.*;
import dev.createemc.tech.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(CreateEmc.ID)
public final class CreateEmc {
    public static final String ID = "create_emc";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);

    public static final net.neoforged.neoforge.registries.DeferredBlock<CrateBlock> CRATE = BLOCKS.registerBlock("energy_crate",
            CrateBlock::new, () -> BlockBehaviour.Properties.ofFullCopy(Blocks.BARREL));
    public static final net.neoforged.neoforge.registries.DeferredItem<?> CRATE_ITEM = ITEMS.registerSimpleBlockItem(CRATE);
    public static final net.neoforged.neoforge.registries.DeferredItem<Item> MODULE = ITEMS.registerSimpleItem("autocrafting_module");
    public static final net.neoforged.neoforge.registries.DeferredItem<EnergyBackpack> BACKPACK =
            ITEMS.registerItem("energy_backpack", EnergyBackpack::new);
    public static final java.util.function.Supplier<MenuType<BackpackMenu>> BACKPACK_MENU = MENUS.register("energy_backpack",
            () -> IMenuTypeExtension.create((id, inventory, buffer) ->
                    new BackpackMenu(id, inventory, buffer.readInt(), buffer.readInt())));
    public static final java.util.function.Supplier<BlockEntityType<CrateEntity>> CRATE_ENTITY = ENTITIES.register("energy_crate",
            () -> new BlockEntityType<>(CrateEntity::new, CRATE.get()));
    public static final java.util.function.Supplier<MenuType<CrateMenu>> CRATE_MENU = MENUS.register("energy_crate",
            () -> IMenuTypeExtension.create((id, inventory, buffer) -> new CrateMenu(id, inventory)));
    public static final net.neoforged.neoforge.registries.DeferredBlock<HeaterBlock> HEATER =
            BLOCKS.registerBlock("energy_heater", HeaterBlock::new, () -> BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK));
    public static final java.util.function.Supplier<BlockEntityType<HeaterEntity>> HEATER_ENTITY = ENTITIES.register("energy_heater",
            () -> new BlockEntityType<>(HeaterEntity::new, HEATER.get()));

    private static net.neoforged.neoforge.registries.DeferredBlock<DeviceBlock> device(String name, boolean tank) {
        var block = BLOCKS.registerBlock(name, props -> new DeviceBlock(props, tank), () -> BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK));
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    public static final net.neoforged.neoforge.registries.DeferredBlock<DeviceBlock> TANK = device("energy_fluid_tank", true);
    public static final net.neoforged.neoforge.registries.DeferredBlock<DeviceBlock> MOTOR = device("energy_motor", false);
    public static final net.neoforged.neoforge.registries.DeferredBlock<DeviceBlock> COLLECTOR = device("stress_energy_collector", false);
    public static final java.util.function.Supplier<BlockEntityType<TankEntity>> TANK_ENTITY = ENTITIES.register("energy_fluid_tank",
            () -> new BlockEntityType<>(TankEntity::new, TANK.get()));
    public static final java.util.function.Supplier<BlockEntityType<RotaryEntity>> ROTARY_ENTITY = ENTITIES.register("rotary_device",
            () -> new BlockEntityType<>(RotaryEntity::new, MOTOR.get(), COLLECTOR.get()));
    public static final java.util.function.Supplier<MenuType<DeviceMenu>> DEVICE_MENU = MENUS.register("device",
            () -> IMenuTypeExtension.create((id, inventory, buffer) -> new DeviceMenu(id, inventory, buffer.readEnum(DeviceMenu.Kind.class))));
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> CREATIVE_TAB = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.create_emc"))
                    .icon(() -> CRATE_ITEM.get().getDefaultInstance())
                    .withTabsBefore(AllCreativeModeTabs.BASE_CREATIVE_TAB.unwrapKey().orElseThrow())
                    .displayItems((parameters, output) -> {
                        output.accept(CRATE_ITEM.get());
                        output.accept(BACKPACK.get());
                        output.accept(MODULE.get());
                        output.accept(TANK.get());
                        output.accept(MOTOR.get());
                        output.accept(HEATER.get());
                        output.accept(COLLECTOR.get());
                        for (Tech tech : Tech.values()) output.accept(tech.book.get());
                    })
                    .build());

    public CreateEmc(IEventBus bus, net.neoforged.fml.ModContainer container) {
        Tech.register(ITEMS);
        ITEMS.registerSimpleBlockItem(HEATER);
        bus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) ->
                event.enqueueWork(HeaterBlock::registerHeat));
        NeoForge.EVENT_BUS.addListener(NetworkSettlement::finish);
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.SYNCED, Rules.SPEC);
        bus.addListener(Prices::configChanged);
        NeoForge.EVENT_BUS.addListener(Prices::reload);
        NeoForge.EVENT_BUS.addListener(BackpackNetwork::syncDiagram);
        NeoForge.EVENT_BUS.addListener(Prices::stopped);
        NeoForge.EVENT_BUS.addListener(Prices::login);
        NeoForge.EVENT_BUS.addListener(Prices::opened);
        NeoForge.EVENT_BUS.addListener(Prices::finishRefresh);
        NeoForge.EVENT_BUS.addListener(Prices::remap);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
        TABS.register(bus);
        EnergyBackpack.ATTACHMENTS.register(bus);
        EmptyPart.TYPES.register(bus);
        bus.addListener(this::capabilities);
        bus.addListener(this::network);
        NeoForge.EVENT_BUS.addListener(Knowledge::onLogin);
    }

    private void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Item.BLOCK, CRATE_ENTITY.get(), CrateEntity::automation);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, TANK_ENTITY.get(), (tank, side) -> tank);
        event.registerBlockEntity(PECapabilities.EMC_STORAGE_CAPABILITY, CRATE_ENTITY.get(), (crate, side) -> crate);
    }

    private void network(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("14");
        BackpackNetwork.register(registrar);
        registrar
                .playToClient(Prices.Sync.TYPE, Prices.Sync.CODEC, (payload, context) -> payload.apply(context.player()))
                .playToServer(SetTargetPayload.TYPE, SetTargetPayload.CODEC, (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof CrateMenu menu
                            && menu.containerId == payload.containerId()) {
                        menu.selectTarget(player, payload);
                    }
                })
                .playToServer(StockPayload.TYPE, StockPayload.CODEC, (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof CrateMenu menu)
                        menu.stock(player, payload);
                })
                .playToClient(CraftingPreviewPayload.TYPE, CraftingPreviewPayload.CODEC, (payload, context) -> {
                    if (context.player().containerMenu instanceof CrateMenu menu && menu.containerId == payload.containerId()) {
                        menu.receivePreview(payload);
                    }
                });
    }
}
