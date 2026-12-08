package com.pixelreveal.audio;

import com.pixelreveal.project.model.ProjectModels.SoundType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProceduralSoundGeneratorTest {
    @Test
    void generatesWavBytes() {
        ProceduralSoundGenerator gen = new ProceduralSoundGenerator();
        byte[] pcm = gen.generatePcm(SoundType.BUBBLE_POP, 1.0, 0.7, 1L);
        assertTrue(pcm.length > 100);
        byte[] wav = gen.wrapWav(pcm);
        assertEquals('R', wav[0]);
        assertEquals('I', wav[1]);
        assertEquals('F', wav[2]);
        assertEquals('F', wav[3]);
    }
}
