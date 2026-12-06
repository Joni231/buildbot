package de.buildbot.meteor;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Schematic in der Welt: Spiegeln (Ost/West), Drehen (90°-Schritte im Uhrzeigersinn), dann so verschieben,
 * dass die kleinste Ecke auf "origin" liegt. Liefert für jede Weltposition im Bereich den Ziel-Blockzustand.
 */
final class Placement {
	final Schematic sch;
	final BlockPos origin;
	final int rot;
	final boolean mirror;
	final int wx, wy, wz;          // Größe in der Welt
	final BlockState[] targets;    // Index wie Welt-Box, null = Luft
	final BlockPos min, max;

	Placement(Schematic sch, BlockPos origin, int rot, boolean mirror) {
		this.sch = sch;
		this.origin = origin;
		this.rot = ((rot % 4) + 4) % 4;
		this.mirror = mirror;
		boolean swap = this.rot % 2 == 1;
		this.wx = swap ? sch.sizeZ : sch.sizeX;
		this.wy = sch.sizeY;
		this.wz = swap ? sch.sizeX : sch.sizeZ;
		this.min = origin;
		this.max = origin.offset(wx - 1, wy - 1, wz - 1);
		this.targets = new BlockState[wx * wy * wz];
		Rotation r = switch (this.rot) {
			case 1 -> Rotation.CLOCKWISE_90;
			case 2 -> Rotation.CLOCKWISE_180;
			case 3 -> Rotation.COUNTERCLOCKWISE_90;
			default -> Rotation.NONE;
		};
		for (int y = 0; y < sch.sizeY; y++) {
			for (int z = 0; z < sch.sizeZ; z++) {
				for (int x = 0; x < sch.sizeX; x++) {
					BlockState s = sch.get(x, y, z);
					if (s == null) continue;
					if (mirror) s = s.mirror(Mirror.FRONT_BACK);
					if (r != Rotation.NONE) s = s.rotate(r);
					int[] p = local(x, z);
					targets[(y * wz + p[1]) * wx + p[0]] = s;
				}
			}
		}
	}

	/** Schematic-(x,z) -> Welt-Box-(x,z). */
	private int[] local(int x, int z) {
		int mx = mirror ? sch.sizeX - 1 - x : x;
		return switch (rot) {
			case 1 -> new int[]{sch.sizeZ - 1 - z, mx};       // 90° im Uhrzeigersinn
			case 2 -> new int[]{sch.sizeX - 1 - mx, sch.sizeZ - 1 - z};
			case 3 -> new int[]{z, sch.sizeX - 1 - mx};
			default -> new int[]{mx, z};
		};
	}

	boolean inside(BlockPos p) {
		return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY() && p.getY() <= max.getY()
			&& p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
	}

	/** Ziel an einer Weltposition (null = Luft oder außerhalb). */
	BlockState target(BlockPos p) {
		if (!inside(p)) return null;
		int x = p.getX() - min.getX(), y = p.getY() - min.getY(), z = p.getZ() - min.getZ();
		return targets[(y * wz + z) * wx + x];
	}
}
