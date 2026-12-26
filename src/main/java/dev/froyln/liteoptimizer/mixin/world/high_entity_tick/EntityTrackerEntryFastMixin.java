package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import java.util.List;
import java.util.Set;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.EntityTracker;
import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.entity.ai.attributes.AttributeMap;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.util.math.MathHelper;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips packet allocation and velocity math in {@code EntityTrackerEntry.updatePlayerList} when
 * zero players are tracking a non-player entity and its visibility check is a guaranteed no-op,
 * keeping encoded coordinates and dirty flags synced for future players without touching
 * {@code isVisibleTo} (preserving Kisde-Carpet's {@code EntityTrackerEntryMixin}).
 */
@Mixin(EntityTrackerEntry.class)
public abstract class EntityTrackerEntryFastMixin {
    @Shadow @Final private Entity trackedEntity;
    @Shadow @Final private int updateFrequency;
    @Shadow private long encodedPosX;
    @Shadow private long encodedPosY;
    @Shadow private long encodedPosZ;
    @Shadow private int encodedRotationYaw;
    @Shadow private int encodedRotationPitch;
    @Shadow private int lastHeadMotion;
    @Shadow public int updateCounter;
    @Shadow private double lastTrackedEntityPosX;
    @Shadow private double lastTrackedEntityPosY;
    @Shadow private double lastTrackedEntityPosZ;
    @Shadow private boolean updatedPlayerVisibility;
    @Shadow private int ticksSinceLastForcedTeleport;
    @Shadow private List<Entity> passengers;
    @Shadow private boolean ridingEntity;
    @Shadow private boolean onGround;
    @Shadow public boolean playerEntitiesUpdated;
    @Shadow @Final private Set<EntityPlayerMP> trackingPlayers;

    @Inject(method = "updatePlayerList", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipUntrackedPackets(List<EntityPlayer> players, CallbackInfo ci) {
        if (!this.trackingPlayers.isEmpty()
                || !this.updatedPlayerVisibility
                || this.trackedEntity instanceof EntityPlayerMP
                || this.trackedEntity instanceof EntityItemFrame
                || this.trackedEntity.getDistanceSq(this.lastTrackedEntityPosX, this.lastTrackedEntityPosY, this.lastTrackedEntityPosZ) > 16.0D) {
            return;
        }

        this.playerEntitiesUpdated = false;
        List<Entity> curPassengers = this.trackedEntity.getPassengers();
        if (!(curPassengers.isEmpty() && this.passengers.isEmpty()) && !curPassengers.equals(this.passengers)) {
            this.passengers = curPassengers;
        }

        if (this.updateCounter % this.updateFrequency == 0
                || this.trackedEntity.isAirBorne
                || this.trackedEntity.getDataManager().isDirty()) {
            if (this.trackedEntity.isRiding()) {
                int yaw = MathHelper.floor(this.trackedEntity.rotationYaw * 256.0F / 360.0F);
                int pitch = MathHelper.floor(this.trackedEntity.rotationPitch * 256.0F / 360.0F);
                if (Math.abs(yaw - this.encodedRotationYaw) >= 1 || Math.abs(pitch - this.encodedRotationPitch) >= 1) {
                    this.encodedRotationYaw = yaw;
                    this.encodedRotationPitch = pitch;
                }
                this.encodedPosX = EntityTracker.getPositionLong(this.trackedEntity.posX);
                this.encodedPosY = EntityTracker.getPositionLong(this.trackedEntity.posY);
                this.encodedPosZ = EntityTracker.getPositionLong(this.trackedEntity.posZ);
                this.liteoptimizer$clearDirtyMetadata();
                this.ridingEntity = true;
            } else {
                this.ticksSinceLastForcedTeleport++;
                long px = EntityTracker.getPositionLong(this.trackedEntity.posX);
                long py = EntityTracker.getPositionLong(this.trackedEntity.posY);
                long pz = EntityTracker.getPositionLong(this.trackedEntity.posZ);
                int yaw = MathHelper.floor(this.trackedEntity.rotationYaw * 256.0F / 360.0F);
                int pitch = MathHelper.floor(this.trackedEntity.rotationPitch * 256.0F / 360.0F);
                long dx = px - this.encodedPosX;
                long dy = py - this.encodedPosY;
                long dz = pz - this.encodedPosZ;
                boolean moved = dx * dx + dy * dy + dz * dz >= 128L || this.updateCounter % 60 == 0;
                boolean rotated = Math.abs(yaw - this.encodedRotationYaw) >= 1 || Math.abs(pitch - this.encodedRotationPitch) >= 1;

                if ((this.updateCounter <= 0 && !(this.trackedEntity instanceof EntityArrow))
                        || dx < -32768L || dx >= 32768L || dy < -32768L || dy >= 32768L || dz < -32768L || dz >= 32768L
                        || this.ticksSinceLastForcedTeleport > 400
                        || this.ridingEntity
                        || this.onGround != this.trackedEntity.onGround) {
                    this.onGround = this.trackedEntity.onGround;
                    this.ticksSinceLastForcedTeleport = 0;
                }
                this.liteoptimizer$clearDirtyMetadata();
                if (moved) {
                    this.encodedPosX = px;
                    this.encodedPosY = py;
                    this.encodedPosZ = pz;
                }
                if (rotated) {
                    this.encodedRotationYaw = yaw;
                    this.encodedRotationPitch = pitch;
                }
                this.ridingEntity = false;
            }

            int headYaw = MathHelper.floor(this.trackedEntity.getRotationYawHead() * 256.0F / 360.0F);
            if (Math.abs(headYaw - this.lastHeadMotion) >= 1) {
                this.lastHeadMotion = headYaw;
            }
            this.trackedEntity.isAirBorne = false;
        }

        this.updateCounter++;
        this.trackedEntity.velocityChanged = false;
        ci.cancel();
    }

    @Unique
    private void liteoptimizer$clearDirtyMetadata() {
        EntityDataManager dataManager = this.trackedEntity.getDataManager();
        if (dataManager.isDirty()) {
            dataManager.setClean();
        }
        if (this.trackedEntity instanceof EntityLivingBase) {
            AttributeMap map = (AttributeMap) ((EntityLivingBase) this.trackedEntity).getAttributeMap();
            Set<IAttributeInstance> dirty = map.getDirtyInstances();
            if (!dirty.isEmpty()) {
                dirty.clear();
            }
        }
    }
}
