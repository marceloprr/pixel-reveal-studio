package com.pixelreveal.rendering;

import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.theme.SceneThemePalette;
import com.pixelreveal.theme.SeasonalTheme;
import com.pixelreveal.theme.SeasonalThemes;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class FrameRenderer {
    private BufferedImage cachedBg;
    private int cachedBgW;
    private int cachedBgH;
    private long cachedBgBucket = Long.MIN_VALUE;
    private String cachedBgTheme;

    private final OriginalArtworkService originals;
    private final LocalizationService localization;
    private BufferedImage scaledOriginal;
    private BufferedImage scaledOriginalSource;

    public FrameRenderer() {
        this(null, null);
    }

    @Autowired
    public FrameRenderer(OriginalArtworkService originals, LocalizationService localization) {
        this.originals = originals;
        this.localization = localization != null ? localization : new LocalizationService();
    }

    /** Challenges configured with a reveal mode or final reveal use the difficulty-preset scene. */
    static boolean isStudio(Challenge c) {
        return c != null && (c.revealMode != null || c.finalReveal != null);
    }

    public BufferedImage renderFrame(Project project, Challenge challenge, Timeline timeline, long timeMs,
                                     ChannelProfile profile, Set<String> paintedKeys) {
        if (isStudio(challenge) && challenge.grid != null) {
            return renderStudioFrame(project, challenge, timeline, timeMs, profile, paintedKeys);
        }
        int w = project.video.width;
        int h = project.video.height;
        BufferedImage frame = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = frame.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        boolean revealScene = isRevealScene(timeline, timeMs);
        boolean showPalette = project.video.showPalette && !revealScene;
        boolean showProgress = project.video.showProgressBar && !revealScene;
        VideoSceneTheme.Layout layout = VideoSceneTheme.layout(w, h, showPalette, showProgress);
        String language = timeline != null && timeline.language != null ? timeline.language : "en-US";
        SeasonalTheme theme = SeasonalThemes.resolve(project.sceneTheme);
        SceneThemePalette palette = theme.palette();

        // Reuse sky/leaf backdrop for ~250ms buckets so exports stay snappy.
        long bgBucket = timeMs / 250;
        String themeKey = theme.id().wireName();
        if (cachedBg == null || cachedBgW != w || cachedBgH != h || cachedBgBucket != bgBucket
                || !themeKey.equals(cachedBgTheme)) {
            cachedBg = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
            Graphics2D bg = cachedBg.createGraphics();
            bg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            theme.paintBackground(bg, layout, timeMs);
            bg.dispose();
            cachedBgW = w;
            cachedBgH = h;
            cachedBgBucket = bgBucket;
            cachedBgTheme = themeKey;
        }
        g.drawImage(cachedBg, 0, 0, null);
        if (revealScene) {
            drawRevealHeader(g, layout, language, timeMs, timeline, palette);
        } else {
            drawHeader(g, layout, language, timeMs, timeline, palette);
        }

        String activeColorId = activeColorId(timeline, challenge.id, timeMs);
        Map<String, Integer> paintedCounts = paintedCounts(challenge, paintedKeys);
        if (showPalette) {
            drawPalette(g, layout, challenge, paintedCounts, activeColorId, timeMs);
        }

        double gridScale = revealScene ? Math.min(1.0, Math.max(0.92, project.video.gridScale + 0.06)) : project.video.gridScale;
        BoardGeom board = fitBoard(layout, challenge, gridScale);
        boolean celebrating = isCelebrating(timeline, timeMs);
        TimelineEvent pauseMsg = softPauseEvent(timeline, timeMs);
        double boardScale = celebrating ? 1.0 + 0.045 * bounce(timeMs / 180.0) : 1.0;
        if (revealScene) boardScale *= 1.06;
        if (pauseMsg != null && !revealScene) {
            boardScale *= 0.985;
        }
        if (revealScene) {
            drawRevealGlow(g, board, timeMs);
        }
        drawBoardFrame(g, board, boardScale, theme, timeMs);
        drawGrid(g, challenge, paintedKeys, board, project.video, boardScale, timeline, timeMs, revealScene);
        if (pauseMsg != null && !revealScene) {
            drawBoardDim(g, board, pauseMsg, timeMs);
        }
        theme.paintAmbientOverlays(g, layout,
                new Rectangle(board.gx - board.framePad, board.gy - board.framePad,
                        board.gridW + board.framePad * 2, board.gridH + board.framePad * 2),
                timeMs);

        if (showProgress) {
            drawProgress(g, layout, challenge, paintedKeys, timeMs, palette);
        }

        drawMessageArea(g, layout, timeline, timeMs, language, celebrating, theme);
        drawCelebrationFx(g, timeline, timeMs, w, h, palette);

        if (project.video.showWatermark && profile != null && profile.name != null) {
            g.setFont(FontRegistry.bodyBold(layout.s(22)));
            g.setColor(new Color(24, 49, 83, 110));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(profile.name, layout.safeSide(), h - layout.safeBottom() / 2 - fm.getDescent());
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

    // --- Background (seasonal themes own sky / scenery) -----------------------------

    private void drawCloud(Graphics2D g, int x, int y, int w, int h) {
        g.setColor(VideoSceneTheme.CLOUD);
        g.fillOval(x, y + h / 4, w / 2, h / 2);
        g.fillOval(x + w / 4, y, (int) (w * 0.55), (int) (h * 0.7));
        g.fillOval(x + w / 2, y + h / 5, w / 2, h / 2);
    }

    private void drawStar(Graphics2D g, double cx, double cy, double radius, Color color) {
        Path2D star = new Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double r = (i % 2 == 0) ? radius : radius * 0.42;
            double a = Math.toRadians(-90 + i * 36);
            double x = cx + Math.cos(a) * r;
            double y = cy + Math.sin(a) * r;
            if (i == 0) star.moveTo(x, y);
            else star.lineTo(x, y);
        }
        star.closePath();
        g.setColor(color);
        g.fill(star);
        g.setColor(new Color(24, 49, 83, 60));
        g.setStroke(new BasicStroke(Math.max(1f, (float) (radius * 0.08))));
        g.draw(star);
    }

    // --- Header ---------------------------------------------------------------------

    private void drawHeader(Graphics2D g, VideoSceneTheme.Layout layout, String language, long timeMs, Timeline timeline,
                            SceneThemePalette palette) {
        Rectangle zone = layout.header();
        String title = headerTitle(language, timeline, timeMs);
        int bannerH = Math.min(zone.height - layout.s(10), layout.s(158));
        int bannerW = Math.min(zone.width, layout.s(960));
        int bx = zone.x + (zone.width - bannerW) / 2;
        int by = zone.y + Math.max(layout.s(4), (zone.height - bannerH) / 2);

        g.setColor(new Color(24, 49, 83, 55));
        g.fillRoundRect(bx + layout.s(8), by + layout.s(12), bannerW, bannerH, layout.s(40), layout.s(40));

        GradientPaint candy = new GradientPaint(bx, by, palette.bannerStart(), bx + bannerW, by + bannerH, palette.bannerEnd());
        g.setPaint(candy);
        g.fillRoundRect(bx, by, bannerW, bannerH, layout.s(40), layout.s(40));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(7)));
        g.drawRoundRect(bx, by, bannerW, bannerH, layout.s(40), layout.s(40));
        g.setColor(new Color(255, 255, 255, 90));
        g.fillRoundRect(bx + layout.s(16), by + layout.s(12), bannerW - layout.s(32), layout.s(30), layout.s(18), layout.s(18));

        drawCloud(g, bx - layout.s(36), by + layout.s(40), layout.s(70), layout.s(36));
        drawCloud(g, bx + bannerW - layout.s(20), by + layout.s(18), layout.s(64), layout.s(32));
        drawOutlinedText(g, title, bx + bannerW / 2, by + bannerH / 2, layout.s(58), true, Color.WHITE, VideoSceneTheme.OUTLINE);

        drawStar(g, bx + layout.s(28), by + layout.s(22), layout.s(18) + 2 * bounce(timeMs / 200.0), VideoSceneTheme.GOLD);
        drawStar(g, bx + bannerW - layout.s(36), by + bannerH - layout.s(34), layout.s(16), Color.WHITE);
        drawPencil(g, bx + bannerW - layout.s(78), by + bannerH - layout.s(14), layout.s(58), timeMs);
        drawMiniBrush(g, bx + layout.s(48), by + bannerH - layout.s(18), layout.s(18));
    }

    private String headerTitle(String language, Timeline timeline, long timeMs) {
        boolean pt = language != null && language.toLowerCase().startsWith("pt");
        TimelineEvent active = activeTextEvent(timeline, timeMs);
        if (active != null) {
            if (active.type == EventType.ANSWER_DISPLAYED || active.type == EventType.CELEBRATION_STARTED) {
                return pt ? "PARABÉNS!" : "GREAT JOB!";
            }
            if (active.type == EventType.ENGAGEMENT_DISPLAYED || active.type == EventType.OUTRO_STARTED) {
                if (Boolean.TRUE.equals(active.visual.get("subscribeAnimation"))) {
                    return pt ? "INSCREVA-SE!" : "SUBSCRIBE!";
                }
                return pt ? "VOCÊ ACERTOU?" : "DID YOU GET IT?";
            }
        }
        // P0-A: one stable play header — theme-aware (seasonal mysteries must not say "Guess the Animal").
        String sceneTheme = timelineSceneTheme(timeline);
        String localized = localization.msg(language, "header.playTitle", sceneTheme);
        if (localized != null && !localized.isBlank()) {
            return localized;
        }
        return pt ? "ADIVINHE O ANIMAL!" : "GUESS THE ANIMAL!";
    }

    private static String timelineSceneTheme(Timeline timeline) {
        if (timeline == null || timeline.metadata == null) return "default";
        Object v = timeline.metadata.get("sceneTheme");
        return v == null || v.toString().isBlank() ? "default" : v.toString();
    }

    private void drawPencil(Graphics2D g, int x, int y, int len, long timeMs) {
        AffineTransform old = g.getTransform();
        g.translate(x, y);
        g.rotate(Math.toRadians(-28 + Math.sin(timeMs / 500.0) * 4));
        g.setColor(VideoSceneTheme.ORANGE);
        g.fillRoundRect(0, -len / 10, len * 2 / 3, len / 5, 6, 6);
        g.setColor(new Color(0xFF, 0xE0, 0x66));
        Path2D tip = new Path2D.Double();
        tip.moveTo(len * 2 / 3.0, -len / 10.0);
        tip.lineTo(len, 0);
        tip.lineTo(len * 2 / 3.0, len / 10.0);
        tip.closePath();
        g.fill(tip);
        g.setColor(VideoSceneTheme.OUTLINE);
        g.fillOval(len - 4, -3, 6, 6);
        g.setTransform(old);
    }

    // --- Palette --------------------------------------------------------------------

    /**
     * Swatches to draw. When {@code maxVisibleSwatches} is set and the palette is larger, show a window of
     * incomplete colors (active color first); completed colors are dropped first, and only used to fill
     * leftover slots near the end. Palette order is preserved.
     */
    static List<PaletteColor> visibleSwatches(Challenge challenge, Map<String, Integer> paintedCounts,
                                              String activeColorId) {
        List<PaletteColor> all = challenge.palette.colors;
        int max = challenge.maxVisibleSwatches;
        if (max <= 0 || all.size() <= max) return all;
        java.util.Set<PaletteColor> chosen = new java.util.LinkedHashSet<>();
        if (activeColorId != null) {
            for (PaletteColor pc : all) {
                if (activeColorId.equals(pc.id)) {
                    chosen.add(pc);
                    break;
                }
            }
        }
        for (PaletteColor pc : all) {
            if (chosen.size() >= max) break;
            boolean done = pc.cellCount > 0 && paintedCounts.getOrDefault(pc.id, 0) >= pc.cellCount;
            if (!done) chosen.add(pc);
        }
        // Fewer than `max` incomplete colors left: fill with the most recently completed ones.
        for (int i = all.size() - 1; i >= 0 && chosen.size() < max; i--) {
            chosen.add(all.get(i));
        }
        List<PaletteColor> out = new java.util.ArrayList<>(chosen.size());
        for (PaletteColor pc : all) {
            if (chosen.contains(pc)) out.add(pc);
        }
        return out;
    }

    private void drawPalette(Graphics2D g, VideoSceneTheme.Layout layout, Challenge challenge,
                             Map<String, Integer> paintedCounts, String activeColorId, long timeMs) {
        if (challenge.palette == null || challenge.palette.colors.isEmpty()) return;
        Rectangle zone = layout.palette();
        List<PaletteColor> visible = visibleSwatches(challenge, paintedCounts, activeColorId);
        int colors = visible.size();
        int cols = colors <= 5 ? colors : (colors <= 8 ? Math.min(4, colors) : Math.min(5, colors));
        if (colors > 8) cols = Math.min(6, colors);
        int rows = (int) Math.ceil(colors / (double) cols);

        int trayPad = layout.s(10);
        int trayH = Math.min(zone.height - layout.s(4), layout.s(200));
        int trayW = Math.min(zone.width, layout.s(1020));
        int tx = zone.x + (zone.width - trayW) / 2;
        int ty = zone.y + Math.max(0, (zone.height - trayH) / 2);

        g.setColor(new Color(255, 248, 230, 220));
        g.fillRoundRect(tx, ty, trayW, trayH, layout.s(24), layout.s(24));
        g.setColor(new Color(255, 255, 255, 180));
        g.setStroke(new BasicStroke(layout.s(4)));
        g.drawRoundRect(tx, ty, trayW, trayH, layout.s(24), layout.s(24));

        int gap = layout.s(12);
        int cellW = (trayW - trayPad * 2 - gap * (cols - 1)) / Math.max(1, cols);
        int cellH = (trayH - trayPad * 2 - gap * Math.max(0, rows - 1)) / Math.max(1, rows);
        int box = Math.min(cellW, cellH) - layout.s(2);
        // ~3× previous default feel when space allows (was capped ~78).
        box = Math.max(layout.s(56), Math.min(box, layout.s(120)));

        for (int i = 0; i < colors; i++) {
            PaletteColor pc = visible.get(i);
            int row = i / cols;
            int col = i % cols;
            int rowWidth = Math.min(cols, colors - row * cols) * box + Math.max(0, Math.min(cols, colors - row * cols) - 1) * gap;
            int rowStartX = tx + (trayW - rowWidth) / 2;
            int cx = rowStartX + col * (box + gap);
            int cy = ty + trayPad + row * (box + gap) + Math.max(0, (cellH - box) / 2);

            boolean active = pc.id != null && pc.id.equals(activeColorId);
            boolean done = pc.cellCount > 0 && paintedCounts.getOrDefault(pc.id, 0) >= pc.cellCount;
            double pulse = active ? 1.0 + 0.08 * bounce(timeMs / 220.0) : 1.0;
            int drawBox = (int) Math.round(box * pulse);
            int dx = cx - (drawBox - box) / 2;
            int dy = cy - (drawBox - box) / 2;

            if (active) {
                g.setColor(VideoSceneTheme.GOLD_GLOW);
                g.fillRoundRect(dx - layout.s(8), dy - layout.s(8), drawBox + layout.s(16), drawBox + layout.s(16),
                        layout.s(22), layout.s(22));
            }

            g.setColor(new Color(24, 49, 83, 45));
            g.fillRoundRect(dx + layout.s(3), dy + layout.s(5), drawBox, drawBox, layout.s(16), layout.s(16));

            g.setColor(decode(pc.hex, Color.GRAY));
            g.fillRoundRect(dx, dy, drawBox, drawBox, layout.s(16), layout.s(16));

            // Gloss highlight
            g.setColor(new Color(255, 255, 255, 120));
            g.fillRoundRect(dx + layout.s(6), dy + layout.s(5), drawBox - layout.s(12), drawBox / 3, layout.s(12), layout.s(12));

            g.setStroke(new BasicStroke(active ? layout.s(7) : layout.s(5)));
            g.setColor(active ? VideoSceneTheme.GOLD : Color.WHITE);
            g.drawRoundRect(dx, dy, drawBox, drawBox, layout.s(16), layout.s(16));

            String num = String.valueOf(pc.number);
            g.setFont(FontRegistry.display(Math.max(14, drawBox * 0.48f)));
            FontMetrics fm = g.getFontMetrics();
            int nx = dx + (drawBox - fm.stringWidth(num)) / 2;
            int ny = dy + (drawBox + fm.getAscent() - fm.getDescent()) / 2;
            g.setColor(new Color(0, 0, 0, 90));
            g.drawString(num, nx + 2, ny + 2);
            g.setColor(contrastInk(decode(pc.hex, Color.GRAY)));
            g.drawString(num, nx, ny);

            if (active) {
                drawMiniBrush(g, dx + drawBox / 2, dy - layout.s(10), layout.s(16));
            }

            if (done) {
                int badge = layout.s(28);
                int bx = dx + drawBox - badge + layout.s(4);
                int by = dy - layout.s(4);
                g.setColor(new Color(0x22, 0xC5, 0x5E));
                g.fillOval(bx, by, badge, badge);
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(layout.s(4), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(bx + badge / 4, by + badge / 2, bx + badge * 5 / 12, by + badge * 3 / 4);
                g.drawLine(bx + badge * 5 / 12, by + badge * 3 / 4, bx + badge * 3 / 4, by + badge / 3);
            }
        }
    }

    // --- Board ----------------------------------------------------------------------

    private record BoardGeom(int gx, int gy, int gridW, int gridH, int cell, int framePad) {}

    private BoardGeom fitBoard(VideoSceneTheme.Layout layout, Challenge challenge, double gridScale) {
        Rectangle zone = layout.board();
        int cols = Math.max(1, challenge.grid.width);
        int rows = Math.max(1, challenge.grid.height);
        double scale = gridScale > 0 ? Math.min(1.0, Math.max(0.55, gridScale)) : 0.90;
        int framePad = layout.s(22);
        int maxW = (int) Math.round(zone.width * VideoSceneTheme.BOARD_WIDTH_PCT * (scale / 0.90));
        maxW = Math.min(maxW, zone.width - framePad * 2);
        int maxH = zone.height - framePad * 2 - layout.s(8);
        int cell = Math.max(3, Math.min(maxW / cols, maxH / rows));
        int gridW = cell * cols;
        int gridH = cell * rows;
        int gx = zone.x + (zone.width - gridW) / 2;
        int gy = zone.y + (zone.height - gridH) / 2;
        return new BoardGeom(gx, gy, gridW, gridH, cell, framePad);
    }

    private void drawBoardFrame(Graphics2D g, BoardGeom board, double scale, SeasonalTheme theme, long timeMs) {
        int pad = board.framePad;
        int x = board.gx - pad;
        int y = board.gy - pad;
        int w = board.gridW + pad * 2;
        int h = board.gridH + pad * 2;
        if (scale != 1.0) {
            AffineTransform old = g.getTransform();
            g.translate(board.gx + board.gridW / 2.0, board.gy + board.gridH / 2.0);
            g.scale(scale, scale);
            g.translate(-(board.gx + board.gridW / 2.0), -(board.gy + board.gridH / 2.0));
            paintFrame(g, x, y, w, h, pad, theme, timeMs);
            g.setTransform(old);
        } else {
            paintFrame(g, x, y, w, h, pad, theme, timeMs);
        }
    }

    private void paintFrame(Graphics2D g, int x, int y, int w, int h, int pad, SeasonalTheme theme, long timeMs) {
        SceneThemePalette p = theme.palette();
        g.setColor(p.boardShadow());
        g.fillRoundRect(x + pad / 3, y + pad / 2, w, h, pad, pad);

        g.setColor(p.boardFrame());
        g.fillRoundRect(x, y, w, h, pad, pad);

        g.setColor(p.boardInner());
        g.setStroke(new BasicStroke(Math.max(4f, pad * 0.28f)));
        g.drawRoundRect(x + pad / 3, y + pad / 3, w - pad * 2 / 3, h - pad * 2 / 3, pad * 2 / 3, pad * 2 / 3);

        g.setColor(new Color(255, 255, 255, 160));
        g.setStroke(new BasicStroke(Math.max(3f, pad * 0.18f)));
        g.drawRoundRect(x + 2, y + 2, w - 4, h - 4, pad - 2, pad - 2);

        g.setColor(p.boardBg());
        int inset = Math.max(8, pad * 2 / 3);
        g.fillRoundRect(x + inset, y + inset, w - inset * 2, h - inset * 2, pad / 2, pad / 2);
        theme.decorateBoardFrame(g, x, y, w, h, pad, timeMs);
    }

    private void drawGrid(Graphics2D g, Challenge challenge, Set<String> painted, BoardGeom board,
                          VideoSettings video, double scale) {
        drawGrid(g, challenge, painted, board, video, scale, null, 0, false);
    }

    private void drawGrid(Graphics2D g, Challenge challenge, Set<String> painted, BoardGeom board,
                          VideoSettings video, double scale, Timeline timeline, long timeMs, boolean revealScene) {
        AffineTransform old = null;
        if (scale != 1.0) {
            old = g.getTransform();
            g.translate(board.gx + board.gridW / 2.0, board.gy + board.gridH / 2.0);
            g.scale(scale, scale);
            g.translate(-(board.gx + board.gridW / 2.0), -(board.gy + board.gridH / 2.0));
        }

        int cell = board.cell;
        Font numberFont = FontRegistry.bodyBold(Math.max(8, cell * 0.42f));
        g.setFont(numberFont);
        FontMetrics fm = g.getFontMetrics();
        Color uncolored = decode(video.uncoloredBackground, new Color(248, 250, 252));
        Color numberColor = decode(video.numberColor, new Color(71, 85, 105));
        Color border = decode(video.gridBorderColor, new Color(148, 163, 184));
        float radius = Math.max(1f, cell * 0.18f);
        String popKey = recentPaintKey(timeline, challenge.id, timeMs, 160);

        for (PixelCell cellData : challenge.grid.cells) {
            if (!cellData.paintable) {
                // Clean worksheet paper around the figure.
                int x = board.gx + cellData.col * cell;
                int y = board.gy + cellData.row * cell;
                g.setColor(uncolored);
                g.fillRect(x, y, cell, cell);
                continue;
            }
            int x = board.gx + cellData.col * cell;
            int y = board.gy + cellData.row * cell;
            String key = cellData.row + ":" + cellData.col;
            boolean isPainted = painted.contains(key);
            boolean popping = popKey != null && popKey.equals(key);
            double pop = popping ? 1.0 + 0.22 * bounce((timeMs % 160) / 160.0) : 1.0;
            int drawCell = (int) Math.round(cell * pop);
            int dx = x - (drawCell - cell) / 2;
            int dy = y - (drawCell - cell) / 2;
            RoundRectangle2D tile = new RoundRectangle2D.Float(dx + 0.5f, dy + 0.5f, drawCell - 1f, drawCell - 1f, radius, radius);
            if (isPainted) {
                g.setColor(decode(cellData.finalColor, Color.GRAY));
                g.fill(tile);
                if (popping) {
                    g.setColor(new Color(255, 255, 255, 110));
                    g.fill(tile);
                }
            } else {
                g.setColor(uncolored);
                g.fill(tile);
                if (video.showNumbers && !revealScene) {
                    g.setColor(numberColor);
                    // Paintable cells stay as blank "0"s until painted; paper is already 0.
                    String n = cellData.paintable ? "0" : String.valueOf(cellData.colorNumber);
                    int tx = x + (cell - fm.stringWidth(n)) / 2;
                    int ty = y + (cell + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(n, tx, ty);
                }
            }
            if (video.showGrid && !revealScene) {
                g.setColor(new Color(border.getRed(), border.getGreen(), border.getBlue(), 70));
                g.setStroke(new BasicStroke(1f));
                g.draw(tile);
            }
        }

        if (old != null) g.setTransform(old);
    }

    // --- Progress -------------------------------------------------------------------

    private void drawProgress(Graphics2D g, VideoSceneTheme.Layout layout, Challenge challenge,
                              Set<String> painted, long timeMs, SceneThemePalette palette) {
        Rectangle zone = layout.progress();
        int total = (int) challenge.grid.cells.stream().filter(c -> c.paintable).count();
        int done = painted.size();
        double pct = total == 0 ? 0 : (double) done / total;

        int barH = Math.min(Math.max(layout.s(28), zone.height - layout.s(10)), layout.s(58));
        int barW = Math.min(zone.width - layout.s(40), layout.s(900));
        int x = zone.x + (zone.width - barW) / 2;
        int y = zone.y + Math.max(layout.s(4), (zone.height - barH) / 2);

        g.setColor(new Color(24, 49, 83, 40));
        g.fillRoundRect(x + 4, y + 6, barW, barH, barH, barH);

        g.setColor(VideoSceneTheme.PROGRESS_TRACK);
        g.fillRoundRect(x, y, barW, barH, barH, barH);
        g.setColor(VideoSceneTheme.PROGRESS_BORDER);
        g.setStroke(new BasicStroke(layout.s(5)));
        g.drawRoundRect(x, y, barW, barH, barH, barH);

        int fillW = Math.max(barH, (int) Math.round((barW - 4) * pct));
        if (pct > 0) {
            Paint fill = new GradientPaint(x, y, palette.progressA(), x + barW, y, palette.progressB());
            g.setPaint(fill);
            g.fillRoundRect(x + 2, y + 2, Math.min(barW - 4, fillW), barH - 4, barH, barH);
            g.setColor(new Color(255, 255, 255, 100));
            g.fillRoundRect(x + layout.s(10), y + layout.s(6), Math.min(barW - layout.s(20), fillW - layout.s(12)), barH / 3, barH / 3, barH / 3);
        }

        // Paintbrush badge
        int badge = barH + layout.s(8);
        int bx = x - badge / 4;
        int by = y - layout.s(4);
        g.setColor(palette.accentGold());
        g.fillOval(bx, by, badge, badge);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(4)));
        g.drawOval(bx, by, badge, badge);
        drawMiniBrush(g, bx + badge / 2, by + badge / 2, badge / 2);

        String label = (int) Math.round(pct * 100) + "%";
        int labelSize = Math.max(16, (int) (barH * 0.55f));
        g.setFont(FontRegistry.display(labelSize));
        FontMetrics fm = g.getFontMetrics();
        int lx = x + barW - fm.stringWidth(label) - layout.s(18);
        int ly = y + (barH + fm.getAscent() - fm.getDescent()) / 2;
        // Always white + dark outline so the % stays readable on both the track and the fill.
        float stroke = Math.max(3f, labelSize * 0.14f);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(VideoSceneTheme.OUTLINE);
        for (int ox = -2; ox <= 2; ox++) {
            for (int oy = -2; oy <= 2; oy++) {
                if (ox == 0 && oy == 0) continue;
                g.drawString(label, lx + ox, ly + oy);
            }
        }
        g.setColor(Color.WHITE);
        g.drawString(label, lx, ly);

        // Milestone sparkles near 25/50/75/100
        for (int m : new int[]{25, 50, 75, 100}) {
            if (pct * 100 >= m - 0.5 && pct * 100 <= m + 4) {
                int mx = x + (int) ((barW - 8) * (m / 100.0));
                drawStar(g, mx, y - layout.s(8), layout.s(10 + (int) (4 * bounce(timeMs / 180.0))), VideoSceneTheme.GOLD);
            }
        }

        // Subtle shimmer when progressing
        if (pct > 0 && pct < 1) {
            double shimmer = (timeMs % 1600) / 1600.0;
            int sx = x + (int) ((barW - layout.s(40)) * shimmer);
            g.setColor(new Color(255, 255, 255, 70));
            g.fillRoundRect(sx, y + 4, layout.s(28), barH - 8, 10, 10);
        }
    }

    private void drawMiniBrush(Graphics2D g, int cx, int cy, int r) {
        AffineTransform old = g.getTransform();
        g.translate(cx, cy);
        g.rotate(Math.toRadians(-35));
        g.setColor(new Color(0xA5, 0x6A, 0x3A));
        g.fillRoundRect(-r / 6, -r / 2, r / 3, r, 4, 4);
        g.setColor(VideoSceneTheme.PURPLE);
        g.fillOval(-r / 3, -r / 2 - r / 5, r * 2 / 3, r / 2);
        g.setTransform(old);
    }

    // --- Messages / reveal ----------------------------------------------------------

    /**
     * Big 3 → 2 → 1: each digit fills the full frame, grows larger, and fades out lightly
     * so the painting stays visible underneath.
     */
    private void drawCountdownDigits(Graphics2D g, VideoSceneTheme.Layout layout, TimelineEvent countdown, long timeMs,
                                     SeasonalTheme theme) {
        long age = Math.max(0, timeMs - countdown.timestampMs);
        int digit;
        double beatP;
        Object rawStarts = countdown.visual != null ? countdown.visual.get("digitStartMs") : null;
        Object rawDurs = countdown.visual != null ? countdown.visual.get("digitDurationMs") : null;
        if (rawStarts instanceof List<?> starts && rawDurs instanceof List<?> durs
                && starts.size() == 3 && durs.size() == 3) {
            long s1 = ((Number) starts.get(1)).longValue();
            long s2 = ((Number) starts.get(2)).longValue();
            if (age < s1) {
                digit = 3;
                beatP = clamp01(age / (double) Math.max(1, ((Number) durs.get(0)).longValue()));
            } else if (age < s2) {
                digit = 2;
                beatP = clamp01((age - s1) / (double) Math.max(1, ((Number) durs.get(1)).longValue()));
            } else {
                digit = 1;
                beatP = clamp01((age - s2) / (double) Math.max(1, ((Number) durs.get(2)).longValue()));
            }
        } else {
            double p = clamp01(age / (double) Math.max(1, countdown.durationMs));
            digit = p < 1.0 / 3.0 ? 3 : p < 2.0 / 3.0 ? 2 : 1;
            beatP = clamp01((p * 3.0) % 1.0);
        }
        theme.decorateCountdown(g, layout, digit, beatP, timeMs);
        // Keep 3-2-1 readable. Overlapping-paint digits stay visible while the last cells finish.
        boolean afterPaint = countdown.visual != null && Boolean.TRUE.equals(countdown.visual.get("countdownAfterPaint"));
        double grow = afterPaint ? 0.88 + 0.18 * easeOutCubic(beatP) : 0.90 + 0.32 * easeOutCubic(beatP);
        float alpha = afterPaint
                ? (float) clamp01(0.92 * (1.0 - 0.28 * easeInCubic(beatP)))
                : (float) clamp01(0.82 * (1.0 - 0.36 * easeInCubic(beatP)));
        if (alpha <= 0.02f) return;

        // Center on the artwork board (not the full frame / bottom chrome).
        Rectangle board = layout.board();
        double cx = board.getCenterX();
        double cy = board.getCenterY();
        int fontSize = Math.max(layout.s(520), (int) Math.round(board.height * 0.92));
        String label = String.valueOf(digit);
        SceneThemePalette palette = theme.palette();

        Font font = FontRegistry.forText(FontRegistry.display(fontSize), label);
        // Visual glyph bounds — digit "1" especially looks off when using stringWidth alone.
        Shape glyph = font.createGlyphVector(g.getFontRenderContext(), label).getOutline(0, 0);
        java.awt.geom.Rectangle2D bounds = glyph.getBounds2D();

        AffineTransform old = g.getTransform();
        Composite oldComp = g.getComposite();
        g.translate(cx, cy);
        g.scale(grow, grow);
        g.translate(-bounds.getCenterX(), -bounds.getCenterY());
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        // Soft glow + fill — Christmas uses gold-tinted digits; classic stays white.
        Color glow = palette.countdownGlow();
        Color fill = palette.countdownFill();
        g.setColor(glow);
        g.setStroke(new BasicStroke(Math.max(8f, fontSize * 0.08f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(glyph);
        g.setColor(fill);
        g.fill(glyph);
        g.setColor(new Color(fill.getRed(), fill.getGreen(), fill.getBlue(), 110));
        g.setStroke(new BasicStroke(Math.max(3f, fontSize * 0.025f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(glyph);
        g.setTransform(old);
        g.setComposite(oldComp);
    }

    private void drawMessageArea(Graphics2D g, VideoSceneTheme.Layout layout, Timeline timeline, long timeMs,
                                 String language, boolean celebrating, SeasonalTheme theme) {
        TimelineEvent active = activeTextEvent(timeline, timeMs);
        if (active == null) return;

        // Belt-and-suspenders: strip any TTS audio tags that leaked into event text.
        String text = com.pixelreveal.narration.NarrationTextUtil.stripAudioTags(active.text);
        String secondary = null;
        boolean reveal = active.type == EventType.ANSWER_DISPLAYED || active.type == EventType.CELEBRATION_STARTED
                || isRevealScene(timeline, timeMs);
        boolean engagement = active.type == EventType.ENGAGEMENT_DISPLAYED || active.type == EventType.OUTRO_STARTED;
        boolean digitCountdown = active.type == EventType.COUNTDOWN_STARTED
                && (Boolean.TRUE.equals(active.visual.get("digitCountdown"))
                || Boolean.TRUE.equals(active.visual.get("screenFade")));
        if (digitCountdown) {
            drawCountdownDigits(g, layout, active, timeMs, theme);
            return;
        }

        if (reveal && celebrating) {
            // Animal name stays in the bottom strip; congratulations rides under it once celebration starts.
            TimelineEvent answer = findEvent(timeline, timeMs, EventType.ANSWER_DISPLAYED);
            TimelineEvent celeb = findEvent(timeline, timeMs, EventType.CELEBRATION_STARTED);
            if (answer != null && answer.text != null && !answer.text.isBlank()) text = answer.text;
            if (celeb != null && timeMs >= celeb.timestampMs) {
                Object banner = celeb.visual != null ? celeb.visual.get("bannerText") : null;
                if (banner instanceof String s && !s.isBlank() && !s.equalsIgnoreCase(text)) secondary = s;
                else if (celeb.text != null && !celeb.text.isBlank() && !celeb.text.equalsIgnoreCase(text)) secondary = celeb.text;
            }
        }
        if (secondary == null && active.visual != null) {
            Object sec = active.visual.get("secondaryText");
            if (sec instanceof String s && !s.isBlank()) secondary = s;
        }
        if (text == null || text.isBlank()) return;

        // Never draw quiz copy over the final answer / celebration artwork.
        if (reveal && active.type == EventType.QUIZ_MESSAGE_DISPLAYED) {
            return;
        }

        if (Boolean.TRUE.equals(active.visual.get("suppressBubble"))) {
            return;
        }
        boolean hero = active.type == EventType.QUESTION_DISPLAYED || Boolean.TRUE.equals(active.visual.get("hero"));
        boolean clue = active.type == EventType.QUIZ_MESSAGE_DISPLAYED && active.visual.get("clueNumber") != null;
        boolean useClueArea = clue && layout.hasClueArea()
                && !Boolean.FALSE.equals(active.visual.get("clueArea"));
        boolean overBoard = !useClueArea && (Boolean.TRUE.equals(active.visual.get("overBoard"))
                || (active.type == EventType.QUESTION_DISPLAYED && !Boolean.TRUE.equals(active.visual.get("suppressBubble")))
                || clue);
        // Final reveal copy stays in the bottom message strip (never over the painting).
        if (active.type == EventType.ANSWER_DISPLAYED || active.type == EventType.CELEBRATION_STARTED
                || engagement) {
            overBoard = false;
            hero = false;
            clue = false;
            useClueArea = false;
        }
        if (useClueArea) {
            drawClueCard(g, layout, active, text, language, timeMs);
            return;
        }
        Rectangle zone = overBoard ? layout.board() : layout.message();
        int easeInMs = visualInt(active, "easeInMs", reveal ? 420 : 280);
        int easeOutMs = visualInt(active, "easeOutMs", reveal ? 360 : 260);
        long age = Math.max(0, timeMs - active.timestampMs);
        long remaining = active.durationMs > 0 ? Math.max(0, active.durationMs - age) : Long.MAX_VALUE;
        double enter = easeOutCubic(clamp01(age / (double) Math.max(1, easeInMs)));
        double exit = remaining == Long.MAX_VALUE ? 1.0 : easeInCubic(clamp01(remaining / (double) Math.max(1, easeOutMs)));
        float alpha = (float) clamp01(enter * exit);
        if (alpha <= 0.02f) return;
        double pop = 0.86 + 0.14 * enter;

        boolean likeAnim = active.visual != null && Boolean.TRUE.equals(active.visual.get("likeAnimation"));
        boolean subscribeAnim = active.visual != null && (Boolean.TRUE.equals(active.visual.get("subscribeAnimation"))
                || Boolean.TRUE.equals(active.visual.get("likeSubscribe")));
        boolean pt = language != null && language.toLowerCase().startsWith("pt");
        String likeLabel = pt ? "CURTIR" : "LIKE";
        String subscribeLabel = pt ? "INSCREVA-SE" : "SUBSCRIBE";
        boolean bottomCta = !overBoard && !hero && (subscribeAnim || engagement || reveal);

        if (likeAnim && !overBoard && !hero) {
            drawLikeBanner(g, layout, zone, text, likeLabel, alpha, pop, timeMs);
            return;
        }

        int maxW = zone.width - layout.s(overBoard ? (hero ? 36 : 48) : 12);
        int fontSize = reveal ? layout.s(48)
                : hero ? layout.s(68)
                : layout.s(overBoard ? 46 : (bottomCta ? 34 : 42));
        int minFont = hero ? layout.s(36) : layout.s(22);
        Font font = FontRegistry.display(fontSize);
        font = FontRegistry.forText(font, text);
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        List<String> lines = wrapLines(fm, text, maxW - layout.s(hero ? 70 : 50), hero ? 2 : 1);
        while (lines.size() > (hero ? 2 : 1) || lineBlockWidth(fm, lines) > maxW - layout.s(50)) {
            if (fontSize <= minFont) break;
            fontSize -= 2;
            font = FontRegistry.forText(FontRegistry.display(fontSize), text);
            g.setFont(font);
            fm = g.getFontMetrics();
            lines = wrapLines(fm, text, maxW - layout.s(hero ? 70 : 50), hero ? 2 : 1);
        }

        int lineGap = hero ? layout.s(10) : layout.s(6);
        int textBlockH = lines.size() * fm.getHeight() + Math.max(0, lines.size() - 1) * lineGap;
        int vPad = hero ? layout.s(56) : bottomCta ? layout.s(18) : layout.s(40);
        int secondarySlot = secondary != null ? layout.s(58) : 0;
        int likePillH = 0;
        int likePillW = 0;
        int likePillSlot = 0;
        int pillH = 0;
        int pillW = 0;
        int pillSlot = 0;
        if (subscribeAnim) {
            Font pillFont = FontRegistry.forText(FontRegistry.display(layout.s(20)), subscribeLabel);
            FontMetrics pfm = g.getFontMetrics(pillFont);
            pillW = pfm.stringWidth(subscribeLabel) + layout.s(32);
            pillH = pfm.getHeight() + layout.s(10);
            pillSlot = pillH + layout.s(12);
        }
        int contentH = textBlockH + vPad + likePillSlot + secondarySlot + pillSlot;
        // Hero question is about two message-strip rows tall so it reads clearly over the blank board.
        int bubbleH = hero ? Math.max(contentH, Math.max(layout.message().height * 2, layout.s(200))) : contentH;
        // Keep bottom CTAs inside the message strip so the subscribe banner is not cropped.
        if (bottomCta) {
            bubbleH = Math.min(bubbleH, Math.max(layout.s(72), zone.height - layout.s(4)));
        }
        int widest = lineBlockWidth(fm, lines);
        int bubbleW = Math.min(maxW, Math.max(widest + layout.s(hero ? 100 : 80),
                Math.max(Math.max(pillW, likePillW) + layout.s(40),
                        (int) (zone.width * (hero ? 0.88 : overBoard ? 0.72 : 0.78)))));
        int bx = zone.x + (zone.width - bubbleW) / 2;
        // Opening question stays centered; clue bubbles sit at the top so painting stays visible.
        int by = overBoard && clue
                ? zone.y + layout.s(36)
                : zone.y + Math.max(0, (zone.height - bubbleH) / 2);

        AffineTransform old = g.getTransform();
        Composite oldComp = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        g.translate(bx + bubbleW / 2.0, by + bubbleH / 2.0);
        g.scale(pop, pop);
        g.translate(-(bx + bubbleW / 2.0), -(by + bubbleH / 2.0));

        g.setColor(new Color(24, 49, 83, overBoard ? 70 : 50));
        g.fillRoundRect(bx + 6, by + 10, bubbleW, bubbleH, layout.s(hero ? 44 : 36), layout.s(hero ? 44 : 36));

        if (reveal) {
            GradientPaint gp = new GradientPaint(bx, by, new Color(0xFF, 0xF7, 0xAE), bx, by + bubbleH, new Color(0xFF, 0xE0, 0x66));
            g.setPaint(gp);
        } else if (clue) {
            g.setColor(VideoSceneTheme.CLUE_BUBBLE);
        } else {
            g.setColor(VideoSceneTheme.BUBBLE);
        }
        int arc = layout.s(hero ? 44 : 36);
        g.fillRoundRect(bx, by, bubbleW, bubbleH, arc, arc);
        g.setStroke(new BasicStroke(layout.s(hero ? 8 : 6)));
        g.setColor(reveal ? VideoSceneTheme.PINK
                : engagement ? VideoSceneTheme.ORANGE
                : clue ? VideoSceneTheme.CLUE_BUBBLE_BORDER
                : VideoSceneTheme.BUBBLE_BORDER);
        g.drawRoundRect(bx, by, bubbleW, bubbleH, arc, arc);

        // Speech tip only when the bubble sits under the board.
        if (!overBoard) {
            Path2D tip = new Path2D.Double();
            tip.moveTo(bx + bubbleW / 2.0 - layout.s(18), by);
            tip.lineTo(bx + bubbleW / 2.0, by - layout.s(20));
            tip.lineTo(bx + bubbleW / 2.0 + layout.s(18), by);
            tip.closePath();
            g.setColor(reveal ? new Color(0xFF, 0xF7, 0xAE) : VideoSceneTheme.BUBBLE);
            g.fill(tip);
        }

        drawStar(g, bx + layout.s(20), by + layout.s(18), layout.s(hero ? 18 : 14), VideoSceneTheme.GOLD);
        drawStar(g, bx + bubbleW - layout.s(20), by + bubbleH - layout.s(22), layout.s(hero ? 16 : 12), VideoSceneTheme.PINK);

        int textTop = by + (bubbleH - likePillSlot - secondarySlot - pillSlot - textBlockH) / 2;
        for (int i = 0; i < lines.size(); i++) {
            int cy = textTop + i * (fm.getHeight() + lineGap) + fm.getHeight() / 2;
            drawOutlinedText(g, lines.get(i), bx + bubbleW / 2, cy, fontSize, true, VideoSceneTheme.OUTLINE, Color.WHITE);
        }

        if (secondary != null) {
            Font sec = FontRegistry.round(layout.s(42));
            sec = FontRegistry.forText(sec, secondary);
            g.setFont(sec);
            FontMetrics sfm = g.getFontMetrics();
            int secW = sfm.stringWidth(secondary);
            int secMidY = by + bubbleH - pillSlot - secondarySlot / 2;
            g.setColor(VideoSceneTheme.PURPLE);
            int baseline = secMidY + (sfm.getAscent() - sfm.getDescent()) / 2;
            g.drawString(secondary, bx + (bubbleW - secW) / 2, baseline);
        }
        if (subscribeAnim) {
            int pillX = bx + (bubbleW - pillW) / 2;
            int pillY = by + bubbleH - pillSlot + (pillSlot - pillH) / 2;
            drawSubscribePill(g, layout, pillX, pillY, pillW, pillH, subscribeLabel, timeMs);
        } else if (engagement && !likeAnim) {
            drawThumbsUp(g, bx + bubbleW - layout.s(52), by + layout.s(10), layout.s(44), timeMs);
        }

        if (active.type == EventType.QUIZ_MESSAGE_DISPLAYED && active.visual.get("clueNumber") instanceof Number n) {
            String tag = localization.msg(language, "quiz.clueLabel").replace("{0}", String.valueOf(n.intValue()));
            g.setFont(FontRegistry.forText(FontRegistry.display(layout.s(26)), tag));
            FontMetrics tfm = g.getFontMetrics();
            int tw = tfm.stringWidth(tag) + layout.s(36);
            int th = tfm.getHeight() + layout.s(8);
            int tagX = bx + layout.s(28);
            int tagY = by - th / 2 - layout.s(2);
            g.setColor(VideoSceneTheme.CLUE_LABEL_PILL);
            g.fillRoundRect(tagX, tagY, tw, th, th, th);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(layout.s(4)));
            g.drawRoundRect(tagX, tagY, tw, th, th, th);
            g.drawString(tag, tagX + layout.s(18), tagY + (th + tfm.getAscent() - tfm.getDescent()) / 2);
        }

        g.setTransform(old);
        g.setComposite(oldComp);
    }

    /**
     * Clue card in the former palette strip: cheerful rounded background + message only (no number/label).
     * Artwork bounds stay fixed — only the card animates inside {@link VideoSceneTheme.Layout#clue()}.
     */
    private void drawClueCard(Graphics2D g, VideoSceneTheme.Layout layout, TimelineEvent active, String text,
                              String language, long timeMs) {
        Rectangle zone = layout.clue();
        int easeInMs = visualInt(active, "easeInMs", 260);
        int easeOutMs = visualInt(active, "easeOutMs", 200);
        long age = Math.max(0, timeMs - active.timestampMs);
        long remaining = active.durationMs > 0 ? Math.max(0, active.durationMs - age) : Long.MAX_VALUE;
        double enter = easeOutCubic(clamp01(age / (double) Math.max(1, easeInMs)));
        double exit = remaining == Long.MAX_VALUE ? 1.0 : easeInCubic(clamp01(remaining / (double) Math.max(1, easeOutMs)));
        float alpha = (float) clamp01(enter * exit);
        if (alpha <= 0.02f) return;
        double pop = 0.92 + 0.08 * enter;

        int padX = layout.s(18);
        int padY = layout.s(8);
        int cardX = zone.x + padX;
        int cardY = zone.y + padY;
        int cardW = zone.width - padX * 2;
        int cardH = Math.max(layout.s(56), zone.height - padY * 2);
        int radius = layout.s(28);

        int msgFontSize = layout.s(42);
        int minMsg = layout.s(28);
        int textMaxW = cardW - layout.s(36);
        Font msgFont = FontRegistry.forText(FontRegistry.display(msgFontSize), text);
        g.setFont(msgFont);
        FontMetrics mfm = g.getFontMetrics();
        List<String> lines = wrapLines(mfm, text, textMaxW, 2);
        while ((lines.size() > 2 || lineBlockWidth(mfm, lines) > textMaxW) && msgFontSize > minMsg) {
            msgFontSize -= 2;
            msgFont = FontRegistry.forText(FontRegistry.display(msgFontSize), text);
            g.setFont(msgFont);
            mfm = g.getFontMetrics();
            lines = wrapLines(mfm, text, textMaxW, 2);
        }
        int lineGap = layout.s(4);
        int textBlockH = lines.size() * mfm.getHeight() + Math.max(0, lines.size() - 1) * lineGap;
        int cx = cardX + cardW / 2;
        int textTop = cardY + Math.max(0, (cardH - textBlockH) / 2);

        AffineTransform old = g.getTransform();
        Composite oldComp = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        g.translate(cx, cardY + cardH / 2.0);
        g.scale(pop, pop);
        g.translate(-cx, -(cardY + cardH / 2.0));

        // Soft shadow + warm yellow/orange card (no CLUE n label).
        g.setColor(new Color(24, 49, 83, 45));
        g.fillRoundRect(cardX + layout.s(4), cardY + layout.s(5), cardW, cardH, radius, radius);
        g.setPaint(new GradientPaint(cardX, cardY, VideoSceneTheme.CLUE_CARD_TOP,
                cardX, cardY + cardH, new Color(0xFF, 0xD4, 0x8A)));
        g.fillRoundRect(cardX, cardY, cardW, cardH, radius, radius);
        g.setColor(VideoSceneTheme.CLUE_CARD_BORDER);
        g.setStroke(new BasicStroke(layout.s(5)));
        g.drawRoundRect(cardX, cardY, cardW, cardH, radius, radius);
        g.setColor(new Color(255, 255, 255, 90));
        g.fillRoundRect(cardX + layout.s(10), cardY + layout.s(6), cardW - layout.s(20), layout.s(14), layout.s(10), layout.s(10));

        g.setFont(msgFont);
        for (int i = 0; i < lines.size(); i++) {
            int cy = textTop + i * (mfm.getHeight() + lineGap) + mfm.getHeight() / 2;
            drawOutlinedText(g, lines.get(i), cx, cy, msgFontSize, true, VideoSceneTheme.CLUE_TEXT, Color.WHITE);
        }
        g.setTransform(old);
        g.setComposite(oldComp);
    }

    private TimelineEvent softPauseEvent(Timeline timeline, long timeMs) {
        TimelineEvent quiz = findEvent(timeline, timeMs, EventType.QUIZ_MESSAGE_DISPLAYED);
        if (quiz != null && Boolean.TRUE.equals(quiz.visual.get("dimBoard"))) return quiz;
        TimelineEvent countdown = findEvent(timeline, timeMs, EventType.COUNTDOWN_STARTED);
        if (countdown != null && Boolean.TRUE.equals(countdown.visual.get("dimBoard"))) return countdown;
        return null;
    }

    private void drawBoardDim(Graphics2D g, BoardGeom board, TimelineEvent pauseMsg, long timeMs) {
        int easeInMs = visualInt(pauseMsg, "easeInMs", 360);
        int easeOutMs = visualInt(pauseMsg, "easeOutMs", 320);
        long age = Math.max(0, timeMs - pauseMsg.timestampMs);
        long remaining = pauseMsg.durationMs > 0 ? Math.max(0, pauseMsg.durationMs - age) : Long.MAX_VALUE;
        double enter = easeOutCubic(clamp01(age / (double) Math.max(1, easeInMs)));
        double exit = remaining == Long.MAX_VALUE ? 1.0 : easeInCubic(clamp01(remaining / (double) Math.max(1, easeOutMs)));
        float alpha = (float) clamp01(enter * exit * 0.42);
        if (alpha <= 0.02f) return;
        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        g.setColor(new Color(18, 36, 64));
        int pad = Math.max(8, board.cell / 3);
        g.fillRoundRect(board.gx - pad, board.gy - pad, board.gridW + pad * 2, board.gridH + pad * 2, pad * 2, pad * 2);
        g.setComposite(old);
    }

    private static int visualInt(TimelineEvent event, String key, int fallback) {
        if (event == null || event.visual == null) return fallback;
        Object v = event.visual.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double easeOutCubic(double t) {
        t = clamp01(t);
        double u = 1 - t;
        return 1 - u * u * u;
    }

    private static double easeInCubic(double t) {
        t = clamp01(t);
        return t * t * t;
    }

    private void drawThumbsUp(Graphics2D g, int x, int y, int size, long timeMs) {
        AffineTransform old = g.getTransform();
        g.translate(x + size / 2.0, y + size / 2.0);
        g.rotate(Math.toRadians(Math.sin(timeMs / 250.0) * 8));
        g.setColor(VideoSceneTheme.GOLD);
        g.fillOval(-size / 2, -size / 2, size, size);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(Math.max(2f, size * 0.08f)));
        g.drawOval(-size / 2, -size / 2, size, size);
        // Simple thumb glyph
        g.setColor(new Color(0xFF, 0xF3, 0xC7));
        g.fillRoundRect(-size / 8, -size / 10, size / 3, size / 2, 6, 6);
        g.fillOval(-size / 5, -size / 3, size / 3, size / 3);
        g.setTransform(old);
    }

    /**
     * Mid-paint LIKE CTA: copy + button stacked inside an orange card in the message strip.
     * Avoids the old layout where outlined text sat on the bubble border while the pill crushed below.
     */
    private void drawLikeBanner(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle zone, String text,
                                String likeLabel, float alpha, double pop, long timeMs) {
        int maxW = zone.width - layout.s(16);
        int padX = layout.s(22);
        int padTop = layout.s(14);
        int padBottom = layout.s(14);
        int gap = layout.s(12);

        int fontSize = layout.s(30);
        int minFont = layout.s(22);
        Font font = FontRegistry.forText(FontRegistry.display(fontSize), text);
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        int textMaxW = maxW - padX * 2;
        List<String> lines = wrapLines(fm, text, textMaxW, 2);
        while ((lines.size() > 2 || lineBlockWidth(fm, lines) > textMaxW) && fontSize > minFont) {
            fontSize -= 2;
            font = FontRegistry.forText(FontRegistry.display(fontSize), text);
            g.setFont(font);
            fm = g.getFontMetrics();
            lines = wrapLines(fm, text, textMaxW, 2);
        }
        int lineGap = layout.s(4);
        int textBlockH = lines.size() * fm.getHeight() + Math.max(0, lines.size() - 1) * lineGap;

        int pillFontSize = layout.s(34);
        Font likeFont = FontRegistry.forText(FontRegistry.display(pillFontSize), likeLabel);
        FontMetrics lfm = g.getFontMetrics(likeFont);
        int likePillH = Math.max(layout.s(52), lfm.getHeight() + layout.s(18));
        int likePillW = lfm.stringWidth(likeLabel) + layout.s(96);
        int thumbSize = Math.max(layout.s(44), likePillH - layout.s(6));
        int rowW = thumbSize + layout.s(12) + likePillW;
        int rowH = Math.max(thumbSize, likePillH);

        int contentH = padTop + textBlockH + gap + rowH + padBottom;
        int bubbleH = Math.min(Math.max(contentH, layout.s(110)), Math.max(layout.s(96), zone.height - layout.s(6)));
        // If the strip is still tight, shrink the pill row first so copy stays readable.
        if (contentH > bubbleH) {
            int overflow = contentH - bubbleH;
            likePillH = Math.max(layout.s(44), likePillH - overflow / 2);
            thumbSize = Math.max(layout.s(36), likePillH - layout.s(4));
            rowH = Math.max(thumbSize, likePillH);
            contentH = padTop + textBlockH + gap + rowH + padBottom;
        }

        int bubbleW = Math.min(maxW, Math.max(
                Math.max(lineBlockWidth(fm, lines) + padX * 2, rowW + padX * 2),
                (int) (zone.width * 0.86)));
        int bx = zone.x + (zone.width - bubbleW) / 2;
        int by = zone.y + Math.max(0, (zone.height - bubbleH) / 2);
        int arc = layout.s(32);

        AffineTransform old = g.getTransform();
        Composite oldComp = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        g.translate(bx + bubbleW / 2.0, by + bubbleH / 2.0);
        g.scale(pop, pop);
        g.translate(-(bx + bubbleW / 2.0), -(by + bubbleH / 2.0));

        g.setColor(new Color(24, 49, 83, 55));
        g.fillRoundRect(bx + 5, by + 8, bubbleW, bubbleH, arc, arc);
        g.setColor(VideoSceneTheme.BUBBLE);
        g.fillRoundRect(bx, by, bubbleW, bubbleH, arc, arc);
        g.setStroke(new BasicStroke(layout.s(6)));
        g.setColor(VideoSceneTheme.ORANGE);
        g.drawRoundRect(bx, by, bubbleW, bubbleH, arc, arc);

        drawStar(g, bx + layout.s(18), by + layout.s(14), layout.s(12), VideoSceneTheme.GOLD);
        drawStar(g, bx + bubbleW - layout.s(18), by + bubbleH - layout.s(16), layout.s(11), VideoSceneTheme.PINK);

        int textTop = by + padTop;
        for (int i = 0; i < lines.size(); i++) {
            int cy = textTop + i * (fm.getHeight() + lineGap) + fm.getHeight() / 2;
            // Dark copy on white card — readable, no border collision with outlined white text.
            drawOutlinedText(g, lines.get(i), bx + bubbleW / 2, cy, fontSize, true,
                    VideoSceneTheme.OUTLINE, Color.WHITE);
        }

        int rowY = by + bubbleH - padBottom - rowH;
        int rowX = bx + (bubbleW - rowW) / 2;
        drawThumbsUp(g, rowX, rowY + (rowH - thumbSize) / 2, thumbSize, timeMs);
        drawLikePill(g, layout, rowX + thumbSize + layout.s(12), rowY + (rowH - likePillH) / 2,
                likePillW, likePillH, likeLabel, timeMs);

        g.setTransform(old);
        g.setComposite(oldComp);
    }

    /** Bouncy LIKE pill under the opening question (fills the white space above the secondary CTA). */
    private void drawLikePill(Graphics2D g, VideoSceneTheme.Layout layout, int px, int py, int pw, int ph,
                              String label, long timeMs) {
        int fontSize = Math.max(layout.s(36), (int) (ph * 0.48));
        g.setFont(FontRegistry.forText(FontRegistry.display(fontSize), label));
        FontMetrics fm = g.getFontMetrics();
        double bob = bounce(timeMs / 220.0);
        int bobY = py + (int) Math.round(bob * 5);
        int arc = ph;
        g.setColor(new Color(24, 49, 83, 60));
        g.fillRoundRect(px + 5, bobY + 6, pw, ph, arc, arc);
        g.setColor(new Color(0xFF, 0x4D, 0x6D));
        g.fillRoundRect(px, bobY, pw, ph, arc, arc);
        g.setColor(new Color(255, 255, 255, 90));
        g.fillRoundRect(px + layout.s(14), bobY + layout.s(8), pw - layout.s(28), ph / 3, arc / 2, arc / 2);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(5)));
        g.drawRoundRect(px, bobY, pw, ph, arc, arc);

        int heartSize = Math.max(layout.s(36), ph * 45 / 100);
        int heartX = px + layout.s(22);
        int heartCy = bobY + ph / 2;
        AffineTransform old = g.getTransform();
        g.translate(heartX + heartSize / 2.0, heartCy);
        g.scale(0.92 + 0.12 * bob, 0.92 + 0.12 * bob);
        Path2D heart = new Path2D.Double();
        double s = heartSize / 2.0;
        heart.moveTo(0, s * 0.35);
        heart.curveTo(-s, -s * 0.2, -s * 0.55, -s * 0.95, 0, -s * 0.45);
        heart.curveTo(s * 0.55, -s * 0.95, s, -s * 0.2, 0, s * 0.35);
        heart.closePath();
        g.fill(heart);
        g.setTransform(old);

        int textX = heartX + heartSize + layout.s(14);
        g.setColor(Color.WHITE);
        g.drawString(label, textX, bobY + (ph + fm.getAscent() - fm.getDescent()) / 2);
        drawStar(g, px + pw + layout.s(6), bobY - layout.s(4), layout.s(14) + (int) (3 * bob), VideoSceneTheme.GOLD);
    }

    /** Bouncy subscribe pill for the ending CTA (drawn under the message text). */
    private void drawSubscribePill(Graphics2D g, VideoSceneTheme.Layout layout, int px, int py, int pw, int ph,
                                   String label, long timeMs) {
        g.setFont(FontRegistry.forText(FontRegistry.display(layout.s(22)), label));
        FontMetrics fm = g.getFontMetrics();
        int bobY = py + (int) Math.round(Math.sin(timeMs / 280.0 + 1) * 4);
        int arc = ph;
        g.setColor(new Color(24, 49, 83, 60));
        g.fillRoundRect(px + 4, bobY + 5, pw, ph, arc, arc);
        g.setColor(new Color(0xE1, 0x1D, 0x48));
        g.fillRoundRect(px, bobY, pw, ph, arc, arc);
        g.setColor(new Color(255, 255, 255, 90));
        g.fillRoundRect(px + layout.s(10), bobY + layout.s(6), pw - layout.s(20), ph / 3, arc / 2, arc / 2);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(4)));
        g.drawRoundRect(px, bobY, pw, ph, arc, arc);
        g.drawString(label, px + (pw - fm.stringWidth(label)) / 2, bobY + (ph + fm.getAscent() - fm.getDescent()) / 2);
        drawStar(g, px + pw + layout.s(4), bobY - layout.s(2), layout.s(9), VideoSceneTheme.PINK);
    }

    private void drawCelebrationFx(Graphics2D g, Timeline timeline, long timeMs, int w, int h, SceneThemePalette palette) {
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.CELEBRATION_STARTED) continue;
            if ("NONE".equals(e.visual.get("effect"))) continue;
            if (timeMs < e.timestampMs || timeMs > e.timestampMs + e.durationMs) continue;
            double progress = (timeMs - e.timestampMs) / (double) Math.max(1, e.durationMs);
            java.util.Random rnd = new java.util.Random(e.timestampMs);
            Color[] colors = palette.celebrationColors();
            for (int i = 0; i < 90; i++) {
                double px = rnd.nextDouble();
                double rise = (0.05 + progress * 0.85 + rnd.nextDouble() * 0.08);
                int x = (int) (px * w);
                int y = (int) (h * rise);
                Color c = colors[i % colors.length];
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 210));
                int kind = i % 3;
                if (kind == 0) {
                    drawStar(g, x, y, 8 + rnd.nextInt(10), c);
                } else if (kind == 1) {
                    g.fillOval(x, y, 8 + rnd.nextInt(10), 8 + rnd.nextInt(10));
                } else {
                    AffineTransform old = g.getTransform();
                    g.translate(x, y);
                    g.rotate(rnd.nextDouble() * Math.PI);
                    g.fillRect(-3, -8, 6, 16);
                    g.setTransform(old);
                }
            }
            for (int i = 0; i < 20; i++) {
                int x = rnd.nextInt(w);
                int y = rnd.nextInt(h / 2);
                g.setColor(new Color(255, 255, 255, 180));
                g.fillOval(x, y, 3, 3);
            }
            // Extra golden stars / soft snow for festive themes.
            for (int i = 0; i < 24; i++) {
                int x = rnd.nextInt(w);
                int y = (int) (h * (0.05 + progress * 0.9 * rnd.nextDouble()));
                if (i % 2 == 0) {
                    drawStar(g, x, y, 6 + rnd.nextInt(8), palette.accentGold());
                } else {
                    g.setColor(new Color(255, 255, 255, 160));
                    g.fillOval(x, y, 4, 4);
                }
            }
        }
    }

    // --- Studio scene (difficulty presets + original artwork reveal) ------------------

    /** Finale timing read from the timeline; timestamps are -1 until the event exists. */
    private record FinaleState(long doneAt, int uiHideMs, long transStart, long transMs, FinalRevealTransition transition,
                               boolean sparkles) {
        static final FinaleState NONE = new FinaleState(-1, 600, -1, 0, FinalRevealTransition.CROSSFADE, false);
    }

    private record StudioBoard(double gx, double gy, double cell, int cols, int rows, int framePad) {
        double gridW() { return cell * cols; }
        double gridH() { return cell * rows; }
    }

    /**
     * Difficulty badge entrance: pops over the board center, then eases into the header slot.
     * {@code progress} 0 = board center (large), 1 = settled in header. {@code active} false = not yet announced.
     */
    private record BadgeFlyState(boolean announced, boolean flying, double progress, boolean highlight) {
        static final BadgeFlyState IDLE = new BadgeFlyState(true, false, 1, false);
        static final BadgeFlyState HIDDEN = new BadgeFlyState(false, false, 0, false);
    }

    static final long SWATCH_DONE_GRACE_MS = 700;

    private BufferedImage renderStudioFrame(Project project, Challenge challenge, Timeline timeline, long timeMs,
                                            ChannelProfile profile, Set<String> paintedKeys) {
        int w = project.video.width;
        int h = project.video.height;
        BufferedImage frame = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = frame.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);

        String language = timeline != null && timeline.language != null ? timeline.language : "en-US";
        VideoSceneTheme.Layout layout = VideoSceneTheme.studioLayout(w, h);
        SeasonalTheme theme = SeasonalThemes.resolve(project.sceneTheme);
        SceneThemePalette palette = theme.palette();
        FinalRevealSettings fr = challenge.finalReveal;
        FinaleState fin = finaleState(timeline, challenge.id, timeMs);
        double uiOut = fin.doneAt() < 0 ? 0 : easeInOut(clamp01((timeMs - fin.doneAt()) / (double) Math.max(1, fin.uiHideMs())));
        double progressOut = fr == null || fr.hideProgressBar ? uiOut : 0;
        boolean revealScene = isRevealScene(timeline, timeMs);

        long bgBucket = timeMs / 250;
        String themeKey = theme.id().wireName();
        if (cachedBg == null || cachedBgW != w || cachedBgH != h || cachedBgBucket != bgBucket
                || !themeKey.equals(cachedBgTheme)) {
            cachedBg = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
            Graphics2D bg = cachedBg.createGraphics();
            bg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            theme.paintBackground(bg, layout, timeMs);
            bg.dispose();
            cachedBgW = w;
            cachedBgH = h;
            cachedBgBucket = bgBucket;
            cachedBgTheme = themeKey;
        }
        g.drawImage(cachedBg, 0, 0, null);
        BadgeFlyState badgeFly = badgeFlyState(timeline, challenge, timeMs);
        drawStudioHeader(g, layout, language, timeMs, timeline, challenge, revealScene, badgeFly, palette);

        // Studio videos: no color palette — the strip under the header is the clue area.

        // Board grows from its painting size into the reveal area as the UI leaves.
        StudioBoard normal = fitStudioBoard(layout.board(), challenge, layout.s(8));
        StudioBoard big = fitStudioBoard(VideoSceneTheme.revealBoard(layout), challenge, layout.s(8));
        double enlarge = 0;
        if (fr != null && fr.enlargeArtwork && fin.transStart() >= 0) {
            long from = fin.transStart() + Math.round(fin.transMs() * 0.3);
            enlarge = easeInOut(clamp01((timeMs - from) / 750.0));
        }
        StudioBoard board = lerpBoard(normal, big, enlarge);
        if (isCelebrating(timeline, timeMs) && revealScene) {
            double bob = 1.0 + 0.012 * Math.sin(timeMs / 260.0);
            board = scaleBoard(board, bob);
        }

        double transP = 0;
        if (fin.transStart() >= 0 && timeMs >= fin.transStart()) {
            transP = fin.transMs() <= 0 || fin.transition() == FinalRevealTransition.INSTANT ? 1
                    : clamp01((timeMs - fin.transStart()) / (double) fin.transMs());
        }
        OriginalArtworkService.Artwork art = null;
        if (transP > 0 && fr != null && fr.useOriginal() && originals != null) {
            art = originals.forChallenge(project, challenge).orElse(null);
        }

        if (revealScene) drawStudioGlow(g, board, timeMs);
        int fx = (int) Math.round(board.gx()) - board.framePad();
        int fy = (int) Math.round(board.gy()) - board.framePad();
        int fw = (int) Math.round(board.gridW()) + board.framePad() * 2;
        int fh = (int) Math.round(board.gridH()) + board.framePad() * 2;
        paintFrame(g, fx, fy, fw, fh, board.framePad(), theme, timeMs);

        if (art == null || transP < 1) {
            drawStudioGrid(g, challenge, paintedKeys, board, project.video, timeline, timeMs, uiOut, fin.doneAt() >= 0);
        }
        if (art != null) {
            drawOriginalArtwork(g, art, board, transP, fin.transition());
        }
        if (fin.sparkles() && fin.transStart() >= 0) {
            drawSparkles(g, board, timeMs, fin.transStart() - 250, fin.transMs() + 1_100, transP);
        }
        theme.paintAmbientOverlays(g, layout, new Rectangle(fx, fy, fw, fh), timeMs);

        // Legacy timelines only: badge flies from board → header when badgeFlyFromBoard is set.
        if (challenge.showDifficultyBadge && challenge.difficulty != null
                && badgeFly.announced() && badgeFly.flying()) {
            Rectangle headerSlot = difficultyBadgeHeaderSlot(layout, challenge);
            Rectangle from = difficultyBadgeBoardSlot(layout, board, headerSlot);
            Rectangle at = lerpRect(from, headerSlot, badgeFly.progress());
            drawDifficultyBadge(g, layout, at, challenge.difficulty, language, timeMs, badgeFly.highlight());
        }

        if (project.video.showProgressBar && progressOut < 1) {
            AffineTransform old = g.getTransform();
            Composite oldComp = g.getComposite();
            g.translate(0, layout.progress().height * 0.8 * progressOut);
            g.setComposite(AlphaComposite.SrcOver.derive((float) (1 - progressOut)));
            drawProgress(g, layout, challenge, paintedKeys, timeMs, palette);
            g.setComposite(oldComp);
            g.setTransform(old);
        }

        drawMessageArea(g, layout, timeline, timeMs, language, isCelebrating(timeline, timeMs), theme);
        drawCelebrationFx(g, timeline, timeMs, w, h, palette);

        if (project.video.showWatermark && profile != null && profile.name != null) {
            g.setFont(FontRegistry.bodyBold(layout.s(22)));
            g.setColor(new Color(24, 49, 83, 110));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(profile.name, layout.safeSide(), h - layout.safeBottom() / 2 - fm.getDescent());
        }
        g.dispose();
        return frame;
    }

    private FinaleState finaleState(Timeline timeline, String challengeId, long timeMs) {
        if (timeline == null) return FinaleState.NONE;
        long doneAt = -1, transStart = -1, transMs = 0;
        int uiHide = 600;
        FinalRevealTransition transition = FinalRevealTransition.CROSSFADE;
        boolean sparkles = false;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (!challengeIdEquals(e.challengeId, challengeId)) continue;
            if (e.type == EventType.PIXEL_ART_COMPLETED) {
                doneAt = e.timestampMs;
                uiHide = visualInt(e, "uiHideMs", 600);
            } else if (e.type == EventType.FINAL_REVEAL_TRANSITION_STARTED) {
                transStart = e.timestampMs;
                transMs = e.durationMs;
                Object tr = e.visual.get("transition");
                try {
                    if (tr != null) transition = FinalRevealTransition.valueOf(tr.toString());
                } catch (IllegalArgumentException ignored) {
                }
                sparkles = Boolean.TRUE.equals(e.visual.get("sparkles"));
            }
        }
        return new FinaleState(doneAt, uiHide, transStart, transMs, transition, sparkles);
    }

    private StudioBoard fitStudioBoard(Rectangle zone, Challenge challenge, int framePad) {
        int cols = Math.max(1, challenge.grid.width);
        int rows = Math.max(1, challenge.grid.height);
        double maxW = zone.width - framePad * 2.0;
        double maxH = zone.height - framePad * 2.0 - framePad * 0.5;
        double cell = Math.max(2, Math.min(maxW / cols, maxH / rows));
        double gx = zone.x + (zone.width - cell * cols) / 2.0;
        double gy = zone.y + (zone.height - cell * rows) / 2.0;
        return new StudioBoard(gx, gy, cell, cols, rows, framePad);
    }

    private static StudioBoard lerpBoard(StudioBoard a, StudioBoard b, double t) {
        if (t <= 0) return a;
        if (t >= 1) return b;
        return new StudioBoard(a.gx() + (b.gx() - a.gx()) * t, a.gy() + (b.gy() - a.gy()) * t,
                a.cell() + (b.cell() - a.cell()) * t, a.cols(), a.rows(), a.framePad());
    }

    private static StudioBoard scaleBoard(StudioBoard b, double s) {
        double cx = b.gx() + b.gridW() / 2, cy = b.gy() + b.gridH() / 2;
        double cell = b.cell() * s;
        return new StudioBoard(cx - cell * b.cols() / 2, cy - cell * b.rows() / 2, cell, b.cols(), b.rows(), b.framePad());
    }

    /**
     * COLOR_BY_NUMBER: paper cells with numbers, subtle borders and an optional faint silhouette.
     * HIDDEN_GRID: every cell (subject and paper) is the same light tile with a border — no numbers, no outline.
     * MYSTERY_REVEAL: blank white canvas; only painted pixels appear.
     */
    private void drawStudioGrid(Graphics2D g, Challenge challenge, Set<String> painted, StudioBoard b, VideoSettings video,
                                Timeline timeline, long timeMs, double completeFade, boolean complete) {
        RevealMode mode = challenge.revealMode != null ? challenge.revealMode : RevealMode.COLOR_BY_NUMBER;
        Color paper = decode(video.uncoloredBackground, Color.WHITE);
        Color neutral = new Color(0xEC, 0xF0, 0xF6);
        double hint = mode == RevealMode.COLOR_BY_NUMBER && challenge.silhouetteHint != null
                ? clamp01(challenge.silhouetteHint) : 0;
        boolean numbers = mode == RevealMode.COLOR_BY_NUMBER && video.showNumbers && b.cell() >= 7;
        boolean borders = mode != RevealMode.MYSTERY_REVEAL && video.showGrid;
        // Once the art is complete, worksheet scaffolding fades so the finished pixel art reads cleanly.
        double scaffold = complete ? 1 - completeFade : 1;

        int bx = (int) Math.round(b.gx()), by = (int) Math.round(b.gy());
        int bw = (int) Math.round(b.gridW()), bh = (int) Math.round(b.gridH());
        g.setColor(paper);
        g.fillRect(bx, by, bw, bh);

        // Opening: blank white board through intro + question; worksheet fades in with the difficulty beat.
        double sheetIn = worksheetReveal(timeline, challenge, timeMs);
        if (sheetIn <= 0) {
            return;
        }

        Font numberFont = FontRegistry.bodyBold((float) Math.max(6, b.cell() * 0.5));
        g.setFont(numberFont);
        FontMetrics fm = g.getFontMetrics();
        Color numberColor = decode(video.numberColor, new Color(71, 85, 105));
        String popKey = recentPaintKey(timeline, challenge.id, timeMs, 180);
        PixelCell popCell = null;
        Composite prev = g.getComposite();
        if (sheetIn < 1) {
            g.setComposite(AlphaComposite.SrcOver.derive((float) sheetIn));
        }

        for (PixelCell c : challenge.grid.cells) {
            int x0 = (int) Math.round(b.gx() + c.col * b.cell());
            int y0 = (int) Math.round(b.gy() + c.row * b.cell());
            int x1 = (int) Math.round(b.gx() + (c.col + 1) * b.cell());
            int y1 = (int) Math.round(b.gy() + (c.row + 1) * b.cell());
            if (!c.paintable) {
                if (mode == RevealMode.HIDDEN_GRID && scaffold > 0) {
                    g.setColor(mix(paper, neutral, scaffold));
                    g.fillRect(x0, y0, x1 - x0, y1 - y0);
                }
                continue;
            }
            String key = c.row + ":" + c.col;
            if (painted.contains(key)) {
                g.setColor(decode(c.finalColor, Color.GRAY));
                g.fillRect(x0, y0, x1 - x0, y1 - y0);
                if (key.equals(popKey)) popCell = c;
                continue;
            }
            switch (mode) {
                case HIDDEN_GRID -> {
                    g.setColor(neutral);
                    g.fillRect(x0, y0, x1 - x0, y1 - y0);
                }
                case COLOR_BY_NUMBER -> {
                    if (hint > 0) {
                        Color fc = decode(c.finalColor, Color.GRAY);
                        g.setColor(new Color(fc.getRed(), fc.getGreen(), fc.getBlue(), (int) Math.round(255 * hint)));
                        g.fillRect(x0, y0, x1 - x0, y1 - y0);
                    }
                    if (numbers) {
                        // Blank worksheet: unpainted cells show 0 (palette still carries the real color numbers).
                        String n = "0";
                        g.setColor(numberColor);
                        g.drawString(n, x0 + (x1 - x0 - fm.stringWidth(n)) / 2f,
                                y0 + (y1 - y0 + fm.getAscent() - fm.getDescent()) / 2f);
                    }
                }
                case MYSTERY_REVEAL -> {
                }
            }
        }

        if (borders && scaffold > 0) {
            int alpha = (int) Math.round((mode == RevealMode.HIDDEN_GRID ? 70 : 55) * scaffold);
            g.setColor(new Color(120, 136, 160, alpha));
            g.setStroke(new BasicStroke(1f));
            for (int col = 0; col <= b.cols(); col++) {
                int x = (int) Math.round(b.gx() + col * b.cell());
                g.drawLine(x, by, x, by + bh);
            }
            for (int row = 0; row <= b.rows(); row++) {
                int y = (int) Math.round(b.gy() + row * b.cell());
                g.drawLine(bx, y, bx + bw, y);
            }
        }
        g.setComposite(prev);

        if (popCell != null) {
            // The freshly painted pixel pops slightly above the board.
            double age = recentPaintAge(timeline, challenge.id, timeMs);
            double s = 1.0 + 0.6 * Math.sin(Math.PI * clamp01(age / 180.0));
            double size = b.cell() * s;
            double cx = b.gx() + (popCell.col + 0.5) * b.cell();
            double cy = b.gy() + (popCell.row + 0.5) * b.cell();
            Rectangle2D r = new Rectangle2D.Double(cx - size / 2, cy - size / 2, size, size);
            g.setColor(decode(popCell.finalColor, Color.GRAY));
            g.fill(r);
            g.setColor(new Color(255, 255, 255, 150));
            g.setStroke(new BasicStroke(Math.max(1f, (float) (b.cell() * 0.15))));
            g.draw(r);
        }
    }

    private double recentPaintAge(Timeline timeline, String challengeId, long timeMs) {
        long last = -1;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type == EventType.CELL_PAINTED && challengeIdEquals(e.challengeId, challengeId)) last = e.timestampMs;
        }
        return last < 0 ? 1e9 : timeMs - last;
    }

    /** The original illustration over the board, aligned with the pixel art via {@link ArtworkPlacement}. */
    private void drawOriginalArtwork(Graphics2D g, OriginalArtworkService.Artwork art, StudioBoard b, double p,
                                     FinalRevealTransition transition) {
        ArtworkPlacement pl = art.placement();
        double dx = b.gx() + pl.x * b.cell();
        double dy = b.gy() + pl.y * b.cell();
        int w = Math.max(1, (int) Math.round(pl.w * b.cell()));
        int h = Math.max(1, (int) Math.round(pl.h * b.cell()));
        BufferedImage scaled = scaledOriginal(art.image(), w, h);
        int x = (int) Math.round(dx), y = (int) Math.round(dy);
        if (p >= 1 || transition == FinalRevealTransition.INSTANT) {
            g.drawImage(scaled, x, y, null);
            return;
        }
        Composite old = g.getComposite();
        if (transition == FinalRevealTransition.CROSSFADE) {
            g.setComposite(AlphaComposite.SrcOver.derive((float) easeInOut(p)));
            g.drawImage(scaled, x, y, null);
            g.setComposite(old);
            return;
        }
        // Magical reveal: the original blooms outward from the center through a soft-edged circle.
        double e = easeInOut(p);
        double maxR = Math.hypot(w, h) / 2.0;
        double feather = maxR * 0.35;
        double r = e * (maxR + feather);
        BufferedImage layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D lg = layer.createGraphics();
        lg.drawImage(scaled, 0, 0, null);
        lg.setComposite(AlphaComposite.DstIn);
        float inner = (float) Math.max(0, r - feather);
        float outer = (float) Math.max(inner + 1, r);
        lg.setPaint(new RadialGradientPaint(new Point2D.Double(w / 2.0, h / 2.0), outer,
                new float[]{0f, Math.max(0.001f, Math.min(0.999f, inner / outer)), 1f},
                new Color[]{Color.WHITE, Color.WHITE, new Color(255, 255, 255, 0)}));
        lg.fillRect(0, 0, w, h);
        lg.dispose();
        g.drawImage(layer, x, y, null);
        // Soft glowing ring at the reveal front (low alpha: no flashing).
        if (r > 2) {
            float a = (float) (0.28 * Math.sin(Math.PI * e));
            Shape oldClip = g.getClip();
            g.clip(new Rectangle(x, y, w, h));
            g.setComposite(AlphaComposite.SrcOver.derive(a));
            g.setColor(new Color(255, 246, 200));
            g.setStroke(new BasicStroke((float) Math.max(4, feather * 0.35)));
            double cr = Math.max(1, r - feather / 2);
            g.draw(new Ellipse2D.Double(x + w / 2.0 - cr, y + h / 2.0 - cr, cr * 2, cr * 2));
            g.setClip(oldClip);
        }
        g.setComposite(old);
    }

    private BufferedImage scaledOriginal(BufferedImage src, int w, int h) {
        if (scaledOriginal != null && scaledOriginalSource == src
                && scaledOriginal.getWidth() == w && scaledOriginal.getHeight() == h) {
            return scaledOriginal;
        }
        BufferedImage cur = src;
        // Halve first when shrinking a lot so the downscale stays smooth.
        while (cur.getWidth() / 2 >= w && cur.getHeight() / 2 >= h) {
            BufferedImage half = new BufferedImage(cur.getWidth() / 2, cur.getHeight() / 2, BufferedImage.TYPE_INT_RGB);
            Graphics2D hg = half.createGraphics();
            hg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            hg.drawImage(cur, 0, 0, half.getWidth(), half.getHeight(), null);
            hg.dispose();
            cur = half;
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D og = out.createGraphics();
        og.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        og.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        og.drawImage(cur, 0, 0, w, h, null);
        og.dispose();
        scaledOriginal = out;
        scaledOriginalSource = src;
        return out;
    }

    /** Twinkling four-point sparkles over the board around the transformation. */
    private void drawSparkles(Graphics2D g, StudioBoard b, long timeMs, long start, long span, double transP) {
        if (timeMs < start || timeMs > start + span) return;
        java.util.Random rnd = new java.util.Random(start * 31 + 17);
        Composite old = g.getComposite();
        for (int i = 0; i < 34; i++) {
            double px = 0.06 + rnd.nextDouble() * 0.88;
            double py = 0.06 + rnd.nextDouble() * 0.88;
            long born = start + (long) (rnd.nextDouble() * span * 0.75);
            long life = 450 + rnd.nextInt(350);
            double size = b.cell() * (1.6 + rnd.nextDouble() * 2.2);
            boolean gold = rnd.nextBoolean();
            if (timeMs < born || timeMs > born + life) continue;
            double k = Math.sin(Math.PI * (timeMs - born) / (double) life);
            // sin(π) can be a tiny negative from FP error — AlphaComposite rejects out-of-range alpha.
            float sparkleA = (float) clamp01(0.85 * k);
            if (sparkleA <= 0.01f) continue;
            double cx = b.gx() + px * b.gridW();
            double cy = b.gy() + py * b.gridH();
            g.setComposite(AlphaComposite.SrcOver.derive(sparkleA));
            drawTwinkle(g, cx, cy, size * (0.6 + 0.4 * clamp01(k)), gold ? VideoSceneTheme.GOLD : Color.WHITE);
        }
        g.setComposite(old);
    }

    private void drawTwinkle(Graphics2D g, double cx, double cy, double r, Color c) {
        Path2D s = new Path2D.Double();
        double t = r * 0.18;
        s.moveTo(cx, cy - r);
        s.quadTo(cx + t, cy - t, cx + r, cy);
        s.quadTo(cx + t, cy + t, cx, cy + r);
        s.quadTo(cx - t, cy + t, cx - r, cy);
        s.quadTo(cx - t, cy - t, cx, cy - r);
        s.closePath();
        g.setColor(new Color(255, 255, 255, 120));
        g.fill(new Ellipse2D.Double(cx - t * 1.6, cy - t * 1.6, t * 3.2, t * 3.2));
        g.setColor(c);
        g.fill(s);
    }

    private void drawStudioGlow(Graphics2D g, StudioBoard b, long timeMs) {
        double cx = b.gx() + b.gridW() / 2, cy = b.gy() + b.gridH() / 2;
        float r = (float) (Math.max(b.gridW(), b.gridH()) / 2 + b.framePad() * 2);
        float pulse = 0.5f + 0.12f * (float) bounce(timeMs / 420.0);
        Paint old = g.getPaint();
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), r, new float[]{0f, 0.6f, 1f},
                new Color[]{new Color(255, 236, 120, (int) (150 * pulse)), new Color(255, 160, 210, (int) (70 * pulse)),
                        new Color(255, 255, 255, 0)}));
        g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g.setPaint(old);
    }

    private void drawStudioHeader(Graphics2D g, VideoSceneTheme.Layout layout, String language, long timeMs,
                                  Timeline timeline, Challenge challenge, boolean revealScene, BadgeFlyState badgeFly,
                                  SceneThemePalette palette) {
        Rectangle zone = layout.header();
        boolean reserveBadge = challenge.showDifficultyBadge && challenge.difficulty != null;
        int gap = layout.s(16);
        int badgeW = reserveBadge ? layout.s(240) : 0;
        int bannerH = Math.min(zone.height - layout.s(8), layout.s(96));
        int bannerW = reserveBadge ? zone.width - badgeW - gap : Math.min(zone.width, layout.s(960));
        int bx = reserveBadge ? zone.x : zone.x + (zone.width - bannerW) / 2;
        int by = zone.y + (zone.height - bannerH) / 2;
        int radius = layout.s(30);

        g.setColor(new Color(24, 49, 83, 55));
        g.fillRoundRect(bx + layout.s(6), by + layout.s(9), bannerW, bannerH, radius, radius);
        GradientPaint fill = revealScene
                ? new GradientPaint(bx, by, palette.accentB(), bx, by + bannerH, palette.accentGold())
                : new GradientPaint(bx, by, palette.bannerStart(), bx + bannerW, by + bannerH, palette.bannerEnd());
        g.setPaint(fill);
        g.fillRoundRect(bx, by, bannerW, bannerH, radius, radius);
        g.setColor(new Color(255, 255, 255, 80));
        g.fillRoundRect(bx + layout.s(14), by + layout.s(10), bannerW - layout.s(28), layout.s(26), layout.s(16), layout.s(16));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(6)));
        g.drawRoundRect(bx, by, bannerW, bannerH, radius, radius);

        String title = revealScene ? studioRevealTitle(language, timeline, timeMs) : headerTitle(language, timeline, timeMs);
        int size = layout.s(46);
        while (size > layout.s(22)) {
            g.setFont(FontRegistry.forText(FontRegistry.display(size), title));
            if (g.getFontMetrics().stringWidth(title) + size * 0.4 <= bannerW - layout.s(56)) break;
            size -= 2;
        }
        drawOutlinedText(g, title, bx + bannerW / 2, by + bannerH / 2, size, true, Color.WHITE, VideoSceneTheme.OUTLINE);
        drawStar(g, bx + layout.s(20), by + layout.s(16), layout.s(12) + 2 * bounce(timeMs / 200.0), palette.accentGold());
        drawStar(g, bx + bannerW - layout.s(22), by + bannerH - layout.s(18), layout.s(11), Color.WHITE);

        // Settled badge only; the flying intro is drawn over the board after the worksheet.
        if (reserveBadge && badgeFly.announced() && !badgeFly.flying()) {
            Rectangle r = new Rectangle(bx + bannerW + gap, by, badgeW, bannerH);
            drawDifficultyBadge(g, layout, r, challenge.difficulty, language, timeMs, badgeFly.highlight());
        }
    }

    private BadgeFlyState badgeFlyState(Timeline timeline, Challenge challenge, long timeMs) {
        if (timeline == null || challenge == null || !challenge.showDifficultyBadge || challenge.difficulty == null) {
            return BadgeFlyState.IDLE;
        }
        TimelineEvent diff = null;
        for (TimelineEvent e : timeline.events) {
            if (e.visual == null || !Boolean.TRUE.equals(e.visual.get("highlightDifficultyBadge"))) continue;
            if (challenge.id != null && e.challengeId != null && !challenge.id.equals(e.challengeId)) continue;
            diff = e;
            break;
        }
        if (diff == null) return BadgeFlyState.IDLE;
        if (timeMs < diff.timestampMs) return BadgeFlyState.HIDDEN;
        boolean highlight = timeMs <= diff.timestampMs + Math.max(1, diff.durationMs);
        if (!Boolean.TRUE.equals(diff.visual.get("badgeFlyFromBoard"))) {
            return new BadgeFlyState(true, false, 1, highlight);
        }
        int flyMs = 700;
        Object raw = diff.visual.get("badgeFlyMs");
        if (raw instanceof Number n) flyMs = Math.max(200, n.intValue());
        double progress = easeInOut(clamp01((timeMs - diff.timestampMs) / (double) flyMs));
        boolean flying = progress < 1;
        return new BadgeFlyState(true, flying, progress, highlight || flying);
    }

    private static Rectangle difficultyBadgeHeaderSlot(VideoSceneTheme.Layout layout, Challenge challenge) {
        Rectangle zone = layout.header();
        boolean badge = challenge.showDifficultyBadge && challenge.difficulty != null;
        int gap = layout.s(16);
        int badgeW = badge ? layout.s(290) : 0;
        int bannerH = Math.min(zone.height - layout.s(14), layout.s(124));
        int bannerW = badge ? zone.width - badgeW - gap : Math.min(zone.width, layout.s(960));
        int bx = badge ? zone.x : zone.x + (zone.width - bannerW) / 2;
        int by = zone.y + (zone.height - bannerH) / 2;
        return new Rectangle(bx + bannerW + gap, by, badgeW, bannerH);
    }

    /** Oversized badge centered on the painting board (start of the fly-in). */
    private static Rectangle difficultyBadgeBoardSlot(VideoSceneTheme.Layout layout, StudioBoard board, Rectangle headerSlot) {
        int w = Math.min((int) Math.round(board.gridW() * 0.72), layout.s(420));
        int h = Math.min((int) Math.round(board.gridH() * 0.28), layout.s(200));
        w = Math.max(w, headerSlot.width);
        h = Math.max(h, (int) Math.round(headerSlot.height * 1.35));
        int x = (int) Math.round(board.gx() + (board.gridW() - w) / 2.0);
        int y = (int) Math.round(board.gy() + (board.gridH() - h) / 2.0);
        return new Rectangle(x, y, w, h);
    }

    private static Rectangle lerpRect(Rectangle a, Rectangle b, double t) {
        t = clamp01(t);
        return new Rectangle(
                (int) Math.round(a.x + (b.x - a.x) * t),
                (int) Math.round(a.y + (b.y - a.y) * t),
                (int) Math.round(a.width + (b.width - a.width) * t),
                (int) Math.round(a.height + (b.height - a.height) * t));
    }

    private String studioRevealTitle(String language, Timeline timeline, long timeMs) {
        boolean pt = language != null && language.toLowerCase().startsWith("pt");
        if (findEvent(timeline, timeMs, EventType.ENGAGEMENT_DISPLAYED) != null
                || findEvent(timeline, timeMs, EventType.OUTRO_STARTED) != null) {
            TimelineEvent eng = findEvent(timeline, timeMs, EventType.ENGAGEMENT_DISPLAYED);
            if (eng != null && (Boolean.TRUE.equals(eng.visual.get("likeSubscribe"))
                    || Boolean.TRUE.equals(eng.visual.get("subscribeAnimation")))) {
                return pt ? "INSCREVA-SE!" : "SUBSCRIBE!";
            }
            return pt ? "VOCÊ ACERTOU?" : "DID YOU GET IT?";
        }
        if (findEvent(timeline, timeMs, EventType.CELEBRATION_STARTED) != null
                || findEvent(timeline, timeMs, EventType.ANSWER_DISPLAYED) != null) {
            return pt ? "PARABÉNS!" : "GREAT JOB!";
        }
        return pt ? "SURPRESA!" : "SURPRISE!";
    }

    static Color badgeColor(Difficulty d) {
        return switch (d) {
            case EASY -> new Color(0x22, 0xC5, 0x5E);
            case MEDIUM -> new Color(0xFF, 0x8A, 0x00);
            case HARD -> new Color(0x8B, 0x5C, 0xF6);
        };
    }

    /** "LEVEL n" over the difficulty name in a chunky candy pill with one to three stars. */
    private void drawDifficultyBadge(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle r, Difficulty d,
                                     String language, long timeMs, boolean highlight) {
        int level = d.ordinal() + 1;
        String top = localization.msg(language, "badge.level").replace("{0}", String.valueOf(level));
        String name = localization.msg(language, "difficulty." + d.name().toLowerCase());
        Color base = badgeColor(d);
        Color dark = base.darker();
        double bob = Math.sin(timeMs / (highlight ? 180.0 : 520.0)) * layout.s(highlight ? 6 : 2);
        double pop = highlight ? 1.08 + 0.04 * bounce(timeMs / 160.0) : 1.0;
        AffineTransform old = g.getTransform();
        g.translate(r.x + r.width / 2.0, r.y + r.height / 2.0);
        g.scale(pop, pop);
        g.translate(-(r.x + r.width / 2.0), -(r.y + r.height / 2.0) + bob);
        int arc = r.height;
        if (highlight) {
            float pulse = 0.35f + 0.25f * (float) bounce(timeMs / 140.0);
            g.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), (int) (pulse * 180)));
            int glow = layout.s(18);
            g.fillRoundRect(r.x - glow, r.y - glow, r.width + glow * 2, r.height + glow * 2, arc + glow, arc + glow);
            g.setColor(new Color(255, 246, 180, 160));
            g.setStroke(new BasicStroke(layout.s(10)));
            g.drawRoundRect(r.x - layout.s(8), r.y - layout.s(8), r.width + layout.s(16), r.height + layout.s(16),
                    arc + layout.s(12), arc + layout.s(12));
        }
        g.setColor(new Color(24, 49, 83, 70));
        g.fillRoundRect(r.x + layout.s(5), r.y + layout.s(8), r.width, r.height, arc, arc);
        g.setPaint(new GradientPaint(r.x, r.y, base.brighter(), r.x, r.y + r.height, dark));
        g.fillRoundRect(r.x, r.y, r.width, r.height, arc, arc);
        g.setColor(new Color(255, 255, 255, highlight ? 140 : 85));
        g.fillRoundRect(r.x + layout.s(16), r.y + layout.s(9), r.width - layout.s(32), r.height / 3, arc / 2, arc / 2);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(highlight ? 9 : 7)));
        g.drawRoundRect(r.x, r.y, r.width, r.height, arc, arc);
        g.setColor(highlight ? VideoSceneTheme.GOLD : VideoSceneTheme.OUTLINE);
        g.setStroke(new BasicStroke(layout.s(highlight ? 4 : 2)));
        g.drawRoundRect(r.x - layout.s(4), r.y - layout.s(4), r.width + layout.s(8), r.height + layout.s(8), arc + layout.s(8), arc + layout.s(8));

        int cx = r.x + r.width / 2;
        g.setFont(FontRegistry.forText(FontRegistry.round(layout.s(24)), top));
        FontMetrics tfm = g.getFontMetrics();
        int ty = r.y + layout.s(12) + tfm.getAscent();
        g.setColor(new Color(0, 0, 0, 70));
        g.drawString(top, cx - tfm.stringWidth(top) / 2 + 2, ty + 2);
        g.setColor(Color.WHITE);
        g.drawString(top, cx - tfm.stringWidth(top) / 2, ty);

        int nameSize = layout.s(highlight ? 52 : 46);
        while (nameSize > layout.s(24)) {
            g.setFont(FontRegistry.forText(FontRegistry.display(nameSize), name));
            if (g.getFontMetrics().stringWidth(name) <= r.width - layout.s(48)) break;
            nameSize -= 2;
        }
        drawOutlinedText(g, name, cx, r.y + r.height * 64 / 100, nameSize, true, Color.WHITE, VideoSceneTheme.OUTLINE);

        int star = layout.s(highlight ? 16 : 13);
        for (int i = 0; i < level; i++) {
            double sx = r.x + r.width - layout.s(18) - i * (star * 2 + layout.s(2));
            drawStar(g, sx, r.y + layout.s(4), star + bounce(timeMs / (highlight ? 120.0 : 240.0) + i), VideoSceneTheme.GOLD);
        }
        g.setTransform(old);
    }

    /**
     * One row of up to {@code maxVisibleSwatches} swatches in paint order: the active color plus the next colors
     * still to paint. A finished color keeps its check mark for {@link #SWATCH_DONE_GRACE_MS} before the next color
     * takes its slot.
     */
    static List<PaletteColor> studioSwatches(Challenge challenge, List<String> paintOrder, Map<String, Integer> paintedCounts,
                                             Map<String, Long> completedAt, String activeColorId, long timeMs) {
        List<PaletteColor> all = new java.util.ArrayList<>(challenge.palette.colors);
        Map<String, Integer> rank = new HashMap<>();
        for (int i = 0; i < paintOrder.size(); i++) rank.putIfAbsent(paintOrder.get(i), i);
        all.sort(java.util.Comparator.comparingInt((PaletteColor pc) -> rank.getOrDefault(pc.id, 10_000 + pc.number)));
        int max = challenge.maxVisibleSwatches > 0 ? challenge.maxVisibleSwatches : 6;
        if (all.size() <= max) return all;
        java.util.LinkedHashSet<PaletteColor> chosen = new java.util.LinkedHashSet<>();
        for (PaletteColor pc : all) {
            if (chosen.size() >= max) break;
            boolean done = pc.cellCount > 0 && paintedCounts.getOrDefault(pc.id, 0) >= pc.cellCount;
            Long at = completedAt.get(pc.id);
            boolean lingering = done && at != null && timeMs - at < SWATCH_DONE_GRACE_MS;
            if (!done || lingering || pc.id.equals(activeColorId)) chosen.add(pc);
        }
        for (int i = all.size() - 1; i >= 0 && chosen.size() < max; i--) chosen.add(all.get(i));
        List<PaletteColor> out = new java.util.ArrayList<>();
        for (PaletteColor pc : all) if (chosen.contains(pc)) out.add(pc);
        return out;
    }

    private void drawStudioPalette(Graphics2D g, VideoSceneTheme.Layout layout, Challenge challenge, Timeline timeline,
                                   Map<String, Integer> paintedCounts, long timeMs, double out, String language) {
        if (challenge.palette == null || challenge.palette.colors.isEmpty()) return;
        List<String> order = new java.util.ArrayList<>();
        Map<String, Long> completedAt = new HashMap<>();
        String active = null;
        for (TimelineEvent e : timeline.events) {
            if (!challengeIdEquals(e.challengeId, challenge.id) || e.colorId == null) continue;
            if (e.type == EventType.COLOR_GROUP_STARTED) {
                if (!order.contains(e.colorId)) order.add(e.colorId);
                if (e.timestampMs <= timeMs) active = e.colorId;
            } else if (e.type == EventType.COLOR_GROUP_COMPLETED && e.timestampMs <= timeMs) {
                completedAt.put(e.colorId, e.timestampMs);
            }
        }
        List<PaletteColor> visible = studioSwatches(challenge, order, paintedCounts, completedAt, active, timeMs);
        int n = visible.size();
        Rectangle zone = layout.palette();
        int trayH = zone.height - layout.s(12);
        int trayW = zone.width;
        int tx = zone.x;
        int ty = zone.y + (zone.height - trayH) / 2;

        AffineTransform oldTx = g.getTransform();
        Composite oldComp = g.getComposite();
        g.translate(0, -zone.height * 0.7 * out);
        g.setComposite(AlphaComposite.SrcOver.derive((float) (1 - out)));

        g.setColor(new Color(24, 49, 83, 40));
        g.fillRoundRect(tx + layout.s(4), ty + layout.s(7), trayW, trayH, layout.s(34), layout.s(34));
        g.setColor(new Color(255, 248, 230, 235));
        g.fillRoundRect(tx, ty, trayW, trayH, layout.s(34), layout.s(34));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(5)));
        g.drawRoundRect(tx, ty, trayW, trayH, layout.s(34), layout.s(34));

        int pad = layout.s(14);
        int gap = layout.s(16);
        int box = Math.min((trayW - pad * 2 - gap * (n - 1)) / Math.max(1, n), trayH - pad * 2 - layout.s(6));
        int rowW = n * box + (n - 1) * gap;
        int x0 = tx + (trayW - rowW) / 2;
        int y0 = ty + (trayH - box) / 2;
        for (int i = 0; i < n; i++) {
            PaletteColor pc = visible.get(i);
            boolean isActive = pc.id != null && pc.id.equals(active);
            boolean done = pc.cellCount > 0 && paintedCounts.getOrDefault(pc.id, 0) >= pc.cellCount;
            drawSwatch(g, layout, pc, x0 + i * (box + gap), y0, box, isActive && !done, done, timeMs);
        }
        g.setComposite(oldComp);
        g.setTransform(oldTx);
    }

    private void drawSwatch(Graphics2D g, VideoSceneTheme.Layout layout, PaletteColor pc, int x, int y, int box,
                            boolean active, boolean done, long timeMs) {
        double pulse = active ? 1.0 + 0.07 * bounce(timeMs / 220.0) : 1.0;
        int d = (int) Math.round(box * pulse);
        int dx = x - (d - box) / 2;
        int dy = y - (d - box) / 2;
        int arc = layout.s(26);
        if (active) {
            g.setColor(VideoSceneTheme.GOLD_GLOW);
            g.fillRoundRect(dx - layout.s(8), dy - layout.s(8), d + layout.s(16), d + layout.s(16), arc + layout.s(8), arc + layout.s(8));
        }
        g.setColor(new Color(24, 49, 83, 55));
        g.fillRoundRect(dx + layout.s(3), dy + layout.s(6), d, d, arc, arc);
        Color fill = decode(pc.hex, Color.GRAY);
        g.setColor(fill);
        g.fillRoundRect(dx, dy, d, d, arc, arc);
        g.setColor(new Color(255, 255, 255, 110));
        g.fillRoundRect(dx + layout.s(8), dy + layout.s(7), d - layout.s(16), d / 3, arc / 2, arc / 2);
        g.setStroke(new BasicStroke(active ? layout.s(8) : layout.s(5)));
        g.setColor(active ? VideoSceneTheme.GOLD : Color.WHITE);
        g.drawRoundRect(dx, dy, d, d, arc, arc);
        g.setStroke(new BasicStroke(layout.s(2)));
        g.setColor(new Color(24, 49, 83, 120));
        g.drawRoundRect(dx - layout.s(3), dy - layout.s(3), d + layout.s(6), d + layout.s(6), arc + layout.s(4), arc + layout.s(4));

        String num = String.valueOf(pc.number);
        g.setFont(FontRegistry.display(Math.max(14, d * 0.46f)));
        FontMetrics fm = g.getFontMetrics();
        int nx = dx + (d - fm.stringWidth(num)) / 2;
        int ny = dy + (d + fm.getAscent() - fm.getDescent()) / 2;
        g.setColor(new Color(0, 0, 0, 90));
        g.drawString(num, nx + 2, ny + 2);
        g.setColor(contrastInk(fill));
        g.drawString(num, nx, ny);
        if (active) drawMiniBrush(g, dx + d / 2, dy - layout.s(8), layout.s(18));
        if (done) {
            int b = layout.s(40);
            int bx = dx + d - b + layout.s(8);
            int by = dy - layout.s(8);
            g.setColor(new Color(0x22, 0xC5, 0x5E));
            g.fillOval(bx, by, b, b);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(layout.s(4)));
            g.drawOval(bx, by, b, b);
            g.setStroke(new BasicStroke(layout.s(5), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(bx + b / 4, by + b / 2, bx + b * 5 / 12, by + b * 3 / 4);
            g.drawLine(bx + b * 5 / 12, by + b * 3 / 4, bx + b * 3 / 4, by + b / 3);
        }
    }

    private static Color mix(Color a, Color b, double t) {
        t = clamp01(t);
        return new Color((int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static double easeInOut(double t) {
        t = clamp01(t);
        return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
    }

    // --- Shared helpers -------------------------------------------------------------

    /**
     * Worksheet visibility for opening. Legacy {@code blankBoard} questions keep a white board until
     * they end; P0-A openings omit {@code blankBoard} so painting can start immediately under the question.
     */
    private double worksheetReveal(Timeline timeline, Challenge challenge, long timeMs) {
        if (timeline == null || challenge == null) return 1;
        TimelineEvent question = null;
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.QUESTION_DISPLAYED) continue;
            if (challenge.id != null && !challenge.id.equals(e.challengeId)) continue;
            if (Boolean.TRUE.equals(e.visual.get("blankBoard"))) {
                question = e;
                break;
            }
        }
        if (question == null) return 1;
        long appearAt = question.timestampMs + question.durationMs;
        if (timeMs < appearAt) return 0;
        return easeInOut(clamp01((timeMs - appearAt) / 420.0));
    }

    private static int lineBlockWidth(FontMetrics fm, List<String> lines) {
        int w = 0;
        for (String line : lines) w = Math.max(w, fm.stringWidth(line));
        return w;
    }

    /** Soft wrap into at most {@code maxLines} lines (last line keeps leftover words). */
    private static List<String> wrapLines(FontMetrics fm, String text, int maxW, int maxLines) {
        if (text == null || text.isBlank()) return List.of();
        if (maxLines <= 1 || fm.stringWidth(text) <= maxW) return List.of(text);
        String[] words = text.trim().split("\\s+");
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            String trial = cur.isEmpty() ? word : cur + " " + word;
            boolean lastLine = lines.size() >= maxLines - 1;
            if (!lastLine && !cur.isEmpty() && fm.stringWidth(trial) > maxW) {
                lines.add(cur.toString());
                cur = new StringBuilder(word);
            } else {
                if (!cur.isEmpty()) cur.append(' ');
                cur.append(word);
            }
        }
        if (!cur.isEmpty()) lines.add(cur.toString());
        return lines;
    }

    private void drawOutlinedText(Graphics2D g, String text, int cx, int baselineOrCenterY, int fontSize,
                                  boolean centeredVertically, Color fill, Color outline) {
        Font font = FontRegistry.forText(FontRegistry.display(fontSize), text);
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        int x = cx - fm.stringWidth(text) / 2;
        int y = centeredVertically
                ? baselineOrCenterY + (fm.getAscent() - fm.getDescent()) / 2
                : baselineOrCenterY + fm.getAscent() / 2;

        float stroke = Math.max(3f, fontSize * 0.12f);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0, 0, 0, 60));
        g.drawString(text, x + 3, y + 4);
        Shape outlineShape = font.createGlyphVector(g.getFontRenderContext(), text).getOutline(x, y);
        g.setColor(outline);
        g.fill(outlineShape);
        g.setColor(fill);
        // Invert roles for strong cartoon outline: fill interior over thick outline stroke
        g.setColor(outline);
        g.setStroke(new BasicStroke(stroke * 1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(outlineShape);
        g.setColor(fill);
        g.fill(outlineShape);
    }

    private TimelineEvent activeTextEvent(Timeline timeline, long timeMs) {
        if (timeline == null) return null;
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
        return active;
    }

    private TimelineEvent findEvent(Timeline timeline, long timeMs, EventType type) {
        TimelineEvent found = null;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type == type && (e.durationMs == 0 || timeMs <= e.timestampMs + e.durationMs)) {
                found = e;
            }
        }
        return found;
    }

    private boolean isCelebrating(Timeline timeline, long timeMs) {
        return findEvent(timeline, timeMs, EventType.CELEBRATION_STARTED) != null
                || findEvent(timeline, timeMs, EventType.ANSWER_DISPLAYED) != null
                || findEvent(timeline, timeMs, EventType.IMAGE_REVEALED) != null;
    }

    private boolean isRevealScene(Timeline timeline, long timeMs) {
        if (timeline == null) return false;
        // Once the finale begins, stay in the reward layout through outro/engagement.
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type == EventType.IMAGE_REVEALED
                    || e.type == EventType.ANSWER_DISPLAYED
                    || e.type == EventType.CELEBRATION_STARTED) {
                return true;
            }
        }
        return false;
    }

    private void drawRevealHeader(Graphics2D g, VideoSceneTheme.Layout layout, String language, long timeMs,
                                  Timeline timeline, SceneThemePalette palette) {
        Rectangle zone = layout.header();
        boolean pt = language != null && language.toLowerCase().startsWith("pt");
        String title = pt ? "PARABÉNS!" : "GREAT JOB!";
        if (timeline != null) {
            if (findEvent(timeline, timeMs, EventType.ENGAGEMENT_DISPLAYED) != null
                    || findEvent(timeline, timeMs, EventType.OUTRO_STARTED) != null) {
                title = pt ? "VOCÊ ACERTOU?" : "DID YOU GET IT?";
            }
        }
        int bannerH = Math.min(zone.height - layout.s(8), layout.s(160));
        int bannerW = Math.min(zone.width, layout.s(960));
        int bx = zone.x + (zone.width - bannerW) / 2;
        int by = zone.y + Math.max(layout.s(4), (zone.height - bannerH) / 2);

        g.setColor(new Color(24, 49, 83, 55));
        g.fillRoundRect(bx + layout.s(8), by + layout.s(10), bannerW, bannerH, layout.s(40), layout.s(40));
        GradientPaint gp = new GradientPaint(bx, by, palette.accentB(), bx, by + bannerH, palette.accentGold());
        g.setPaint(gp);
        g.fillRoundRect(bx, by, bannerW, bannerH, layout.s(40), layout.s(40));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(layout.s(7)));
        g.drawRoundRect(bx, by, bannerW, bannerH, layout.s(40), layout.s(40));
        drawOutlinedText(g, title, bx + bannerW / 2, by + bannerH / 2, layout.s(68), true, Color.WHITE, VideoSceneTheme.OUTLINE);
        drawStar(g, bx + layout.s(30), by + layout.s(24), layout.s(20) + 3 * bounce(timeMs / 160.0), palette.accentGold());
        drawStar(g, bx + bannerW - layout.s(40), by + bannerH - layout.s(36), layout.s(18) + 2 * bounce(timeMs / 180.0), Color.WHITE);
    }

    private void drawRevealGlow(Graphics2D g, BoardGeom board, long timeMs) {
        int cx = board.gx + board.gridW / 2;
        int cy = board.gy + board.gridH / 2;
        int r = Math.max(board.gridW, board.gridH) / 2 + board.framePad * 2;
        float pulse = 0.55f + 0.2f * (float) bounce(timeMs / 260.0);
        RadialGradientPaint glow = new RadialGradientPaint(
                cx, cy, r,
                new float[]{0f, 0.55f, 1f},
                new Color[]{
                        new Color(255, 236, 120, (int) (170 * pulse)),
                        new Color(255, 140, 200, (int) (90 * pulse)),
                        new Color(255, 255, 255, 0)
                });
        Paint old = g.getPaint();
        g.setPaint(glow);
        g.fillOval(cx - r, cy - r, r * 2, r * 2);
        g.setPaint(old);
    }

    private String recentPaintKey(Timeline timeline, String challengeId, long timeMs, int windowMs) {
        if (timeline == null) return null;
        String key = null;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (e.type != EventType.CELL_PAINTED) continue;
            if (!challengeIdEquals(e.challengeId, challengeId)) continue;
            if (timeMs - e.timestampMs <= windowMs && e.row != null && e.col != null) {
                key = e.row + ":" + e.col;
            }
        }
        return key;
    }

    private String activeColorId(Timeline timeline, String challengeId, long timeMs) {
        if (timeline == null) return null;
        String id = null;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs > timeMs) break;
            if (!challengeIdEquals(e.challengeId, challengeId)) continue;
            if (e.type == EventType.COLOR_GROUP_STARTED && e.colorId != null) id = e.colorId;
            if (e.type == EventType.COLOR_GROUP_COMPLETED && e.colorId != null && e.colorId.equals(id)) {
                // keep completed as active until next group starts
            }
        }
        return id;
    }

    private Map<String, Integer> paintedCounts(Challenge challenge, Set<String> painted) {
        Map<String, Integer> paintedCounts = new HashMap<>();
        for (PixelCell cell : challenge.grid.cells) {
            if (!cell.paintable) continue;
            if (painted.contains(cell.row + ":" + cell.col)) {
                paintedCounts.merge(cell.colorId, 1, Integer::sum);
            }
        }
        return paintedCounts;
    }

    private boolean challengeIdEquals(String a, String b) {
        if (a == null || b == null) return a == b;
        return a.equals(b);
    }

    private Color contrastInk(Color bg) {
        double lum = (0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue()) / 255.0;
        return lum > 0.62 ? VideoSceneTheme.OUTLINE : Color.WHITE;
    }

    private double bounce(double t) {
        return 0.5 + 0.5 * Math.sin(t);
    }

    private double easeOutBack(double t) {
        double c1 = 1.70158;
        double c3 = c1 + 1;
        return 1 + c3 * Math.pow(t - 1, 3) + c1 * Math.pow(t - 1, 2);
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
