package com.pixelreveal.image;

import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Original procedural sample artwork for kids color-by-number videos.
 * Soft anti-aliased cartoons with clear outlines and expressive faces.
 */
@Component
public class SampleArtGenerator {

    public Map<String, BufferedImage> generateAll() {
        Map<String, BufferedImage> map = new LinkedHashMap<>();
        map.put("dinosaur", dinosaur());
        map.put("lion", lion());
        map.put("elephant", elephant());
        map.put("turtle", turtle());
        map.put("cat", cat());
        map.put("dog", dog());
        map.put("strawberry", strawberry());
        map.put("apple", apple());
        map.put("rocket", rocket());
        map.put("airplane", airplane());
        map.put("soccer-ball", soccerBall());
        map.put("race-car", raceCar());
        map.put("robot", robot());
        map.put("butterfly", butterfly());
        map.put("penguin", penguin());
        map.put("fantasy-creature", fantasy());
        map.put("treasure-chest", chest());
        map.put("pizza", pizza());
        return map;
    }

    public BufferedImage dinosaur() {
        return draw(g -> {
            // Friendly cartoon dino with distinct color masses that survive 8-color quantization.
            g.setColor(new Color(0x22, 0xC5, 0x5E)); // body green
            g.fillOval(100, 205, 290, 200);
            g.fillOval(300, 115, 160, 140);
            g.fillRoundRect(430, 175, 95, 46, 22, 22);
            Path2D tail = new Path2D.Double();
            tail.moveTo(115, 275);
            tail.curveTo(30, 245, 20, 350, 105, 340);
            tail.curveTo(135, 325, 145, 295, 115, 275);
            g.fill(tail);
            g.fillRoundRect(165, 370, 52, 105, 20, 20);
            g.fillRoundRect(285, 370, 52, 105, 20, 20);
            g.setColor(new Color(0x16, 0xA3, 0x4A));
            g.fillOval(155, 455, 75, 30);
            g.fillOval(275, 455, 75, 30);

            // Spikes — orange for variety / early environment-adjacent color
            g.setColor(new Color(0xFB, 0x92, 0x3C));
            for (int i = 0; i < 5; i++) {
                int x = 145 + i * 44;
                g.fillPolygon(new int[]{x, x + 24, x + 48}, new int[]{215, 118, 215}, 3);
            }

            // Spots
            g.setColor(new Color(0x15, 0x80, 0x3D));
            g.fillOval(185, 255, 36, 28);
            g.fillOval(250, 295, 32, 24);
            g.fillOval(315, 245, 28, 22);

            // Cream belly (large secondary mass)
            g.setColor(new Color(0xFE, 0xF3, 0xC7));
            g.fillOval(165, 255, 160, 110);

            // Eyes — large white + dark pupils (late reveal colors)
            g.setColor(Color.WHITE);
            g.fillOval(345, 145, 48, 54);
            g.fillOval(400, 145, 48, 54);
            g.setColor(new Color(0x0F, 0x17, 0x2A));
            g.fillOval(360, 165, 18, 22);
            g.fillOval(415, 165, 18, 22);
            g.setColor(Color.WHITE);
            g.fillOval(365, 170, 7, 7);
            g.fillOval(420, 170, 7, 7);

            // Smile + pink cheeks
            g.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x14, 0x53, 0x2D));
            g.drawArc(355, 200, 80, 44, 200, 140);
            g.setColor(new Color(0xFB, 0x71, 0x8B));
            g.fillOval(335, 195, 22, 16);
            g.fillOval(435, 195, 22, 16);

            // Thick dark outline as filled strokes for quantization
            g.setStroke(new BasicStroke(14f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x14, 0x53, 0x2D));
            g.drawOval(100, 205, 290, 200);
            g.drawOval(300, 115, 160, 140);
            g.drawRoundRect(430, 175, 95, 46, 22, 22);
        });
    }

    private BufferedImage lion() {
        return draw(g -> {
            g.setColor(new Color(0xFB, 0xBF, 0x24));
            g.fillOval(90, 110, 320, 320); // mane
            g.setColor(new Color(0xF5, 0x9E, 0x0B));
            g.fillOval(150, 170, 200, 200); // face
            g.setColor(Color.WHITE);
            g.fillOval(190, 220, 40, 48);
            g.fillOval(270, 220, 40, 48);
            g.setColor(new Color(0x1E, 0x29, 0x3B));
            g.fillOval(204, 238, 14, 18);
            g.fillOval(284, 238, 14, 18);
            g.setColor(new Color(0xF9, 0x73, 0x16));
            g.fillOval(235, 270, 30, 22);
            g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x9A, 0x34, 0x12));
            g.drawArc(210, 290, 80, 40, 200, 140);
            g.setStroke(new BasicStroke(8f));
            g.drawOval(90, 110, 320, 320);
        });
    }

    private BufferedImage elephant() {
        return draw(g -> {
            g.setColor(new Color(0x94, 0xA3, 0xB8));
            g.fillOval(130, 180, 250, 200);
            g.fillOval(300, 140, 140, 130);
            g.fillRoundRect(360, 230, 40, 140, 20, 20); // trunk
            g.fillOval(120, 220, 50, 90); // ear
            g.fillOval(330, 220, 50, 90);
            g.setColor(Color.WHITE);
            g.fillOval(330, 175, 36, 40);
            g.fillOval(375, 175, 36, 40);
            g.setColor(new Color(0x0F, 0x17, 0x2A));
            g.fillOval(342, 190, 14, 16);
            g.fillOval(387, 190, 14, 16);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x33, 0x41, 0x55));
            g.drawOval(130, 180, 250, 200);
        });
    }

    private BufferedImage cat() {
        return draw(g -> {
            g.setColor(new Color(0xFB, 0x92, 0x3C));
            g.fillOval(150, 180, 220, 200);
            g.fillOval(185, 110, 150, 140);
            g.fillPolygon(new int[]{195, 215, 240}, new int[]{140, 50, 140}, 3);
            g.fillPolygon(new int[]{280, 305, 330}, new int[]{140, 50, 140}, 3);
            g.setColor(Color.WHITE);
            g.fillOval(220, 155, 34, 38);
            g.fillOval(275, 155, 34, 38);
            g.setColor(new Color(0x14, 0x53, 0x2D));
            g.fillOval(232, 170, 12, 16);
            g.fillOval(287, 170, 12, 16);
            g.setColor(new Color(0xFB, 0x71, 0x8B));
            g.fillOval(245, 200, 28, 16);
            g.setStroke(new BasicStroke(7f));
            g.setColor(new Color(0x9A, 0x34, 0x12));
            g.drawOval(150, 180, 220, 200);
        });
    }

    private BufferedImage dog() {
        return draw(g -> {
            g.setColor(new Color(0xD6, 0xA0, 0x7C));
            g.fillOval(150, 190, 230, 200);
            g.fillOval(185, 120, 160, 150);
            g.setColor(new Color(0x92, 0x4C, 0x28));
            g.fillOval(160, 130, 55, 90);
            g.fillOval(320, 130, 55, 90);
            g.setColor(Color.WHITE);
            g.fillOval(225, 170, 34, 38);
            g.fillOval(280, 170, 34, 38);
            g.setColor(Color.BLACK);
            g.fillOval(237, 185, 12, 14);
            g.fillOval(292, 185, 12, 14);
            g.setColor(new Color(0x44, 0x28, 0x1B));
            g.fillOval(250, 210, 36, 28);
            g.setStroke(new BasicStroke(7f));
            g.drawOval(150, 190, 230, 200);
        });
    }

    private BufferedImage turtle() {
        return draw(g -> {
            g.setColor(new Color(0x65, 0xA3, 0x0D));
            g.fillOval(140, 200, 260, 180);
            g.setColor(new Color(0x4D, 0x7C, 0x0F));
            g.fillOval(190, 230, 60, 50);
            g.fillOval(270, 250, 70, 55);
            g.fillOval(230, 290, 55, 45);
            g.setColor(new Color(0xA3, 0xE6, 0x35));
            g.fillOval(360, 230, 90, 80); // head
            g.fillOval(150, 340, 50, 40);
            g.fillOval(330, 340, 50, 40);
            g.setColor(Color.WHITE);
            g.fillOval(390, 250, 28, 32);
            g.setColor(Color.BLACK);
            g.fillOval(400, 260, 10, 12);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x3F, 0x62, 0x12));
            g.drawOval(140, 200, 260, 180);
        });
    }

    private BufferedImage strawberry() {
        return draw(g -> {
            g.setColor(new Color(0xEF, 0x44, 0x44));
            Path2D berry = new Path2D.Double();
            berry.moveTo(250, 120);
            berry.curveTo(360, 140, 390, 280, 250, 400);
            berry.curveTo(110, 280, 140, 140, 250, 120);
            g.fill(berry);
            g.setColor(new Color(0x22, 0xC5, 0x5E));
            g.fillOval(200, 90, 40, 50);
            g.fillOval(240, 80, 45, 55);
            g.fillOval(285, 95, 40, 48);
            g.setColor(new Color(0xFE, 0xF0, 0x8A));
            for (int i = 0; i < 8; i++) {
                g.fillOval(190 + (i % 4) * 35, 180 + (i / 4) * 70, 14, 20);
            }
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x9F, 0x12, 0x39));
            g.draw(berry);
        });
    }

    private BufferedImage apple() {
        return draw(g -> {
            g.setColor(new Color(0xDC, 0x26, 0x26));
            g.fillOval(150, 160, 220, 230);
            g.setColor(new Color(0x92, 0x4C, 0x28));
            g.fillRoundRect(245, 120, 18, 50, 10, 10);
            g.setColor(new Color(0x22, 0xC5, 0x5E));
            g.fillOval(260, 110, 55, 35);
            g.setColor(new Color(255, 255, 255, 120));
            g.fillOval(190, 200, 50, 70);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x7F, 0x1D, 0x1D));
            g.drawOval(150, 160, 220, 230);
        });
    }

    private BufferedImage rocket() {
        return draw(g -> {
            g.setColor(new Color(0xF8, 0x71, 0x71));
            g.fillRoundRect(220, 80, 80, 280, 40, 40);
            g.setColor(new Color(0xE2, 0xE8, 0xF0));
            g.fill(new Ellipse2D.Double(235, 140, 50, 50));
            g.setColor(new Color(0x3B, 0x82, 0xF6));
            g.fill(new Ellipse2D.Double(245, 150, 30, 30));
            g.setColor(new Color(0xFB, 0xBF, 0x24));
            g.fillPolygon(new int[]{220, 170, 220}, new int[]{280, 360, 360}, 3);
            g.fillPolygon(new int[]{300, 350, 300}, new int[]{280, 360, 360}, 3);
            g.setColor(new Color(0xF9, 0x73, 0x16));
            g.fillOval(230, 350, 60, 80);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x9F, 0x12, 0x39));
            g.drawRoundRect(220, 80, 80, 280, 40, 40);
        });
    }

    private BufferedImage airplane() {
        return draw(g -> {
            g.setColor(new Color(0x38, 0xBD, 0xF8));
            g.fillRoundRect(120, 230, 300, 70, 40, 40);
            g.fillPolygon(new int[]{200, 260, 320}, new int[]{250, 140, 250}, 3);
            g.fillPolygon(new int[]{200, 260, 320}, new int[]{280, 390, 280}, 3);
            g.setColor(new Color(0xF8, 0xFA, 0xFC));
            g.fillOval(340, 240, 50, 50);
            g.setColor(new Color(0x0E, 0xA5, 0xE9));
            g.fillPolygon(new int[]{400, 460, 400}, new int[]{230, 265, 300}, 3);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x0C, 0x4A, 0x6E));
            g.drawRoundRect(120, 230, 300, 70, 40, 40);
        });
    }

    private BufferedImage soccerBall() {
        return draw(g -> {
            g.setColor(Color.WHITE);
            g.fillOval(120, 120, 280, 280);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(8f));
            g.drawOval(120, 120, 280, 280);
            g.fillOval(230, 180, 60, 60);
            g.drawLine(200, 280, 320, 280);
            g.drawLine(260, 240, 220, 340);
            g.drawLine(260, 240, 300, 340);
        });
    }

    private BufferedImage raceCar() {
        return draw(g -> {
            g.setColor(new Color(0xEF, 0x44, 0x44));
            g.fillRoundRect(100, 240, 340, 90, 30, 30);
            g.fillRoundRect(180, 190, 180, 70, 24, 24);
            g.setColor(new Color(0x7D, 0xD3, 0xFC));
            g.fillRoundRect(200, 200, 60, 40, 12, 12);
            g.fillRoundRect(280, 200, 60, 40, 12, 12);
            g.setColor(new Color(0x1E, 0x29, 0x3B));
            g.fillOval(140, 300, 70, 70);
            g.fillOval(330, 300, 70, 70);
            g.setColor(new Color(0x94, 0xA3, 0xB8));
            g.fillOval(155, 315, 40, 40);
            g.fillOval(345, 315, 40, 40);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x7F, 0x1D, 0x1D));
            g.drawRoundRect(100, 240, 340, 90, 30, 30);
        });
    }

    private BufferedImage robot() {
        return draw(g -> {
            g.setColor(new Color(0x94, 0xA3, 0xB8));
            g.fillRoundRect(180, 120, 160, 120, 24, 24);
            g.fillRoundRect(160, 250, 200, 160, 28, 28);
            g.setColor(new Color(0x38, 0xBD, 0xF8));
            g.fillOval(210, 150, 36, 36);
            g.fillOval(280, 150, 36, 36);
            g.setColor(new Color(0x22, 0xC5, 0x5E));
            g.fillRoundRect(220, 300, 80, 30, 12, 12);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x33, 0x41, 0x55));
            g.drawRoundRect(180, 120, 160, 120, 24, 24);
        });
    }

    private BufferedImage butterfly() {
        return draw(g -> {
            g.setColor(new Color(0xC0, 0x84, 0xFC));
            g.fillOval(80, 140, 160, 180);
            g.fillOval(280, 140, 160, 180);
            g.setColor(new Color(0xF4, 0x72, 0xB6));
            g.fillOval(100, 260, 140, 120);
            g.fillOval(280, 260, 140, 120);
            g.setColor(new Color(0xFD, 0xE6, 0x8A));
            g.fillOval(160, 200, 40, 40);
            g.fillOval(320, 200, 40, 40);
            g.setColor(new Color(0x57, 0x40, 0x8B));
            g.fillRoundRect(245, 180, 20, 180, 12, 12);
            g.setStroke(new BasicStroke(8f));
            g.drawOval(80, 140, 160, 180);
            g.drawOval(280, 140, 160, 180);
        });
    }

    private BufferedImage penguin() {
        return draw(g -> {
            g.setColor(new Color(0x1E, 0x29, 0x3B));
            g.fillOval(170, 140, 180, 260);
            g.setColor(Color.WHITE);
            g.fillOval(195, 210, 130, 160);
            g.fillOval(200, 160, 50, 55);
            g.fillOval(270, 160, 50, 55);
            g.setColor(Color.BLACK);
            g.fillOval(218, 180, 16, 20);
            g.fillOval(288, 180, 16, 20);
            g.setColor(new Color(0xFB, 0x92, 0x3C));
            g.fillPolygon(new int[]{250, 270, 230}, new int[]{210, 235, 235}, 3);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x0F, 0x17, 0x2A));
            g.drawOval(170, 140, 180, 260);
        });
    }

    private BufferedImage fantasy() {
        return draw(g -> {
            g.setColor(new Color(0xA7, 0x8B, 0xFA));
            g.fillOval(150, 180, 220, 200);
            g.fillOval(190, 100, 140, 130);
            g.setColor(new Color(0xFD, 0xE6, 0x8A));
            g.fillOval(230, 80, 30, 30);
            g.fillOval(270, 70, 24, 24);
            g.setColor(Color.WHITE);
            g.fillOval(220, 140, 36, 40);
            g.fillOval(275, 140, 36, 40);
            g.setColor(new Color(0x4C, 0x1D, 0x95));
            g.fillOval(232, 155, 14, 16);
            g.fillOval(287, 155, 14, 16);
            g.setStroke(new BasicStroke(8f));
            g.drawOval(150, 180, 220, 200);
        });
    }

    private BufferedImage chest() {
        return draw(g -> {
            g.setColor(new Color(0xB4, 0x53, 0x09));
            g.fillRoundRect(120, 200, 280, 160, 20, 20);
            g.setColor(new Color(0xFB, 0xBF, 0x24));
            g.fillRect(240, 250, 40, 50);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x78, 0x35, 0x0F));
            g.drawRoundRect(120, 200, 280, 160, 20, 20);
        });
    }

    private BufferedImage pizza() {
        return draw(g -> {
            g.setColor(new Color(0xFB, 0xBF, 0x24));
            g.fillOval(120, 120, 280, 280);
            g.setColor(new Color(0xEF, 0x44, 0x44));
            g.fillOval(160, 180, 50, 50);
            g.fillOval(260, 200, 55, 55);
            g.fillOval(200, 280, 48, 48);
            g.setStroke(new BasicStroke(8f));
            g.setColor(new Color(0x92, 0x4C, 0x28));
            g.drawOval(120, 120, 280, 280);
        });
    }

    private BufferedImage canvas() {
        BufferedImage img = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(new Color(255, 251, 235));
        g.fillRect(0, 0, 512, 512);
        g.dispose();
        return img;
    }

    private BufferedImage draw(Consumer<Graphics2D> painter) {
        BufferedImage img = canvas();
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        painter.accept(g);
        g.dispose();
        return img;
    }
}
