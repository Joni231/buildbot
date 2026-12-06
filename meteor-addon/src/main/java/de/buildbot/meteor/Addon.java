package de.buildbot.meteor;

import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.world.item.Items;

/** Meteor-Addon: der Bot als Modul "build-bot" in der Kategorie "Bau-Bot". */
public class Addon extends MeteorAddon {
	public static final Category CATEGORY = new Category("Bau-Bot", Items.BRICKS::getDefaultInstance);
	public static BuildBotModule MODULE;

	@Override
	public void onInitialize() {
		BuildBotClient.init();
		MODULE = new BuildBotModule();
		Modules.get().add(MODULE);
	}

	@Override
	public void onRegisterCategories() {
		Modules.registerCategory(CATEGORY);
	}

	@Override
	public String getPackage() {
		return "de.buildbot.meteor";
	}

	@Override
	public GithubRepo getRepo() {
		return new GithubRepo("Joni231", "buildbot");
	}
}
