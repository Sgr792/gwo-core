package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.input.AimInputState;
import com.sgr792.gwo.client.animation.GunHandoffTaskIdentityPolicy;
import com.sgr792.gwo.content.IconChecks;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;

public final class PortChecks {
    private static int count;
    public static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        count++;
        System.out.println("PASS " + what);
    }

    public static void main(String[] args) throws Exception {
        IconChecks.run();
        com.sgr792.gwo.content.AimRoutingChecks.run();
        com.sgr792.gwo.content.GripChecks.run();
        com.sgr792.gwo.content.LuaChecks.run();
        verifyVertices();
        verifyOpticalZoom();
        com.sgr792.gwo.client.render.gpu.SkinningChecks.run();
        var input = new AimInputState();
        check(input.update("slot-a", true, true, true, false, false), "held input");
        check(!input.update("slot-a", true, false, false, false, false), "physical release");
        check(input.update("slot-a", true, false, true, false, true), "toggle short tap");
        check(input.update("slot-a", true, false, false, false, true), "toggle persists");
        check(!input.update("slot-a", true, false, false, true, true), "sprint clears toggle");
        input.update("slot-a", true, true, true, false, true);
        check(!input.update("slot-b", true, true, false, false, true), "held across selection");
        check(!GunHandoffTaskIdentityPolicy.shouldCancel("drop", "A", "B", "A"), "outgoing hand retains holster");
        check(GunHandoffTaskIdentityPolicy.shouldCancel("drop", "A", "B", "B"), "stale hand releases");
        System.out.println("Checks passed " + count);
    }

    private static void verifyOpticalZoom() {
        var transition = new com.sgr792.gwo.client.camera.ScopeFovTransition();
        for (int base : new int[]{40, 70, 100}) {
            transition.clear();
            long nanos = 0;
            double first = transition.updateAim("optic", base, 3, 0, false, false, .1F, nanos);
            double raising = transition.updateAim("optic", base, 3, .5F, true, false, .1F, nanos += 50_000_000);
            check(first == base && raising == base, "no premature magnification at FOV " + base);
            double held = transition.updateAim("optic", base, 3, 1, true, false, .1F, nanos += 50_000_000);
            double ratio = Math.tan(Math.toRadians(base * .5)) / Math.tan(Math.toRadians(held * .5));
            check(Math.abs(ratio - 3) < 1e-6, "3x focal length at FOV " + base);
            double release = transition.updateAim("optic", base, 3, 1, false, false, .1F, nanos += 50_000_000);
            double part = transition.updateAim("optic", base, 3, .5F, false, false, .1F, nanos += 50_000_000);
            check(release == held && held < part && part < base, "continuous zoom on release at FOV " + base);
            double resume = transition.updateAim("optic", base, 3, .5F, true, false, .1F, nanos += 50_000_000);
            check(resume == part, "reversing ADS preserves displayed FOV " + base);
            double changed = transition.updateAim("iron", base, 1, 1, true, true, .1F, nanos += 50_000_000);
            check(Math.abs(changed - base) < 1e-6, "no residual optic zoom after handoff at FOV " + base);
        }
    }

    private static void verifyVertices() {
        var stream = new GwoGeometryBatch.Vertices();
        try {
            stream.replay(null);
            throw new AssertionError("unsealed stream accepted");
        } catch (IllegalStateException expected) {
            check(true, "draw before publish rejected");
        }
        stream.addVertex(-1, 2, 3).setColor(1, 2, 3, 127).setUv(.5f, .25f)
                .setOverlay(0x00020001).setLight(0x00F00003).setNormal(0, 0, -1)
                .setLineWidth(2).setUv3(.5f, .75f);
        for (int i = 1; i < 257; i++) stream.addVertex(i, -i, 0);
        check(stream.seal() == 257, "vertex storage growth");
        try {
            stream.setColor(0);
            throw new AssertionError("published data mutated");
        } catch (IllegalStateException expected) {
            check(true, "published vertices sealed");
        }
        var calls = new ArrayList<String>();
        var sink = (VertexConsumer) Proxy.newProxyInstance(PortChecks.class.getClassLoader(),
                new Class<?>[] {VertexConsumer.class}, (proxy, method, values) -> {
                    calls.add(method.getName() + Arrays.toString(values));
                    return proxy;
                });
        stream.replay(sink);
        check(calls.size() == 264, "optional attributes remain absent");
        check(calls.get(0).equals("addVertex[-1.0, 2.0, 3.0]"), "signed position");
        check(calls.get(1).equals("setColor[" + 0x7F010203 + "]"), "ARGB and alpha");
        check(calls.get(2).equals("setUv[0.5, 0.25]"), "texture coordinates");
        check(calls.get(3).equals("setUv1[1, 2]"), "overlay channels");
        check(calls.get(4).equals("setUv2[3, 240]"), "light channels");
        check(calls.get(5).equals("setNormal[0.0, 0.0, -1.0]"), "normal direction");
        check(calls.get(6).equals("setLineWidth[2.0]"), "stroke width");
        check(calls.get(7).equals("setUv3[0.5, 0.75]"), "third UV");
        check(calls.getLast().equals("addVertex[256.0, -256.0, 0.0]"), "last expanded vertex");
        var copy = new ArrayList<>(calls);
        calls.clear();
        stream.replay(sink);
        check(calls.equals(copy), "repeat draw preserves vertex stream");
    }
}
