package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.MouseHandler;
import net.minecraft.util.SmoothDouble;

/** Permette al bot di sommare i propri delta a quelli reali prima del filtro SmoothDouble di Minecraft. */
@Mixin(MouseHandler.class)
public interface MouseHandlerAccessor {
	@Accessor("accumulatedDX")
	double autoattacco$getAccumulatedDX();

	@Accessor("accumulatedDX")
	void autoattacco$setAccumulatedDX(double delta);

	@Accessor("accumulatedDY")
	double autoattacco$getAccumulatedDY();

	@Accessor("accumulatedDY")
	void autoattacco$setAccumulatedDY(double delta);

	@Accessor("smoothTurnX")
	SmoothDouble autoattacco$getSmoothTurnX();

	@Accessor("smoothTurnY")
	SmoothDouble autoattacco$getSmoothTurnY();
}
