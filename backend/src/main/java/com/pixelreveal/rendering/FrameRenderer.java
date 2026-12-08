package com.pixelreveal.rendering;

import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.project.model.ProjectModels;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.stereotype.Service;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class FrameRenderer {

    public BufferedImage renderFrame(Project project, Challenge challenge, Timeline timeline, long timeMs,
                                     ChannelProfile profile, Set<String> paintedKeys) {
        int w = project.video.width;
        int h = project.video.height;
        BufferedImage frame = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = frame.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        paintBackground(g, w, h, project.video.backgroundColor);

        int gridSize = (int) (Math.min(w, h) * project.video.gridScale);
        int cell = Math.max(4, gridSize / Math.max(challenge.grid.width, challenge.grid.height));
        int gridW = cell * challenge.grid.width;
        int gridH = cell * challenge.grid.height;
        int gx = (w - gridW) / 2;
        int gy = (int) (h * 0.22);

        drawGrid(g, challenge, paintedKeys, gx, gy, cell, project.video);
        drawPalette(g, challenge, paintedKeys, w, h, project.video);
        drawOverlayText(g, timeline, timeMs, w, h, profile);
        drawProgress(g, challenge, paintedKeys, w, h);
        drawCelebration(g, timeline, timeMs, w, h);

        if (project.video.showWatermark && profile != null) {
            g.setFont(new Font("SansSerif", Font.BOLD, 28));
            g.setColor(new Color(255, 255, 255, 140));
            g.drawString(profile.name, 48, h - 64);
        }

        g.dispose();
        return frame;
    }

    public Set<String> paintedAt(Timeline timeline, String challengeId, long timeMs) {
        Set<String> set = new HashSet<>();
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type == EventType.CELL_PAINTED && challengeIdEquals(e.challengeId, challengeId) && e.row != null && e.col != null) {
                set.add(e.row + ":" + e.col);
            }
        }
        return set;
    }

    public Challenge challengeAt(Project project, Timeline timeline, long timeMs) {
        String id = null;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type == EventType.CHALLENGE_STARTED) id = e.challengeId;
        }
        if (id == null && !project.challenges.isEmpty()) return project.challenges.getFirst();
        for (Challenge c : project.challenges) {
            if (c.id.equals(id)) return c;
        }
        return project.challenges.isEmpty() ? null : project.challenges.getFirst();
    }

    private void paintBackground(Graphics2D g, int w, int h, String hex) {
        Color c = decode(hex, new Color(15, 23, 42));
        GradientPaint gp = new GradientPaint(0, 0, c.brighter(), 0, h, c.darker());
        g.setPaint(gp);
        g.fillRect(0, 0, w, h);
        // subtle vignette-like corners
        g.setColor(new Color(0, 0, 0, 40));
        g.fillRect(0, 0, w, 80);
        g.fillRect(0, h - 120, w, 120);
    }

    private void drawGrid(Graphics2D g, Challenge challenge, Set<String> painted, int gx, int gy, int cell, VideoSettings video) {
        g.setColor(new Color(15, 23, 42, 180));
        g.fillRoundRect(gx - 16, gy - 16, challenge.grid.width * cell + 32, challenge.grid.height * cell + 32, 24, 24);

        Font numberFont = new Font("SansSerif", Font.BOLD, Math.max(10, cell / 2));
        g.setFont(numberFont);
        FontMetrics fm = g.getFontMetrics();
        Color uncolored = decode(video.uncoloredBackground, new Color(30, 41, 59));
        Color numberColor = decode(video.numberColor, new Color(148, 163, 184));
        Color border = decode(video.gridBorderColor, new Color(51, 65, 85));

        for (PixelCell cellData : challenge.grid.cells) {
            if (!cellData.paintable) continue;
            int x = gx + cellData.col * cell;
            int y = gy + cellData.row * cell;
            String key = cellData.row + ":" + cellData.col;
            boolean isPainted = painted.contains(key);
            if (isPainted) {
                g.setColor(decode(cellData.finalColor, Color.GRAY));
                g.fillRect(x, y, cell, cell);
            } else {
                g.setColor(uncolored);
                g.fillRect(x, y, cell, cell);
                if (video.showNumbers) {
                    g.setColor(numberColor);
                    String n = String.valueOf(cellData.colorNumber);
                    int tx = x + (cell - fm.stringWidth(n)) / 2;
                    int ty = y + (cell + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(n, tx, ty);
                }
            }
            if (video.showGrid) {
                g.setColor(border);
                g.drawRect(x, y, cell - 1, cell - 1);
            }
        }
    }

    private void drawPalette(Graphics2D g, Challenge challenge, Set<String> painted, int w, int h, VideoSettings video) {
        if (!video.showPalette) return;
        Map<String, Integer> paintedCounts = new HashMap<>();
        for (PixelCell cell : challenge.grid.cells) {
            if (!cell.paintable) continue;
            if (painted.contains(cell.row + ":" + cell.col)) {
                paintedCounts.merge(cell.colorId, 1, Integer::sum);
            }
        }
        int box = 44;
        int gap = 12;
        int totalW = challenge.palette.colors.size() * (box + gap) - gap;
        int x0 = (w - totalW) / 2;
        int y0 = h - 220;
        g.setFont(new Font("SansSerif", Font.BOLD, 18));
        for (int i = 0; i < challenge.palette.colors.size(); i++) {
            PaletteColor pc = challenge.palette.colors.get(i);
            int x = x0 + i * (box + gap);
            g.setColor(decode(pc.hex, Color.GRAY));
            g.fill(new RoundRectangle2D.Float(x, y0, box, box, 10, 10));
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(pc.number), x + 14, y0 + 28);
            int done = paintedCounts.getOrDefault(pc.id, 0);
            boolean complete = done >= pc.cellCount && pc.cellCount > 0;
            if (complete) {
                g.setColor(new Color(74, 222, 128));
                g.setStroke(new BasicStroke(3f));
                g.draw(new RoundRectangle2D.Float(x - 2, y0 - 2, box + 4, box + 4, 12, 12));
                g.setStroke(new BasicStroke(1f));
            }
        }
    }

    private void drawOverlayText(Graphics2D g, Timeline timeline, long timeMs, int w, int h, ChannelProfile profile) {
        TimelineEvent active = null;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.text == null || e.text.isBlank()) continue;
            if (e.type == EventType.QUESTION_DISPLAYED || e.type == EventType.QUIZ_MESSAGE_DISPLAYED
                    || e.type == EventType.COUNTDOWN_STARTED || e.type == EventType.ANSWER_DISPLAYED
                    || e.type == EventType.CELEBRATION_STARTED || e.type == EventType.ENGAGEMENT_DISPLAYED
                    || e.type == EventType.INTRO_STARTED || e.type == EventType.OUTRO_STARTED) {
                if (e.durationMs == 0 || timeMs <= e.timestampMs + e.durationMs) {
                    active = e;
                }
            }
        }
        if (active == null) return;

        boolean big = active.type == EventType.ANSWER_DISPLAYED || active.type == EventType.CELEBRATION_STARTED;
        g.setFont(new Font("SansSerif", Font.BOLD, big ? 64 : 42));
        FontMetrics fm = g.getFontMetrics();
        String text = active.text;
        int tw = fm.stringWidth(text);
        int x = Math.max(40, (w - tw) / 2);
        int y = active.type == EventType.ENGAGEMENT_DISPLAYED || active.type == EventType.OUTRO_STARTED ? h - 280 : 140;

        g.setColor(new Color(0, 0, 0, 140));
        g.fillRoundRect(x - 28, y - fm.getAscent() - 16, tw + 56, fm.getHeight() + 32, 24, 24);
        Color accent = profile != null ? decode(profile.primaryColor, new Color(56, 189, 248)) : new Color(56, 189, 248);
        g.setColor(accent);
        g.drawString(text, x, y);
    }

    private void drawProgress(Graphics2D g, Challenge challenge, Set<String> painted, int w, int h) {
        int total = (int) challenge.grid.cells.stream().filter(c -> c.paintable).count();
        int done = painted.size();
        double pct = total == 0 ? 0 : (double) done / total;
        int barW = (int) (w * 0.7);
        int barH = 14;
        int x = (w - barW) / 2;
        int y = h - 150;
        g.setColor(new Color(30, 41, 59));
        g.fillRoundRect(x, y, barW, barH, 10, 10);
        g.setColor(new Color(56, 189, 248));
        g.fillRoundRect(x, y, (int) (barW * pct), barH, 10, 10);
        g.setFont(new Font("SansSerif", Font.PLAIN, 22));
        g.setColor(Color.WHITE);
        g.drawString((int) (pct * 100) + "%", x + barW + 16, y + 12);
    }

    private void drawCelebration(Graphics2D g, Timeline timeline, long timeMs, int w, int h) {
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.CELEBRATION_STARTED) continue;
            if (timeMs < e.timestampMs || timeMs > e.timestampMs + e.durationMs) continue;
            double progress = (timeMs - e.timestampMs) / (double) Math.max(1, e.durationMs);
            java.util.Random rnd = new java.util.Random(e.timestampMs);
            for (int i = 0; i < 60; i++) {
                int x = rnd.nextInt(w);
                int y = (int) (h * (0.15 + progress * 0.7) + rnd.nextInt(80) - 40);
                g.setColor(new Color(rnd.nextInt(255), rnd.nextInt(255), rnd.nextInt(255), 200));
                g.fillOval(x, y, 10 + rnd.nextInt(10), 10 + rnd.nextInt(10));
            }
        }
    }

    private boolean challengeIdEquals(String a, String b) {
        if (a == null || b == null) return a == b;
        return a.equals(b);
    }

    private Color decode(String hex, Color fallback) {
        try {
            if (hex == null) return fallback;
            if (hex.length() == 9 && hex.startsWith("#")) {
                int a = Integer.parseInt(hex.substring(1, 3), 16);
                int r = Integer.parseInt(hex.substring(3, 5), 16);
                int g = Integer.parseInt(hex.substring(5, 7), 16);
                int b = Integer.parseInt(hex.substring(7, 9), 16);
                return new Color(r, g, b, a);
            }
            return Color.decode(hex.length() > 7 ? hex.substring(0, 7) : hex);
        } catch (Exception e) {
            return fallback;
        }
    }
}
