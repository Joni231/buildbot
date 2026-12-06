package de.buildbot.meteor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/** Hilfen für Welt, Inventar und Blickrichtung. */
final class Util {
	private Util() {
	}

	/** Steine & Co. – je nach Schalter eingelagert oder liegen gelassen. */
	static final Set<String> JUNK = Set.of("cobblestone", "cobbled_deepslate", "deepslate", "stone", "tuff", "gravel",
		"dirt", "andesite", "diorite", "granite", "calcite", "smooth_basalt", "flint", "netherrack", "sand", "red_sand",
		"sandstone", "basalt", "blackstone", "dripstone_block", "pointed_dripstone", "moss_block", "clay_ball",
		"coarse_dirt", "rooted_dirt", "mud", "cobweb");
	/** Daraus baut er Boden und deckt Lava ab (keine fallenden Blöcke). */
	static final Set<String> PATCH = Set.of("cobbled_deepslate", "cobblestone", "deepslate", "stone", "tuff",
		"andesite", "diorite", "granite", "dirt", "netherrack", "blackstone", "calcite", "smooth_basalt");

	static Minecraft mc() {
		return Minecraft.getInstance();
	}

	static ClientLevel level() {
		return mc().level;
	}

	// ======================= Welt =======================
	static BlockState state(BlockPos p) {
		return level().getBlockState(p);
	}

	static String blockId(BlockState s) {
		return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
	}

	static String itemId(ItemStack s) {
		return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
	}

	static boolean isLava(BlockPos p) {
		return level().getFluidState(p).is(FluidTags.LAVA);
	}

	/** Lava im Block selbst oder direkt daneben (darüber, darunter, seitlich). */
	static boolean lavaNear(BlockPos p) {
		if (isLava(p)) return true;
		for (Direction d : Direction.values()) if (isLava(p.relative(d))) return true;
		return false;
	}

	/** Frei begehbar: keine Kollision, kein Netz, keine Lava. */
	static boolean isClear(BlockPos p) {
		BlockState s = state(p);
		if (s.is(Blocks.COBWEB) || isLava(p)) return false;
		return s.getCollisionShape(level(), p).isEmpty();
	}

	/** Darauf kann man stehen. */
	static boolean isSupport(BlockPos p) {
		BlockState s = state(p);
		if (s.isAir() || !level().getFluidState(p).isEmpty()) return false;
		return !s.getCollisionShape(level(), p).isEmpty();
	}

	static boolean unbreakable(BlockPos p) {
		return state(p).getDestroySpeed(level(), p) < 0;
	}

	static boolean isOre(BlockState s) {
		String id = blockId(s);
		return id.endsWith("_ore") || id.equals("ancient_debris");
	}

	/** Mindestens eine Seite liegt frei (Luft/Wasser) – nur solche Erze "sieht" der Bot. */
	static boolean exposed(BlockPos p) {
		for (Direction d : Direction.values()) {
			BlockPos n = p.relative(d);
			if (state(n).getCollisionShape(level(), n).isEmpty()) return true;
		}
		return false;
	}

	static boolean replaceable(BlockPos p, boolean allowFluid) {
		BlockState s = state(p);
		if (!(s.isAir() || s.canBeReplaced())) return false;
		return allowFluid || level().getFluidState(p).isEmpty();
	}

	static boolean hasLOS(Vec3 a, Vec3 b) {
		return level().clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc().player))
			.getType() == HitResult.Type.MISS;
	}

	record Hit(BlockPos pos, Direction side, Vec3 vec) {
	}

	/** Welche Seite eines Blocks man zum Abbauen anschaut (wie Wurst: sichtbare, nächste Seite). */
	static Hit breakHit(Vec3 eye, BlockPos pos) {
		BlockState s = state(pos);
		VoxelShape shape = s.getShape(level(), pos);
		AABB box = shape.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : shape.bounds();
		Vec3 half = new Vec3(box.maxX - box.minX, box.maxY - box.minY, box.maxZ - box.minZ).scale(0.5);
		Vec3 center = Vec3.atLowerCornerOf(pos).add(box.getCenter());
		double centerDist = eye.distanceToSqr(center);
		Direction best = null;
		Vec3 bestVec = null;
		double bestDist = Double.MAX_VALUE;
		boolean bestLos = false;
		for (Direction d : Direction.values()) {
			Vec3i v = d.getUnitVec3i();
			Vec3 hit = center.add(half.x * v.getX(), half.y * v.getY(), half.z * v.getZ());
			double dist = eye.distanceToSqr(hit);
			boolean los = dist < centerDist && hasLOS(eye, hit);
			if (best == null || (los && !bestLos) || (los == bestLos && dist < bestDist)) {
				best = d;
				bestVec = hit;
				bestDist = dist;
				bestLos = los;
			}
		}
		return new Hit(pos, best, bestVec);
	}

	/** Gegen welchen Nachbarblock man klickt, um an {@code target} einen Block zu setzen. */
	static Hit placeHit(BlockPos target, Vec3 eye, double range) {
		Hit best = null;
		double bestDist = Double.MAX_VALUE;
		for (Direction d : Direction.values()) {
			BlockPos n = target.relative(d);
			BlockState s = state(n);
			if (s.isAir() || s.canBeReplaced() || s.hasBlockEntity()) continue;
			VoxelShape shape = s.getShape(level(), n);
			if (shape.isEmpty()) continue;
			AABB box = shape.bounds();
			Vec3 center = Vec3.atLowerCornerOf(n).add(box.getCenter());
			Vec3i v = d.getOpposite().getUnitVec3i();
			Vec3 hit = center.add((box.maxX - box.minX) * 0.5 * v.getX(), (box.maxY - box.minY) * 0.5 * v.getY(),
				(box.maxZ - box.minZ) * 0.5 * v.getZ());
			double dist = eye.distanceTo(hit);
			if (dist > range || dist >= bestDist) continue;
			bestDist = dist;
			best = new Hit(n, d.getOpposite(), hit);
		}
		return best;
	}

	static double distEyeToBox(LocalPlayer p, AABB b) {
		Vec3 e = p.getEyePosition();
		return e.distanceTo(new Vec3(Mth.clamp(e.x, b.minX, b.maxX), Mth.clamp(e.y, b.minY, b.maxY), Mth.clamp(e.z, b.minZ, b.maxZ)));
	}

	static boolean lookHits(LocalPlayer p, Entity t, double reach) {
		Vec3 eye = p.getEyePosition();
		Vec3 end = eye.add(p.getViewVector(1.0f).scale(reach));
		AABB box = t.getBoundingBox();
		Vec3 hit;
		if (box.contains(eye)) {
			hit = eye;
		} else {
			Optional<Vec3> o = box.clip(eye, end);
			if (o.isEmpty()) return false;
			hit = o.get();
		}
		return level().clip(new ClipContext(eye, hit, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p))
			.getType() == HitResult.Type.MISS;
	}

	// ======================= Blickrichtung =======================
	static float[] rotationsTo(Vec3 from, Vec3 to) {
		double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
		double h = Math.sqrt(dx * dx + dz * dz);
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
		return new float[]{Mth.wrapDegrees(yaw), Mth.clamp(pitch, -90f, 90f)};
	}

	static float angle(float yaw1, float pitch1, float yaw2, float pitch2) {
		float dy = Mth.wrapDegrees(yaw1 - yaw2);
		float dp = pitch1 - pitch2;
		return (float) Math.sqrt(dy * dy + dp * dp);
	}

	/** Weich und leicht unregelmäßig drehen. */
	static void turn(LocalPlayer p, Random rnd, float yaw, float pitch, float maxSpeed) {
		float cy = p.getYRot(), cp = p.getXRot();
		float dy = Mth.wrapDegrees(yaw - cy);
		float dp = pitch - cp;
		float dist = (float) Math.sqrt(dy * dy + dp * dp);
		if (dist < 0.05f) return;
		float step = Math.min(dist * (0.5f + rnd.nextFloat() * 0.3f) + 1.5f, maxSpeed);
		if (step >= dist) step = dist;
		p.setYRot(cy + dy / dist * step);
		p.setXRot(Mth.clamp(cp + dp / dist * step, -90f, 90f));
	}

	// ======================= Inventar =======================
	// Index: 0-8 Hotbar, 9-35 Inventar, 40 Zweithand
	static Inventory inv() {
		return mc().player.getInventory();
	}

	static boolean isPickaxe(ItemStack s) { return !s.isEmpty() && s.is(ItemTags.PICKAXES); }
	static boolean isShovel(ItemStack s) { return !s.isEmpty() && s.is(ItemTags.SHOVELS); }
	static boolean isSword(ItemStack s) { return !s.isEmpty() && s.is(ItemTags.SWORDS); }
	static boolean isAxe(ItemStack s) { return !s.isEmpty() && s.is(ItemTags.AXES); }
	static boolean isTool(ItemStack s) { return isPickaxe(s) || isShovel(s) || isSword(s) || isAxe(s); }
	static boolean isGapple(ItemStack s) { return s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE); }
	static boolean isXp(ItemStack s) { return s.is(Items.EXPERIENCE_BOTTLE); }

	static boolean isShulker(ItemStack s) {
		return !s.isEmpty() && s.getItem() instanceof BlockItem bi && bi.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock;
	}

	/** Wie viele Items einer Sorte stecken in diesem Shulker? */
	static int shulkerCount(ItemStack shulker, net.minecraft.world.item.Item item) {
		var c = shulker.get(DataComponents.CONTAINER);
		if (c == null) return 0;
		int n = 0;
		for (var tpl : c.nonEmptyItems()) { // in 26.3: Vorlagen statt fertiger Stapel
			ItemStack st = tpl.create();
			if (st.is(item)) n += st.getCount();
		}
		return n;
	}

	/** Gerüst-/Hilfsblöcke (werden später wieder entfernt). */
	static boolean isFiller(ItemStack s) {
		if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) return false;
		Block b = bi.getBlock();
		if (b instanceof FallingBlock) return false;
		String id = itemId(s);
		return id.equals("dirt") || id.equals("cobblestone") || id.equals("cobbled_deepslate") || id.equals("netherrack")
			|| id.equals("stone") || id.equals("deepslate") || id.equals("andesite") || id.equals("diorite") || id.equals("granite");
	}

	static boolean isJunk(ItemStack s) {
		return !s.isEmpty() && JUNK.contains(itemId(s));
	}

	static boolean isPatch(ItemStack s) {
		if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) return false;
		Block b = bi.getBlock();
		return !(b instanceof FallingBlock) && PATCH.contains(itemId(s));
	}

	static boolean isGoodFood(ItemStack s) {
		if (s.isEmpty() || !s.has(DataComponents.FOOD) || isGapple(s)) return false;
		return !(s.is(Items.ROTTEN_FLESH) || s.is(Items.SPIDER_EYE) || s.is(Items.POISONOUS_POTATO)
			|| s.is(Items.PUFFERFISH) || s.is(Items.CHORUS_FRUIT) || s.is(Items.SUSPICIOUS_STEW));
	}

	static int nutrition(ItemStack s) {
		var f = s.get(DataComponents.FOOD);
		return f == null ? 0 : f.nutrition();
	}

	static float saturation(ItemStack s) {
		var f = s.get(DataComponents.FOOD);
		return f == null ? 0 : f.saturation();
	}

	/** Bleibt immer im Inventar (wird nie eingelagert oder weggeworfen). */
	static boolean isEquipment(ItemStack s) {
		if (s.isEmpty()) return false;
		return isTool(s) || s.is(Items.SHIELD) || isGapple(s) || s.has(DataComponents.FOOD)
			|| s.is(Items.POTION) || s.is(Items.SPLASH_POTION) || s.is(Items.TOTEM_OF_UNDYING) || s.is(Items.ENDER_PEARL)
			|| s.is(Items.BUCKET) || s.is(Items.WATER_BUCKET) || s.is(Items.LAVA_BUCKET) || s.is(Items.TORCH)
			|| s.has(DataComponents.EQUIPPABLE) || isShulker(s);
	}

	static int remaining(ItemStack s) {
		return s.getMaxDamage() - s.getDamageValue();
	}

	/** Werkzeug darf benutzt werden: unzerstörbar oder noch genug Haltbarkeit. */
	static boolean durable(ItemStack s, int min) {
		return !s.isDamageableItem() || remaining(s) > min;
	}

	static int find(Predicate<ItemStack> pred) {
		Inventory in = inv();
		for (int i = 0; i < 36; i++) if (pred.test(in.getItem(i))) return i;
		return -1;
	}

	static int count(Predicate<ItemStack> pred) {
		Inventory in = inv();
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (pred.test(s)) n += s.getCount();
		}
		ItemStack off = in.getItem(40);
		if (pred.test(off)) n += off.getCount();
		return n;
	}

	static int freeSlots() {
		Inventory in = inv();
		int n = 0;
		for (int i = 0; i < 36; i++) if (in.getItem(i).isEmpty()) n++;
		return n;
	}

	static int menuSlot(int i) {
		if (i < 9) return 36 + i;
		if (i == 40) return 45;
		return i;
	}

	static boolean usable() {
		LocalPlayer p = mc().player;
		return p != null && mc().gameMode != null && p.containerMenu == p.inventoryMenu && p.containerMenu.getCarried().isEmpty();
	}

	static void click(int menuSlot, int button, ContainerInput type) {
		Minecraft m = mc();
		m.gameMode.handleContainerInput(m.player.inventoryMenu.containerId, menuSlot, button, type, m.player);
	}

	static void select(int slot) {
		if (slot >= 0 && slot < 9 && inv().getSelectedSlot() != slot) inv().setSelectedSlot(slot);
	}

	/** Holt ein passendes Item in die Hotbar und gibt den Platz zurück (-1 = nicht vorhanden). */
	static int ensureHotbar(Predicate<ItemStack> pred) {
		Inventory in = inv();
		for (int i = 0; i < 9; i++) if (pred.test(in.getItem(i))) return i;
		int m = -1;
		for (int i = 9; i < 36; i++) {
			if (pred.test(in.getItem(i))) {
				m = i;
				break;
			}
		}
		if (m < 0 || !usable()) return -1;
		int target = 8;
		for (int i = 0; i < 9; i++) {
			if (in.getItem(i).isEmpty()) {
				target = i;
				break;
			}
		}
		click(m, target, ContainerInput.SWAP);
		return target;
	}
}
