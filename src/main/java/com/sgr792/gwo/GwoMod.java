package com.sgr792.gwo;

import com.sgr792.gwo.client.ClientEvents;
import com.sgr792.gwo.content.ContentEvents;
import com.sgr792.gwo.content.CreativeContentIndex;
import com.sgr792.gwo.content.ExternalContentPacks;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.config.GwoClientConfig;
import com.sgr792.gwo.entity.ModEntities;
import com.sgr792.gwo.entity.target.TargetCartItem;
import com.sgr792.gwo.entity.target.TrainingDummyItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.item.ContentMeleeItem;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.sound.GwoSounds;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.common.NeoForge;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

@Mod(GwoMod.MOD_ID)
public final class GwoMod {
    public static final String MOD_ID = "gwo";

    public static String version() {
        return ModList.get().getModContainerById(MOD_ID)
                .map(container -> container.getModInfo().getVersion().toString()).orElse("unknown");
    }

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);

    public static final DeferredItem<Item> AMMO = ITEMS.registerSimpleItem(
            "ammo", () -> new Item.Properties());
    public static final DeferredItem<Item> ATTACHMENT = ITEMS.registerSimpleItem(
            "attachment", () -> new Item.Properties().stacksTo(1));
    public static final DeferredItem<Item> ARMOR_PLATE = ITEMS.registerSimpleItem(
            "armor_plate", () -> new Item.Properties().stacksTo(16));
    public static final Map<String, DeferredItem<ContentGunItem>> GUN_CATEGORY_ITEMS = registerGunCategories();
    public static final DeferredItem<ContentGunItem> TRANSFORMING_GUN = registerGunItem("transforming_gun");
    public static final DeferredItem<ContentMeleeItem> MELEE_WEAPON = ITEMS.registerItem(
            "melee_weapon", ContentMeleeItem::new, () -> new Item.Properties().stacksTo(1).durability(1200));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> TRAINING_TARGET = ITEMS.registerItem(
            "training_target", properties -> new net.minecraft.world.item.BlockItem(
                    com.sgr792.gwo.entity.target.TargetRegistration.BLOCK.get(), properties),
            () -> new Item.Properties().stacksTo(16));
    public static final DeferredItem<TargetCartItem> TARGET_CART = ITEMS.registerItem(
            "target_cart", p -> new TargetCartItem(p, ModEntities.MOVING_TARGET), () -> new Item.Properties().stacksTo(1));
    public static final DeferredItem<TargetCartItem> STRAW_TARGET_CART = ITEMS.registerItem(
            "straw_target_cart", p -> new TargetCartItem(p, ModEntities.STRAW_TARGET_CART), () -> new Item.Properties().stacksTo(1));
    public static final DeferredItem<TrainingDummyItem> TRAINING_DUMMY = ITEMS.registerItem(
            "training_dummy", TrainingDummyItem::new, () -> new Item.Properties().stacksTo(16));
    private static final List<GunTabSpec> GUN_TABS = List.of(
            new GunTabSpec("assault_rifles", "assault_rifle"),
            new GunTabSpec("battle_rifles", "battle_rifle"),
            new GunTabSpec("submachine_guns", "submachine_gun"),
            new GunTabSpec("shotguns", "shotgun"),
            new GunTabSpec("light_machine_guns", "light_machine_gun"),
            new GunTabSpec("marksman_rifles", "marksman_rifle"),
            new GunTabSpec("sniper_rifles", "sniper_rifle"),
            new GunTabSpec("pistols", "pistol"),
            new GunTabSpec("launchers", "launcher"),
            new GunTabSpec("melee_weapons", "melee")
    );

    private static final List<AttachmentTabSpec> ATTACHMENT_TABS = List.of(
            new AttachmentTabSpec("muzzles", "muzzle"),
            new AttachmentTabSpec("underbarrels", "underbarrel"),
            new AttachmentTabSpec("barrels", "barrel"),
            new AttachmentTabSpec("lasers", "laser"),
            new AttachmentTabSpec("sights", "sight"),
            new AttachmentTabSpec("stocks", "stock"),
            new AttachmentTabSpec("rear_grips", "rear_grip"),
            new AttachmentTabSpec("attachment_magazines", "magazine"),
            new AttachmentTabSpec("cosmetics", "cosmetic")
    );

    public static final List<DeferredHolder<CreativeModeTab, CreativeModeTab>> GUN_TAB_HOLDERS =
            GUN_TABS.stream().map(GwoMod::registerGunTab).toList();
    public static final List<DeferredHolder<CreativeModeTab, CreativeModeTab>> ATTACHMENT_TAB_HOLDERS =
            ATTACHMENT_TABS.stream().map(GwoMod::registerAttachmentTab).toList();

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> AMMO_TAB = TABS.register(
            "ammo", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.gwo.ammo"))
                    .icon(GwoMod::ammoTabIcon)
                    .build());

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> OTHER_TAB = TABS.register(
            "other", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.gwo.other"))
                    .icon(() -> ARMOR_PLATE.get().getDefaultInstance())
                    .build());

    // Keep the old tab registry IDs as empty entries for existing integrations/worlds.
    // NeoForge hides empty tabs. Items and their registry IDs are unchanged.
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> CONTENT_TAB = TABS.register(
            "content", () -> CreativeModeTab.builder()
                    .title(Component.literal("GWO"))
                    .icon(() -> com.sgr792.gwo.workbench.WorkbenchRegistration.ITEM.get().getDefaultInstance())
                    .withTabsBefore(net.minecraft.world.item.CreativeModeTabs.COMBAT)
                    .withSearchBar(89)
                    .displayItems((parameters, output) -> {
                        for (var entry : CreativeContentIndex.current().guns()) {
                            ItemStack stack = weaponStack(entry.contentId());
                            initializeCreativeWeapon(stack, entry.contentId(), entry.definition());
                            output.accept(stack);
                        }
                        for (var entry : CreativeContentIndex.current().attachments()) {
                            ItemStack stack = ATTACHMENT.get().getDefaultInstance();
                            GunData.initializeAttachmentItem(stack, entry.contentId(), entry.module());
                            output.accept(stack);
                        }
                        AmmoContentRegistry.definitions().entrySet().stream()
                                .sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                                    ItemStack stack = new ItemStack(AMMO.get());
                                    GunData.initializeContentItem(stack, entry.getKey(),
                                            entry.getValue().displayName().getString(), entry.getValue().modelData());
                                    output.accept(stack);
                                });
                        output.accept(ARMOR_PLATE.get());
                        output.accept(TRAINING_TARGET.get());
                        output.accept(TARGET_CART.get());
                        output.accept(STRAW_TARGET_CART.get());
                        output.accept(TRAINING_DUMMY.get());
                        output.accept(com.sgr792.gwo.workbench.WorkbenchRegistration.ITEM.get());
                    }).build());

    public GwoMod(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, GwoClientConfig.SPEC);
        ExternalContentPacks.initializeFolder();
        com.sgr792.gwo.workbench.WorkbenchRegistration.register(modBus);
        com.sgr792.gwo.entity.target.TargetRegistration.register(modBus);
        ITEMS.register(modBus);
        ModEntities.ENTITIES.register(modBus);
        modBus.addListener(ModEntities::registerAttributes);
        com.sgr792.gwo.entity.projectile.GrenadeParticles.register(modBus);
        GwoSounds.register(modBus);
        TABS.register(modBus);
        modBus.addListener(ModPayloads::register);
        modBus.addListener(ExternalContentPacks::addPackFinders);
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            ClientEvents.ModBus.register(modBus);
        }
        NeoForge.EVENT_BUS.register(ContentEvents.class);
    }

    private static DeferredHolder<CreativeModeTab, CreativeModeTab> registerGunTab(GunTabSpec spec) {
        return TABS.register(spec.tabId(), () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.gwo." + spec.tabId()))
                .icon(() -> gunTabIcon(spec.category()))
                .build());
    }

    private static DeferredHolder<CreativeModeTab, CreativeModeTab> registerAttachmentTab(AttachmentTabSpec spec) {
        return TABS.register(spec.tabId(), () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.gwo." + spec.tabId()))
                .icon(() -> attachmentTabIcon(spec.category()))
                .build());
    }

    private static ItemStack gunTabIcon(String category) {
        var entries = CreativeContentIndex.current().guns(category);
        if (entries.isEmpty()) {
            return "melee".equals(category)
                    ? MELEE_WEAPON.get().getDefaultInstance()
                    : GUN_CATEGORY_ITEMS.get(CreativeContentIndex.gunCategory(category)).get().getDefaultInstance();
        }
        var entry = entries.getFirst();
        ItemStack stack = weaponStack(entry.contentId());
        initializeCreativeWeapon(stack, entry.contentId(), entry.definition());
        return stack;
    }

    private static void initializeCreativeWeapon(ItemStack stack,
                                                 net.minecraft.resources.Identifier contentId,
                                                 GunDefinition definition) {
        GunData.initialize(stack, contentId, definition);
        if (definition.isMeleeWeapon()) return;

        var ammoId = GunAmmoResolver.selectedAmmo(stack, definition);
        if (ammoId != null) GunData.setLoadedAmmoType(stack, ammoId);
        GunData.setAmmo(stack, GunData.capacity(stack));
        GunData.setChamberState(stack, true, false);
    }

    public static ItemStack weaponStack(net.minecraft.resources.Identifier contentId) {
        return com.sgr792.gwo.content.WeaponContentRegistry.melee(contentId) != null
                ? MELEE_WEAPON.get().getDefaultInstance()
                : firearmStack(com.sgr792.gwo.content.WeaponContentRegistry.get(contentId));
    }

    public static ItemStack firearmStack(GunDefinition definition) {
        return gunItem(definition).get().getDefaultInstance();
    }

    public static DeferredItem<ContentGunItem> gunItem(GunDefinition definition) {
        if (definition != null && definition.transformation() != null) return TRANSFORMING_GUN;
        String category = CreativeContentIndex.gunCategory(
                definition == null ? null : definition.creativeCategory());
        return GUN_CATEGORY_ITEMS.get(category);
    }

    private static Map<String, DeferredItem<ContentGunItem>> registerGunCategories() {
        Map<String, DeferredItem<ContentGunItem>> result = new LinkedHashMap<>();
        for (String category : List.of("assault_rifle", "battle_rifle", "submachine_gun", "shotgun",
                "light_machine_gun", "marksman_rifle", "sniper_rifle", "pistol", "launcher")) {
            result.put(category, registerGunItem(category));
        }
        return Map.copyOf(result);
    }

    private static DeferredItem<ContentGunItem> registerGunItem(String id) {
        return ITEMS.registerItem(id, ContentGunItem::new,
                () -> new Item.Properties().stacksTo(1).durability(1200));
    }

    private static ItemStack ammoTabIcon() {
        var entry = AmmoContentRegistry.definitions().entrySet().stream()
                .min(java.util.Comparator.comparing(value -> value.getKey().toString()));
        if (entry.isEmpty()) {
            return AMMO.get().getDefaultInstance();
        }
        var definition = entry.get().getValue();
        ItemStack stack = AMMO.get().getDefaultInstance();
        GunData.initializeContentItem(stack, entry.get().getKey(),
                definition.displayName().getString(), definition.modelData());
        return stack;
    }

    private static ItemStack attachmentTabIcon(String category) {
        var entries = CreativeContentIndex.current().attachments(category);
        if (entries.isEmpty()) return ATTACHMENT.get().getDefaultInstance();
        var entry = entries.getFirst();
        ItemStack stack = ATTACHMENT.get().getDefaultInstance();
        GunData.initializeAttachmentItem(stack, entry.contentId(), entry.module());
        return stack;
    }

    private record GunTabSpec(String tabId, String category) {
    }

    private record AttachmentTabSpec(String tabId, String category) {
    }
}
