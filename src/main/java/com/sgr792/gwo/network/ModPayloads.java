package com.sgr792.gwo.network;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.entity.target.TrainingDummy;
import com.sgr792.gwo.entity.target.DummySettings;
import com.sgr792.gwo.armor.ArmorPlateSystem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.runtime.MechanicalWeaponSnapshot;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class ModPayloads {

    private ModPayloads() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("27");
        registrar.playToClient(OpenDummySettingsPayload.TYPE,
                PayloadCodecDiagnostics.wrap(OpenDummySettingsPayload.TYPE.id(), "clientbound", OpenDummySettingsPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToServer(EditDummySettingsPayload.TYPE,
                PayloadCodecDiagnostics.wrap(EditDummySettingsPayload.TYPE.id(), "serverbound", EditDummySettingsPayload.STREAM_CODEC),
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.level().getEntity(payload.entityId()) instanceof TrainingDummy target
                            && !player.isSpectator() && player.mayBuild() && player.isWithinEntityInteractionRange(target, 0)
                            && player.hasLineOfSight(target) && player.isHolding(TrainingDummy::blankTag)) {
                        target.configure(new DummySettings(payload.maxHealth()));
                    }
                }));
        registrar.playToClient(ContentRecheckPayload.TYPE, PayloadCodecDiagnostics.wrap(ContentRecheckPayload.TYPE.id(), "clientbound", ContentRecheckPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToServer(WorkbenchCraftPayload.TYPE, PayloadCodecDiagnostics.wrap(WorkbenchCraftPayload.TYPE.id(), "serverbound", WorkbenchCraftPayload.STREAM_CODEC),
                ServerPayloadSupport::handleWorkbenchCraft);
        registrar.playToServer(FirePreparePayload.TYPE, PayloadCodecDiagnostics.wrap(FirePreparePayload.TYPE.id(), "serverbound", FirePreparePayload.STREAM_CODEC),
                ServerPayloadSupport::handleFirePrepare);
        registrar.playToServer(ContentManifestPayload.TYPE, PayloadCodecDiagnostics.wrap(ContentManifestPayload.TYPE.id(), "serverbound", ContentManifestPayload.STREAM_CODEC),
                ServerPayloadSupport::handleContentManifest);
        registrar.playToServer(ReloadPayload.TYPE, PayloadCodecDiagnostics.wrap(ReloadPayload.TYPE.id(), "serverbound", ReloadPayload.STREAM_CODEC), ServerActionPayloadHandler::handleReload);
        registrar.playToServer(PerRoundReloadPayload.TYPE, PayloadCodecDiagnostics.wrap(PerRoundReloadPayload.TYPE.id(), "serverbound", PerRoundReloadPayload.STREAM_CODEC),
                ServerActionPayloadHandler::handlePerRoundReload);
        registrar.playToServer(CycleModePayload.TYPE, PayloadCodecDiagnostics.wrap(CycleModePayload.TYPE.id(), "serverbound", CycleModePayload.STREAM_CODEC), ServerActionPayloadHandler::handleCycleMode);
        registrar.playToServer(RefitAmmoPayload.TYPE, PayloadCodecDiagnostics.wrap(RefitAmmoPayload.TYPE.id(), "serverbound", RefitAmmoPayload.STREAM_CODEC), ServerRefitPayloadHandler::handleRefitAmmo);
        registrar.playToServer(MeleePayload.TYPE, PayloadCodecDiagnostics.wrap(MeleePayload.TYPE.id(), "serverbound", MeleePayload.STREAM_CODEC), ServerActionPayloadHandler::handleMelee);
        registrar.playToServer(LaserTogglePayload.TYPE, PayloadCodecDiagnostics.wrap(LaserTogglePayload.TYPE.id(), "serverbound", LaserTogglePayload.STREAM_CODEC),
                ServerEquipmentPayloadHandler::handleLaserToggle);
        registrar.playToServer(HybridSightTogglePayload.TYPE, PayloadCodecDiagnostics.wrap(HybridSightTogglePayload.TYPE.id(), "serverbound", HybridSightTogglePayload.STREAM_CODEC),
                ServerEquipmentPayloadHandler::handleHybridSightToggle);
        registrar.playToServer(TacticalStanceTogglePayload.TYPE, PayloadCodecDiagnostics.wrap(TacticalStanceTogglePayload.TYPE.id(), "serverbound", TacticalStanceTogglePayload.STREAM_CODEC),
                ServerEquipmentPayloadHandler::handleTacticalStanceToggle);
        registrar.playToServer(SuperSprintPayload.TYPE, PayloadCodecDiagnostics.wrap(SuperSprintPayload.TYPE.id(), "serverbound", SuperSprintPayload.STREAM_CODEC),
                ServerEquipmentPayloadHandler::handleSuperSprint);
        registrar.playToServer(FirePayload.TYPE, PayloadCodecDiagnostics.wrap(FirePayload.TYPE.id(), "serverbound", FirePayload.STREAM_CODEC), ServerFirePayloadHandler::handleFire);
        registrar.playToServer(FireLoopReleasePayload.TYPE, PayloadCodecDiagnostics.wrap(FireLoopReleasePayload.TYPE.id(), "serverbound", FireLoopReleasePayload.STREAM_CODEC),
                ServerFirePayloadHandler::handleFireLoopRelease);
        registrar.playToServer(ChargeStatePayload.TYPE, PayloadCodecDiagnostics.wrap(ChargeStatePayload.TYPE.id(), "serverbound", ChargeStatePayload.STREAM_CODEC), ServerFirePayloadHandler::handleChargeState);
        registrar.playToServer(PlaySoundPayload.TYPE, PayloadCodecDiagnostics.wrap(PlaySoundPayload.TYPE.id(), "serverbound", PlaySoundPayload.STREAM_CODEC), ServerFirePayloadHandler::handlePlaySound);
        registrar.playToServer(AimStatePayload.TYPE, PayloadCodecDiagnostics.wrap(AimStatePayload.TYPE.id(), "serverbound", AimStatePayload.STREAM_CODEC), ServerFirePayloadHandler::handleAimState);
        registrar.playToServer(CommitModuleTreePayload.TYPE, PayloadCodecDiagnostics.wrap(CommitModuleTreePayload.TYPE.id(), "serverbound", CommitModuleTreePayload.STREAM_CODEC), ServerRefitPayloadHandler::handleCommitModuleTree);
        registrar.playToServer(ActionStatePayload.TYPE, PayloadCodecDiagnostics.wrap(ActionStatePayload.TYPE.id(), "serverbound", ActionStatePayload.STREAM_CODEC),
                ServerActionPayloadHandler::handleActionState);
        registrar.playToServer(ArmorPlateActionPayload.TYPE, PayloadCodecDiagnostics.wrap(ArmorPlateActionPayload.TYPE.id(), "serverbound", ArmorPlateActionPayload.STREAM_CODEC),
                ServerEquipmentPayloadHandler::handleArmorPlateAction);
        registrar.playToClient(AnimationTaskPayload.TYPE, PayloadCodecDiagnostics.wrap(AnimationTaskPayload.TYPE.id(), "clientbound", AnimationTaskPayload.STREAM_CODEC), ClientPayloadDispatcher::enqueue);
        registrar.playToClient(ThirdPersonShotPayload.TYPE, PayloadCodecDiagnostics.wrap(ThirdPersonShotPayload.TYPE.id(), "clientbound", ThirdPersonShotPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(ThirdPersonAimPayload.TYPE, PayloadCodecDiagnostics.wrap(ThirdPersonAimPayload.TYPE.id(), "clientbound", ThirdPersonAimPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(RemoteFireTailPayload.TYPE, PayloadCodecDiagnostics.wrap(RemoteFireTailPayload.TYPE.id(), "clientbound", RemoteFireTailPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(CommitModuleTreeResponsePayload.TYPE, PayloadCodecDiagnostics.wrap(CommitModuleTreeResponsePayload.TYPE.id(), "clientbound", CommitModuleTreeResponsePayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(RefitAmmoResponsePayload.TYPE, PayloadCodecDiagnostics.wrap(RefitAmmoResponsePayload.TYPE.id(), "clientbound", RefitAmmoResponsePayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(GunActionResultPayload.TYPE, PayloadCodecDiagnostics.wrap(GunActionResultPayload.TYPE.id(), "clientbound", GunActionResultPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(HybridSightToggleResponsePayload.TYPE,
                PayloadCodecDiagnostics.wrap(HybridSightToggleResponsePayload.TYPE.id(), "clientbound", HybridSightToggleResponsePayload.STREAM_CODEC), ClientPayloadDispatcher::enqueue);
        registrar.playToClient(TacticalStanceToggleResponsePayload.TYPE,
                PayloadCodecDiagnostics.wrap(TacticalStanceToggleResponsePayload.TYPE.id(), "clientbound", TacticalStanceToggleResponsePayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(EnergyImpactPayload.TYPE, PayloadCodecDiagnostics.wrap(EnergyImpactPayload.TYPE.id(), "clientbound", EnergyImpactPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(BlockImpactPayload.TYPE, PayloadCodecDiagnostics.wrap(BlockImpactPayload.TYPE.id(), "clientbound", BlockImpactPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(DummyReadingPayload.TYPE, PayloadCodecDiagnostics.wrap(DummyReadingPayload.TYPE.id(), "clientbound", DummyReadingPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(TargetReadingPayload.TYPE, PayloadCodecDiagnostics.wrap(TargetReadingPayload.TYPE.id(), "clientbound", TargetReadingPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(HitFeedbackPayload.TYPE, PayloadCodecDiagnostics.wrap(HitFeedbackPayload.TYPE.id(), "clientbound", HitFeedbackPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(ActionStateSnapshotPayload.TYPE, PayloadCodecDiagnostics.wrap(ActionStateSnapshotPayload.TYPE.id(), "clientbound", ActionStateSnapshotPayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
        registrar.playToClient(ArmorPlateStatePayload.TYPE, PayloadCodecDiagnostics.wrap(ArmorPlateStatePayload.TYPE.id(), "clientbound", ArmorPlateStatePayload.STREAM_CODEC),
                ClientPayloadDispatcher::enqueue);
    }

    public static void sendArmorPlateState(ServerPlayer player) {
        ServerEquipmentPayloadHandler.sendArmorPlateState(player);
    }

    static void processAcceptedFireRequest(ServerPlayer player, FirePayload payload) {
        ServerFirePayloadHandler.processAcceptedFireRequest(player, payload);
    }

    static void rejectDeferredFireRequest(ServerPlayer player, FirePayload payload) {
        ServerFirePayloadHandler.rejectDeferredFireRequest(player, payload);
    }

    public static boolean shouldEchoFirstPersonAnimationToShooter(String state) {
        return ServerFirePayloadHandler.shouldEchoFirstPersonAnimationToShooter(state);
    }

    private static String safe(String value, int maxLength) {
        String normalized = value == null ? "" : value;
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength);
    }

    public static boolean acceptClientResponse(String action, String identityId, long requestId) {
        return ActionRequestSequences.acceptClientResponse(action, identityId, requestId);
    }

    public static void markClientRequest(String identityId, long requestId) {
        ActionRequestSequences.markClientRequest(identityId, requestId);
    }

    static void clearServerRequestSequences() {
        ActionRequestSequences.clearServerRequestSequences();
    }

    public static void clearClientResponseSequences() {
        ActionRequestSequences.clearClientResponseSequences();
    }

    public static void recheckContent(java.util.List<ServerPlayer> players) {
        ServerPayloadSupport.recheckContent(players);
    }

    public record ContentRecheckPayload(long generation) implements CustomPacketPayload {
        public static final Type<ContentRecheckPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "content_recheck"));
        public static final StreamCodec<ByteBuf, ContentRecheckPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, ContentRecheckPayload::generation, ContentRecheckPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ContentManifestPayload(long generation, String digest) implements CustomPacketPayload {
        public static final Type<ContentManifestPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "content_manifest"));
        public static final StreamCodec<ByteBuf, ContentManifestPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, ContentManifestPayload::generation,
                ByteBufCodecs.STRING_UTF8, ContentManifestPayload::digest, ContentManifestPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ReloadPayload(String actionId, String identityId, long requestId, long actionRemainingMs)
            implements CustomPacketPayload {
        public ReloadPayload {
            actionId = actionId == null ? "" : actionId;
            actionRemainingMs = Math.clamp(actionRemainingMs, 0L, 10_000L);
        }

        public ReloadPayload(String identityId, long requestId, long actionRemainingMs) {
            this("reload", identityId, requestId, actionRemainingMs);
        }

        public static final Type<ReloadPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "reload"));
        public static final StreamCodec<ByteBuf, ReloadPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.actionId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeLong(payload.actionRemainingMs());
                },
                buf -> new ReloadPayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(), buf.readLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record PerRoundReloadPayload(String identityId, long requestId, long sessionId,
                                        int operation, int ordinal, boolean rechamber)
            implements CustomPacketPayload {
        public static final int BEGIN = 0;
        public static final int INSERT = 1;
        public static final int END = 2;
        public static final int CYCLE = 3;
        public static final Type<PerRoundReloadPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "per_round_reload"));
        public static final StreamCodec<ByteBuf, PerRoundReloadPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeLong(payload.sessionId());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.operation());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.ordinal());
                    buf.writeBoolean(payload.rechamber());
                },
                buf -> new PerRoundReloadPayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong(), buf.readLong(), ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CycleModePayload(String identityId, long requestId) implements CustomPacketPayload {
        public static final Type<CycleModePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "cycle_mode"));
        public static final StreamCodec<ByteBuf, CycleModePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                },
                buf -> new CycleModePayload(ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record MeleePayload(String actionId, String animationState, String identityId, long requestId)
            implements CustomPacketPayload {
        public MeleePayload(String actionId, String identityId, long requestId) {
            this(actionId, "", identityId, requestId);
        }

        public static final Type<MeleePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "melee"));
        public static final StreamCodec<ByteBuf, MeleePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.actionId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.animationState());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                },
                buf -> new MeleePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record LaserTogglePayload(String identityId, boolean enabled) implements CustomPacketPayload {
        public static final Type<LaserTogglePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "laser_toggle"));
        public static final StreamCodec<ByteBuf, LaserTogglePayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, LaserTogglePayload::identityId,
                ByteBufCodecs.BOOL, LaserTogglePayload::enabled,
                LaserTogglePayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record SuperSprintPayload(String identityId, boolean active) implements CustomPacketPayload {
        public static final Type<SuperSprintPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "super_sprint"));
        public static final StreamCodec<ByteBuf, SuperSprintPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, SuperSprintPayload::identityId,
                ByteBufCodecs.BOOL, SuperSprintPayload::active,
                SuperSprintPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record HybridSightTogglePayload(String identityId, long requestId, boolean enabled)
            implements CustomPacketPayload {
        public static final Type<HybridSightTogglePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "hybrid_sight_toggle"));
        public static final StreamCodec<ByteBuf, HybridSightTogglePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeBoolean(payload.enabled());
                },
                buf -> new HybridSightTogglePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record HybridSightToggleResponsePayload(String identityId, long requestId,
                                                   boolean enabled, boolean accepted)
            implements CustomPacketPayload {
        public static final Type<HybridSightToggleResponsePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "hybrid_sight_toggle_response"));
        public static final StreamCodec<ByteBuf, HybridSightToggleResponsePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeBoolean(payload.enabled());
                    buf.writeBoolean(payload.accepted());
                },
                buf -> new HybridSightToggleResponsePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong(), buf.readBoolean(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record TacticalStanceTogglePayload(String identityId, long requestId, boolean enabled)
            implements CustomPacketPayload {
        public static final Type<TacticalStanceTogglePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "tactical_stance_toggle"));
        public static final StreamCodec<ByteBuf, TacticalStanceTogglePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeBoolean(payload.enabled());
                },
                buf -> new TacticalStanceTogglePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record TacticalStanceToggleResponsePayload(String identityId, long requestId,
                                                       boolean enabled, boolean accepted)
            implements CustomPacketPayload {
        public static final Type<TacticalStanceToggleResponsePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "tactical_stance_toggle_response"));
        public static final StreamCodec<ByteBuf, TacticalStanceToggleResponsePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeBoolean(payload.enabled());
                    buf.writeBoolean(payload.accepted());
                },
                buf -> new TacticalStanceToggleResponsePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readLong(), buf.readBoolean(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record FirePayload(String identityId, long requestId, long fireEventId, Vec3 shotDirection,
                               Vec3 shotEndpoint, com.sgr792.gwo.item.WeaponHand hand) implements CustomPacketPayload {
        public FirePayload(String identityId, long requestId, long fireEventId, Vec3 direction, Vec3 endpoint) {
            this(identityId, requestId, fireEventId, direction, endpoint, com.sgr792.gwo.item.WeaponHand.SINGLE);
        }
        public static final Type<FirePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "fire"));
        public static final StreamCodec<ByteBuf, FirePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeLong(payload.fireEventId());
                    writeOptionalVec3(buf, payload.shotDirection());
                    writeOptionalVec3(buf, payload.shotEndpoint());
                    buf.writeByte(payload.hand().ordinal());
                },
                buf -> new FirePayload(ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(), buf.readLong(),
                        readOptionalVec3(buf), readOptionalVec3(buf), com.sgr792.gwo.item.WeaponHand.decode(buf.readUnsignedByte())));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record FirePreparePayload(String identityId) implements CustomPacketPayload {
        public static final Type<FirePreparePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "fire_prepare"));
        public static final StreamCodec<ByteBuf, FirePreparePayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, FirePreparePayload::identityId, FirePreparePayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record FireLoopReleasePayload(String identityId) implements CustomPacketPayload {
        public FireLoopReleasePayload {
            identityId = identityId == null ? "" : identityId;
        }

        public static final Type<FireLoopReleasePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "fire_loop_release"));
        public static final StreamCodec<ByteBuf, FireLoopReleasePayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, FireLoopReleasePayload::identityId,
                FireLoopReleasePayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ChargeStatePayload(String identityId, boolean charging) implements CustomPacketPayload {
        public static final Type<ChargeStatePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "charge_state"));
        public static final StreamCodec<ByteBuf, ChargeStatePayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ChargeStatePayload::identityId,
                ByteBufCodecs.BOOL, ChargeStatePayload::charging,
                ChargeStatePayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record AnimationTaskPayload(String state) implements CustomPacketPayload {
        public static final Type<AnimationTaskPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "animation_task"));
        public static final StreamCodec<ByteBuf, AnimationTaskPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, AnimationTaskPayload::state, AnimationTaskPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record MuzzleModifierState(boolean enabled, boolean flameEnabled, boolean smokeEnabled) {
        static MuzzleModifierState resolve(ItemStack stack, com.sgr792.gwo.content.GunDefinition definition) {
            var base = definition == null ? null : definition.muzzleEffect();
            boolean enabled = base == null || base.enabled();
            boolean flame = base == null || base.flameEnabled();
            boolean smoke = base == null || base.smokeEnabled();
            if (definition != null) {
                for (var unit : ModuleTree.read(GunData.modulesTag(stack))) {
                    var module = definition.moduleTree().modules().get(unit.moduleId());
                    if (module == null) continue;
                    boolean flashOverride = Boolean.parseBoolean(module.states().getOrDefault(
                            "muzzle_flash_override", "false"));
                    boolean smokeOverride = Boolean.parseBoolean(module.states().getOrDefault(
                            "muzzle_smoke_override", "false"));
                    if (!flashOverride && !smokeOverride) continue;
                    if (flashOverride) {
                        flame = Boolean.parseBoolean(module.states().getOrDefault(
                                "muzzle_flash_enabled", Boolean.toString(flame)));
                    }
                    if (smokeOverride) {
                        smoke = Boolean.parseBoolean(module.states().getOrDefault(
                                "muzzle_smoke_enabled", Boolean.toString(smoke)));
                    }
                    enabled = flame || smoke;
                    break;
                }
            }
            return new MuzzleModifierState(enabled, flame, smoke);
        }
    }

    public record ThirdPersonShotPayload(int entityId, String identityId, long fireEventId,
                                         Vec3 shotDirection, Vec3 shotEndpoint,
                                         boolean tracerVisible,
                                         MuzzleModifierState muzzleModifierState,
                                         com.sgr792.gwo.item.WeaponHand hand) implements CustomPacketPayload {
        public ThirdPersonShotPayload(int entityId, String identityId, long fireEventId,
                                      Vec3 shotDirection, Vec3 shotEndpoint, boolean tracerVisible,
                                      MuzzleModifierState muzzleModifierState) {
            this(entityId, identityId, fireEventId, shotDirection, shotEndpoint, tracerVisible,
                    muzzleModifierState, com.sgr792.gwo.item.WeaponHand.SINGLE);
        }
        public static final Type<ThirdPersonShotPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "third_person_shot"));
        public static final StreamCodec<ByteBuf, ThirdPersonShotPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, payload.entityId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.fireEventId());
                    writeOptionalVec3(buf, payload.shotDirection());
                    writeOptionalVec3(buf, payload.shotEndpoint());
                    buf.writeBoolean(payload.tracerVisible());
                    buf.writeBoolean(payload.muzzleModifierState().enabled());
                    buf.writeBoolean(payload.muzzleModifierState().flameEnabled());
                    buf.writeBoolean(payload.muzzleModifierState().smokeEnabled());
                    buf.writeByte(payload.hand().ordinal());
                },
                buf -> new ThirdPersonShotPayload(ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(), readOptionalVec3(buf),
                        readOptionalVec3(buf), buf.readBoolean(),
                        new MuzzleModifierState(buf.readBoolean(), buf.readBoolean(), buf.readBoolean()),
                        com.sgr792.gwo.item.WeaponHand.decode(buf.readUnsignedByte())));
        public ThirdPersonShotPayload(int entityId, String identityId, long fireEventId,
                                      Vec3 shotDirection, Vec3 shotEndpoint,
                                      MuzzleModifierState muzzleModifierState) {
            this(entityId, identityId, fireEventId, shotDirection, shotEndpoint,
                    true, muzzleModifierState);
        }
        public ThirdPersonShotPayload(int entityId, String identityId, long fireEventId,
                                      MuzzleModifierState muzzleModifierState) {
            this(entityId, identityId, fireEventId, null, null, true, muzzleModifierState);
        }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static boolean finite(Vec3 value) {
        return value != null && Double.isFinite(value.x) && Double.isFinite(value.y)
                && Double.isFinite(value.z);
    }

    private static void writeOptionalVec3(ByteBuf buffer, Vec3 value) {
        boolean present = finite(value);
        buffer.writeBoolean(present);
        if (present) {
            buffer.writeDouble(value.x);
            buffer.writeDouble(value.y);
            buffer.writeDouble(value.z);
        }
    }

    private static Vec3 readOptionalVec3(ByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        Vec3 value = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        return finite(value) ? value : null;
    }

    public record AimStatePayload(String identityId, boolean aiming) implements CustomPacketPayload {
        public static final Type<AimStatePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "aim_state"));
        public static final StreamCodec<ByteBuf, AimStatePayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, AimStatePayload::identityId,
                ByteBufCodecs.BOOL, AimStatePayload::aiming,
                AimStatePayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ThirdPersonAimPayload(int entityId, String identityId, boolean aiming)
            implements CustomPacketPayload {
        public static final Type<ThirdPersonAimPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "third_person_aim"));
        public static final StreamCodec<ByteBuf, ThirdPersonAimPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ThirdPersonAimPayload::entityId,
                ByteBufCodecs.STRING_UTF8, ThirdPersonAimPayload::identityId,
                ByteBufCodecs.BOOL, ThirdPersonAimPayload::aiming,
                ThirdPersonAimPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record RemoteFireTailPayload(int entityId, String soundName, float volume,
                                        float pitch, boolean stopOnly) implements CustomPacketPayload {
        public static final Type<RemoteFireTailPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "remote_fire_tail"));
        public static final StreamCodec<ByteBuf, RemoteFireTailPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeInt(payload.entityId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.soundName());
                    buf.writeFloat(payload.volume());
                    buf.writeFloat(payload.pitch());
                    buf.writeBoolean(payload.stopOnly());
                },
                buf -> new RemoteFireTailPayload(buf.readInt(), ByteBufCodecs.STRING_UTF8.decode(buf),
                        buf.readFloat(), buf.readFloat(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record DummyReadingPayload(long fireEventId, int targetEntityId, float damage, float healthLost, double distance)
            implements CustomPacketPayload {
        public static final Type<DummyReadingPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "dummy_reading"));
        public static final StreamCodec<ByteBuf, DummyReadingPayload> STREAM_CODEC = StreamCodec.of(
                (buf, value) -> {
                    buf.writeLong(value.fireEventId());
                    buf.writeInt(value.targetEntityId());
                    buf.writeFloat(value.damage());
                    buf.writeFloat(value.healthLost());
                    buf.writeDouble(value.distance());
                },
                buf -> new DummyReadingPayload(buf.readLong(), buf.readInt(), buf.readFloat(), buf.readFloat(), buf.readDouble()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record TargetReadingPayload(long fireEventId, int targetEntityId, float damage, double distance)
            implements CustomPacketPayload {
        public static final Type<TargetReadingPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "target_reading"));
        public static final StreamCodec<ByteBuf, TargetReadingPayload> STREAM_CODEC = StreamCodec.of(
                (buf, value) -> { buf.writeLong(value.fireEventId()); buf.writeInt(value.targetEntityId());
                    buf.writeFloat(value.damage()); buf.writeDouble(value.distance()); },
                buf -> new TargetReadingPayload(buf.readLong(), buf.readInt(), buf.readFloat(), buf.readDouble()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record HitFeedbackPayload(long fireEventId, int targetEntityId, int feedbackType,
                                     Vec3 hitLocation)
            implements CustomPacketPayload {
        public static final int BODY = 0;
        public static final int ARMOR = 1;
        public static final int HEADSHOT = 2;
        public static final int HELMET = 3;
        public static final int HELMET_HEAVY = 4;
        public static final int ARMOR_BREAK = 5;
        public static final int HELMET_BREAK = 6;
        public static final int HELMET_HEAVY_BREAK = 7;
        public static final int KILL = 8;
        public static final int HEADSHOT_KILL = 9;
        public static final Type<HitFeedbackPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "hit_feedback"));
        public static final StreamCodec<ByteBuf, HitFeedbackPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeLong(payload.fireEventId());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.targetEntityId());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.feedbackType());
                    buf.writeDouble(payload.hitLocation().x);
                    buf.writeDouble(payload.hitLocation().y);
                    buf.writeDouble(payload.hitLocation().z);
                },
                buf -> new HitFeedbackPayload(buf.readLong(), ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())));

        public HitFeedbackPayload {
            feedbackType = Math.clamp(feedbackType, BODY, HEADSHOT_KILL);
            hitLocation = hitLocation == null ? Vec3.ZERO : hitLocation;
        }

        public static int classify(boolean headshot, boolean killed,
                                   boolean armored, boolean armorBroken,
                                   boolean helmetArmored, boolean helmetHeavy,
                                   boolean helmetBroken) {
            if (headshot && killed) return HEADSHOT_KILL;
            if (killed) return KILL;
            if (headshot && helmetBroken) {
                return helmetHeavy ? HELMET_HEAVY_BREAK : HELMET_BREAK;
            }
            if (armorBroken) return ARMOR_BREAK;
            if (headshot && helmetArmored) {
                return helmetHeavy ? HELMET_HEAVY : HELMET;
            }
            if (headshot) return HEADSHOT;
            return armored ? ARMOR : BODY;
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record PlaySoundPayload(String identityId, String soundName) implements CustomPacketPayload {
        public static final Type<PlaySoundPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "play_sound"));
        public static final StreamCodec<FriendlyByteBuf, PlaySoundPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeUtf(payload.identityId());
                    buf.writeUtf(payload.soundName());
                },
                buf -> new PlaySoundPayload(buf.readUtf(), buf.readUtf()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CommitModuleTreePayload(String identityId, long requestId, ListTag modules)
            implements CustomPacketPayload {
        public CommitModuleTreePayload {
            identityId = identityId == null ? "" : identityId;
            modules = modules == null ? new ListTag() : modules;
        }
        public static final Type<CommitModuleTreePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "commit_module_tree"));
        public static final StreamCodec<FriendlyByteBuf, CommitModuleTreePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeUtf(payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeNbt(payload.modules());
                },
                buf -> new CommitModuleTreePayload(buf.readUtf(), buf.readLong(),
                        (ListTag) buf.readNbt(NbtAccounter.create(2L * 1024L * 1024L))));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CommitModuleTreeResponsePayload(String identityId, long requestId,
                                                  CompoundTag data, String message, boolean success)
            implements CustomPacketPayload {
        public CommitModuleTreeResponsePayload {
            identityId = identityId == null ? "" : identityId;
            data = data == null ? new CompoundTag() : data;
            message = message == null ? "" : message;
        }
        public static final Type<CommitModuleTreeResponsePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "commit_module_tree_response"));
        public static final StreamCodec<FriendlyByteBuf, CommitModuleTreeResponsePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeUtf(payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeNbt(payload.data());
                    buf.writeUtf(payload.message());
                    buf.writeBoolean(payload.success());
                },
                buf -> new CommitModuleTreeResponsePayload(
                        buf.readUtf(), buf.readLong(),
                        (CompoundTag) buf.readNbt(NbtAccounter.create(2L * 1024L * 1024L)),
                        buf.readUtf(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record RefitAmmoPayload(String identityId, long requestId, String ammoId)
            implements CustomPacketPayload {
        public RefitAmmoPayload {
            identityId = identityId == null ? "" : identityId;
            ammoId = ammoId == null ? "" : ammoId;
        }
        public static final Type<RefitAmmoPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "refit_ammo"));
        public static final StreamCodec<ByteBuf, RefitAmmoPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.ammoId());
                },
                buf -> new RefitAmmoPayload(ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(),
                        ByteBufCodecs.STRING_UTF8.decode(buf)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record RefitAmmoResponsePayload(String identityId, long requestId,
                                           CompoundTag data, String message, boolean success)
            implements CustomPacketPayload {
        public RefitAmmoResponsePayload {
            identityId = identityId == null ? "" : identityId;
            data = data == null ? new CompoundTag() : data;
            message = message == null ? "" : message;
        }
        public static final Type<RefitAmmoResponsePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "refit_ammo_response"));
        public static final StreamCodec<FriendlyByteBuf, RefitAmmoResponsePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeUtf(payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeNbt(payload.data());
                    buf.writeUtf(payload.message());
                    buf.writeBoolean(payload.success());
                },
                buf -> new RefitAmmoResponsePayload(
                        buf.readUtf(), buf.readLong(),
                        (CompoundTag) buf.readNbt(NbtAccounter.create(2L * 1024L * 1024L)),
                        buf.readUtf(), buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record GunActionResultPayload(String action, String identityId, long requestId,
                                         boolean accepted, int ammo, int capacity,
                                         String loadedAmmoId, String selectedAmmoId,
                                         int fireModeOrdinal, int modifyId,
                                         boolean chamberLoaded, boolean cycleRequired,
                                         long cycleReadyRemainingMs, int leftAmmo, int rightAmmo) implements CustomPacketPayload {
        public GunActionResultPayload(String action, String identityId, long requestId, boolean accepted,
                                      int ammo, int capacity, String loadedAmmoId, String selectedAmmoId,
                                      int fireModeOrdinal, int modifyId, boolean chamberLoaded,
                                      boolean cycleRequired, long cycleReadyRemainingMs) {
            this(action, identityId, requestId, accepted, ammo, capacity, loadedAmmoId, selectedAmmoId,
                    fireModeOrdinal, modifyId, chamberLoaded, cycleRequired, cycleReadyRemainingMs, -1, -1);
        }
        public GunActionResultPayload(String action, String identityId, long requestId,
                                      boolean accepted, MechanicalWeaponSnapshot snapshot) {
            this(action, identityId, requestId, accepted, snapshot, -1, -1);
        }
        public GunActionResultPayload(String action, String identityId, long requestId,
                                      boolean accepted, MechanicalWeaponSnapshot snapshot, int leftAmmo, int rightAmmo) {
            this(action, identityId, requestId, accepted,
                    snapshot == null ? -1 : snapshot.ammo(),
                    snapshot == null ? 0 : snapshot.capacity(),
                    snapshot == null ? "" : snapshot.loadedAmmoId(),
                    snapshot == null ? "" : snapshot.selectedAmmoId(),
                    snapshot == null ? 0 : snapshot.fireModeOrdinal(),
                    snapshot == null ? 0 : snapshot.modifyId(),
                    snapshot != null && snapshot.chamberLoaded(),
                    snapshot != null && snapshot.cycleRequired(),
                    snapshot == null ? 0L : snapshot.cycleReadyRemainingMs(), leftAmmo, rightAmmo);
        }

        public MechanicalWeaponSnapshot mechanicalSnapshot() {
            return new MechanicalWeaponSnapshot(ammo, capacity, loadedAmmoId, selectedAmmoId,
                    fireModeOrdinal, modifyId, chamberLoaded, cycleRequired, cycleReadyRemainingMs);
        }

        public static final Type<GunActionResultPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "gun_action_result"));
        public static final StreamCodec<ByteBuf, GunActionResultPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.action());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    buf.writeLong(payload.requestId());
                    buf.writeBoolean(payload.accepted());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.ammo());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.capacity());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.loadedAmmoId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.selectedAmmoId());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.fireModeOrdinal());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.modifyId());
                    buf.writeBoolean(payload.chamberLoaded());
                    buf.writeBoolean(payload.cycleRequired());
                    buf.writeLong(payload.cycleReadyRemainingMs());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.leftAmmo());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.rightAmmo());
                },
                buf -> new GunActionResultPayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(), buf.readBoolean(),
                        ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readBoolean(), buf.readBoolean(), Math.max(0L, buf.readLong()),
                        ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ActionStatePayload(String identityId, String instanceId, long sequence,
                                     String actionId, String state, String phase,
                                     int progress, int status) implements CustomPacketPayload {
        public static final int STARTED = 0;
        public static final int UPDATED = 1;
        public static final int PAUSED = 2;
        public static final int RESUMED = 3;
        public static final int COMPLETED = 4;
        public static final int CANCELED = 5;

        public ActionStatePayload {
            identityId = safe(identityId, 128);
            instanceId = safe(instanceId, 128);
            actionId = safe(actionId, 64);
            state = safe(state, 128);
            phase = safe(phase, 64);
            sequence = Math.max(0L, sequence);
            progress = Math.clamp(progress, 0, 1000);
            status = Math.clamp(status, STARTED, CANCELED);
        }

        public static final Type<ActionStatePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "action_state"));
        public static final StreamCodec<ByteBuf, ActionStatePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.identityId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.instanceId());
                    buf.writeLong(payload.sequence());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.actionId());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.state());
                    ByteBufCodecs.STRING_UTF8.encode(buf, payload.phase());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.progress());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.status());
                },
                buf -> new ActionStatePayload(ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), buf.readLong(),
                        ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.STRING_UTF8.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ActionStateSnapshotPayload(int entityId, String identityId, String instanceId,
                                             long sequence, String actionId, String state, String phase,
                                             int progress, int status, boolean accepted)
            implements CustomPacketPayload {
        public static final Type<ActionStateSnapshotPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "action_state_snapshot"));
        public static final StreamCodec<ByteBuf, ActionStateSnapshotPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, payload.entityId());
                    ActionStatePayload.STREAM_CODEC.encode(buf, new ActionStatePayload(payload.identityId(),
                            payload.instanceId(), payload.sequence(), payload.actionId(), payload.state(),
                            payload.phase(), payload.progress(), payload.status()));
                    buf.writeBoolean(payload.accepted());
                },
                buf -> {
                    int entityId = ByteBufCodecs.VAR_INT.decode(buf);
                    ActionStatePayload state = ActionStatePayload.STREAM_CODEC.decode(buf);
                    return new ActionStateSnapshotPayload(entityId, state.identityId(), state.instanceId(),
                            state.sequence(), state.actionId(), state.state(), state.phase(), state.progress(),
                            state.status(), buf.readBoolean());
                });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ArmorPlateActionPayload(long sequence, int operation) implements CustomPacketPayload {
        public static final int START = 0;
        public static final int COMMIT = 1;
        public static final int STOP = 2;
        public static final int REMOVE = 3;
        public static final int SYNC = 4;

        public ArmorPlateActionPayload {
            sequence = Math.max(0L, sequence);
            operation = Math.clamp(operation, START, REMOVE);
        }

        public static final Type<ArmorPlateActionPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "armor_plate_action"));
        public static final StreamCodec<ByteBuf, ArmorPlateActionPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeLong(payload.sequence());
                    buf.writeByte(payload.operation());
                },
                buf -> new ArmorPlateActionPayload(buf.readLong(), buf.readUnsignedByte()));

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ArmorPlateStatePayload(long sequence, int operation, float points, boolean accepted)
            implements CustomPacketPayload {
        public ArmorPlateStatePayload {
            sequence = Math.max(0L, sequence);
            operation = Math.clamp(operation, ArmorPlateActionPayload.START, ArmorPlateActionPayload.SYNC);
            points = Float.isFinite(points) ? Math.clamp(points, 0.0F, ArmorPlateSystem.MAX_POINTS) : 0.0F;
        }

        public static final Type<ArmorPlateStatePayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "armor_plate_state"));
        public static final StreamCodec<ByteBuf, ArmorPlateStatePayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeLong(payload.sequence());
                    buf.writeByte(payload.operation());
                    buf.writeFloat(payload.points());
                    buf.writeBoolean(payload.accepted());
                },
                buf -> new ArmorPlateStatePayload(buf.readLong(), buf.readUnsignedByte(),
                        buf.readFloat(), buf.readBoolean()));

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * Compact server-authoritative block impact. Local coordinates and half-size use
     * 1/4095 and 1/1024 block units respectively; no registry strings are sent per shot.
     */
    public record EnergyImpactPayload(Vec3 location, int color) implements CustomPacketPayload {
        public static final Type<EnergyImpactPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "energy_impact"));
        public static final StreamCodec<ByteBuf, EnergyImpactPayload> STREAM_CODEC = StreamCodec.of(
                (buf,p) -> { buf.writeDouble(p.location.x); buf.writeDouble(p.location.y);
                    buf.writeDouble(p.location.z); buf.writeInt(p.color); },
                buf -> new EnergyImpactPayload(new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble()),buf.readInt()));
        @Override public Type<EnergyImpactPayload> type() { return TYPE; }
    }

    public record BlockImpactPayload(long packedBlockPos, int localX, int localY, int localZ,
                                     int face, int material, int halfSize, int seed, int blockStateId)
            implements CustomPacketPayload {
        public BlockImpactPayload {
            localX = Math.clamp(localX, 0, 4095);
            localY = Math.clamp(localY, 0, 4095);
            localZ = Math.clamp(localZ, 0, 4095);
            face = Math.clamp(face, 0, Direction.values().length - 1);
            material = Math.clamp(material, 0, 255);
            halfSize = Math.clamp(halfSize, 16, 192);
            blockStateId = Math.max(0, blockStateId);
        }

        public static final Type<BlockImpactPayload> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "block_impact"));
        public static final StreamCodec<ByteBuf, BlockImpactPayload> STREAM_CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeLong(payload.packedBlockPos());
                    buf.writeShort(payload.localX());
                    buf.writeShort(payload.localY());
                    buf.writeShort(payload.localZ());
                    buf.writeByte(payload.face());
                    buf.writeByte(payload.material());
                    buf.writeByte(payload.halfSize());
                    buf.writeInt(payload.seed());
                    ByteBufCodecs.VAR_INT.encode(buf, payload.blockStateId());
                },
                buf -> new BlockImpactPayload(buf.readLong(), buf.readUnsignedShort(),
                        buf.readUnsignedShort(), buf.readUnsignedShort(), buf.readUnsignedByte(),
                        buf.readUnsignedByte(), buf.readUnsignedByte(), buf.readInt(),
                        ByteBufCodecs.VAR_INT.decode(buf)));

        public static BlockImpactPayload create(BlockPos pos, Vec3 hit, Direction face,
                                                int material, float halfSize, int seed,
                                                int blockStateId) {
            return new BlockImpactPayload(pos.asLong(), quantize(hit.x - pos.getX()),
                    quantize(hit.y - pos.getY()), quantize(hit.z - pos.getZ()),
                    face.ordinal(), material, Math.round(halfSize * 1024.0F), seed, blockStateId);
        }

        public BlockPos blockPos() {
            return BlockPos.of(packedBlockPos);
        }

        public Vec3 hitLocation() {
            BlockPos pos = blockPos();
            return new Vec3(pos.getX() + localX / 4095.0D,
                    pos.getY() + localY / 4095.0D,
                    pos.getZ() + localZ / 4095.0D);
        }

        public Direction direction() {
            return Direction.values()[face];
        }

        public float halfSizeBlocks() {
            return halfSize / 1024.0F;
        }

        private static int quantize(double value) {
            return (int) Math.round(Math.clamp(value, 0.0D, 1.0D) * 4095.0D);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // Protocol 27 carries a scale float before health. Always send 1 and discard it on receipt.
    public record OpenDummySettingsPayload(int entityId, float maxHealth) implements CustomPacketPayload {
        public static final Type<OpenDummySettingsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "open_dummy_settings"));
        public static final StreamCodec<ByteBuf, OpenDummySettingsPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, OpenDummySettingsPayload::entityId,
                ByteBufCodecs.FLOAT, payload -> 1.0F,
                ByteBufCodecs.FLOAT, OpenDummySettingsPayload::maxHealth, (id, ignoredScale, health) -> new OpenDummySettingsPayload(id, health));
        @Override public Type<OpenDummySettingsPayload> type() { return TYPE; }
    }

    public record EditDummySettingsPayload(int entityId, float maxHealth) implements CustomPacketPayload {
        public static final Type<EditDummySettingsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "edit_dummy_settings"));
        public static final StreamCodec<ByteBuf, EditDummySettingsPayload> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, EditDummySettingsPayload::entityId,
                ByteBufCodecs.FLOAT, payload -> 1.0F,
                ByteBufCodecs.FLOAT, EditDummySettingsPayload::maxHealth, (id, ignoredScale, health) -> new EditDummySettingsPayload(id, health));
        @Override public Type<EditDummySettingsPayload> type() { return TYPE; }
    }

    public record WorkbenchCraftPayload(int menuId,int recipe,int batches) implements CustomPacketPayload {
        public static final Type<WorkbenchCraftPayload> TYPE=new Type<>(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID,"workbench_craft"));
        public static final StreamCodec<ByteBuf,WorkbenchCraftPayload> STREAM_CODEC=StreamCodec.of((b,p)->{b.writeInt(p.menuId());b.writeInt(p.recipe());b.writeInt(p.batches());},b->new WorkbenchCraftPayload(b.readInt(),b.readInt(),b.readInt()));
        @Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
    }
}
