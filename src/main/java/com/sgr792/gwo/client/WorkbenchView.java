package com.sgr792.gwo.client;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.model.bone.ModelBounds;
import com.sgr792.gwo.compat.IrisCompat;
import java.util.List;
import com.sgr792.gwo.workbench.WorkbenchBlock;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import org.joml.Intersectionf;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHudEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ExtractBlockOutlineRenderStateEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class WorkbenchView {
    private static final long ENTER_MS = 600, LEAVE_MS = 320;
    private static WorkbenchView current;
    private final ClientLevel level;
    private final BlockPos origin;
    private final WorkbenchScreen screen;
    private long started = -1;
    private long leaving = -1;
    private float leaveWeight;
    private float zoom = 1, angle, tilt;
    private final Matrix4f clipToItem = new Matrix4f();
    private final Vector3f near = new Vector3f(), direction = new Vector3f();
    private List<ModelBounds> pickupParts = List.of();
    private ItemStack displayedOutput = ItemStack.EMPTY;

    private WorkbenchView(WorkbenchScreen screen, ClientLevel level, BlockPos origin) {
        this.screen = screen;
        this.level = level;
        this.origin = origin;
    }

    static WorkbenchView open(WorkbenchScreen screen, ClientLevel level, BlockPos origin) {
        var state = level.getBlockState(origin);
        if (!(state.getBlock() instanceof WorkbenchBlock) || state.getValue(WorkbenchBlock.PART) != 0) return null;
        current = new WorkbenchView(screen, level, origin);
        return current;
    }

    public static void onLevelUnload(LevelAccessor unloaded) {
        // No more camera frames are guaranteed to finish the closing transition.
        if (current != null && current.level == unloaded) current = null;
    }

    public static WorkbenchView active() {
        var view = current;
        if (view == null) return null;
        var mc = Minecraft.getInstance();
        if (mc.level != view.level || mc.player == null || !mc.player.isAlive()
                || mc.getCameraEntity() != mc.player
                || (mc.gui.screen() != view.screen && (mc.gui.screen() != null || view.leaving < 0))
                || (view.leaving >= 0 && Util.getMillis() - view.leaving >= LEAVE_MS)) {
            current = null;
            return null;
        }
        var state = view.level.getBlockState(view.origin);
        if (!(state.getBlock() instanceof WorkbenchBlock) || state.getValue(WorkbenchBlock.PART) != 0) {
            current = null;
            return null;
        }
        return view;
    }

    static WorkbenchView at(ClientLevel level, BlockPos pos) {
        var view = active();
        return view != null && view.level == level && view.origin.equals(pos) ? view : null;
    }

    private float weight(long now) {
        if (started < 0) return 0;
        float t = leaving < 0 ? Math.clamp((now-started)/(float)ENTER_MS,0,1)
                : Math.clamp(1-(now-leaving)/(float)LEAVE_MS,0,1);
        return t*t*(3-2*t) * (leaving < 0 ? 1 : leaveWeight);
    }

    void leave() {
        if (leaving >= 0) return;
        long now = Util.getMillis();
        leaveWeight = weight(now);
        leaving = now;
    }

    boolean ready() { return started >= 0 && Util.getMillis() - started >= ENTER_MS && leaving < 0; }

    boolean beginOutput(ItemStack displayed) {
        if (IrisCompat.isRenderingShadowPass()) return false;
        pickupParts = List.of();
        displayedOutput = displayed;
        return ready() && !displayed.isEmpty()
                && ItemStack.isSameItemSameComponents(displayed, screen.getMenu().getSlot(0).getItem());
    }

    void recordOutput(Matrix4f placement, List<ModelBounds> parts) {
        var camera = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        clipToItem.set(camera.projectionMatrix).mul(camera.viewRotationMatrix).mul(placement).invert();
        if (clipToItem.isFinite()) pickupParts = parts;
    }

    boolean overOutput(double x, double y) {
        if (pickupParts.isEmpty() || !ready()
                || !ItemStack.isSameItemSameComponents(displayedOutput, screen.getMenu().getSlot(0).getItem())) return false;
        float nx = (float)(2*x/screen.width-1), ny = (float)(1-2*y/screen.height);
        clipToItem.transformProject(near.set(nx,ny,-1));
        clipToItem.transformProject(direction.set(nx,ny,1)).sub(near);
        for (var b : pickupParts) {
            if (Intersectionf.testRayAab(near.x,near.y,near.z,direction.x,direction.y,direction.z,
                    b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ())) return true;
        }
        return false;
    }

    void zoom(double amount) { zoom = Math.clamp(zoom * (float)Math.pow(1.10, amount), .78f, 1.35f); }
    void drag(double dx, double dy) { angle = (angle + (float)dx*.5f) % 360; tilt = Math.clamp(tilt+(float)dy*.15f, -12, 12); }
    void reset() { angle=0; tilt=0; zoom=1; }
    float objectAngle() { return angle; }
    net.minecraft.world.item.ItemStack selection() { return screen.selectedStack(); }

    public record Pose(Vec3 position, float yaw, float pitch, float roll) {}

    public Pose camera(Vec3 vanilla, float yaw, float pitch, float roll) {
        long now = Util.getMillis();
        if (started < 0) started = now;
        float w = weight(now);
        var front = level.getBlockState(origin).getValue(WorkbenchBlock.FACING);
        var side = front.getClockWise();
        // In the block model, positive Z points to the tool rack; look from the open side.
        Vec3 middle = Vec3.atBottomCenterOf(origin).add(side.getStepX()*.5, 0, side.getStepZ()*.5);
        Vec3 target = middle.add(side.getStepX()*.21 + front.getStepX()*.075, .99,
                side.getStepZ()*.21 + front.getStepZ()*.075);
        float endPitch = 76 + tilt;
        double vertical = .74 / zoom;
        double advance = vertical / Math.tan(Math.toRadians(endPitch));
        Vec3 eye = target.add(front.getStepX()*advance, vertical, front.getStepZ()*advance);
        return new Pose(vanilla.lerp(eye,w), Mth.rotLerp(w,yaw,front.getOpposite().toYRot()),
                Mth.lerp(w,pitch,endPitch), Mth.lerp(w,roll,-4));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHand(RenderHandEvent event) {
        if (active() != null) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHud(RenderHudEvent.Pre event) {
        if (active() != null) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hideOutline(ExtractBlockOutlineRenderStateEvent event) {
        if (active() != null) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hideObserver(RenderPlayerEvent.Pre<?> event) {
        if (active() != null && Minecraft.getInstance().player != null
                && event.getRenderState().id == Minecraft.getInstance().player.getId()) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void frameTable(ViewportEvent.ComputeFov event) {
        if (event.getCamera() instanceof com.sgr792.gwo.client.camera.CameraProjection camera && camera.gwo$isHudProjection()) return;
        var view = active();
        if (view != null) event.setFOV(Mth.lerp(view.weight(Util.getMillis()), event.getFOV(), 70.0F));
    }
}
