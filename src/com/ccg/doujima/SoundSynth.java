package com.ccg.doujima;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Procedural 22.05 kHz PCM sound synthesizer & Samsung S23 haptic mirror.
 * Zero external audio assets needed; routes cleanly to phone speakers or BT speaker.
 */
public final class SoundSynth {

    private static final int SAMPLE_RATE = 22050;

    private final Vibrator vibrator;
    private final ExecutorService audioPool = Executors.newSingleThreadExecutor();
    private final short[] pcmLub;
    private final short[] pcmDub;
    private final short[] pcmClash;
    private final short[] pcmOverdrive;
    private final short[] pcmIgniteOn;
    private final short[] pcmIgniteOff;

    public SoundSynth(Context ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = (vm != null) ? vm.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        }
        pcmLub       = genHeartThump(0.145, 62.0, 34.0, 0.78);
        pcmDub       = genHeartThump(0.185, 78.0, 38.0, 0.96);
        pcmClash     = genMetallicClash(0.36);
        pcmOverdrive = genSurgeSweep(0.45, 85.0, 195.0, 0.72);
        pcmIgniteOn  = genSurgeSweep(0.34, 70.0, 260.0, 0.65);
        pcmIgniteOff = genSurgeSweep(0.32, 220.0, 52.0, 0.58);
    }

    private static short[] genHeartThump(double durSec, double fStart, double fEnd, double gain) {
        int n = (int) (SAMPLE_RATE * durSec);
        short[] out = new short[n];
        double phase = 0.0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double freq = fStart + (fEnd - fStart) * t;
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double env = Math.sin(Math.min(1.0, t / 0.14) * Math.PI * 0.5) * Math.exp(-t * 5.2);
            double wave = Math.sin(phase) + 0.35 * Math.sin(phase * 2.0);
            double s = Math.max(-1.0, Math.min(1.0, wave * env * gain));
            out[i] = (short) (s * 31000.0);
        }
        return out;
    }

    private static short[] genMetallicClash(double durSec) {
        int n = (int) (SAMPLE_RATE * durSec);
        short[] out = new short[n];
        Random rng = new Random(0xD0011A);
        double[] freqs = {310.0, 645.0, 1180.0, 1940.0, 2860.0};
        double[] amps  = {0.42,  0.34,   0.26,   0.18,   0.12};
        for (int i = 0; i < n; i++) {
            double t = (double) i / SAMPLE_RATE;
            double tn = (double) i / n;
            double ring = 0.0;
            for (int k = 0; k < freqs.length; k++) {
                double decay = Math.exp(-t * (6.0 + k * 3.5));
                ring += amps[k] * decay * Math.sin(2.0 * Math.PI * freqs[k] * t);
            }
            double crack = (rng.nextDouble() * 2.0 - 1.0) * Math.exp(-tn * 22.0) * 0.65;
            double s = Math.max(-1.0, Math.min(1.0, (ring + crack) * 0.92));
            out[i] = (short) (s * 31000.0);
        }
        return out;
    }

    private static short[] genSurgeSweep(double durSec, double fStart, double fEnd, double gain) {
        int n = (int) (SAMPLE_RATE * durSec);
        short[] out = new short[n];
        double phase = 0.0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double freq = fStart + (fEnd - fStart) * t;
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double env = Math.sin(t * Math.PI);
            double wave = 0.65 * Math.sin(phase) + 0.25 * Math.sin(phase * 1.5) + 0.15 * Math.sin(phase * 3.0);
            double s = Math.max(-1.0, Math.min(1.0, wave * env * gain));
            out[i] = (short) (s * 30000.0);
        }
        return out;
    }

    private void playPcmAsync(short[] pcm) {
        audioPool.execute(() -> {
            AudioTrack track = null;
            try {
                int byteLen = pcm.length * 2;
                int minBuf = AudioTrack.getMinBufferSize(
                        SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(Math.max(byteLen, minBuf))
                        .build();
                track.write(pcm, 0, pcm.length);
                track.play();
                long waitMs = (long) ((pcm.length * 1000.0) / SAMPLE_RATE) + 35L;
                Thread.sleep(waitMs);
            } catch (Exception ignored) {
            } finally {
                if (track != null) {
                    try { track.stop(); } catch (Exception ignored) {}
                    try { track.release(); } catch (Exception ignored) {}
                }
            }
        });
    }

    private void vibrate(long ms, int amplitude) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amplitude))));
        } catch (Exception ignored) {
        }
    }

    public void triggerLub(boolean sound, boolean haptic) {
        if (sound) playPcmAsync(pcmLub);
        if (haptic) vibrate(34, 150);
    }

    public void triggerDub(boolean sound, boolean haptic) {
        if (sound) playPcmAsync(pcmDub);
        if (haptic) vibrate(52, 225);
    }

    public void triggerClash(boolean sound, boolean haptic) {
        if (sound) playPcmAsync(pcmClash);
        if (haptic) vibrate(115, 255);
    }

    public void triggerOverdrive(boolean sound, boolean haptic) {
        if (sound) playPcmAsync(pcmOverdrive);
        if (haptic) vibrate(140, 210);
    }

    public void triggerPower(boolean on, boolean sound, boolean haptic) {
        if (sound) playPcmAsync(on ? pcmIgniteOn : pcmIgniteOff);
        if (haptic) vibrate(on ? 70 : 45, on ? 185 : 110);
    }

    public void shutdown() {
        audioPool.shutdownNow();
    }
}
