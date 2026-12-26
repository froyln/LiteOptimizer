package dev.froyln.liteoptimizer.render;

import java.util.Random;

import org.lwjgl.opengl.GL11;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;

/**
 * Caches the 2D weather column grid (up to 21x21 columns for fancy graphics) keyed by
 * {@code (worldId, centerX, centerZ, radius, updateCount / 20)} using chunk-local lookups and
 * emits all rain quads in one draw followed by all snow quads in a second draw.
 */
public final class FastWeatherRenderer {
    private static final int MAX_DIAMETER = 21;
    private static final int MAX_COLUMNS = MAX_DIAMETER * MAX_DIAMETER;

    // Column types stored in colType[]
    public static final byte COL_NONE = 0;
    public static final byte COL_RAIN = 1;
    public static final byte COL_SNOW = 2;

    private static int cachedWorldId = Integer.MIN_VALUE;
    private static int cachedCenterX = Integer.MIN_VALUE;
    private static int cachedCenterY = Integer.MIN_VALUE;
    private static int cachedCenterZ = Integer.MIN_VALUE;
    private static int cachedRadius = -1;
    private static int cachedBucket = Integer.MIN_VALUE;

    private static final int[] colX = new int[MAX_COLUMNS];
    private static final int[] colZ = new int[MAX_COLUMNS];
    private static final int[] colPrecipY = new int[MAX_COLUMNS];
    private static final int[] colCoordIdx = new int[MAX_COLUMNS];
    private static final double[] colRainSeedOffset = new double[MAX_COLUMNS];
    private static final double[] colSnowUOffset = new double[MAX_COLUMNS];
    private static final double[] colSnowVOffset = new double[MAX_COLUMNS];
    private static final double[] colSnowGaussX = new double[MAX_COLUMNS];
    private static final double[] colSnowGaussZ = new double[MAX_COLUMNS];
    private static final int[] rainSlots = new int[MAX_COLUMNS];
    private static final int[] snowSlots = new int[MAX_COLUMNS];
    private static int rainCount;
    private static int snowCount;

    private static final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

    private FastWeatherRenderer() {
    }

    /**
     * Pure-Java helper deciding whether a column renders nothing, rain, or snow.
     */
    public static byte classifyColumn(boolean canRain, boolean enableSnow, float temperatureAtHeight) {
        if (!canRain && !enableSnow) {
            return COL_NONE;
        }
        return temperatureAtHeight >= 0.15F ? COL_RAIN : COL_SNOW;
    }

    /**
     * Pure-Java helper returning the exact draw batch count (0, 1, or 2).
     */
    public static int countBatches(int rainColumns, int snowColumns) {
        return (rainColumns > 0 ? 1 : 0) + (snowColumns > 0 ? 1 : 0);
    }

    public static void renderRainSnow(
            Minecraft mc,
            int rendererUpdateCount,
            float[] rainXCoords,
            float[] rainYCoords,
            Random random,
            ResourceLocation rainTexture,
            ResourceLocation snowTexture,
            float partialTicks,
            float rainStrength) {
        WorldClient world = mc.world;
        Entity viewEntity = mc.getRenderViewEntity();
        int centerX = MathHelper.floor(viewEntity.posX);
        int centerY = MathHelper.floor(viewEntity.posY);
        int centerZ = MathHelper.floor(viewEntity.posZ);

        double interpX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * (double) partialTicks;
        double interpY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * (double) partialTicks;
        double interpZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * (double) partialTicks;
        int floorInterpY = MathHelper.floor(interpY);
        int radius = mc.gameSettings.fancyGraphics ? 10 : 5;
        int bucket = rendererUpdateCount / 20;
        int worldId = System.identityHashCode(world);

        if (worldId != cachedWorldId
                || centerX != cachedCenterX
                || centerY != cachedCenterY
                || centerZ != cachedCenterZ
                || radius != cachedRadius
                || bucket != cachedBucket) {
            rebuildCache(world, worldId, centerX, centerY, centerZ, radius, bucket, random);
        }

        if (rainCount == 0 && snowCount == 0) {
            return;
        }

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        TextureManager textureManager = mc.getTextureManager();
        float animTime = (float) rendererUpdateCount + partialTicks;
        double invRadius = 1.0D / (double) radius;
        int yRangeMin = centerY - radius;
        int yRangeMax = centerY + radius;

        GlStateManager.disableCull();
        GlStateManager.glNormal3f(0.0F, 1.0F, 0.0F);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        GlStateManager.alphaFunc(516, 0.1F);
        buffer.setTranslation(-interpX, -interpY, -interpZ);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);

        if (rainCount > 0) {
            boolean started = false;
            for (int i = 0; i < rainCount; i++) {
                int slot = rainSlots[i];
                int precipY = colPrecipY[slot];
                int minY = yRangeMin < precipY ? precipY : yRangeMin;
                int maxY = yRangeMax < precipY ? precipY : yRangeMax;
                if (minY == maxY) {
                    continue;
                }
                if (!started) {
                    textureManager.bindTexture(rainTexture);
                    buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
                    started = true;
                }
                int x = colX[slot];
                int z = colZ[slot];
                int coordIdx = colCoordIdx[slot];
                double rx = (double) rainXCoords[coordIdx] * 0.5D;
                double rz = (double) rainYCoords[coordIdx] * 0.5D;
                int lightY = precipY < floorInterpY ? floorInterpY : precipY;
                scratchPos.setPos(x, lightY, z);
                int light = world.getCombinedLight(scratchPos, 0);
                int lmSky = (light >> 16) & 65535;
                int lmBlock = light & 65535;

                int phase = (rendererUpdateCount
                        + x * x * 3121 + x * 45238971
                        + z * z * 418711 + z * 13761) & 31;
                double vScroll = -((double) phase + (double) partialTicks) / 32.0D * colRainSeedOffset[slot];

                double dx = (double) ((float) x + 0.5F) - viewEntity.posX;
                double dz = (double) ((float) z + 0.5F) - viewEntity.posZ;
                float dist = MathHelper.sqrt(dx * dx + dz * dz) * (float) invRadius;
                float alpha = ((1.0F - dist * dist) * 0.5F + 0.5F) * rainStrength;

                double vTop = (double) minY * 0.25D + vScroll;
                double vBot = (double) maxY * 0.25D + vScroll;
                buffer.pos((double) x - rx + 0.5D, (double) maxY, (double) z - rz + 0.5D)
                        .tex(0.0D, vTop).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x + rx + 0.5D, (double) maxY, (double) z + rz + 0.5D)
                        .tex(1.0D, vTop).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x + rx + 0.5D, (double) minY, (double) z + rz + 0.5D)
                        .tex(1.0D, vBot).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x - rx + 0.5D, (double) minY, (double) z - rz + 0.5D)
                        .tex(0.0D, vBot).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
            }
            if (started) {
                tessellator.draw();
            }
        }

        if (snowCount > 0) {
            boolean started = false;
            double snowScroll = (double) (-((float) (rendererUpdateCount & 511) + partialTicks) / 512.0F);
            for (int i = 0; i < snowCount; i++) {
                int slot = snowSlots[i];
                int precipY = colPrecipY[slot];
                int minY = yRangeMin < precipY ? precipY : yRangeMin;
                int maxY = yRangeMax < precipY ? precipY : yRangeMax;
                if (minY == maxY) {
                    continue;
                }
                if (!started) {
                    textureManager.bindTexture(snowTexture);
                    buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
                    started = true;
                }
                int x = colX[slot];
                int z = colZ[slot];
                int coordIdx = colCoordIdx[slot];
                double rx = (double) rainXCoords[coordIdx] * 0.5D;
                double rz = (double) rainYCoords[coordIdx] * 0.5D;
                int lightY = precipY < floorInterpY ? floorInterpY : precipY;
                scratchPos.setPos(x, lightY, z);
                int light = (world.getCombinedLight(scratchPos, 0) * 3 + 15728880) / 4;
                int lmSky = (light >> 16) & 65535;
                int lmBlock = light & 65535;

                double uOff = colSnowUOffset[slot] + (double) animTime * 0.01D * colSnowGaussX[slot];
                double vOff = colSnowVOffset[slot] + (double) (animTime * (float) colSnowGaussZ[slot]) * 0.001D;

                double dx = (double) ((float) x + 0.5F) - viewEntity.posX;
                double dz = (double) ((float) z + 0.5F) - viewEntity.posZ;
                float dist = MathHelper.sqrt(dx * dx + dz * dz) * (float) invRadius;
                float alpha = ((1.0F - dist * dist) * 0.3F + 0.5F) * rainStrength;

                double vTop = (double) minY * 0.25D + snowScroll + vOff;
                double vBot = (double) maxY * 0.25D + snowScroll + vOff;
                buffer.pos((double) x - rx + 0.5D, (double) maxY, (double) z - rz + 0.5D)
                        .tex(uOff, vTop).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x + rx + 0.5D, (double) maxY, (double) z + rz + 0.5D)
                        .tex(1.0D + uOff, vTop).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x + rx + 0.5D, (double) minY, (double) z + rz + 0.5D)
                        .tex(1.0D + uOff, vBot).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
                buffer.pos((double) x - rx + 0.5D, (double) minY, (double) z - rz + 0.5D)
                        .tex(uOff, vBot).color(1.0F, 1.0F, 1.0F, alpha).lightmap(lmSky, lmBlock).endVertex();
            }
            if (started) {
                tessellator.draw();
            }
        }

        buffer.setTranslation(0.0D, 0.0D, 0.0D);
        GlStateManager.enableCull();
        GlStateManager.disableBlend();
        GlStateManager.alphaFunc(516, 0.1F);
    }

    private static void rebuildCache(
            WorldClient world,
            int worldId,
            int centerX,
            int centerY,
            int centerZ,
            int radius,
            int bucket,
            Random random) {
        cachedWorldId = worldId;
        cachedCenterX = centerX;
        cachedCenterY = centerY;
        cachedCenterZ = centerZ;
        cachedRadius = radius;
        cachedBucket = bucket;
        rainCount = 0;
        snowCount = 0;

        BiomeProvider biomeProvider = world.getBiomeProvider();
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        Chunk cachedChunk = null;
        int slot = 0;

        for (int z = centerZ - radius; z <= centerZ + radius; z++) {
            int cz = z >> 4;
            int coordRow = (z - centerZ + 16) * 32;
            for (int x = centerX - radius; x <= centerX + radius; x++) {
                int cx = x >> 4;
                if (cx != lastChunkX || cz != lastChunkZ) {
                    cachedChunk = world.getChunkProvider().getLoadedChunk(cx, cz);
                    lastChunkX = cx;
                    lastChunkZ = cz;
                }
                if (cachedChunk == null) {
                    continue;
                }
                scratchPos.setPos(x, 0, z);
                Biome biome = cachedChunk.getBiome(scratchPos, biomeProvider);
                boolean canRain = biome.canRain();
                boolean enableSnow = biome.getEnableSnow();
                if (!canRain && !enableSnow) {
                    continue;
                }
                int precipY = cachedChunk.getPrecipitationHeight(scratchPos).getY();
                int minY = centerY - radius;
                if (minY < precipY) {
                    minY = precipY;
                }
                random.setSeed((long) (x * x * 3121 + x * 45238971 ^ z * z * 418711 + z * 13761));
                scratchPos.setPos(x, Math.max(0, minY), z);
                float temp = biome.getTemperature(scratchPos);
                byte kind = classifyColumn(canRain, enableSnow, biomeProvider.getTemperatureAtHeight(temp, precipY));

                colX[slot] = x;
                colZ[slot] = z;
                colPrecipY[slot] = precipY;
                colCoordIdx[slot] = coordRow + x - centerX + 16;

                if (kind == COL_RAIN) {
                    colRainSeedOffset[slot] = 3.0D + random.nextDouble();
                    rainSlots[rainCount++] = slot;
                } else {
                    colSnowUOffset[slot] = random.nextDouble();
                    colSnowGaussX[slot] = (double) (float) random.nextGaussian();
                    colSnowVOffset[slot] = random.nextDouble();
                    colSnowGaussZ[slot] = (double) (float) random.nextGaussian();
                    snowSlots[snowCount++] = slot;
                }
                slot++;
            }
        }
    }

    public static void clearCache() {
        cachedWorldId = Integer.MIN_VALUE;
        cachedCenterX = Integer.MIN_VALUE;
        cachedCenterY = Integer.MIN_VALUE;
        cachedCenterZ = Integer.MIN_VALUE;
        cachedRadius = -1;
        cachedBucket = Integer.MIN_VALUE;
        rainCount = 0;
        snowCount = 0;
    }
}
