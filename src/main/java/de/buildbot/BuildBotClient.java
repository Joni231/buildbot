package de.buildbot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import org.lwjgl.sdl.SDLScancode;

import java.nio.file.Files;

/** Einstiegspunkt: Taste B (Menü / Stopp), Tick, Statusanzeige und Umriss-Vorschau. */
public class BuildBotClient implements ClientModInitializer {
	public static final String MOD_ID = "buildbot";
	private static KeyMapping key;
	private static int ticks;

	@Override
	public void onInitializeClient() {
		BuildConfig.load();
		try {
			Files.createDirectories(BuildConfig.schematicDir());
		} catch (Exception ignored) {
		}
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.buildbot.menu", SDLScancode.SDL_SCANCODE_B, category));
		ClientTickEvents.END_CLIENT_TICK.register(BuildBotClient::onEndTick);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "status"),
			(graphics, deltaTracker) -> Builder.INSTANCE.drawHud(graphics));
	}

	private static void onEndTick(Minecraft mc) {
		while (key.consumeClick()) {
			if (Builder.INSTANCE.isActive()) {
				Builder.INSTANCE.stop("Gestoppt – du hast wieder die Kontrolle. Mit B → \"Bauen starten\" geht es weiter.");
			} else if (mc.player != null && mc.gui.screen() == null) {
				mc.gui.setScreen(new BuildScreen());
			}
		}
		Builder.INSTANCE.tick(mc);
		if (++ticks % 10 == 0) preview(mc);
	}

	/** Umriss der platzierten Schematic mit Partikeln anzeigen (nicht während des Bauens). */
	private static void preview(Minecraft mc) {
		if (mc.level == null || mc.player == null || Builder.INSTANCE.isActive()) return;
		if (!BuildConfig.C.platziert || !Builder.INSTANCE.ensurePlacement()) return;
		Placement pl = Builder.INSTANCE.pl;
		double x0 = pl.min.getX(), y0 = pl.min.getY(), z0 = pl.min.getZ();
		double x1 = pl.max.getX() + 1, y1 = pl.max.getY() + 1, z1 = pl.max.getZ() + 1;
		if (mc.player.position().distanceTo(new net.minecraft.world.phys.Vec3((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2)) > 96) return;
		double[][] corners = {{x0, y0, z0}, {x1, y0, z0}, {x0, y1, z0}, {x1, y1, z0}, {x0, y0, z1}, {x1, y0, z1}, {x0, y1, z1}, {x1, y1, z1}};
		int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
		for (int[] e : edges) {
			double[] a = corners[e[0]], b = corners[e[1]];
			double len = Math.sqrt(Math.pow(b[0] - a[0], 2) + Math.pow(b[1] - a[1], 2) + Math.pow(b[2] - a[2], 2));
			int steps = (int) Math.max(1, Math.min(len, 48));
			for (int i = 0; i <= steps; i++) {
				double t = (double) i / steps;
				mc.level.addParticle(ParticleTypes.END_ROD, a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t, 0, 0, 0);
			}
		}
		// Startecke hervorheben
		BlockPos o = pl.min;
		mc.level.addParticle(ParticleTypes.HAPPY_VILLAGER, o.getX() + 0.5, o.getY() + 0.2, o.getZ() + 0.5, 0, 0, 0);
	}
}
