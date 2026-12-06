package de.buildbot.meteor;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.ToggleKeyMapping;

/** Gewünschter Tastenzustand für diesen Tick. */
final class Ctl {
	boolean forward, back, left, right, jump, sprint, use, sneak;

	void clear() {
		forward = back = left = right = jump = sprint = use = sneak = false;
	}

	void apply(Minecraft mc) {
		Options o = mc.options;
		set(o.keyUp, forward);
		set(o.keyDown, back);
		set(o.keyLeft, left);
		set(o.keyRight, right);
		set(o.keyJump, jump);
		set(o.keySprint, sprint);
		set(o.keyUse, use);
		set(o.keyShift, sneak);
		if (!sprint && mc.player != null && mc.player.isSprinting()) mc.player.setSprinting(false);
	}

	void releaseAll(Minecraft mc) {
		clear();
		apply(mc);
	}

	static void set(KeyMapping k, boolean want) {
		if (k.isDown() == want) return;
		if (k instanceof ToggleKeyMapping) {
			k.setDown(true);
			if (k.isDown() != want) k.setDown(want);
		} else {
			k.setDown(want);
		}
	}
}
