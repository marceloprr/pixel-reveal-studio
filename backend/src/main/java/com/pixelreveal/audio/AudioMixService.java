package com.pixelreveal.audio;

import com.pixelreveal.project.model.ProjectModels.SoundType;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
public class AudioMixService {
    private final ProceduralSoundGenerator sounds;

    public AudioMixService(ProceduralSoundGenerator sounds) {
        this.sounds = sounds;
    }

    public Path mixTimeline(Timeline timeline, Path outputWav, int throttleMs) throws IOException {
        int totalSamples = (int) ((timeline.durationMs / 1000.0) * ProceduralSoundGenerator.SAMPLE_RATE) + (int) ProceduralSoundGenerator.SAMPLE_RATE;
        float[] mix = new float[totalSamples];
        long lastSoundMs = -10_000;
        for (TimelineEvent event : timeline.events) {
            if (event.type != EventType.SOUND_PLAYED && event.type != EventType.CELL_PAINTED
                    && event.type != EventType.CELEBRATION_STARTED && event.type != EventType.COLOR_GROUP_COMPLETED) {
                continue;
            }
            if (event.soundId == null) continue;
            if (event.type == EventType.CELL_PAINTED || event.type == EventType.SOUND_PLAYED) {
                if (event.timestampMs - lastSoundMs < throttleMs) {
                    continue;
                }
                lastSoundMs = event.timestampMs;
            }
            SoundType type;
            try {
                type = SoundType.valueOf(event.soundId);
            } catch (Exception e) {
                type = SoundType.BUBBLE_POP;
            }
            double volume = asDouble(event.audio.get("volume"), 0.7);
            double pitch = asDouble(event.audio.get("pitch"), 1.0);
            double pitchVar = asDouble(event.audio.get("pitchVariation"), 0.1);
            double volVar = asDouble(event.audio.get("volumeVariation"), 0.05);
            long seed = (long) asDouble(event.audio.get("seed"), event.timestampMs);
            java.util.Random rnd = new java.util.Random(seed);
            pitch *= 1.0 + (rnd.nextDouble() * 2 - 1) * pitchVar;
            volume *= 1.0 + (rnd.nextDouble() * 2 - 1) * volVar;
            if (event.type == EventType.CELEBRATION_STARTED) type = SoundType.CELEBRATION;
            if (event.type == EventType.COLOR_GROUP_COMPLETED) type = SoundType.COLOR_COMPLETE;
            byte[] pcm = sounds.generatePcm(type, pitch, volume, seed);
            int start = (int) ((event.timestampMs / 1000.0) * ProceduralSoundGenerator.SAMPLE_RATE);
            overlay(mix, pcm, start);
        }
        normalize(mix, 0.92f);
        byte[] pcm16 = toPcm16(mix);
        sounds.writeWav(outputWav, pcm16);
        return outputWav;
    }

    private void overlay(float[] mix, byte[] pcm, int startSample) {
        ByteBuffer buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int i = 0;
        while (buf.remaining() >= 2) {
            short s = buf.getShort();
            int idx = startSample + i;
            if (idx >= 0 && idx < mix.length) {
                mix[idx] += s / 32768f;
            }
            i++;
        }
    }

    private void normalize(float[] mix, float peakTarget) {
        float peak = 0;
        for (float v : mix) peak = Math.max(peak, Math.abs(v));
        if (peak <= peakTarget || peak == 0) return;
        float scale = peakTarget / peak;
        for (int i = 0; i < mix.length; i++) mix[i] *= scale;
    }

    private byte[] toPcm16(float[] mix) {
        byte[] out = new byte[mix.length * 2];
        for (int i = 0; i < mix.length; i++) {
            float clipped = Math.max(-1f, Math.min(1f, mix[i]));
            short s = (short) (clipped * Short.MAX_VALUE);
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        return out;
    }

    private double asDouble(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s); } catch (Exception ignored) {}
        }
        return def;
    }

    public List<String> listSoundTypes() {
        List<String> list = new ArrayList<>();
        for (SoundType t : SoundType.values()) list.add(t.name());
        return list;
    }
}
