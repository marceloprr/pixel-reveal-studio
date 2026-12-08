package com.pixelreveal.image;

import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class SampleArtGenerator {

    public Map<String, BufferedImage> generateAll() {
        Map<String, BufferedImage> map = new LinkedHashMap<>();
        map.put("dinosaur", dinosaur());
        map.put("cat", simpleAnimal(new Color(244, 162, 97), new Color(40, 40, 40), true));
        map.put("dog", simpleAnimal(new Color(210, 180, 140), new Color(80, 50, 20), false));
        map.put("rocket", rocket());
        map.put("soccer-ball", ball(true));
        map.put("robot", robot());
        map.put("butterfly", butterfly());
        map.put("fantasy-creature", fantasy());
        map.put("race-car", raceCar());
        map.put("treasure-chest", chest());
        map.put("turtle", turtle());
        map.put("penguin", penguin());
        map.put("airplane", airplane());
        map.put("strawberry", strawberry());
        map.put("pizza", pizza());
        return map;
    }

    public BufferedImage dinosaur() {
        BufferedImage img = canvas();
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(15, 23, 42));
        g.fillRect(0, 0, 512, 512);
        // body
        g.setColor(new Color(52, 211, 153));
        g.fillOval(120, 180, 260, 180);
        // head
        g.fillOval(320, 120, 120, 100);
        // jaw
        g.fillRoundRect(390, 160, 80, 40, 20, 20);
        // tail
        g.fillPolygon(new int[]{120, 40, 120}, new int[]{240, 280, 320}, 3);
        // legs
        g.fillRect(160, 330, 40, 90);
        g.fillRect(280, 330, 40, 90);
        // plates
        g.setColor(new Color(16, 185, 129));
        for (int i = 0; i < 5; i++) {
            g.fillPolygon(new int[]{150 + i * 40, 170 + i * 40, 190 + i * 40}, new int[]{200, 130, 200}, 3);
        }
        // eye
        g.setColor(Color.WHITE);
        g.fillOval(360, 145, 22, 22);
        g.setColor(Color.BLACK);
        g.fillOval(368, 152, 10, 10);
        // spots
        g.setColor(new Color(5, 150, 105));
        g.fillOval(180, 230, 28, 20);
        g.fillOval(240, 260, 24, 18);
        g.fillOval(300, 220, 20, 16);
        g.dispose();
        return img;
    }

    private BufferedImage simpleAnimal(Color body, Color ear, boolean cat) {
        BufferedImage img = canvas();
        Graphics2D g = img.createGraphics();
        fillBg(g);
        g.setColor(body);
        g.fillOval(140, 160, 230, 220);
        g.fillOval(180, 90, 150, 140);
        g.setColor(ear);
        if (cat) {
            g.fillPolygon(new int[]{190, 210, 230}, new int[]{120, 40, 120}, 3);
            g.fillPolygon(new int[]{280, 300, 320}, new int[]{120, 40, 120}, 3);
        } else {
            g.fillOval(170, 70, 50, 70);
            g.fillOval(300, 70, 50, 70);
        }
        g.setColor(Color.WHITE);
        g.fillOval(220, 140, 24, 24);
        g.fillOval(280, 140, 24, 24);
        g.setColor(Color.BLACK);
        g.fillOval(228, 148, 10, 10);
        g.fillOval(288, 148, 10, 10);
        g.dispose();
        return img;
    }

    private BufferedImage rocket() {
        return draw((g) -> {
            g.setColor(new Color(248, 113, 113));
            g.fillRoundRect(220, 80, 70, 260, 40, 40);
            g.setColor(new Color(226, 232, 240));
            g.fillOval(235, 120, 40, 40);
            g.setColor(new Color(251, 191, 36));
            g.fillPolygon(new int[]{220, 180, 220}, new int[]{280, 340, 340}, 3);
            g.fillPolygon(new int[]{290, 330, 290}, new int[]{280, 340, 340}, 3);
            g.setColor(new Color(249, 115, 22));
            g.fillOval(230, 340, 50, 70);
        });
    }

    private BufferedImage ball(boolean soccer) {
        return draw(g -> {
            g.setColor(Color.WHITE);
            g.fillOval(120, 120, 270, 270);
            g.setColor(Color.BLACK);
            g.drawOval(120, 120, 270, 270);
            if (soccer) {
                g.fillOval(230, 180, 50, 50);
                g.drawLine(160, 200, 350, 300);
                g.drawLine(350, 200, 160, 300);
            }
        });
    }

    private BufferedImage robot() {
        return draw(g -> {
            g.setColor(new Color(148, 163, 184));
            g.fillRoundRect(160, 140, 190, 220, 20, 20);
            g.fillRect(200, 80, 110, 70);
            g.setColor(new Color(56, 189, 248));
            g.fillOval(220, 100, 25, 25);
            g.fillOval(270, 100, 25, 25);
            g.setColor(new Color(34, 197, 94));
            g.fillRect(210, 200, 90, 20);
        });
    }

    private BufferedImage butterfly() {
        return draw(g -> {
            g.setColor(new Color(244, 114, 182));
            g.fillOval(80, 140, 160, 180);
            g.fillOval(270, 140, 160, 180);
            g.setColor(new Color(167, 139, 250));
            g.fillOval(120, 180, 80, 90);
            g.fillOval(310, 180, 80, 90);
            g.setColor(new Color(30, 41, 59));
            g.fillRect(248, 150, 16, 200);
        });
    }

    private BufferedImage fantasy() {
        return draw(g -> {
            g.setColor(new Color(129, 140, 248));
            g.fillOval(150, 180, 220, 180);
            g.setColor(new Color(196, 181, 253));
            g.fillOval(200, 100, 120, 110);
            g.setColor(new Color(251, 191, 36));
            g.fillPolygon(new int[]{230, 255, 280}, new int[]{120, 40, 120}, 3);
            g.setColor(Color.WHITE);
            g.fillOval(230, 140, 20, 20);
            g.fillOval(270, 140, 20, 20);
        });
    }

    private BufferedImage raceCar() {
        return draw(g -> {
            g.setColor(new Color(239, 68, 68));
            g.fillRoundRect(100, 220, 320, 80, 40, 40);
            g.fillRoundRect(180, 170, 150, 60, 20, 20);
            g.setColor(Color.BLACK);
            g.fillOval(140, 280, 70, 70);
            g.fillOval(310, 280, 70, 70);
            g.setColor(new Color(125, 211, 252));
            g.fillRect(200, 180, 110, 40);
        });
    }

    private BufferedImage chest() {
        return draw(g -> {
            g.setColor(new Color(180, 83, 9));
            g.fillRoundRect(120, 200, 270, 160, 16, 16);
            g.setColor(new Color(146, 64, 14));
            g.fillRoundRect(120, 150, 270, 70, 16, 16);
            g.setColor(new Color(251, 191, 36));
            g.fillRect(240, 210, 40, 50);
            g.fillRect(120, 210, 270, 12);
        });
    }

    private BufferedImage turtle() {
        return draw(g -> {
            g.setColor(new Color(22, 163, 74));
            g.fillOval(140, 180, 240, 180);
            g.setColor(new Color(74, 222, 128));
            g.fillOval(180, 210, 160, 120);
            g.setColor(new Color(21, 128, 61));
            g.fillOval(330, 210, 80, 70);
            g.fillOval(120, 300, 50, 40);
            g.fillOval(340, 300, 50, 40);
        });
    }

    private BufferedImage penguin() {
        return draw(g -> {
            g.setColor(Color.BLACK);
            g.fillOval(180, 120, 150, 280);
            g.setColor(Color.WHITE);
            g.fillOval(205, 180, 100, 180);
            g.fillOval(200, 130, 50, 50);
            g.fillOval(260, 130, 50, 50);
            g.setColor(new Color(249, 115, 22));
            g.fillPolygon(new int[]{240, 270, 255}, new int[]{175, 175, 210}, 3);
        });
    }

    private BufferedImage airplane() {
        return draw(g -> {
            g.setColor(new Color(226, 232, 240));
            g.fillRoundRect(80, 220, 350, 60, 40, 40);
            g.fillPolygon(new int[]{200, 260, 320}, new int[]{220, 120, 220}, 3);
            g.fillPolygon(new int[]{200, 260, 320}, new int[]{280, 380, 280}, 3);
            g.setColor(new Color(56, 189, 248));
            g.fillOval(360, 230, 40, 40);
        });
    }

    private BufferedImage strawberry() {
        return draw(g -> {
            g.setColor(new Color(239, 68, 68));
            g.fillOval(160, 160, 200, 240);
            g.setColor(new Color(22, 163, 74));
            g.fillOval(210, 120, 40, 60);
            g.fillOval(250, 110, 40, 70);
            g.fillOval(290, 120, 40, 60);
            g.setColor(new Color(250, 204, 21));
            for (int i = 0; i < 8; i++) g.fillOval(200 + (i % 3) * 40, 220 + (i / 3) * 40, 12, 12);
        });
    }

    private BufferedImage pizza() {
        return draw(g -> {
            g.setColor(new Color(251, 191, 36));
            g.fillOval(110, 110, 290, 290);
            g.setColor(new Color(239, 68, 68));
            g.fillOval(150, 150, 210, 210);
            g.setColor(new Color(250, 204, 21));
            g.fillOval(200, 200, 40, 40);
            g.fillOval(260, 230, 40, 40);
            g.fillOval(220, 280, 40, 40);
            g.setColor(new Color(220, 38, 38));
            g.drawLine(255, 110, 255, 400);
            g.drawLine(110, 255, 400, 255);
        });
    }

    private BufferedImage canvas() {
        return new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
    }

    private void fillBg(Graphics2D g) {
        g.setColor(new Color(15, 23, 42));
        g.fillRect(0, 0, 512, 512);
    }

    private interface Drawer { void draw(Graphics2D g); }

    private BufferedImage draw(Drawer drawer) {
        BufferedImage img = canvas();
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        fillBg(g);
        drawer.draw(g);
        g.dispose();
        return img;
    }
}
