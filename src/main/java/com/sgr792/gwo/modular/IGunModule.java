package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.FireMode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public interface IGunModule extends IModular, IAmmoSource, IGunView {
    String NONE = "__none__";
    String MODULE_DATE_KEY = "gwo_module_date";
    String ROOT_NODE_ID_KEY = "gwo_root_node_id";
    String IDENTITY_ID_KEY = "gwo_identity_id";
    String MODIFY_ID_KEY = "gwo_modify_id";
    String MODULE_TREE_REVISION_KEY = "gwo_module_tree_revision";
    String PROPERTIES_KEY = "gwo_properties";
    String MODULES_KEY = "gwo_modules";
    String STATES_KEY = "gwo_states";
    String DATA_CHANGED_KEY = "gwo_data_changed";

    void serverInitData(ItemStack stack, Identifier contentId, GunDefinition definition);
    default void fullSyncFromServer(ItemStack stack, CompoundTag data) {
        com.sgr792.gwo.item.GunData.fullSyncFromServer(stack, data);
    }
    void reload(ItemStack stack, ServerPlayer player);
    boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks);
    boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition, float charge, boolean burstContinuation);
    FireMode cycleFireMode(ItemStack stack);
    void setModulesTag(ItemStack stack, ListTag modules);
    void setPropertiesTag(ItemStack stack, CompoundTag properties);
    void setModifyId(ItemStack stack, int modifyId);
    void notifyDataChanged(ItemStack stack);
    default void notifyModuleTreeChanged(ItemStack stack) {
        com.sgr792.gwo.item.GunData.notifyModuleTreeChanged(stack);
    }
}
