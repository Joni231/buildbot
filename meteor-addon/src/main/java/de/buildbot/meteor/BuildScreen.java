package de.buildbot.meteor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Schematic wählen, platzieren, drehen, spiegeln, verschieben, Material ansehen, Bauen starten. */
public class BuildScreen extends Screen {
	private final List<String> files = new ArrayList<>();
	private int page;

	public BuildScreen() {
		super(Component.literal("Bau-Bot"));
	}

	private void loadFiles() {
		files.clear();
		try (Stream<Path> s = Files.list(BuildConfig.schematicDir())) {
			s.map(x -> x.getFileName().toString()).filter(n -> n.toLowerCase().endsWith(".litematic")).sorted(String.CASE_INSENSITIVE_ORDER).forEach(files::add);
		} catch (Exception ignored) {
		}
	}

	@Override
	protected void init() {
		loadFiles();
		BuildConfig c = BuildConfig.C;
		int cx = this.width / 2;
		// Linke Spalte: Dateien
		int lx = cx - 200, y = 44;
		int per = Math.max(3, (this.height - 110) / 22);
		int pages = Math.max(1, (files.size() + per - 1) / per);
		page = Math.max(0, Math.min(page, pages - 1));
		for (int i = page * per; i < Math.min(files.size(), (page + 1) * per); i++) {
			String f = files.get(i);
			String label = (f.equals(c.datei) ? "» " : "") + f.replaceAll("(?i)\\.litematic$", "");
			if (label.length() > 28) label = label.substring(0, 27) + "…";
			this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
				if (!f.equals(c.datei)) {
					c.datei = f;
					c.platziert = false;
					c.drehung = 0;
					c.gespiegelt = false;
					BuildConfig.save();
				}
				this.rebuildWidgets();
			}).pos(lx, y).size(180, 20).build());
			y += 22;
		}
		Button prev = Button.builder(Component.literal("<"), b -> {
			page--;
			this.rebuildWidgets();
		}).pos(lx, this.height - 56).size(30, 20).build();
		prev.active = page > 0;
		this.addRenderableWidget(prev);
		Button next = Button.builder(Component.literal(">"), b -> {
			page++;
			this.rebuildWidgets();
		}).pos(lx + 150, this.height - 56).size(30, 20).build();
		next.active = page < pages - 1;
		this.addRenderableWidget(next);
		this.addRenderableWidget(Button.builder(Component.literal("Liste neu laden"), b -> this.rebuildWidgets())
			.pos(lx + 34, this.height - 56).size(112, 20).build());

		// Rechte Spalte: Platzierung
		int rx = cx + 10, ry = 44;
		boolean hasFile = !c.datei.isEmpty();
		Button place = Button.builder(Component.literal("Hier platzieren (Ecke = deine Position)"), b -> {
			BlockPos pos = this.minecraft.player.blockPosition();
			c.x = pos.getX();
			c.y = pos.getY();
			c.z = pos.getZ();
			c.platziert = true;
			BuildConfig.save();
			Builder.INSTANCE.ensurePlacement();
			this.rebuildWidgets();
		}).pos(rx, ry).size(200, 20).build();
		place.active = hasFile;
		this.addRenderableWidget(place);
		ry += 24;
		boolean placed = hasFile && c.platziert;
		Button rot = Button.builder(Component.literal("Drehen ↻ (" + (c.drehung * 90) + "°)"), b -> {
			c.drehung = (c.drehung + 1) % 4;
			BuildConfig.save();
			this.rebuildWidgets();
		}).pos(rx, ry).size(98, 20).build();
		rot.active = placed;
		this.addRenderableWidget(rot);
		Button mir = Button.builder(Component.literal("Spiegeln: " + (c.gespiegelt ? "AN" : "AUS")), b -> {
			c.gespiegelt = !c.gespiegelt;
			BuildConfig.save();
			this.rebuildWidgets();
		}).pos(rx + 102, ry).size(98, 20).build();
		mir.active = placed;
		this.addRenderableWidget(mir);
		ry += 24;
		String[] labels = {"X-", "X+", "Y-", "Y+", "Z-", "Z+"};
		int[][] d = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};
		for (int i = 0; i < 6; i++) {
			final int[] dd = d[i];
			Button mv = Button.builder(Component.literal(labels[i]), b -> {
				c.x += dd[0];
				c.y += dd[1];
				c.z += dd[2];
				BuildConfig.save();
				this.rebuildWidgets();
			}).pos(rx + i * 34, ry).size(30, 20).build();
			mv.active = placed;
			this.addRenderableWidget(mv);
		}
		ry += 24;
		Button mat = Button.builder(Component.literal("Materialliste"), b -> this.minecraft.gui.setScreen(new MaterialScreen(this)))
			.pos(rx, ry).size(98, 20).build();
		mat.active = placed;
		this.addRenderableWidget(mat);
		Button remove = Button.builder(Component.literal("Entfernen"), b -> {
			c.platziert = false;
			BuildConfig.save();
			this.rebuildWidgets();
		}).pos(rx + 102, ry).size(98, 20).build();
		remove.active = placed;
		this.addRenderableWidget(remove);
		ry += 30;
		Button start = Button.builder(Component.literal("Bauen starten / fortsetzen"), b -> {
			this.onClose();
			Builder.INSTANCE.start();
		}).pos(rx, ry).size(200, 20).build();
		start.active = placed;
		this.addRenderableWidget(start);

		this.addRenderableWidget(Button.builder(Component.literal("Schließen"), b -> this.onClose())
			.pos(cx - 50, this.height - 28).size(100, 20).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		BuildConfig c = BuildConfig.C;
		int cx = this.width / 2;
		graphics.centeredText(this.font, "Bau-Bot", cx, 8, 0xFFFFFFFF);
		graphics.text(this.font, "Schematics (" + files.size() + "):", cx - 200, 30, 0xFFFFFFFF);
		if (files.isEmpty()) {
			graphics.text(this.font, "Keine .litematic gefunden.", cx - 200, 48, 0xFFAAAAAA);
			graphics.text(this.font, "Ordner: " + BuildConfig.schematicDir(), cx - 200, 60, 0xFFAAAAAA);
		}
		graphics.text(this.font, c.datei.isEmpty() ? "Keine Datei gewählt" : c.datei, cx + 10, 30, 0xFFFFFFFF);
		int y = 196;
		if (c.platziert && Builder.INSTANCE.ensurePlacement()) {
			Placement pl = Builder.INSTANCE.pl;
			graphics.text(this.font, "Größe: " + pl.wx + " x " + pl.wy + " x " + pl.wz + "  (" + pl.sch.blockCount() + " Blöcke)", cx + 10, y, 0xFFFFFFFF);
			graphics.text(this.font, "Ecke: X " + c.x + "  Y " + c.y + "  Z " + c.z, cx + 10, y + 12, 0xFFFFFFFF);
			graphics.text(this.font, "Umriss wird mit Partikeln angezeigt.", cx + 10, y + 24, 0xFFAAAAAA);
		} else if (!c.datei.isEmpty()) {
			graphics.text(this.font, "Stell dich auf die gewünschte Ecke", cx + 10, y, 0xFFAAAAAA);
			graphics.text(this.font, "und klick \"Hier platzieren\".", cx + 10, y + 12, 0xFFAAAAAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
