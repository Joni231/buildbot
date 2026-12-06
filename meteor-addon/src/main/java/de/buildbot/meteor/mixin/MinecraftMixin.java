package de.buildbot.meteor.mixin;

import de.buildbot.meteor.Builder;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Solange der Bot läuft, übernimmt er das Abbauen selbst (sonst bricht Minecraft es ohne Maustaste ab). */
@Mixin(Minecraft.class)
public class MinecraftMixin {
	@Inject(method = "continueAttack(Z)V", at = @At("HEAD"), cancellable = true)
	private void buildbotm$continueAttack(boolean breaking, CallbackInfo ci) {
		if (Builder.INSTANCE.isActive()) ci.cancel();
	}
}
