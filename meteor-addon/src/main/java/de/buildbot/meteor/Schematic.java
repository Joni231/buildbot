package de.buildbot.meteor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Liest eine .litematic-Datei (gzip-NBT). Alle Regionen werden zu einem Block-Gitter zusammengefasst.
 * Format (wie Litematica): Regions -> {Position, Size, BlockStatePalette, BlockStates (gepackte longs)}.
 * Index = y * sizeX * sizeZ + z * sizeX + x, Bits pro Eintrag = max(2, ceil(log2(Palettengröße))).
 */
final class Schematic {
	final String name;
	final int sizeX, sizeY, sizeZ;
	final BlockState[] states; // null = Luft

	private Schematic(String name, int sx, int sy, int sz) {
		this.name = name;
		this.sizeX = sx;
		this.sizeY = sy;
		this.sizeZ = sz;
		this.states = new BlockState[sx * sy * sz];
	}

	BlockState get(int x, int y, int z) {
		return states[(y * sizeZ + z) * sizeX + x];
	}

	private void set(int x, int y, int z, BlockState s) {
		states[(y * sizeZ + z) * sizeX + x] = s;
	}

	int blockCount() {
		int n = 0;
		for (BlockState s : states) if (s != null) n++;
		return n;
	}

	private record Region(BlockPos min, BlockPos size, List<BlockState> palette, long[] data) {
	}

	static Schematic load(Path file) throws Exception {
		CompoundTag root;
		try (InputStream in = Files.newInputStream(file)) {
			root = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
		}
		CompoundTag regions = compound(root, "Regions");
		if (regions == null) throw new IllegalArgumentException("Keine Regionen in der Datei – ist das wirklich eine .litematic?");

		List<Region> list = new ArrayList<>();
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		for (String key : regions.keySet()) {
			CompoundTag r = compound(regions, key);
			if (r == null) continue;
			BlockPos pos = readPos(compound(r, "Position"));
			BlockPos size = readPos(compound(r, "Size"));
			Tag bs = r.get("BlockStates");
			Tag pal = r.get("BlockStatePalette");
			if (pos == null || size == null || !(bs instanceof LongArrayTag lat) || pal == null) continue;
			// Negative Größen: Region geht von Position aus in die negative Richtung
			int ex = pos.getX() + (size.getX() >= 0 ? size.getX() - 1 : size.getX() + 1);
			int ey = pos.getY() + (size.getY() >= 0 ? size.getY() - 1 : size.getY() + 1);
			int ez = pos.getZ() + (size.getZ() >= 0 ? size.getZ() - 1 : size.getZ() + 1);
			BlockPos rMin = new BlockPos(Math.min(pos.getX(), ex), Math.min(pos.getY(), ey), Math.min(pos.getZ(), ez));
			BlockPos rSize = new BlockPos(Math.abs(size.getX()), Math.abs(size.getY()), Math.abs(size.getZ()));
			List<BlockState> palette = new ArrayList<>();
			ListTag pl = pal.asList().orElse(new ListTag());
			for (int i = 0; i < pl.size(); i++) {
				palette.add(readState(pl.get(i).asCompound().orElse(new CompoundTag())));
			}
			list.add(new Region(rMin, rSize, palette, lat.getAsLongArray()));
			minX = Math.min(minX, rMin.getX());
			minY = Math.min(minY, rMin.getY());
			minZ = Math.min(minZ, rMin.getZ());
			maxX = Math.max(maxX, rMin.getX() + rSize.getX() - 1);
			maxY = Math.max(maxY, rMin.getY() + rSize.getY() - 1);
			maxZ = Math.max(maxZ, rMin.getZ() + rSize.getZ() - 1);
		}
		if (list.isEmpty()) throw new IllegalArgumentException("Keine Blöcke in der Datei gefunden.");
		int sx = maxX - minX + 1, sy = maxY - minY + 1, sz = maxZ - minZ + 1;
		if ((long) sx * sy * sz > 8_000_000L) throw new IllegalArgumentException("Schematic ist zu groß (" + sx + "x" + sy + "x" + sz + ").");
		String name = file.getFileName().toString().replaceAll("(?i)\\.litematic$", "");
		Schematic s = new Schematic(name, sx, sy, sz);

		for (Region r : list) {
			int rx = r.size.getX(), ry = r.size.getY(), rz = r.size.getZ();
			int bits = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(1, r.palette.size() - 1)));
			long mask = (1L << bits) - 1L;
			long[] arr = r.data;
			long volume = (long) rx * ry * rz;
			for (long i = 0; i < volume; i++) {
				long start = i * bits;
				int si = (int) (start >> 6);
				int ei = (int) (((i + 1) * bits - 1) >> 6);
				int off = (int) (start & 63);
				if (ei >= arr.length) break;
				int id;
				if (si == ei) id = (int) (arr[si] >>> off & mask);
				else id = (int) ((arr[si] >>> off | arr[ei] << (64 - off)) & mask);
				if (id <= 0 || id >= r.palette.size()) continue;
				BlockState st = r.palette.get(id);
				if (st == null || st.isAir()) continue;
				int x = (int) (i % rx);
				int z = (int) ((i / rx) % rz);
				int y = (int) (i / ((long) rx * rz));
				s.set(r.min.getX() - minX + x, r.min.getY() - minY + y, r.min.getZ() - minZ + z, st);
			}
		}
		return s;
	}

	// ---------------- NBT-Hilfen ----------------
	private static CompoundTag compound(CompoundTag t, String key) {
		if (t == null) return null;
		Tag v = t.get(key);
		return v == null ? null : v.asCompound().orElse(null);
	}

	private static Integer intOf(Tag t) {
		if (t instanceof IntTag i) return i.value();
		if (t instanceof ShortTag s) return (int) s.value();
		if (t instanceof ByteTag b) return (int) b.value();
		return null;
	}

	private static BlockPos readPos(CompoundTag t) {
		if (t == null) return null;
		Integer x = intOf(t.get("x")), y = intOf(t.get("y")), z = intOf(t.get("z"));
		if (x == null || y == null || z == null) return null;
		return new BlockPos(x, y, z);
	}

	private static String str(Tag t) {
		return t instanceof StringTag s ? s.value() : null;
	}

	/** Blockzustand aus {Name, Properties}. Unbekannte Blöcke werden zu Luft. */
	private static BlockState readState(CompoundTag t) {
		String name = str(t.get("Name"));
		if (name == null) return Blocks.AIR.defaultBlockState();
		Identifier id = Identifier.tryParse(name);
		if (id == null) return Blocks.AIR.defaultBlockState();
		Block block = BuiltInRegistries.BLOCK.getValue(id);
		BlockState state = block.defaultBlockState();
		CompoundTag props = compound(t, "Properties");
		if (props != null) {
			for (String key : props.keySet()) {
				String val = str(props.get(key));
				if (val == null) continue;
				Property<?> p = block.getStateDefinition().getProperty(key);
				if (p != null) state = with(state, p, val);
			}
		}
		return state;
	}

	private static <T extends Comparable<T>> BlockState with(BlockState s, Property<T> p, String v) {
		Optional<T> val = p.getValue(v);
		return val.isPresent() ? s.setValue(p, val.get()) : s;
	}
}
