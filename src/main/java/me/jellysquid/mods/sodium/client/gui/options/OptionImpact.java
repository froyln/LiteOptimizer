package me.jellysquid.mods.sodium.client.gui.options;

import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;

public enum OptionImpact {
    LOW(TextFormatting.GREEN, "sodium.option_impact.low"),
    MEDIUM(TextFormatting.YELLOW, "sodium.option_impact.medium"),
    HIGH(TextFormatting.GOLD, "sodium.option_impact.high"),
    EXTREME(TextFormatting.RED, "sodium.option_impact.extreme"),
    VARIES(TextFormatting.WHITE, "sodium.option_impact.varies");

    private final TextFormatting color;
    private final String translationKey;

    OptionImpact(TextFormatting color, String translationKey) {
        this.color = color;
        this.translationKey = translationKey;
    }

    public String toDisplayString() {
        return this.color + new TextComponentTranslation(this.translationKey).getFormattedText();
    }
}
