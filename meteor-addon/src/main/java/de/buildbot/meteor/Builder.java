package de.buildbot.meteor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Bau-Bot. Ablauf: Kisten in der Nähe prüfen -> Bauplatz von oben nach unten freiräumen (alles, was nicht zur
 * Schematic passt) -> Layer für Layer von unten nach oben bauen -> Hilfsblöcke entfernen -> nachprüfen.
 */
public final class Builder {
	public static final Builder INSTANCE = new Builder();

	static final int MIN_DURA = 30;
	static final int KEEP_FILLER = 32;
	private static final Set<String> PEACEFUL = Set.of("enderman", "zombified_piglin", "piglin");
	private static final Set<String> CONTAINERS = Set.of("chest", "trapped_chest", "barrel");
	/** Diese Eigenschaften bestimmen die Ausrichtung (wie bei Litematica). Alles andere ergibt sich von selbst. */
	private static final Property<?>[] ORIENTATION = {
		BlockStateProperties.FACING, BlockStateProperties.HALF, BlockStateProperties.FACING_HOPPER,
		BlockStateProperties.DOOR_HINGE, BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.AXIS,
		BlockStateProperties.SLAB_TYPE, BlockStateProperties.VERTICAL_DIRECTION, BlockStateProperties.ROTATION_16,
		BlockStateProperties.HANGING, BlockStateProperties.ATTACH_FACE, BlockStateProperties.BELL_ATTACHMENT
	};

	enum Phase { SCAN, CLEAR, BUILD, CLEANUP }

	enum Need { NONE, BREAK, PLACE }

	final Random rnd = new Random();
	final Ctl ctl = new Ctl();
	boolean active;
	Phase phase = Phase.SCAN;
	String status = "";
	int tick, layer, passes;

	// Schematic & Platzierung
	Schematic schematic;
	Placement pl;

	// Fortschritt
	final Set<BlockPos> temp = new HashSet<>();          // Hilfsblöcke (später entfernen)
	final Map<BlockPos, Integer> tries = new HashMap<>();
	final Set<BlockPos> failed = new HashSet<>();
	final Set<BlockPos> approx = new HashSet<>();        // Ausrichtung nicht exakt möglich -> Block reicht
	final Set<BlockPos> unreachable = new HashSet<>();
	final Set<Item> missing = new HashSet<>();
	final Map<Item, Integer> remainingNeed = new HashMap<>();
	int needAge = -1000;
	int placedCount, brokenCount;

	// Kisten
	final Map<BlockPos, Map<Item, Integer>> chestIndex = new LinkedHashMap<>();
	final Deque<BlockPos> toScan = new ArrayDeque<>();
	final Set<BlockPos> fullChests = new HashSet<>();

	// Laufen
	final Deque<BlockPos> path = new ArrayDeque<>();
	BlockPos navGoal;
	int navTicks, stuckTicks;
	Vec3 lastPos;
	BlockPos pillarFor;

	// Aktionen
	BlockPos miningPos;
	int miningTicks;
	PlaceJob placeJob;
	Sub sub;
	List<BlockPos> work = new ArrayList<>();
	List<BlockPos> unsupported = new ArrayList<>();
	int workAge = -1000;

	// Essen
	Predicate<ItemStack> eating;
	int eatTicks, eatStartCount = -1, nextEatCheck;

	private Builder() {
	}

	public boolean isActive() {
		return active;
	}

	// =====================================================================
	// Schematic laden / platzieren
	// =====================================================================

	/** Lädt die Schematic aus der Config neu (für Vorschau und Start). */
	boolean ensurePlacement() {
		BuildConfig c = BuildConfig.C;
		if (!c.platziert || c.datei.isEmpty()) {
			pl = null;
			return false;
		}
		try {
			if (schematic == null || !schematic.name.equals(c.datei.replaceAll("(?i)\\.litematic$", ""))) {
				schematic = Schematic.load(BuildConfig.schematicDir().resolve(c.datei));
			}
			BlockPos o = new BlockPos(c.x, c.y, c.z);
			if (pl == null || pl.sch != schematic || !pl.origin.equals(o) || pl.rot != c.drehung || pl.mirror != c.gespiegelt) {
				pl = new Placement(schematic, o, c.drehung, c.gespiegelt);
			}
			return true;
		} catch (Exception ex) {
			msg("Konnte " + c.datei + " nicht laden: " + ex.getMessage());
			c.platziert = false;
			BuildConfig.save();
			pl = null;
			return false;
		}
	}

	void loadTemp() {
		temp.clear();
		List<Integer> l = BuildConfig.C.hilfsbloecke;
		for (int i = 0; i + 2 < l.size(); i += 3) temp.add(new BlockPos(l.get(i), l.get(i + 1), l.get(i + 2)));
	}

	void saveTemp() {
		List<Integer> l = new ArrayList<>();
		for (BlockPos b : temp) {
			l.add(b.getX());
			l.add(b.getY());
			l.add(b.getZ());
		}
		BuildConfig.C.hilfsbloecke = l;
		BuildConfig.save();
	}

	// =====================================================================
	// Start / Stopp
	// =====================================================================

	public void start() {
		LocalPlayer p = Util.mc().player;
		if (p == null) return;
		if (!ensurePlacement()) {
			msg("Erst eine Schematic auswählen und platzieren.");
			return;
		}
		loadTemp();
		tries.clear();
		failed.clear();
		approx.clear();
		unreachable.clear();
		missing.clear();
		chestIndex.clear();
		fullChests.clear();
		toScan.clear();
		path.clear();
		miningPos = null;
		placeJob = null;
		sub = null;
		eating = null;
		eatStartCount = -1;
		passes = 0;
		placedCount = brokenCount = 0;
		workAge = needAge = -1000;
		// Kisten im Umkreis merken
		BlockPos a = pl.min.offset(-12, -4, -12), b = pl.max.offset(12, 4, 12);
		BlockPos pp = p.blockPosition();
		a = new BlockPos(Math.min(a.getX(), pp.getX() - 8), Math.min(a.getY(), pp.getY() - 3), Math.min(a.getZ(), pp.getZ() - 8));
		b = new BlockPos(Math.max(b.getX(), pp.getX() + 8), Math.max(b.getY(), pp.getY() + 3), Math.max(b.getZ(), pp.getZ() + 8));
		Set<BlockPos> seen = new HashSet<>();
		for (BlockPos q : BlockPos.betweenClosed(a, b)) {
			BlockState s = Util.state(q);
			if (!CONTAINERS.contains(Util.blockId(s)) || seen.contains(q)) continue;
			BlockPos im = q.immutable();
			seen.add(im);
			BlockPos other = otherHalf(im, s);
			if (other != null) seen.add(other);
			toScan.add(im);
		}
		phase = Phase.SCAN;
		layer = pl.max.getY();
		active = true;
		msg("Start: " + schematic.name + " (" + pl.wx + "x" + pl.wy + "x" + pl.wz + "). Erst prüfe ich " + toScan.size()
			+ " Kiste(n), dann räume ich frei und baue Layer für Layer. B = Stopp.");
	}

	public void stop(String reason) {
		Minecraft mc = Util.mc();
		LocalPlayer p = mc.player;
		boolean was = active;
		active = false;
		ctl.releaseAll(mc);
		if (p != null && mc.gameMode != null) {
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
			if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		}
		saveTemp();
		if (was) msg(reason);
	}

	// =====================================================================
	// Tick
	// =====================================================================

	public void tick(Minecraft mc) {
		if (!active) return;
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null || mc.gameMode == null) {
			active = false;
			return;
		}
		tick++;
		if (p.isDeadOrDying()) {
			stop("Du bist gestorben – Bau-Bot aus.");
			return;
		}
		boolean ourMenu = sub != null && sub.usesMenu() && p.containerMenu != p.inventoryMenu;
		if (mc.gui.screen() != null && !ourMenu) {
			ctl.releaseAll(mc);
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			status = "Pause (Menü offen)";
			return;
		}
		ctl.clear();
		try {
			work(mc, p);
		} catch (RuntimeException ex) {
			sub = null;
			placeJob = null;
		}
		if (active) ctl.apply(mc);
	}

	private void work(Minecraft mc, LocalPlayer p) {
		if (sub != null) {
			if (!(sub.usesMenu() && p.containerMenu != p.inventoryMenu) && fight(mc, p)) return;
			status = sub.name;
			if (sub.step(mc, p)) sub = null;
			return;
		}
		if (fight(mc, p)) return;
		if (eating != null || needEat(p)) {
			eatStep(mc, p);
			return;
		}
		if (phase == Phase.SCAN) {
			if (toScan.isEmpty()) {
				phase = Phase.CLEAR;
				layer = pl.max.getY();
				msg(chestIndex.size() + " Kiste(n) geprüft. Jetzt wird freigeräumt.");
				return;
			}
			sub = new ChestSub("Kiste prüfen", toScan.poll(), ChestMode.SCAN, null);
			return;
		}
		if (placeJob != null) {
			placeStep(mc, p);
			return;
		}
		if (miningPos != null) {
			breakStep(mc, p);
			return;
		}
		if (inventoryFull(p)) return;
		if (phase == Phase.CLEANUP) {
			cleanup(mc, p);
			return;
		}
		layerWork(mc, p);
	}

	// =====================================================================
	// Was muss wo passieren?
	// =====================================================================

	static boolean isSecondary(BlockState t) {
		if (t.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && t.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return true;
		if (t.hasProperty(BlockStateProperties.BED_PART) && t.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD) return true;
		Block b = t.getBlock();
		return b instanceof PistonHeadBlock || b instanceof MovingPistonBlock;
	}

	static Item itemFor(BlockState t) {
		if (t.getBlock() instanceof LiquidBlock) return null;
		Item i = t.getBlock().asItem();
		return i == Items.AIR ? null : i;
	}

	static boolean sameOrientation(BlockState a, BlockState b) {
		if (a == null || b == null || a.getBlock() != b.getBlock()) return false;
		for (Property<?> prop : ORIENTATION) {
			boolean ha = a.hasProperty(prop), hb = b.hasProperty(prop);
			if (ha != hb) return false;
			if (ha && !a.getValue(prop).equals(b.getValue(prop))) return false;
		}
		return true;
	}

	boolean matches(BlockPos p, BlockState w, BlockState t) {
		if (w.getBlock() != t.getBlock()) return false;
		if (isSecondary(t) || approx.contains(p)) return true;
		return sameOrientation(w, t);
	}

	static boolean isProtected(BlockState w) {
		return w.hasBlockEntity() && (CONTAINERS.contains(Util.blockId(w)) || w.getBlock() instanceof ShulkerBoxBlock);
	}

	Need need(BlockPos p) {
		BlockState w = Util.state(p);
		BlockState t = pl.target(p);
		if (t == null) {
			if (temp.contains(p) && phase != Phase.CLEANUP) return Need.NONE;
			if (w.isAir() || w.getBlock() instanceof LiquidBlock || isProtected(w) || Util.unbreakable(p)) return Need.NONE;
			return Need.BREAK;
		}
		if (matches(p, w, t)) return Need.NONE;
		boolean replaceable = w.isAir() || w.canBeReplaced() || w.getBlock() instanceof LiquidBlock;
		if (isSecondary(t)) {
			return (!replaceable && w.getBlock() != t.getBlock() && !isProtected(w) && !Util.unbreakable(p)) ? Need.BREAK : Need.NONE;
		}
		if (replaceable && !(w.getBlock() == t.getBlock())) return Need.PLACE;
		// Einzelne Stufe da, doppelte gewünscht -> nochmal setzen
		if (w.getBlock() == t.getBlock() && t.hasProperty(BlockStateProperties.SLAB_TYPE)
			&& t.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE && w.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE) {
			return Need.PLACE;
		}
		if (isProtected(w) || Util.unbreakable(p)) return Need.NONE;
		return Need.BREAK;
	}

	/** Restbedarf an Material für den ganzen Bau. */
	void refreshNeeds() {
		if (tick - needAge < 100) return;
		needAge = tick;
		remainingNeed.clear();
		for (BlockPos q : BlockPos.betweenClosed(pl.min, pl.max)) {
			BlockState t = pl.target(q);
			if (t == null || isSecondary(t) || failed.contains(q)) continue;
			if (need(q) != Need.PLACE) continue;
			Item it = itemFor(t);
			if (it == null) continue;
			int n = (t.hasProperty(BlockStateProperties.SLAB_TYPE) && t.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE
				&& Util.state(q).getBlock() != t.getBlock()) ? 2 : 1;
			remainingNeed.merge(it, n, Integer::sum);
		}
	}

	int available(Item it) {
		int n = Util.count(s -> s.is(it));
		Inventory in = Util.inv();
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (Util.isShulker(s)) n += Util.shulkerCount(s, it);
		}
		for (Map<Item, Integer> m : chestIndex.values()) n += m.getOrDefault(it, 0);
		return n;
	}

	// =====================================================================
	// Layer abarbeiten
	// =====================================================================

	private void layerWork(Minecraft mc, LocalPlayer p) {
		boolean clear = phase == Phase.CLEAR;
		if (tick - workAge > 10 || work.isEmpty()) {
			workAge = tick;
			work.clear();
			unsupported.clear();
			refreshNeeds();
			for (int x = pl.min.getX(); x <= pl.max.getX(); x++) {
				for (int z = pl.min.getZ(); z <= pl.max.getZ(); z++) {
					BlockPos q = new BlockPos(x, layer, z);
					if (failed.contains(q) || unreachable.contains(q)) continue;
					Need n = need(q);
					if (n == Need.NONE) continue;
					if (clear && n != Need.BREAK) continue;
					if (n == Need.PLACE) {
						Item it = itemFor(pl.target(q));
						if (it == null || missing.contains(it)) continue;
						if (findClick(q) == null) {
							unsupported.add(q);
							continue;
						}
					}
					work.add(q);
				}
			}
		}
		if (work.isEmpty() && unsupported.isEmpty()) {
			nextLayer();
			return;
		}
		status = (clear ? "Freiräumen" : "Bauen") + " – Layer " + (layer - pl.min.getY() + 1) + "/" + pl.wy
			+ " (" + (work.size() + unsupported.size()) + " offen)";
		if (work.isEmpty()) { // nur noch Blöcke ohne Halt -> Hilfsblock darunter
			supportFor(mc, p, unsupported.get(0));
			return;
		}

		// Erreichbares Ziel suchen (nächstes zuerst)
		Vec3 eye = p.getEyePosition();
		work.sort(Comparator.comparingDouble(q -> Vec3.atCenterOf(q).distanceToSqr(eye)));
		double reach = p.blockInteractionRange() - 0.4;
		for (BlockPos q : work) {
			if (Util.distEyeToBox(p, new AABB(q)) > reach) break;
			Need n = need(q);
			if (n == Need.BREAK) {
				if (q.equals(p.blockPosition().below()) && !Util.isSupport(q.below())) continue; // nicht ins Leere fallen
				miningPos = q;
				miningTicks = 0;
				path.clear();
				return;
			}
			if (n == Need.PLACE) {
				if (p.getBoundingBox().intersects(new AABB(q))) continue;
				if (startPlace(mc, p, q)) {
					path.clear();
					return;
				}
			}
		}
		navigate(mc, p);
	}

	private void nextLayer() {
		work.clear();
		workAge = -1000;
		path.clear();
		if (phase == Phase.CLEAR) {
			if (--layer < pl.min.getY()) {
				phase = Phase.BUILD;
				layer = pl.min.getY();
				msg("Freigeräumt – jetzt wird gebaut.");
			}
		} else if (phase == Phase.BUILD) {
			if (++layer > pl.max.getY()) {
				phase = Phase.CLEANUP;
				msg("Alle Layer gebaut – jetzt räume ich die Hilfsblöcke weg.");
			}
		}
	}

	/** Hinlaufen: Standplatz, von dem aus möglichst viele offene Blöcke erreichbar sind. */
	private void navigate(Minecraft mc, LocalPlayer p) {
		if (!path.isEmpty() && navTicks++ < 400) {
			if (walkTo(mc, p, path.peek())) path.poll();
			return;
		}
		path.clear();
		navTicks = 0;
		BlockPos start = standPos(p);
		BlockPos bmin = pl.min.offset(-6, -4, -6), bmax = pl.max.offset(6, 3, 6);
		bmin = new BlockPos(Math.min(bmin.getX(), start.getX() - 2), Math.min(bmin.getY(), start.getY() - 4), Math.min(bmin.getZ(), start.getZ() - 2));
		bmax = new BlockPos(Math.max(bmax.getX(), start.getX() + 2), Math.max(bmax.getY(), start.getY() + 3), Math.max(bmax.getZ(), start.getZ() + 2));
		Map<BlockPos, BlockPos> reachable = PathFinder.explore(start, bmin, bmax, 6000);
		List<BlockPos> sample = new ArrayList<>(work.subList(0, Math.min(60, work.size())));
		double reach = p.blockInteractionRange() - 0.5;
		BlockPos best = PathFinder.best(reachable, c -> {
			if (c.equals(start)) return Double.NEGATIVE_INFINITY; // von hier aus geht gerade nichts
			Vec3 e = new Vec3(c.getX() + 0.5, c.getY() + 1.62, c.getZ() + 0.5);
			int cnt = 0;
			for (BlockPos q : sample) {
				if (q.equals(c) || q.equals(c.above())) continue;
				if (e.distanceTo(Vec3.atCenterOf(q)) <= reach) cnt++;
			}
			if (cnt == 0) return Double.NEGATIVE_INFINITY;
			double pen = 0;
			BlockState t1 = pl.target(c), t2 = pl.target(c.above());
			if (t1 != null || t2 != null) pen += 8; // nicht dort stehen, wo noch gebaut wird
			return cnt * 10 - pen - c.distManhattan(start) * 0.3;
		});
		if (best != null) {
			path.addAll(PathFinder.path(reachable, best));
			status = "Laufe zum nächsten Bauplatz";
			return;
		}
		// Kein Standplatz in Reichweite -> hochbauen (Gerüst)
		BlockPos goal = sample.get(0);
		BlockPos pillarBase = PathFinder.best(reachable, c -> {
			if (pl.target(c) != null) return Double.NEGATIVE_INFINITY;
			double h = Math.abs(c.getX() + 0.5 - (goal.getX() + 0.5)) + Math.abs(c.getZ() + 0.5 - (goal.getZ() + 0.5));
			if (h < 1.0) return Double.NEGATIVE_INFINITY;
			return -h * 3 - c.distManhattan(start) * 0.2;
		});
		if (pillarBase == null || goal.getY() <= start.getY() + 1 || Util.count(Util::isFiller) == 0) {
			unreachable.add(goal);
			work.remove(goal);
			return;
		}
		if (!pillarBase.equals(start)) {
			path.addAll(PathFinder.path(reachable, pillarBase));
			return;
		}
		int h = Math.max(1, goal.getY() - start.getY() - 1);
		sub = new PillarSub(Math.min(h, 40), goal);
	}

	private BlockPos standPos(LocalPlayer p) {
		BlockPos b = BlockPos.containing(p.getX(), p.getY() + 0.2, p.getZ());
		return Util.isSupport(b.below()) ? b : (Util.isSupport(b.below(2)) ? b.below() : b);
	}

	/** Block ohne Halt: Hilfsblock darunter setzen (wird später entfernt). */
	private void supportFor(Minecraft mc, LocalPlayer p, BlockPos q) {
		for (int dy = 1; dy <= 4; dy++) {
			BlockPos s = q.below(dy);
			BlockState w = Util.state(s);
			if (!(w.isAir() || w.canBeReplaced()) || pl.target(s) != null) break;
			if (findClick(s) == null) continue;
			if (Util.distEyeToBox(p, new AABB(s)) > p.blockInteractionRange() - 0.4) {
				work.clear();
				work.add(s); // erst hinlaufen
				workAge = tick;
				navigate(mc, p);
				return;
			}
			sub = new TempPlaceSub(s);
			return;
		}
		failed.add(q);
		unsupported.remove(q);
	}

	// =====================================================================
	// Abbauen
	// =====================================================================

	private void breakStep(Minecraft mc, LocalPlayer p) {
		BlockPos q = miningPos;
		BlockState w = Util.state(q);
		boolean wantBreak = phase == Phase.CLEANUP ? temp.contains(q) : need(q) == Need.BREAK;
		if (w.isAir() || w.getBlock() instanceof LiquidBlock || !wantBreak) {
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			if (w.isAir()) brokenCount++;
			if (phase == Phase.CLEANUP && w.isAir()) {
				temp.remove(q);
				saveTemp();
			}
			miningPos = null;
			workAge = -1000;
			return;
		}
		if (Util.distEyeToBox(p, new AABB(q)) > p.blockInteractionRange()) {
			miningPos = null;
			return;
		}
		if (++miningTicks > 900) {
			failed.add(q);
			miningPos = null;
			return;
		}
		status = "Abbauen: " + w.getBlock().getName().getString();
		mineTick(mc, p, q);
	}

	void mineTick(Minecraft mc, LocalPlayer p, BlockPos pos) {
		selectTool(Util.state(pos));
		Util.Hit h = Util.breakHit(p.getEyePosition(), pos);
		float[] r = Util.rotationsTo(p.getEyePosition(), h.vec());
		Util.turn(p, rnd, r[0], r[1], 40f);
		if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 10f) return;
		if (!mc.gameMode.isDestroying()) mc.gameMode.startDestroyBlock(pos, h.side());
		mc.gameMode.continueDestroyBlock(pos, h.side());
		p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
	}

	/** Schnellstes Werkzeug mit genug Haltbarkeit, sonst mit der Hand (nie ein Werkzeug kaputt machen). */
	void selectTool(BlockState s) {
		Inventory in = Util.inv();
		int best = -1, bestRem = -1;
		float bestSpeed = 1.0f;
		for (int i = 0; i < 36; i++) {
			ItemStack st = in.getItem(i);
			if (!Util.isTool(st) || !Util.durable(st, MIN_DURA)) continue;
			float sp = st.getDestroySpeed(s);
			int rem = st.isDamageableItem() ? Util.remaining(st) : Integer.MAX_VALUE;
			if (sp > bestSpeed || (sp == bestSpeed && best >= 0 && rem > bestRem)) {
				bestSpeed = sp;
				best = i;
				bestRem = rem;
			}
		}
		int slot;
		if (best >= 0) {
			final ItemStack chosen = in.getItem(best);
			slot = best < 9 ? best : Util.ensureHotbar(st -> st == chosen);
		} else { // Hand: Platz ohne Werkzeug wählen
			slot = -1;
			for (int i = 0; i < 9; i++) {
				if (!Util.isTool(in.getItem(i))) {
					slot = i;
					break;
				}
			}
		}
		if (slot >= 0) Util.select(slot);
	}

	// =====================================================================
	// Setzen (mit richtiger Ausrichtung)
	// =====================================================================

	static final class PlaceJob {
		BlockPos target, clicked;
		Direction face;
		Vec3 hit;
		float yaw, pitch;
		boolean sneak, exact;
		Item item;
		int settled, ticks, after = -1;
	}

	static boolean interactive(BlockState s) {
		Block b = s.getBlock();
		return s.hasBlockEntity() || b instanceof DoorBlock || b instanceof TrapDoorBlock || b instanceof FenceGateBlock
			|| b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof BedBlock || b instanceof CraftingTableBlock;
	}

	/** Gibt es einen Nachbarblock, gegen den man klicken kann? */
	Direction findClick(BlockPos t) {
		Direction fallback = null;
		for (Direction d : Direction.values()) {
			BlockPos n = t.relative(d);
			BlockState s = Util.state(n);
			if (s.isAir() || s.canBeReplaced() || s.getBlock() instanceof LiquidBlock) continue;
			if (s.getShape(Util.level(), n).isEmpty()) continue;
			if (!interactive(s)) return d;
			if (fallback == null) fallback = d;
		}
		BlockState w = Util.state(t);
		BlockState tg = pl == null ? null : pl.target(t);
		if (tg != null && w.getBlock() == tg.getBlock() && tg.hasProperty(BlockStateProperties.SLAB_TYPE)) return Direction.UP;
		return fallback;
	}

	private boolean startPlace(Minecraft mc, LocalPlayer p, BlockPos t) {
		BlockState target = pl.target(t);
		Item item = itemFor(target);
		if (item == null) {
			failed.add(t);
			return false;
		}
		if (Util.count(s -> s.is(item)) == 0) {
			fetch(item);
			return true;
		}
		PlaceJob j = plan(p, t, target, item);
		if (j == null) {
			failed.add(t);
			return false;
		}
		placeJob = j;
		return true;
	}

	/** Sucht Klick-Seite, Trefferpunkt und Blickrichtung, sodass genau der gewünschte Zustand entsteht. */
	PlaceJob plan(LocalPlayer p, BlockPos t, BlockState target, Item item) {
		Block placeBlock = item instanceof BlockItem bi ? bi.getBlock() : target.getBlock();
		Vec3 eye = p.getEyePosition();
		BlockState w = Util.state(t);

		// Doppelte Stufe: auf die vorhandene Stufe klicken
		if (w.getBlock() == target.getBlock() && target.hasProperty(BlockStateProperties.SLAB_TYPE)) {
			boolean bottom = w.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM;
			Vec3 hit = new Vec3(t.getX() + 0.5, t.getY() + 0.5, t.getZ() + 0.5);
			float[] r = Util.rotationsTo(eye, hit);
			return job(t, t, bottom ? Direction.UP : Direction.DOWN, hit, r[0], r[1], false, true, item);
		}

		float oy = p.getYRot(), ox = p.getXRot();
		PlaceJob approxJob = null;
		try {
			for (Direction d : Direction.values()) {
				BlockPos n = t.relative(d);
				BlockState ns = Util.state(n);
				if (ns.isAir() || ns.canBeReplaced() || ns.getBlock() instanceof LiquidBlock || ns.getShape(Util.level(), n).isEmpty()) continue;
				boolean sneak = interactive(ns);
				Direction face = d.getOpposite();
				Vec3 center = Vec3.atCenterOf(t).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
				double[] dys = d.getAxis().isHorizontal() ? new double[]{0, 0.25, -0.25} : new double[]{0};
				for (double dy : dys) {
					Vec3 hit = center.add(0, dy, 0);
					if (eye.distanceTo(hit) > p.blockInteractionRange()) continue;
					float[] nat = Util.rotationsTo(eye, hit);
					// Wand-Varianten (Fackel, Schild, Banner, Kopf an der Wand): Seite muss passen
					if (placeBlock != target.getBlock()) {
						if (target.hasProperty(BlockStateProperties.HORIZONTAL_FACING) && face.getAxis().isHorizontal()
							&& target.getValue(BlockStateProperties.HORIZONTAL_FACING) == face) {
							return job(t, n, face, hit, nat[0], nat[1], sneak, true, item);
						}
						continue;
					}
					if (approxJob == null) approxJob = job(t, n, face, hit, nat[0], nat[1], sneak, false, item);
					float[] yaws = {nat[0], 0f, 90f, 180f, -90f};
					float[] pitches = {nat[1], 0f, 40f, -40f, 85f, -85f};
					for (float yaw : yaws) {
						for (float pitch : pitches) {
							p.setYRot(yaw);
							p.setXRot(pitch);
							BlockState res;
							try {
								res = placeBlock.getStateForPlacement(new BlockPlaceContext(new UseOnContext(p, InteractionHand.MAIN_HAND,
									new BlockHitResult(hit, face, n, false))));
							} catch (RuntimeException ex) {
								res = null;
							}
							if (sameOrientation(res, target)) return job(t, n, face, hit, yaw, pitch, sneak, true, item);
						}
					}
				}
			}
		} finally {
			p.setYRot(oy);
			p.setXRot(ox);
		}
		return approxJob; // exakte Ausrichtung nicht möglich -> Block trotzdem setzen
	}

	private PlaceJob job(BlockPos t, BlockPos clicked, Direction face, Vec3 hit, float yaw, float pitch, boolean sneak, boolean exact, Item item) {
		PlaceJob j = new PlaceJob();
		j.target = t;
		j.clicked = clicked;
		j.face = face;
		j.hit = hit;
		j.yaw = Mth.wrapDegrees(yaw);
		j.pitch = Mth.clamp(pitch, -90f, 90f);
		j.sneak = sneak;
		j.exact = exact;
		j.item = item;
		return j;
	}

	private void placeStep(Minecraft mc, LocalPlayer p) {
		PlaceJob j = placeJob;
		j.ticks++;
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		if (j.after >= 0) { // nach dem Setzen kurz warten und prüfen
			ctl.sneak = j.sneak;
			if (++j.after < 3) return;
			BlockState w = Util.state(j.target);
			BlockState t = pl.target(j.target);
			if (t != null && w.getBlock() == t.getBlock()) {
				placedCount++;
				if (!j.exact) approx.add(j.target);
			}
			int n = tries.merge(j.target, 1, Integer::sum);
			if (n >= 4 && (t == null || !matches(j.target, w, t))) failed.add(j.target);
			placeJob = null;
			workAge = -1000;
			return;
		}
		if (j.ticks > 80) {
			tries.merge(j.target, 1, Integer::sum);
			placeJob = null;
			return;
		}
		int slot = Util.ensureHotbar(s -> s.is(j.item));
		if (slot < 0) {
			placeJob = null;
			return;
		}
		Util.select(slot);
		ctl.sneak = j.sneak;
		status = "Setzen: " + new ItemStack(j.item).getHoverName().getString();
		Util.turn(p, rnd, j.yaw, j.pitch, 35f);
		if (Util.angle(p.getYRot(), p.getXRot(), j.yaw, j.pitch) > 1.5f) {
			j.settled = 0;
			return;
		}
		if (++j.settled < 2) return; // Blickrichtung erst beim Server ankommen lassen
		InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(j.hit, j.face, j.clicked, false));
		if (res instanceof InteractionResult.Success) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
		j.after = 0;
	}

	// =====================================================================
	// Material holen
	// =====================================================================

	private void fetch(Item item) {
		LocalPlayer p = Util.mc().player;
		// 1) Shulker im Inventar
		Inventory in = p.getInventory();
		for (int i = 0; i < 36; i++) {
			if (Util.isShulker(in.getItem(i)) && Util.shulkerCount(in.getItem(i), item) > 0) {
				sub = new ShulkerSub(item);
				return;
			}
		}
		// 2) Kiste mit dem Item
		BlockPos best = null;
		double bd = Double.MAX_VALUE;
		for (Map.Entry<BlockPos, Map<Item, Integer>> e : chestIndex.entrySet()) {
			if (e.getValue().getOrDefault(item, 0) <= 0) continue;
			double d = e.getKey().distSqr(p.blockPosition());
			if (d < bd) {
				bd = d;
				best = e.getKey();
			}
		}
		if (best != null) {
			refreshNeeds();
			sub = new ChestSub("Material holen", best, ChestMode.TAKE, item);
			return;
		}
		// 3) Nirgends vorhanden
		missing.add(item);
		workAge = -1000;
		msg("Kein " + new ItemStack(item).getHoverName().getString() + " mehr – baue ohne weiter.");
	}

	/** Inventar fast voll: Unnötiges in eine Kiste (oder wegwerfen, wenn keine Platz hat). */
	private boolean inventoryFull(LocalPlayer p) {
		if (Util.freeSlots() > 1) return false;
		refreshNeeds();
		if (nextJunk(p) < 0) return false;
		BlockPos best = null;
		double bd = Double.MAX_VALUE;
		for (BlockPos c : chestIndex.keySet()) {
			if (fullChests.contains(c)) continue;
			double d = c.distSqr(p.blockPosition());
			if (d < bd) {
				bd = d;
				best = c;
			}
		}
		if (best != null) {
			sub = new ChestSub("Unnötiges einlagern", best, ChestMode.DUMP, null);
			return true;
		}
		if (Util.usable()) Util.click(Util.menuSlot(nextJunk(p)), 1, ContainerInput.THROW);
		return true;
	}

	/** Nächster Inventarplatz mit etwas, das für den Bau nicht mehr gebraucht wird. */
	int nextJunk(LocalPlayer p) {
		Inventory in = p.getInventory();
		int fillers = Util.count(Util::isFiller);
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (s.isEmpty() || Util.isEquipment(s) || remainingNeed.getOrDefault(s.getItem(), 0) > 0) continue;
			if (Util.isFiller(s) && fillers - s.getCount() < KEEP_FILLER) continue;
			return i;
		}
		return -1;
	}

	// =====================================================================
	// Aufräumen am Ende
	// =====================================================================

	private void cleanup(Minecraft mc, LocalPlayer p) {
		temp.removeIf(q -> {
			BlockState w = Util.state(q);
			return w.isAir() || (pl.target(q) != null && matches(q, w, pl.target(q)));
		});
		if (temp.isEmpty()) {
			saveTemp();
			finishOrRepeat();
			return;
		}
		status = "Hilfsblöcke entfernen (" + temp.size() + ")";
		BlockPos top = temp.stream().max(Comparator.comparingInt(BlockPos::getY)).get();
		if (Util.distEyeToBox(p, new AABB(top)) <= p.blockInteractionRange() - 0.4) {
			miningPos = top;
			miningTicks = 0;
			return;
		}
		work.clear();
		work.add(top);
		navigate(mc, p);
	}

	private void finishOrRepeat() {
		// Nachprüfen: ist noch etwas offen (ohne Fehlschläge/fehlendes Material)?
		int open = 0;
		Map<Item, Integer> lack = new HashMap<>();
		for (BlockPos q : BlockPos.betweenClosed(pl.min, pl.max)) {
			if (failed.contains(q)) continue;
			Need n = need(q);
			if (n == Need.NONE) continue;
			BlockState t = pl.target(q);
			Item it = t == null ? null : itemFor(t);
			if (n == Need.PLACE && it != null && missing.contains(it)) {
				lack.merge(it, 1, Integer::sum);
				continue;
			}
			open++;
		}
		if (open > 0 && passes < 2) {
			passes++;
			unreachable.clear();
			phase = Phase.CLEAR;
			layer = pl.max.getY();
			msg("Nachprüfen: " + open + " Block/Blöcke noch nicht richtig – bessere aus.");
			return;
		}
		StringBuilder sb = new StringBuilder("Fertig! " + placedCount + " Blöcke gesetzt.");
		if (!lack.isEmpty()) {
			sb.append(" Fehlendes Material: ");
			lack.forEach((it, n) -> sb.append(n).append("x ").append(new ItemStack(it).getHoverName().getString()).append(", "));
			sb.setLength(sb.length() - 2);
			sb.append(".");
		}
		int bad = failed.size() + open;
		if (bad > 0) sb.append(" ").append(bad).append(" Block/Blöcke konnten nicht gesetzt werden.");
		stop(sb.toString());
	}

	// =====================================================================
	// Laufen
	// =====================================================================

	boolean walkTo(Minecraft mc, LocalPlayer p, BlockPos target) {
		double dx = target.getX() + 0.5 - p.getX(), dz = target.getZ() + 0.5 - p.getZ();
		double hd = Math.sqrt(dx * dx + dz * dz);
		if (hd < 0.35 && Math.abs(p.getY() - target.getY()) < 0.6 && p.onGround()) {
			stuckTicks = 0;
			return true;
		}
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		Util.turn(p, rnd, yaw, hd < 1.5 ? 25f : 10f, 30f);
		float diff = Math.abs(Mth.wrapDegrees(yaw - p.getYRot()));
		ctl.forward = diff < 35f && hd > 0.2;
		if (p.onGround() && ((target.getY() > p.getY() + 0.5 && hd < 1.6) || (p.horizontalCollision && ctl.forward))) ctl.jump = true;
		if (lastPos != null && p.position().distanceToSqr(lastPos) < 0.0004) stuckTicks++;
		else stuckTicks = 0;
		lastPos = p.position();
		if (stuckTicks > 60) { // festgehangen -> neu planen
			stuckTicks = 0;
			path.clear();
		}
		return false;
	}

	// =====================================================================
	// Unteraufgaben
	// =====================================================================

	abstract class Sub {
		String name;
		int age;

		Sub(String name) {
			this.name = name;
		}

		boolean usesMenu() {
			return false;
		}

		/** true = fertig */
		abstract boolean step(Minecraft mc, LocalPlayer p);

		/** Zu einer Stelle in Reichweite von {@code pos} laufen. true = angekommen. */
		boolean approach(Minecraft mc, LocalPlayer p, BlockPos pos, List<BlockPos> route) {
			if (Util.distEyeToBox(p, new AABB(pos)) <= p.blockInteractionRange() - 0.6) return true;
			if (route.isEmpty()) {
				BlockPos start = standPos(p);
				BlockPos a = new BlockPos(Math.min(start.getX(), pos.getX()) - 6, Math.min(start.getY(), pos.getY()) - 4, Math.min(start.getZ(), pos.getZ()) - 6);
				BlockPos b = new BlockPos(Math.max(start.getX(), pos.getX()) + 6, Math.max(start.getY(), pos.getY()) + 4, Math.max(start.getZ(), pos.getZ()) + 6);
				Map<BlockPos, BlockPos> m = PathFinder.explore(start, a, b, 6000);
				BlockPos best = PathFinder.best(m, c -> {
					double d = new Vec3(c.getX() + 0.5, c.getY() + 1.62, c.getZ() + 0.5).distanceTo(Vec3.atCenterOf(pos));
					return d <= p.blockInteractionRange() - 0.8 ? -c.distManhattan(start) : Double.NEGATIVE_INFINITY;
				});
				if (best == null) return false;
				route.addAll(PathFinder.path(m, best));
				if (route.isEmpty()) return true;
			}
			if (walkTo(mc, p, route.get(0))) route.remove(0);
			return false;
		}
	}

	enum ChestMode { SCAN, TAKE, DUMP }

	/** Kiste öffnen: Inhalt merken, Material nehmen oder Unnötiges einlagern. */
	final class ChestSub extends Sub {
		final BlockPos pos;
		final ChestMode mode;
		final Item want;
		final List<BlockPos> route = new ArrayList<>();
		int stage, wait, lastSlot = -1, lastCount;

		ChestSub(String name, BlockPos pos, ChestMode mode, Item want) {
			super(name);
			this.pos = pos;
			this.mode = mode;
			this.want = want;
		}

		@Override
		boolean usesMenu() {
			return stage >= 1;
		}

		@Override
		boolean step(Minecraft mc, LocalPlayer p) {
			if (++age > 1200) return closeAnd(p, true);
			if (!CONTAINERS.contains(Util.blockId(Util.state(pos)))) {
				chestIndex.remove(pos);
				return true;
			}
			switch (stage) {
				case 0 -> {
					if (!approach(mc, p, pos, route)) {
						if (route.isEmpty() && age > 40) { // nicht erreichbar
							chestIndex.remove(pos);
							return true;
						}
						return false;
					}
					Util.Hit h = Util.breakHit(p.getEyePosition(), pos);
					float[] r = Util.rotationsTo(p.getEyePosition(), h.vec());
					Util.turn(p, rnd, r[0], r[1], 30f);
					if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 6f) return false;
					int tool = Util.ensureHotbar(Util::isTool);
					if (tool >= 0) Util.select(tool);
					mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(h.vec(), h.side(), pos, false));
					stage = 1;
					wait = 0;
				}
				case 1 -> {
					if (p.containerMenu != p.inventoryMenu) {
						stage = 2;
						wait = 0;
					} else if (++wait > 40) {
						return true;
					}
				}
				default -> {
					AbstractContainerMenu menu = p.containerMenu;
					if (menu == p.inventoryMenu) return true;
					if (++wait < 3) return false; // Inhalt ankommen lassen
					// Inhalt merken
					Map<Item, Integer> content = new HashMap<>();
					boolean hasSpace = false;
					for (Slot s : menu.slots) {
						if (s.container instanceof Inventory) continue;
						ItemStack st = s.getItem();
						if (st.isEmpty()) hasSpace = true;
						else content.merge(st.getItem(), st.getCount(), Integer::sum);
					}
					chestIndex.put(pos, content);
					if (hasSpace) fullChests.remove(pos);
					if (mode == ChestMode.SCAN) return closeAnd(p, false);
					if (wait % 2 != 0) return false;
					if (lastSlot >= 0) { // nichts bewegt -> fertig
						ItemStack st = menu.slots.get(lastSlot).getItem();
						if (!st.isEmpty() && st.getCount() == lastCount) {
							if (mode == ChestMode.DUMP) fullChests.add(pos);
							return closeAnd(p, false);
						}
					}
					Slot target = mode == ChestMode.TAKE ? takeSlot(menu, p) : dumpSlot(menu, p);
					if (target == null) return closeAnd(p, false);
					lastSlot = target.index;
					lastCount = target.getItem().getCount();
					mc.gameMode.handleContainerInput(menu.containerId, target.index, 0, ContainerInput.QUICK_MOVE, p);
				}
			}
			return false;
		}

		/** Gewünschtes Item (und anderes Benötigtes) nehmen, solange Platz und Bedarf da ist. */
		private Slot takeSlot(AbstractContainerMenu menu, LocalPlayer p) {
			if (Util.freeSlots() <= 1) return null;
			Slot fallback = null;
			for (Slot s : menu.slots) {
				if (s.container instanceof Inventory) continue;
				ItemStack st = s.getItem();
				if (st.isEmpty()) continue;
				Item it = st.getItem();
				int have = Util.count(x -> x.is(it));
				int needed = remainingNeed.getOrDefault(it, 0);
				if (have >= needed) continue;
				if (it == want) return s;
				if (fallback == null && Util.freeSlots() > 4) fallback = s;
			}
			return fallback;
		}

		private Slot dumpSlot(AbstractContainerMenu menu, LocalPlayer p) {
			int junk = nextJunk(p);
			if (junk < 0) return null;
			for (Slot s : menu.slots) {
				if (s.container instanceof Inventory && s.getContainerSlot() == junk) return s;
			}
			return null;
		}

		private boolean closeAnd(LocalPlayer p, boolean done) {
			if (p.containerMenu != p.inventoryMenu) p.closeContainer();
			if (mode == ChestMode.TAKE) {
				workAge = -1000;
				if (want != null && Util.count(s -> s.is(want)) == 0) {
					Map<Item, Integer> m = chestIndex.get(pos);
					if (m != null) m.remove(want);
				}
			}
			return true;
		}
	}

	/** Shulker hinstellen, Material herausnehmen, wieder abbauen und aufheben. */
	final class ShulkerSub extends Sub {
		final Item want;
		BlockPos spot;
		int stage, wait, shulkersBefore, lastSlot = -1, lastCount;

		ShulkerSub(Item want) {
			super("Shulker auspacken");
			this.want = want;
		}

		@Override
		boolean usesMenu() {
			return stage == 2 || stage == 3;
		}

		@Override
		boolean step(Minecraft mc, LocalPlayer p) {
			if (++age > 900) {
				if (p.containerMenu != p.inventoryMenu) p.closeContainer();
				return true;
			}
			switch (stage) {
				case 0 -> { // Platz suchen und Shulker setzen
					if (spot == null) {
						spot = findSpot(p);
						if (spot == null) {
							missing.add(want);
							return true;
						}
						shulkersBefore = Util.count(Util::isShulker);
					}
					int slot = Util.ensureHotbar(s -> Util.isShulker(s) && Util.shulkerCount(s, want) > 0);
					if (slot < 0) return true;
					Util.select(slot);
					BlockPos below = spot.below();
					Vec3 hit = new Vec3(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
					float[] r = Util.rotationsTo(p.getEyePosition(), hit);
					Util.turn(p, rnd, r[0], r[1], 30f);
					if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 2f) return false;
					if (++wait < 2) return false;
					mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, below, false));
					p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
					stage = 1;
					wait = 0;
				}
				case 1 -> { // öffnen
					if (!(Util.state(spot).getBlock() instanceof ShulkerBoxBlock)) {
						if (++wait > 30) return true;
						return false;
					}
					if (wait++ < 3) return false;
					Vec3 hit = Vec3.atCenterOf(spot);
					mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, spot, false));
					stage = 2;
					wait = 0;
				}
				case 2 -> { // warten bis offen
					if (p.containerMenu != p.inventoryMenu) {
						stage = 3;
						wait = 0;
					} else if (++wait > 40) {
						stage = 4;
					}
				}
				case 3 -> { // herausnehmen
					AbstractContainerMenu menu = p.containerMenu;
					if (menu == p.inventoryMenu) {
						stage = 4;
						return false;
					}
					if (++wait < 3 || wait % 2 != 0) return false;
					if (lastSlot >= 0) {
						ItemStack st = menu.slots.get(lastSlot).getItem();
						if (!st.isEmpty() && st.getCount() == lastCount) {
							p.closeContainer();
							stage = 4;
							return false;
						}
					}
					Slot target = null;
					for (Slot s : menu.slots) {
						if (s.container instanceof Inventory) continue;
						ItemStack st = s.getItem();
						if (st.isEmpty() || Util.freeSlots() <= 1) continue;
						Item it = st.getItem();
						if (Util.count(x -> x.is(it)) < remainingNeed.getOrDefault(it, 0)) {
							target = s;
							if (it == want) break;
						}
					}
					if (target == null) {
						p.closeContainer();
						stage = 4;
						return false;
					}
					lastSlot = target.index;
					lastCount = target.getItem().getCount();
					mc.gameMode.handleContainerInput(menu.containerId, target.index, 0, ContainerInput.QUICK_MOVE, p);
				}
				case 4 -> { // wieder abbauen
					if (!(Util.state(spot).getBlock() instanceof ShulkerBoxBlock)) {
						if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
						stage = 5;
						wait = 0;
						return false;
					}
					mineTick(mc, p, spot);
				}
				default -> { // aufheben
					if (Util.count(Util::isShulker) >= shulkersBefore || ++wait > 80) {
						workAge = -1000;
						return true;
					}
					walkTo(mc, p, spot);
				}
			}
			return false;
		}

		private BlockPos findSpot(LocalPlayer p) {
			BlockPos feet = standPos(p);
			BlockPos best = null;
			double bd = Double.MAX_VALUE;
			for (BlockPos q : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 1, 2))) {
				if (q.equals(feet) || q.equals(feet.above())) continue;
				BlockState s = Util.state(q);
				if (!(s.isAir() || s.canBeReplaced()) || !Util.isSupport(q.below()) || !Util.isClear(q.above())) continue;
				if (p.getBoundingBox().intersects(new AABB(q))) continue;
				double d = Util.distEyeToBox(p, new AABB(q));
				if (d > p.blockInteractionRange() - 0.6) continue;
				if (pl.inside(q)) d += 5; // lieber außerhalb des Baus
				if (d < bd) {
					bd = d;
					best = q.immutable();
				}
			}
			return best;
		}
	}

	/** Hochbauen: springen und Block unter sich setzen (Hilfsblöcke). */
	final class PillarSub extends Sub {
		final int height;
		final BlockPos forTarget;
		BlockPos base;
		int placed;

		PillarSub(int height, BlockPos forTarget) {
			super("Hochbauen");
			this.height = height;
			this.forTarget = forTarget;
		}

		@Override
		boolean step(Minecraft mc, LocalPlayer p) {
			if (++age > 60 * height + 40 || placed >= height) return true;
			if (Util.distEyeToBox(p, new AABB(forTarget)) <= p.blockInteractionRange() - 0.6 && p.onGround()) return true;
			if (base == null) base = standPos(p);
			int slot = Util.ensureHotbar(Util::isFiller);
			if (slot < 0) return true;
			Util.turn(p, rnd, p.getYRot(), 90f, 40f);
			if (p.getXRot() < 80f) return false;
			BlockPos target = base.above(placed);
			if (!Util.isClear(target.above(2))) return true; // Decke im Weg
			if (p.onGround()) {
				if (standPos(p).getY() == target.getY()) ctl.jump = true;
				return false;
			}
			if (p.getY() >= target.getY() + 1.0 && Util.replaceable(target, true) && Util.isSupport(target.below())) {
				Util.select(slot);
				BlockHitResult hit = new BlockHitResult(new Vec3(target.getX() + 0.5, target.getY(), target.getZ() + 0.5),
					Direction.UP, target.below(), false);
				InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
				if (res instanceof InteractionResult.Success) {
					p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
					temp.add(target.immutable());
					saveTemp();
					placed++;
				}
			}
			return false;
		}
	}

	/** Einen Hilfsblock setzen (Halt für einen schwebenden Block). */
	final class TempPlaceSub extends Sub {
		final BlockPos pos;
		Vec3 hit;
		Direction face;
		BlockPos clicked;
		int settled;

		TempPlaceSub(BlockPos pos) {
			super("Hilfsblock setzen");
			this.pos = pos;
		}

		@Override
		boolean step(Minecraft mc, LocalPlayer p) {
			if (++age > 80) return true;
			BlockState w = Util.state(pos);
			if (!(w.isAir() || w.canBeReplaced())) {
				if (Util.isFiller(new ItemStack(w.getBlock().asItem()))) {
					temp.add(pos.immutable());
					saveTemp();
				}
				workAge = -1000;
				return true;
			}
			int slot = Util.ensureHotbar(Util::isFiller);
			if (slot < 0) {
				unsupported.clear();
				return true;
			}
			if (hit == null) {
				Util.Hit h = Util.placeHit(pos, p.getEyePosition(), p.blockInteractionRange() - 0.3);
				if (h == null) return true;
				hit = h.vec();
				face = h.side();
				clicked = h.pos();
			}
			Util.select(slot);
			float[] r = Util.rotationsTo(p.getEyePosition(), hit);
			Util.turn(p, rnd, r[0], r[1], 35f);
			if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 2f) return false;
			if (++settled < 2) return false;
			InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, clicked, false));
			if (res instanceof InteractionResult.Success) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
			settled = -2;
			return false;
		}
	}

	// =====================================================================
	// Kampf und Essen (wie beim Mining-Bot)
	// =====================================================================

	private boolean fight(Minecraft mc, LocalPlayer p) {
		ClientLevel level = Util.level();
		Vec3 eye = p.getEyePosition();
		LivingEntity mob = null;
		double best = 5.0;
		for (Entity en : level.getEntities(p, p.getBoundingBox().inflate(6), x -> x instanceof Enemy && x instanceof LivingEntity && x.isAlive())) {
			if (PEACEFUL.contains(BuiltInRegistries.ENTITY_TYPE.getKey(en.getType()).getPath())) continue;
			double d = Util.distEyeToBox(p, en.getBoundingBox());
			if (d < best && Util.hasLOS(eye, en.getBoundingBox().getCenter())) {
				best = d;
				mob = (LivingEntity) en;
			}
		}
		if (mob == null) return false;
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		status = "Kampf: " + mob.getName().getString();
		int s = Util.ensureHotbar(Util::isSword);
		if (s < 0) s = Util.ensureHotbar(st -> Util.isAxe(st) && Util.durable(st, MIN_DURA));
		if (s >= 0) Util.select(s);
		AABB b = mob.getBoundingBox();
		Vec3 aim = new Vec3((b.minX + b.maxX) / 2, b.minY + (b.maxY - b.minY) * 0.6, (b.minZ + b.maxZ) / 2);
		float[] r = Util.rotationsTo(eye, aim);
		Util.turn(p, rnd, r[0], r[1], 40f);
		float charge = p.getAttackStrengthScale(0f);
		if (best <= 2.9 && charge >= 0.98f && Util.lookHits(p, mob, 2.95)) {
			mc.gameMode.attack(p, mob);
			p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
			p.connection.send(ServerboundPunchPacket.INSTANCE);
			return true;
		}
		ctl.use = p.getOffhandItem().is(Items.SHIELD) && charge < 0.9f && best < 4.0;
		ctl.forward = best > 2.6;
		if (ctl.forward) {
			Vec3 look = p.getViewVector(1.0f);
			BlockPos front = BlockPos.containing(p.getX() + look.x * 0.8, p.getY() + 0.1, p.getZ() + look.z * 0.8);
			if (!Util.isSupport(front.below()) || Util.isLava(front) || Util.isLava(front.below())) ctl.forward = false;
		}
		return true;
	}

	private boolean needEat(LocalPlayer p) {
		if (tick < nextEatCheck) return false;
		nextEatCheck = tick + 20;
		int food = p.getFoodData().getFoodLevel();
		int miss = 20 - food;
		if (p.getHealth() <= 6f && Util.count(Util::isGapple) > 0) {
			eating = Util.count(st -> st.is(Items.GOLDEN_APPLE)) > 0 ? st -> st.is(Items.GOLDEN_APPLE) : Util::isGapple;
			return true;
		}
		Inventory in = p.getInventory();
		ItemStack fit = null, smallest = null;
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (!Util.isGoodFood(s)) continue;
			int n = Util.nutrition(s);
			if (n <= miss && (fit == null || n > Util.nutrition(fit))) fit = s;
			if (smallest == null || n < Util.nutrition(smallest)) smallest = s;
		}
		ItemStack pick = null;
		if (fit != null && (food <= 14 || (p.getHealth() < p.getMaxHealth() - 4f && food < 18))) pick = fit;
		else if (food <= 6) pick = smallest;
		if (pick == null) return false;
		final Item item = pick.getItem();
		eating = st -> st.is(item);
		return true;
	}

	private void eatStep(Minecraft mc, LocalPlayer p) {
		status = "Essen";
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		int now = Util.count(eating);
		if (eatStartCount < 0) {
			eatStartCount = now;
			eatTicks = 0;
		}
		eatTicks++;
		if (now < eatStartCount || now == 0 || eatTicks > 60) {
			eating = null;
			eatStartCount = -1;
			return;
		}
		int slot = Util.ensureHotbar(eating);
		if (slot < 0) {
			eating = null;
			eatStartCount = -1;
			return;
		}
		Util.select(slot);
		ctl.use = true;
		if (!p.isUsingItem() && eatTicks % 5 == 1) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
	}

	// =====================================================================
	// Kleinkram
	// =====================================================================

	static BlockPos otherHalf(BlockPos pos, BlockState s) {
		if (!s.hasProperty(BlockStateProperties.CHEST_TYPE) || !s.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return null;
		ChestType type = s.getValue(BlockStateProperties.CHEST_TYPE);
		if (type == ChestType.SINGLE) return null;
		Direction f = s.getValue(BlockStateProperties.HORIZONTAL_FACING);
		return pos.relative(type == ChestType.LEFT ? f.getClockWise() : f.getCounterClockWise());
	}

	public void drawHud(GuiGraphicsExtractor g) {
		if (!active) return;
		Minecraft mc = Util.mc();
		if (mc.player == null) return;
		String s = "Bau-Bot | " + status + " | gesetzt: " + placedCount;
		int w = mc.font.width(s);
		g.fill(2, 34, 8 + w, 47, 0x90000000);
		g.text(mc.font, s, 5, 37, 0xFFFFFFFF);
	}

	void msg(String s) {
		LocalPlayer p = Util.mc().player;
		if (p != null) p.sendSystemMessage(Component.literal("§a[Bau-Bot]§r " + s));
	}
}
