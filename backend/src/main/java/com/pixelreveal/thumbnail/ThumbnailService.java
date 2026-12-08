package com.pixelreveal.thumbnail;

import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.timeline.PaintingOrderService;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class ThumbnailService {
    private final PaintingOrderService paintingOrder;

    public ThumbnailService(PaintingOrderService paintingOrder) {
        this.paintingOrder = paintingOrder;
    }

    public void generate(Project project, Challenge challenge, String language, ChannelProfile profile, Path output) throws IOException {
        int w = project.video.width;
        int h = project.video.height;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color bg = Color.decode(project.thumbnail.backgroundColor);
        g.setPaint(new GradientPaint(0, 0, bg.brighter(), w, h, bg.darker()));
        g.fillRect(0, 0, w, h);

        List<PixelCell> ordered = paintingOrder.orderCells(challenge);
        int paintable = (int) ordered.stream().filter(c -> c.paintable).count();
        int revealCount = (int) (paintable * (project.thumbnail.revealPercent / 100.0));
        Set<String> painted = new HashSet<>();
        int count = 0;
        for (PixelCell cell : ordered) {
            if (!cell.paintable) continue;
            if (count++ >= revealCount) break;
            painted.add(cell.row + ":" + cell.col);
        }

        int gridSize = (int) (Math.min(w, h) * 0.7);
        int cell = Math.max(4, gridSize / Math.max(challenge.grid.width, challenge.grid.height));
        int gx = (w - cell * challenge.grid.width) / 2;
        int gy = (h - cell * challenge.grid.height) / 2 - 40;
        for (PixelCell c : challenge.grid.cells) {
            if (!c.paintable) continue;
            int x = gx + c.col * cell;
            int y = gy + c.row * cell;
            if (painted.contains(c.row + ":" + c.col)) {
                g.setColor(Color.decode(c.finalColor));
            } else {
                g.setColor(new Color(30, 41, 59));
            }
            g.fillRect(x, y, cell, cell);
            g.setColor(new Color(51, 65, 85));
            g.drawRect(x, y, cell - 1, cell - 1);
        }

        if (project.thumbnail.showQuestionMark) {
            g.setFont(new Font("SansSerif", Font.BOLD, 180));
            g.setColor(new Color(255, 255, 255, 200));
            g.drawString("?", w / 2 - 50, gy - 40);
        }

        String title = project.localized.containsKey(language) ? project.localized.get(language).title : "Pixel Reveal";
        g.setFont(new Font("SansSerif", Font.BOLD, 48));
        g.setColor(Color.WHITE);
        g.drawString(title == null ? "Pixel Reveal" : title, 60, h - 160);
        if (profile != null) {
            g.setFont(new Font("SansSerif", Font.BOLD, 32));
            g.setColor(Color.decode(profile.primaryColor));
            g.drawString(profile.name, 60, h - 100);
        }
        if (project.thumbnail.showDifficulty) {
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.PLAIN, 28));
            g.drawString(challenge.difficulty.name(), 60, h - 60);
        }
        g.dispose();
        ImageIO.write(img, "PNG", output.toFile());
    }
}
