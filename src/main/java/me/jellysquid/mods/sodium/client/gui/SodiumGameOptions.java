package me.jellysquid.mods.sodium.client.gui;

import dev.froyln.liteoptimizer.config.ConfigFiles;
import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gui.options.FormattedTextProvider;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;

import java.io.Reader;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class SodiumGameOptions {
    public QualitySettings quality = new QualitySettings();
    public AdvancedSettings advanced = new AdvancedSettings();
    public PerformanceSettings performance = new PerformanceSettings();
    public NotificationSettings notifications = new NotificationSettings();

    private Path configPath;

    public static class AdvancedSettings {
        public boolean useVertexArrayObjects = true;
        public boolean useChunkMultidraw = true;

        public boolean animateOnlyVisibleTextures = true;
        public boolean useEntityCulling = true;
        public boolean useParticleCulling = true;
        public boolean useFogOcclusion = true;
        public boolean useCompactVertexFormat = true;
        public boolean useBlockFaceCulling = true;
        public boolean allowDirectMemoryAccess = true;
        public boolean ignoreDriverBlacklist = false;
        public boolean translucencySorting = true;
        public boolean disableIncompatibleModWarnings = false;
    }

    public static class PerformanceSettings {
        public int chunkBuilderThreads = 0;
        public boolean alwaysDeferChunkUpdates = false;
    }

    public static class QualitySettings {
        public GraphicsQuality cloudQuality = GraphicsQuality.DEFAULT;
        public GraphicsQuality weatherQuality = GraphicsQuality.DEFAULT;
        public GraphicsQuality leavesQuality = GraphicsQuality.DEFAULT;

        public int biomeBlendRadius = 2;
        public float entityDistanceScaling = 1.0F;

        public boolean enableVignette = true;
        public boolean enableClouds = true;

        public LightingQuality smoothLighting = LightingQuality.HIGH;
    }

    public static class NotificationSettings {
        public boolean hideDonationButton = false;
    }

    public enum GraphicsQuality implements FormattedTextProvider {
        DEFAULT(new TextComponentTranslation("generator.default")),
        FANCY(new TextComponentTranslation("options.clouds.fancy")),
        FAST(new TextComponentTranslation("options.clouds.fast"));

        private final ITextComponent name;

        GraphicsQuality(ITextComponent name) {
            this.name = name;
        }

        @Override
        public ITextComponent getLocalizedName() {
            return this.name;
        }

        public boolean isFancy(boolean fancy) {
            return (this == FANCY) || (this == DEFAULT && fancy);
        }
    }

    public enum LightingQuality implements FormattedTextProvider {
        OFF(new TextComponentTranslation("options.ao.off")),
        LOW(new TextComponentTranslation("options.ao.min")),
        HIGH(new TextComponentTranslation("options.ao.max"));

        private final ITextComponent name;

        LightingQuality(ITextComponent name) {
            this.name = name;
        }

        @Override
        public ITextComponent getLocalizedName() {
            return this.name;
        }
    }

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .setPrettyPrinting()
            .excludeFieldsWithModifiers(Modifier.PRIVATE)
            .create();

    public static SodiumGameOptions load(Path path) {
        SodiumGameOptions config;
        boolean resaveConfig = true;

        if (!Files.notExists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                config = GSON.fromJson(reader, SodiumGameOptions.class);
            } catch (IOException | JsonParseException e) {
                SodiumClientMod.logger().error("Could not parse config, will fallback to default settings", e);
                config = new SodiumGameOptions();
                resaveConfig = false;
            }
        } else {
            config = new SodiumGameOptions();
        }

        if (config == null) {
            config = new SodiumGameOptions();
        }
        if (config.advanced == null) config.advanced = new AdvancedSettings();
        if (config.quality == null) config.quality = new QualitySettings();
        if (config.performance == null) config.performance = new PerformanceSettings();
        if (config.notifications == null) config.notifications = new NotificationSettings();
        config.sanitize();
        config.configPath = path;

        if (resaveConfig) {
            try {
                config.writeChanges();
            } catch (IOException e) {
                SodiumClientMod.logger().warn("Couldn't update config file: " + path, e);
            }
        }

        return config;
    }

    private void sanitize() {
        if (this.quality.cloudQuality == null) this.quality.cloudQuality = GraphicsQuality.DEFAULT;
        if (this.quality.weatherQuality == null) this.quality.weatherQuality = GraphicsQuality.DEFAULT;
        if (this.quality.leavesQuality == null) this.quality.leavesQuality = GraphicsQuality.DEFAULT;
        if (this.quality.smoothLighting == null) this.quality.smoothLighting = LightingQuality.HIGH;
        if (!Float.isFinite(this.quality.entityDistanceScaling) || this.quality.entityDistanceScaling < 0.5F || this.quality.entityDistanceScaling > 5.0F) {
            this.quality.entityDistanceScaling = 1.0F;
        }
        if (this.performance.chunkBuilderThreads < 0) this.performance.chunkBuilderThreads = 0;
    }

    public void writeChanges() throws IOException {
        this.sanitize();
        ConfigFiles.write(this.configPath, GSON.toJson(this));
    }
}
