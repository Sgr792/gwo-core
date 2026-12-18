package com.sgr792.gwo.entity.target;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

import java.util.EnumMap;

import static net.minecraft.core.Direction.*;

/** World-space position of the running surface under the chassis and orientation of its wheelbase. */
public record TargetCartRailPose(Vec3 contact, float yaw, float pitch) {
    private static final double HALF_WHEELBASE = 5.32 / 16.0;

    public static Vec3 renderPosition(Entity entity, float partial) {
        return new Vec3(Mth.lerp(partial, entity.xOld, entity.getX()),
                Mth.lerp(partial, entity.yOld, entity.getY()), Mth.lerp(partial, entity.zOld, entity.getZ()));
    }

    public static TargetCartRailPose sample(MovingTargetCart cart, Vec3 position, float heading) {
        var pos = BlockPos.containing(position);
        if (cart.level().getBlockState(pos.below()).is(BlockTags.RAILS)) pos = pos.below();
        var rail = segment(cart, pos);
        if (rail == null) return new TargetCartRailPose(position, heading, 0);

        // The minecart's simulation traverses the chord on corners. Its progress along that chord
        // maps continuously onto the painted rail, including both straight-to-curve boundaries.
        var chord = rail.end.subtract(rail.start);
        var relative = position.subtract(rail.start);
        double t = Math.clamp((relative.x * chord.x + relative.z * chord.z) / chord.horizontalDistanceSqr(), 0, 1);
        double half = HALF_WHEELBASE / rail.layout.length;
        var a = rail.axle(cart, t - half);
        var b = rail.axle(cart, t + half);
        double span = a.distanceTo(b);
        if (span > .001 && Math.abs(span - 2 * HALF_WHEELBASE) > .002) {
            // A rigid pair of axles spans a chord, which is shorter than the distance along a bend.
            half *= 2 * HALF_WHEELBASE / span;
            a = rail.axle(cart, t - half);
            b = rail.axle(cart, t + half);
        }
        var axis = b.subtract(a);
        float yaw = (float)Math.toDegrees(Math.atan2(axis.z, axis.x));
        float pitch = (float)Math.toDegrees(Math.atan2(axis.y, axis.horizontalDistance()));
        if (Math.abs(Mth.wrapDegrees(yaw - heading)) > 90) {
            yaw += 180;
            pitch = -pitch;
        }
        return new TargetCartRailPose(a.lerp(b, .5), yaw, pitch);
    }

    public Vec3 deck() {
        double tilt = Math.toRadians(pitch);
        double direction = Math.toRadians(yaw);
        double offset = -Math.sin(tilt) * MovingTargetCart.DECK;
        return contact.add(Math.cos(direction) * offset, Math.cos(tilt) * MovingTargetCart.DECK,
                Math.sin(direction) * offset);
    }

    private enum Layout {
        NORTH_SOUTH(NORTH, SOUTH, 0, 0), EAST_WEST(WEST, EAST, 0, 0),
        ASCENDING_EAST(WEST, EAST, 0, 1), ASCENDING_WEST(WEST, EAST, 1, 0),
        ASCENDING_NORTH(NORTH, SOUTH, 1, 0), ASCENDING_SOUTH(NORTH, SOUTH, 0, 1),
        SOUTH_EAST(SOUTH, EAST, 0, 0), SOUTH_WEST(SOUTH, WEST, 0, 0),
        NORTH_EAST(NORTH, EAST, 0, 0), NORTH_WEST(NORTH, WEST, 0, 0);

        static final EnumMap<RailShape, Layout> SHAPES = new EnumMap<>(RailShape.class);
        static { for (var track : values()) SHAPES.put(RailShape.valueOf(track.name()), track); }
        final Direction from, to;
        final int fromY, toY;
        final boolean curved;
        final double length;

        Layout(Direction from, Direction to, int fromY, int toY) {
            this.from = from;
            this.to = to;
            this.fromY = fromY;
            this.toY = toY;
            curved = from.getAxis() != to.getAxis();
            length = curved ? Math.PI / 4 : Math.hypot(1, toY - fromY);
        }
    }

    private static Segment segment(MovingTargetCart cart, BlockPos pos) {
        var level = cart.level();
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BaseRailBlock block)) return null;
        var layout = Layout.SHAPES.get(block.getRailShape(state, level, pos, cart));
        var center = Vec3.atBottomCenterOf(pos).add(0, 1.0 / 16, 0);
        var start = center.relative(layout.from, .5).add(0, layout.fromY, 0);
        var end = center.relative(layout.to, .5).add(0, layout.toY, 0);
        return new Segment(pos, layout, start, end);
    }

    private record Segment(BlockPos pos, Layout layout, Vec3 start, Vec3 end) {
        Vec3 at(double t) {
            if (!layout.curved) return start.lerp(end, t);
            double theta = t * Math.PI * .5;
            return start.relative(layout.to, .5 * (1 - Math.cos(theta))).relative(layout.from, -.5 * Math.sin(theta));
        }

        Vec3 axle(MovingTargetCart cart, double t) {
            if (t >= 0 && t <= 1) return at(t);
            boolean before = t < 0;
            var exit = before ? layout.from : layout.to;
            double extra = (before ? -t : t - 1) * layout.length;
            var next = pos.relative(exit).above(before ? layout.fromY : layout.toY);
            var entering = exit.getOpposite();
            // At a crest, the adjacent sloped rail can occupy the block below the common endpoint.
            for (int down = 0; down <= 1; down++) {
                var other = segment(cart, next.below(down));
                if (other == null) continue;
                if (other.layout.from == entering && other.layout.fromY == down) return other.at(extra / other.layout.length);
                if (other.layout.to == entering && other.layout.toY == down) return other.at(1 - extra / other.layout.length);
            }
            // The leading axle may extend past the last rail while its cart is still on the track.
            var endpoint = before ? start : end;
            if (layout.curved) return endpoint.relative(exit, extra);
            return start.lerp(end, t);
        }
    }
}
