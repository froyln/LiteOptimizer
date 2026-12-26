package dev.froyln.liteoptimizer.render;

import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.ITickableSound;
import net.minecraft.client.audio.Sound;
import net.minecraft.util.SoundCategory;

/**
 * Drops non-streaming, non-repeating linear-attenuated sounds that lie strictly outside their
 * audible attenuation radius (plus 1-block safety margin) before UUID generation and OpenAL
 * queueing on Paulscode's sound thread.
 */
public final class SoundDistanceCuller {
    private SoundDistanceCuller() {
    }

    public static boolean shouldCullLinear(
            double sx, double sy, double sz,
            float volume,
            double lx, double ly, double lz) {
        float attenuation = volume > 1.0F ? 16.0F * volume : 16.0F;
        float cutoff = attenuation + 1.0F;
        double dx = sx - lx;
        double dy = sy - ly;
        double dz = sz - lz;
        return dx * dx + dy * dy + dz * dz > (double) cutoff * (double) cutoff;
    }

    public static boolean shouldCull(
            ISound sound,
            double listenerX,
            double listenerY,
            double listenerZ,
            boolean listenerValid) {
        if (!listenerValid || sound == null || sound.canRepeat() || sound instanceof ITickableSound) {
            return false;
        }
        if (sound.getAttenuationType() != ISound.AttenuationType.LINEAR) {
            return false;
        }
        SoundCategory category = sound.getCategory();
        if (category == SoundCategory.MUSIC
                || category == SoundCategory.RECORDS
                || category == SoundCategory.MASTER
                || category == SoundCategory.AMBIENT) {
            return false;
        }
        Sound backing = sound.getSound();
        if (backing == null || backing.isStreaming()) {
            return false;
        }
        return shouldCullLinear(
                sound.getXPosF(),
                sound.getYPosF(),
                sound.getZPosF(),
                sound.getVolume(),
                listenerX,
                listenerY,
                listenerZ);
    }
}
