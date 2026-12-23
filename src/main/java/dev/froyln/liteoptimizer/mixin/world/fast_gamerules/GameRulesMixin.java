package dev.froyln.liteoptimizer.mixin.world.fast_gamerules;

import java.util.HashMap;

import net.minecraft.world.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRules.class)
public abstract class GameRulesMixin {
    private boolean liteoptimizer$doFireTick;
    private boolean liteoptimizer$mobGriefing;
    private boolean liteoptimizer$keepInventory;
    private boolean liteoptimizer$doMobSpawning;
    private boolean liteoptimizer$doMobLoot;
    private boolean liteoptimizer$doTileDrops;
    private boolean liteoptimizer$doEntityDrops;
    private boolean liteoptimizer$commandBlockOutput;
    private boolean liteoptimizer$naturalRegeneration;
    private boolean liteoptimizer$doDaylightCycle;
    private boolean liteoptimizer$logAdminCommands;
    private boolean liteoptimizer$showDeathMessages;
    private boolean liteoptimizer$sendCommandFeedback;
    private boolean liteoptimizer$reducedDebugInfo;
    private boolean liteoptimizer$spectatorsGenerateChunks;
    private boolean liteoptimizer$disableElytraMovementCheck;
    private boolean liteoptimizer$doWeatherCycle;
    private boolean liteoptimizer$doLimitedCrafting;
    private boolean liteoptimizer$announceAdvancements;

    private int liteoptimizer$randomTickSpeed;
    private int liteoptimizer$spawnRadius;
    private int liteoptimizer$maxEntityCramming;
    private int liteoptimizer$maxCommandChainLength;

    private final HashMap<String, Boolean> liteoptimizer$otherBools = new HashMap<String, Boolean>();
    private final HashMap<String, Integer> liteoptimizer$otherInts = new HashMap<String, Integer>();

    private void liteoptimizer$updateCache(String key, String value) {
        if (key == null) {
            return;
        }
        boolean b = Boolean.parseBoolean(value);
        int n = b ? 1 : 0;
        try {
            n = Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
        }

        boolean matchedBool = true;
        switch (key) {
            case "doFireTick": this.liteoptimizer$doFireTick = b; break;
            case "mobGriefing": this.liteoptimizer$mobGriefing = b; break;
            case "keepInventory": this.liteoptimizer$keepInventory = b; break;
            case "doMobSpawning": this.liteoptimizer$doMobSpawning = b; break;
            case "doMobLoot": this.liteoptimizer$doMobLoot = b; break;
            case "doTileDrops": this.liteoptimizer$doTileDrops = b; break;
            case "doEntityDrops": this.liteoptimizer$doEntityDrops = b; break;
            case "commandBlockOutput": this.liteoptimizer$commandBlockOutput = b; break;
            case "naturalRegeneration": this.liteoptimizer$naturalRegeneration = b; break;
            case "doDaylightCycle": this.liteoptimizer$doDaylightCycle = b; break;
            case "logAdminCommands": this.liteoptimizer$logAdminCommands = b; break;
            case "showDeathMessages": this.liteoptimizer$showDeathMessages = b; break;
            case "sendCommandFeedback": this.liteoptimizer$sendCommandFeedback = b; break;
            case "reducedDebugInfo": this.liteoptimizer$reducedDebugInfo = b; break;
            case "spectatorsGenerateChunks": this.liteoptimizer$spectatorsGenerateChunks = b; break;
            case "disableElytraMovementCheck": this.liteoptimizer$disableElytraMovementCheck = b; break;
            case "doWeatherCycle": this.liteoptimizer$doWeatherCycle = b; break;
            case "doLimitedCrafting": this.liteoptimizer$doLimitedCrafting = b; break;
            case "announceAdvancements": this.liteoptimizer$announceAdvancements = b; break;
            default: matchedBool = false; break;
        }
        if (!matchedBool) {
            if (b) {
                this.liteoptimizer$otherBools.put(key, Boolean.TRUE);
            } else {
                this.liteoptimizer$otherBools.remove(key);
            }
        }

        boolean matchedInt = true;
        switch (key) {
            case "randomTickSpeed": this.liteoptimizer$randomTickSpeed = n; break;
            case "spawnRadius": this.liteoptimizer$spawnRadius = n; break;
            case "maxEntityCramming": this.liteoptimizer$maxEntityCramming = n; break;
            case "maxCommandChainLength": this.liteoptimizer$maxCommandChainLength = n; break;
            default: matchedInt = false; break;
        }
        if (!matchedInt) {
            if (matchedBool && n == (b ? 1 : 0)) {
                if (!this.liteoptimizer$otherInts.isEmpty()) {
                    this.liteoptimizer$otherInts.remove(key);
                }
            } else if (n != 0) {
                this.liteoptimizer$otherInts.put(key, Integer.valueOf(n));
            } else if (!this.liteoptimizer$otherInts.isEmpty()) {
                this.liteoptimizer$otherInts.remove(key);
            }
        }
    }

    @Inject(method = "addGameRule", at = @At("RETURN"))
    private void liteoptimizer$onAddRule(String key, String value, GameRules.ValueType type, CallbackInfo ci) {
        this.liteoptimizer$updateCache(key, value);
    }

    @Inject(method = "setOrCreateGameRule", at = @At("HEAD"))
    private void liteoptimizer$onSetRuleHead(String key, String ruleValue, CallbackInfo ci) {
        if (ruleValue == null && key != null) {
            this.liteoptimizer$updateCache(key, null);
        }
    }

    @Inject(method = "setOrCreateGameRule", at = @At("RETURN"))
    private void liteoptimizer$onSetRule(String key, String ruleValue, CallbackInfo ci) {
        this.liteoptimizer$updateCache(key, ruleValue);
    }

    @Inject(method = "getBoolean", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getBooleanFast(String name, CallbackInfoReturnable<Boolean> cir) {
        if (name == null) {
            return;
        }
        switch (name) {
            case "doFireTick": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doFireTick)); return;
            case "mobGriefing": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$mobGriefing)); return;
            case "keepInventory": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$keepInventory)); return;
            case "doMobSpawning": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doMobSpawning)); return;
            case "doMobLoot": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doMobLoot)); return;
            case "doTileDrops": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doTileDrops)); return;
            case "doEntityDrops": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doEntityDrops)); return;
            case "commandBlockOutput": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$commandBlockOutput)); return;
            case "naturalRegeneration": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$naturalRegeneration)); return;
            case "doDaylightCycle": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doDaylightCycle)); return;
            case "logAdminCommands": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$logAdminCommands)); return;
            case "showDeathMessages": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$showDeathMessages)); return;
            case "sendCommandFeedback": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$sendCommandFeedback)); return;
            case "reducedDebugInfo": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$reducedDebugInfo)); return;
            case "spectatorsGenerateChunks": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$spectatorsGenerateChunks)); return;
            case "disableElytraMovementCheck": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$disableElytraMovementCheck)); return;
            case "doWeatherCycle": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doWeatherCycle)); return;
            case "doLimitedCrafting": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$doLimitedCrafting)); return;
            case "announceAdvancements": cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$announceAdvancements)); return;
            default:
                Boolean val = this.liteoptimizer$otherBools.get(name);
                cir.setReturnValue(val != null ? val : Boolean.FALSE);
        }
    }

    @Inject(method = "getInt", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getIntFast(String name, CallbackInfoReturnable<Integer> cir) {
        if (name == null) {
            return;
        }
        switch (name) {
            case "randomTickSpeed": cir.setReturnValue(Integer.valueOf(this.liteoptimizer$randomTickSpeed)); return;
            case "spawnRadius": cir.setReturnValue(Integer.valueOf(this.liteoptimizer$spawnRadius)); return;
            case "maxEntityCramming": cir.setReturnValue(Integer.valueOf(this.liteoptimizer$maxEntityCramming)); return;
            case "maxCommandChainLength": cir.setReturnValue(Integer.valueOf(this.liteoptimizer$maxCommandChainLength)); return;
            default:
                Integer val = this.liteoptimizer$otherInts.isEmpty() ? null : this.liteoptimizer$otherInts.get(name);
                if (val != null) {
                    cir.setReturnValue(val);
                    return;
                }
                boolean b;
                switch (name) {
                    case "doFireTick": b = this.liteoptimizer$doFireTick; break;
                    case "mobGriefing": b = this.liteoptimizer$mobGriefing; break;
                    case "keepInventory": b = this.liteoptimizer$keepInventory; break;
                    case "doMobSpawning": b = this.liteoptimizer$doMobSpawning; break;
                    case "doMobLoot": b = this.liteoptimizer$doMobLoot; break;
                    case "doTileDrops": b = this.liteoptimizer$doTileDrops; break;
                    case "doEntityDrops": b = this.liteoptimizer$doEntityDrops; break;
                    case "commandBlockOutput": b = this.liteoptimizer$commandBlockOutput; break;
                    case "naturalRegeneration": b = this.liteoptimizer$naturalRegeneration; break;
                    case "doDaylightCycle": b = this.liteoptimizer$doDaylightCycle; break;
                    case "logAdminCommands": b = this.liteoptimizer$logAdminCommands; break;
                    case "showDeathMessages": b = this.liteoptimizer$showDeathMessages; break;
                    case "sendCommandFeedback": b = this.liteoptimizer$sendCommandFeedback; break;
                    case "reducedDebugInfo": b = this.liteoptimizer$reducedDebugInfo; break;
                    case "spectatorsGenerateChunks": b = this.liteoptimizer$spectatorsGenerateChunks; break;
                    case "disableElytraMovementCheck": b = this.liteoptimizer$disableElytraMovementCheck; break;
                    case "doWeatherCycle": b = this.liteoptimizer$doWeatherCycle; break;
                    case "doLimitedCrafting": b = this.liteoptimizer$doLimitedCrafting; break;
                    case "announceAdvancements": b = this.liteoptimizer$announceAdvancements; break;
                    default:
                        cir.setReturnValue(Integer.valueOf(0));
                        return;
                }
                cir.setReturnValue(Integer.valueOf(b ? 1 : 0));
        }
    }
}
