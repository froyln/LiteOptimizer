package dev.froyln.liteoptimizer.render;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import java.util.Calendar;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuffers;
import me.jellysquid.mods.sodium.client.world.WorldSlice;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockShulkerBox;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityBannerRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityBedRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnderChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntityShulkerBoxRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySignRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySkullRenderer;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.tileentity.TileEntitySkull;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.math.BlockPos;

/** Captured with the section on the render thread. Only immutable render inputs reach workers. */
public final class BlockEntityMesh {
    public static final boolean ENABLED = Config.isActive(Option.BLOCK_ENTITY_RENDERING)
            && Config.isActive(Option.SODIUM) && System.getProperty("liteoptimizer.bench.skiptesr") == null;
    private static final boolean CHRISTMAS = christmas();
    private static final BlockEntityMesh SECOND_HALF = new BlockEntityMesh(null, null, null, false);
    private final BlockEntityModel model;
    private final EntityAtlas skin;
    private final SignMesh text;
    public final boolean banner;

    private BlockEntityMesh(BlockEntityModel model, EntityAtlas skin, SignMesh text, boolean banner) {
        this.model = model;
        this.skin = skin;
        this.text = text;
        this.banner = banner;
    }

    private static boolean christmas() {
        Calendar date = Calendar.getInstance();
        int day = date.get(Calendar.DAY_OF_MONTH);
        return date.get(Calendar.MONTH) == Calendar.DECEMBER && day >= 24 && day <= 26;
    }

    public static boolean moving(TileEntity entity) {
        if (entity instanceof TileEntityChest) {
            TileEntityChest chest = (TileEntityChest) entity;
            return chest.numPlayersUsing > 0 || chest.lidAngle != 0 || chest.prevLidAngle != 0;
        }
        if (entity instanceof TileEntityEnderChest) {
            TileEntityEnderChest chest = (TileEntityEnderChest) entity;
            return chest.numPlayersUsing > 0 || chest.lidAngle != 0 || chest.prevLidAngle != 0;
        }
        TileEntityShulkerBox box = (TileEntityShulkerBox) entity;
        return box.getAnimationStatus() != TileEntityShulkerBox.AnimationStatus.CLOSED
                || box.getProgress(0) != 0 || box.getProgress(1) != 0;
    }

    public static void invalidate(TileEntity te) {
        if (!ENABLED || !te.hasWorld() || !te.getWorld().isRemote) return;
        BlockPos p = te.getPos();
        te.getWorld().markBlockRangeForRenderUpdate(p, p);
    }

    public static BlockEntityMesh capture(TileEntity te, IBlockState state) {
        if (!ENABLED || te.isInvalid() || !te.hasWorld()) return null;
        // Leave mods that already bake storage into terrain in control of their own TESRs.
        EnumBlockRenderType renderType = state.getRenderType();
        if (renderType != EnumBlockRenderType.ENTITYBLOCK_ANIMATED && renderType != EnumBlockRenderType.INVISIBLE) return null;
        Object renderer = TileEntityRendererDispatcher.instance.getRenderer(te);
        if (renderer == null) return null;
        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        Class<?> type = te.getClass();
        int meta = state.getBlock().getMetaFromState(state);
        String texture;
        int pose;
        SignMesh text = SignMesh.EMPTY;
        boolean banner = false;
        if (type == TileEntityChest.class && renderer.getClass() == TileEntityChestRenderer.class) {
            if (meta < 2 || meta > 5 || moving(te)) return null;
            TileEntityChest chest = (TileEntityChest) te;
            chest.checkForAdjacentChests();
            TileEntityChest other = chest.adjacentChestXNeg != null ? chest.adjacentChestXNeg : chest.adjacentChestZNeg;
            boolean second = other != null;
            if (!second) other = chest.adjacentChestXPos != null ? chest.adjacentChestXPos : chest.adjacentChestZPos;
            int index = CHRISTMAS ? 4 : chest.getChestType() == BlockChest.Type.TRAP ? 2 : 0;
            if (other != null) {
                // One owner must never draw a mesh across two independently culled sections.
                BlockPos a = te.getPos(), b = other.getPos();
                if ((a.getX() >> 4) != (b.getX() >> 4) || (a.getZ() >> 4) != (b.getZ() >> 4)
                        || other.isInvalid() || moving(other) || other.getBlockMetadata() != meta) return null;
                if (second) return SECOND_HALF;
                index++;
            }
            texture = EntityAtlas.CHESTS[index];
            pose = meta + (other == null ? 0 : 6);
        } else if (type == TileEntityEnderChest.class && renderer.getClass() == TileEntityEnderChestRenderer.class) {
            if (meta < 2 || meta > 5 || moving(te)) return null;
            texture = EntityAtlas.CHESTS[6];
            pose = meta;
        } else if (type == TileEntityShulkerBox.class && renderer.getClass() == TileEntityShulkerBoxRenderer.class) {
            if (!(state.getBlock() instanceof BlockShulkerBox) || moving(te)) return null;
            texture = EntityAtlas.BOXES[((TileEntityShulkerBox) te).getColor().getMetadata()];
            pose = 12 + state.getValue(BlockShulkerBox.FACING).getIndex();
        } else if (type == TileEntityBed.class && renderer.getClass() == TileEntityBedRenderer.class) {
            TileEntityBed bed = (TileEntityBed) te;
            texture = EntityAtlas.BEDS[bed.getColor().getMetadata()];
            pose = BlockEntityModel.BED + (meta & 3) + (bed.isHeadPiece() ? 4 : 0);
        } else if (type == TileEntitySkull.class && renderer.getClass() == TileEntitySkullRenderer.class) {
            TileEntitySkull skull = (TileEntitySkull) te;
            int kind = skull.getSkullType(), facing = meta & 7;
            // Player skins are resolved asynchronously by the vanilla renderer.
            if (kind < 0 || kind >= EntityAtlas.SKULLS.length || kind == 3 || facing < 1 || facing > 5) return null;
            texture = EntityAtlas.SKULLS[kind];
            pose = (kind == 2 ? BlockEntityModel.HUMANOID : BlockEntityModel.SKULL)
                    + (facing == 1 ? skull.getSkullRotation() & 15 : 14 + facing);
        } else {
            boolean wall = state.getBlock() == Blocks.WALL_SIGN || state.getBlock() == Blocks.WALL_BANNER;
            if (wall && (meta < 2 || meta > 5)) return null;
            int rotation = wall ? meta + 14 : meta & 15;
            if (type == TileEntitySign.class && renderer.getClass() == TileEntitySignRenderer.class) {
                pose = BlockEntityModel.SIGN + rotation;
                texture = EntityAtlas.SIGN;
                text = SignMesh.capture((TileEntitySign) te, pose, Minecraft.getMinecraft().fontRenderer,
                        EntityAtlas.lookup(atlas, EntityAtlas.FONT));
                if (text == null) return null;
            } else if (type == TileEntityBanner.class && renderer.getClass() == TileEntityBannerRenderer.class) {
                pose = BlockEntityModel.BANNER + rotation;
                texture = EntityAtlas.BANNER;
                banner = true;
            } else return null;
        }
        EntityAtlas skin = EntityAtlas.lookup(atlas, texture);
        return skin == null ? null : new BlockEntityMesh(BlockEntityModel.get(pose, skin.hasMergedSides()), skin, text, banner);
    }

    public void emit(ChunkBuildBuffers buffers, WorldSlice slice, BlockPos pos) {
        if (this == SECOND_HALF) return;
        int light = slice.getCombinedLight(pos, 0);
        boolean solidBelow = model.singleChest && slice.getBlockState(pos.getX(), pos.getY() - 1, pos.getZ()).isOpaqueCube();
        ChunkModelBuffers cutout = buffers.getBlockEntities();
        model.emit(cutout, skin, light, solidBelow);
        if (text != SignMesh.EMPTY) text.emit(cutout.getSink(ModelQuadFacing.UNASSIGNED), light);
    }
}
