package com.pixelreveal.batch;

import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.rendering.FrameRenderer;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Contact sheet PNG: initial, 25%, 50%, 75%, complete, reveal, celebration, outro.
 * Logic extracted from {@code DinosaurChallengeDeliverableTest.writeContactSheet}.
 */
@Service
public class ContactSheetService {
    public static final List<String> LABELS = List.of(
            "Initial", "25%", "50%", "75%", "Complete", "Reveal", "Celebrate", "Outro");

    private final FrameRenderer frames;

    public ContactSheetService(FrameRenderer frames) {
        this.frames = frames;
    }

    /** One labelled contact-sheet frame. */
    public record Stage(String label, long timeMs) {}

    public void write(Project project, Timeline timeline, ChannelProfile profile, Path out) throws IOException {
        Challenge challenge = project.challenges.getFirst();
        List<Stage> stages = stages(timeline);
        int cols = stages.size() > 8 ? 6 : 4;
        int rows = (stages.size() + cols - 1) / cols;
        int aspectW = Math.max(1, project.video.width);
        int aspectH = Math.max(1, project.video.height);
        int thumbH = 384;
        int thumbW = Math.max(64, (int) Math.round(thumbH * (aspectW / (double) aspectH)));
        int pad = 12;
        int labelH = 28;
        BufferedImage sheet = new BufferedImage(
                cols * (thumbW + pad) + pad,
                rows * (thumbH + labelH + pad) + pad,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        try {
            g.setColor(new Color(0x0F, 0x17, 0x2A));
            g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setFont(new Font("SansSerif", Font.BOLD, 16));
            for (int i = 0; i < stages.size(); i++) {
                long t = stages.get(i).timeMs();
                Set<String> painted = frames.paintedAt(timeline, challenge.id, t);
                BufferedImage frame = frames.renderFrame(project, challenge, timeline, t, profile, painted);
                int x = pad + (i % cols) * (thumbW + pad);
                int y = pad + (i / cols) * (thumbH + labelH + pad);
                g.drawImage(frame, x, y, thumbW, thumbH, null);
                g.setColor(Color.WHITE);
                g.drawString(stages.get(i).label() + " @" + (t / 1000.0) + "s", x, y + thumbH + 20);
            }
        } finally {
            g.dispose();
        }
        OutputFilePolicy.writeAtomically(out, tmp -> {
            if (!ImageIO.write(sheet, "PNG", tmp.toFile())) {
                throw new IOException("No PNG writer available");
            }
        });
    }

    /**
     * Classic timelines: the eight {@link #LABELS}. Timelines with the original-artwork finale: initial, 10/25/50/75/100%
     * painted, first clue, transformation midpoint, original artwork, answer, celebration and outro.
     */
    public static List<Stage> stages(Timeline timeline) {
        if (timeline.events.stream().noneMatch(e -> e.type == EventType.PIXEL_ART_COMPLETED)) {
            List<Long> times = sampleTimes(timeline);
            List<Stage> out = new ArrayList<>();
            for (int i = 0; i < times.size(); i++) out.add(new Stage(LABELS.get(i), times.get(i)));
            return out;
        }
        List<Long> paints = timeline.events.stream().filter(e -> e.type == EventType.CELL_PAINTED)
                .map(e -> e.timestampMs).sorted().toList();
        long limit = Math.max(0, timeline.durationMs - 1);
        List<Stage> out = new ArrayList<>();
        out.add(new Stage("Initial", 200));
        for (int pct : new int[]{10, 25, 50, 75}) {
            long t = paints.isEmpty() ? 0 : paints.get(Math.max(0, paints.size() * pct / 100 - 1));
            out.add(new Stage(pct + "%", t + 40));
        }
        out.add(new Stage("100%", first(timeline, EventType.PIXEL_ART_COMPLETED, limit) + 150));
        timeline.events.stream().filter(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED && e.visual.get("clueNumber") != null)
                .findFirst().ifPresent(e -> out.add(new Stage("Clue", e.timestampMs + 500)));
        TimelineEvent transition = timeline.events.stream()
                .filter(e -> e.type == EventType.FINAL_REVEAL_TRANSITION_STARTED).findFirst().orElse(null);
        if (transition != null) out.add(new Stage("Transform", transition.timestampMs + Math.max(1, transition.durationMs) / 2));
        out.add(new Stage("Original", first(timeline, EventType.ORIGINAL_ARTWORK_DISPLAYED, limit) + 300));
        out.add(new Stage("Answer", first(timeline, EventType.ANSWER_DISPLAYED, limit) + 500));
        out.add(new Stage("Celebrate", first(timeline, EventType.CELEBRATION_STARTED, limit) + 600));
        out.add(new Stage("Outro", Math.max(0, timeline.durationMs - 400)));
        return out.stream().map(s -> new Stage(s.label(), Math.max(0, Math.min(limit, s.timeMs())))).toList();
    }

    private static long first(Timeline timeline, EventType type, long fallback) {
        return timeline.events.stream().filter(e -> e.type == type).mapToLong(e -> e.timestampMs).min().orElse(fallback);
    }

    /** Eight sample times matching {@link #LABELS}. */
    public static List<Long> sampleTimes(Timeline timeline) {
        long paintStart = 0;
        long paintEnd = timeline.durationMs;
        int paintTotal = 0;
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.CELL_PAINTED) {
                if (paintTotal == 0) paintStart = e.timestampMs;
                paintEnd = e.timestampMs;
                paintTotal++;
            }
        }
        long t25 = paintStart;
        long t50 = paintStart;
        long t75 = paintStart;
        int seen = 0;
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.CELL_PAINTED) continue;
            seen++;
            if (seen == Math.max(1, paintTotal * 25 / 100)) t25 = e.timestampMs;
            if (seen == Math.max(1, paintTotal * 50 / 100)) t50 = e.timestampMs;
            if (seen == Math.max(1, paintTotal * 75 / 100)) t75 = e.timestampMs;
        }
        long reveal = timeline.durationMs - 2_000;
        long celebrate = timeline.durationMs - 1_200;
        long outro = Math.max(0, timeline.durationMs - 400);
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.ANSWER_DISPLAYED) reveal = e.timestampMs + 400;
            if (e.type == EventType.CELEBRATION_STARTED) celebrate = e.timestampMs + 300;
            if (e.type == EventType.OUTRO_STARTED || e.type == EventType.ENGAGEMENT_DISPLAYED) {
                outro = e.timestampMs + 200;
            }
        }
        long limit = Math.max(0, timeline.durationMs - 1);
        List<Long> times = new ArrayList<>();
        times.add(200L);
        times.add(t25);
        times.add(t50);
        times.add(t75);
        times.add(paintEnd + 100);
        times.add(reveal);
        times.add(celebrate);
        times.add(outro);
        return times.stream().map(t -> Math.max(0, Math.min(limit, t))).toList();
    }
}
