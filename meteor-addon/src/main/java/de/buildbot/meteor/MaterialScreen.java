package de.buildbot.meteor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Was wird gebraucht, was ist im Inventar (inkl. Shulker)? Kisten werden beim Start geprüft. */
public class MaterialScreen extends Screen {
	private final Screen parent;
	private final List<Map.Entry<Item, Integer>> rows = new ArrayList<>();
	private int page;

	public MaterialScreen(Screen parent) {
		super(Component.literal("Materialliste"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		rows.clear();
		Placement pl = Builder.INSTANCE.pl;
		if (pl != null) {
			Map<Item, Integer> need = new HashMap<>();
			for (BlockState t : pl.targets) {
				if (t == null || Builder.isSecondary(t)) continue;
				Item it = Builder.itemFor(t);
				if (it == null) continue;
				int n = t.hasProperty(BlockStateProperties.SLAB_TYPE) && t.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE ? 2 : 1;
				need.merge(it, n, Integer::sum);
			}
			rows.addAll(need.entrySet());
			rows.sort((a, b) -> b.getValue() - a.getValue());
		}
		int per = Math.max(4, (this.height - 80) / 12);
		int pages = Math.max(1, (rows.size() + per - 1) / per);
		page = Math.max(0, Math.min(page, pages - 1));
		int cx = this.width / 2;
		Button prev = Button.builder(Component.literal("<"), b -> {
			page--;
			this.rebuildWidgets();
		}).pos(cx - 100, this.height - 28).size(30, 20).build();
		prev.active = page > 0;
		this.addRenderableWidget(prev);
		this.addRenderableWidget(Button.builder(Component.literal("Zurück"), b -> this.onClose()).pos(cx - 60, this.height - 28).size(120, 20).build());
		Button next = Button.builder(Component.literal(">"), b -> {
			page++;
			this.rebuildWidgets();
		}).pos(cx + 70, this.height - 28).size(30, 20).build();
		next.active = page < pages - 1;
		this.addRenderableWidget(next);
	}

	private int have(Item it) {
		Inventory in = this.minecraft.player.getInventory();
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (s.is(it)) n += s.getCount();
			if (Util.isShulker(s)) n += Util.shulkerCount(s, it);
		}
		return n;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		int cx = this.width / 2;
		graphics.centeredText(this.font, "Materialliste (gesamt)  –  Kisten werden beim Start geprüft", cx, 10, 0xFFFFFFFF);
		graphics.text(this.font, "Block", cx - 180, 28, 0xFFAAAAAA);
		graphics.text(this.font, "Benötigt", cx + 40, 28, 0xFFAAAAAA);
		graphics.text(this.font, "Inventar+Shulker", cx + 100, 28, 0xFFAAAAAA);
		int per = Math.max(4, (this.height - 80) / 12);
		int y = 42;
		for (int i = page * per; i < Math.min(rows.size(), (page + 1) * per); i++) {
			Item it = rows.get(i).getKey();
			int need = rows.get(i).getValue();
			int have = have(it);
			int color = have >= need ? 0xFF55FF55 : (have > 0 ? 0xFFFFFF55 : 0xFFFF7777);
			graphics.text(this.font, new ItemStack(it).getHoverName().getString(), cx - 180, y, 0xFFFFFFFF);
			graphics.text(this.font, String.valueOf(need), cx + 40, y, 0xFFFFFFFF);
			graphics.text(this.font, String.valueOf(have), cx + 100, y, color);
			y += 12;
		}
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
