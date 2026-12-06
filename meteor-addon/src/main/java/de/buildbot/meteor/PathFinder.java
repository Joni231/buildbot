package de.buildbot.meteor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/** Einfache Wegsuche über begehbare Blöcke: geradeaus, 1 hoch (springen), bis zu 3 runter. */
final class PathFinder {
	private PathFinder() {
	}

	static boolean passable(BlockPos p) {
		return Util.isClear(p);
	}

	static boolean walkable(BlockPos p) {
		return Util.isSupport(p.below()) && passable(p) && passable(p.above()) && !Util.lavaNear(p);
	}

	/** Alle erreichbaren Standplätze (mit Weglänge), begrenzt auf einen Bereich. */
	static Map<BlockPos, BlockPos> explore(BlockPos start, BlockPos boxMin, BlockPos boxMax, int maxNodes) {
		Map<BlockPos, BlockPos> parent = new HashMap<>();
		ArrayDeque<BlockPos> q = new ArrayDeque<>();
		parent.put(start, start);
		q.add(start);
		while (!q.isEmpty() && parent.size() < maxNodes) {
			BlockPos c = q.poll();
			for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
				BlockPos n = c.relative(d);
				if (n.getX() < boxMin.getX() || n.getX() > boxMax.getX() || n.getZ() < boxMin.getZ() || n.getZ() > boxMax.getZ()) continue;
				BlockPos next = null;
				if (walkable(n)) {
					next = n;
				} else if (walkable(n.above()) && passable(c.above(2))) {
					next = n.above(); // Stufe hoch (springen)
				} else if (passable(n) && passable(n.above())) {
					for (int dy = 1; dy <= 3; dy++) { // runterfallen
						BlockPos m = n.below(dy);
						if (walkable(m)) {
							next = m;
							break;
						}
						if (!passable(m)) break;
					}
				}
				if (next == null || parent.containsKey(next)) continue;
				if (next.getY() < boxMin.getY() || next.getY() > boxMax.getY()) continue;
				parent.put(next, c);
				q.add(next);
			}
		}
		return parent;
	}

	static List<BlockPos> path(Map<BlockPos, BlockPos> parent, BlockPos goal) {
		List<BlockPos> out = new ArrayList<>();
		BlockPos c = goal;
		while (c != null && !c.equals(parent.get(c))) {
			out.add(c);
			c = parent.get(c);
		}
		Collections.reverse(out);
		return out;
	}

	static BlockPos best(Map<BlockPos, BlockPos> parent, ToDoubleFunction<BlockPos> score) {
		BlockPos best = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		for (BlockPos p : parent.keySet()) {
			double s = score.applyAsDouble(p);
			if (s > bestScore) {
				bestScore = s;
				best = p;
			}
		}
		return bestScore == Double.NEGATIVE_INFINITY ? null : best;
	}
}
