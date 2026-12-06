package de.buildbot.meteor;

import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.client.gui.screens.Screen;

/**
 * Meteor-Modul: Einschalten oeffnet das Menue des Bots, Ausschalten stoppt ihn.
 * Bricht der Bot von selbst ab (oder du schliesst das Menue ohne Start), schaltet sich das Modul aus.
 */
public class BuildBotModule extends Module {
	private int grace = 0;

	public BuildBotModule() {
		super(Addon.CATEGORY, "build-bot", "Baut .litematic-Schematics Layer fuer Layer nach. Einschalten: Menue oeffnet sich. Ausschalten: Bot stoppt.");
	}

	@Override
	public void onActivate() {
		grace = 5;
		if (mc.player != null && !Builder.INSTANCE.isActive() && mc.gui.screen() == null) mc.gui.setScreen(new BuildScreen());
	}

	@Override
	public void onDeactivate() {
		if (Builder.INSTANCE.isActive()) Builder.INSTANCE.stop("Gestoppt – du hast wieder die Kontrolle. Über das Meteor-Modul → \"Bauen starten\" geht es weiter.");
	}

	/** Jeden Tick: Modul aus, wenn weder der Bot laeuft noch sein Menue offen ist. */
	public void sync() {
		if (!isActive()) return;
		if (grace > 0) {
			grace--;
			return;
		}
		if (Builder.INSTANCE.isActive()) return;
		Screen s = mc.gui.screen();
		if (s instanceof BuildScreen || s instanceof MaterialScreen) return;
		toggle();
	}
}
