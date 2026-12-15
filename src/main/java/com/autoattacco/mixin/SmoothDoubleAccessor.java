package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.util.SmoothDouble;

/** Legge lo stato del filtro vanilla per predire il delta manuale del fotogramma. */
@Mixin(SmoothDouble.class)
public interface SmoothDoubleAccessor {
	@Accessor("targetValue")
	double autoattacco$getTargetValue();
	@Accessor("targetValue")
	void autoattacco$setTargetValue(double value);

	@Accessor("remainingValue")
	double autoattacco$getRemainingValue();
	@Accessor("remainingValue")
	void autoattacco$setRemainingValue(double value);

	@Accessor("lastAmount")
	double autoattacco$getLastAmount();
	@Accessor("lastAmount")
	void autoattacco$setLastAmount(double value);
}
