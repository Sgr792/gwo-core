package com.sgr792.gwo.modular;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ModuleTree {
    private ModuleTree() {
    }

    public static final String NODE_ID = "node_id";
    public static final String MODULE_ID = "module_id";
    public static final String PARENT_ID = "parent";
    public static final String SLOT_NAME = "slot";
    public static final String TYPE = "type";
    public static final String ANCHOR_NODE = "anchor_node";
    public static final String OFFSET_Z = "offset_z";
    public static final String REVERSE_MODEL = "reverse_model";
    public static final String RENDER_PARAMS = "render_params";

    public static List<Unit> read(ListTag modules) {
        List<Unit> units = new ArrayList<>();
        for (Tag tag : modules) {
            if (tag instanceof CompoundTag compound) {
                units.add(Unit.fromTag(compound));
            }
        }
        return units;
    }

    public static ListTag write(List<Unit> units) {
        ListTag list = new ListTag();
        units.stream()
                .sorted(Comparator.comparingInt(Unit::order))
                .map(Unit::toTag)
                .forEach(list::add);
        return list;
    }

    public static Node build(ListTag modules) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        Node root = null;
        for (Unit unit : read(modules)) {
            Node node = new Node(unit);
            nodes.put(unit.nodeId(), node);
            if (unit.parentId().isBlank() && root == null) {
                root = node;
            }
        }
        for (Node node : nodes.values()) {
            if (node.unit().parentId().isBlank()) continue;
            Node parent = nodes.get(node.unit().parentId());
            if (parent != null) {
                parent.children().add(node);
            }
        }
        return root;
    }

    public record Unit(int order, String nodeId, String moduleId, String parentId, String slotName,
                       String type, String anchorNode, float offsetZ, boolean reverseModel,
                       CompoundTag renderParams) {
        public static Unit fromTag(CompoundTag tag) {
            return new Unit(
                    tag.getIntOr("order", 0),
                    tag.getStringOr(NODE_ID, ""),
                    tag.getStringOr(MODULE_ID, ""),
                    tag.getStringOr(PARENT_ID, ""),
                    tag.getStringOr(SLOT_NAME, ""),
                    tag.getStringOr(TYPE, ""),
                    tag.getStringOr(ANCHOR_NODE, ""),
                    tag.getFloatOr(OFFSET_Z, 0F),
                    tag.getBooleanOr(REVERSE_MODEL, false),
                    tag.getCompoundOrEmpty(RENDER_PARAMS).copy());
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("order", order);
            tag.putString(NODE_ID, nodeId);
            tag.putString(MODULE_ID, moduleId);
            tag.putString(PARENT_ID, parentId);
            tag.putString(SLOT_NAME, slotName);
            tag.putString(TYPE, type);
            tag.putString(ANCHOR_NODE, anchorNode);
            tag.putFloat(OFFSET_Z, offsetZ);
            tag.putBoolean(REVERSE_MODEL, reverseModel);
            if (!renderParams.isEmpty()) {
                tag.put(RENDER_PARAMS, renderParams.copy());
            }
            return tag;
        }
    }

    public record Node(Unit unit, List<Node> children) {
        public Node(Unit unit) {
            this(unit, new ArrayList<>());
        }

        public void dfs(java.util.function.Consumer<Node> consumer) {
            consumer.accept(this);
            for (Node child : children) {
                child.dfs(consumer);
            }
        }
    }
}
