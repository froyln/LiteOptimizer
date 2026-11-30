package me.jellysquid.mods.sodium.client.gui.options.storage;

import dev.froyln.liteoptimizer.config.Config;

public class LiteOptimizerOptionsStorage implements OptionStorage<Void> {
    @Override
    public Void getData() {
        return null;
    }

    @Override
    public void save() {
        Config.save();
    }
}
