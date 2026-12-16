package pzmod.fallingleaves.demo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import pzmod.fallingleaves.core.scene.WindScenes.Region;
import pzmod.fallingleaves.core.scene.WindScenes.Scene;
import pzmod.fallingleaves.core.wind.WindField;

/** Top-view PNG of a wind field: left panel speed (relative to the background) + arrows, right panel vorticity. */
final class WindRender {
    private static final int PX = 6;
    private static final int ARROW_EVERY = 4;

    private WindRender() {}

    static void write(WindField f, Scene s, Path file) throws IOException {
        int w = f.nx * PX, h = f.ny * PX;
        BufferedImage img = new BufferedImage(w * 2 + PX * 2, h + 24, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        float bg = (float) Math.hypot(s.windX(), s.windY());
        for (int panel = 0; panel < 2; panel++) {
            int ox = panel * (w + PX * 2), oy = 24;
            for (int j = 0; j < f.ny; j++)
                for (int i = 0; i < f.nx; i++) {
                    Color c;
                    if (f.isSolid(i, j)) c = new Color(60, 60, 60);
                    else if (panel == 0) c = speedColor((float) Math.hypot(f.centerU(i, j), f.centerV(i, j)) / bg);
                    else c = curlColor(f.vorticityAt(i, j) / 4f);
                    if (!f.isSolid(i, j) && f.permeability(i, j) < 1f) c = mix(c, new Color(150, 150, 150), 0.6f);
                    g.setColor(c);
                    g.fillRect(ox + i * PX, oy + j * PX, PX, PX);
                }
            g.setStroke(new BasicStroke(1f));
            g.setColor(panel == 0 ? Color.BLACK : new Color(40, 40, 40, 160));
            for (int j = ARROW_EVERY / 2; j < f.ny; j += ARROW_EVERY)
                for (int i = ARROW_EVERY / 2; i < f.nx; i += ARROW_EVERY) {
                    if (f.isSolid(i, j)) continue;
                    float u = f.centerU(i, j) / bg, v = f.centerV(i, j) / bg;
                    float cx = ox + (i + 0.5f) * PX, cy = oy + (j + 0.5f) * PX;
                    float len = ARROW_EVERY * PX * 0.9f;
                    arrow(g, cx, cy, cx + u * len, cy + v * len);
                }
            g.setColor(Color.WHITE);
            for (Region r : s.regions())
                g.drawRect(ox + Math.round(r.x0() / f.cell * PX), oy + Math.round(r.y0() / f.cell * PX),
                        Math.round((r.x1() - r.x0()) / f.cell * PX), Math.round((r.y1() - r.y0()) / f.cell * PX));
        }
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        g.drawString(s.name() + ": speed / U (blue 0 .. green 1 .. red 1.6), arrows", 4, 17);
        g.drawString("vorticity (blue − / red +, ±4 1/s)", w + PX * 2 + 4, 17);
        g.dispose();
        ImageIO.write(img, "png", file.toFile());
    }

    private static void arrow(Graphics2D g, float x0, float y0, float x1, float y1) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1f) return;
        g.drawLine(Math.round(x0), Math.round(y0), Math.round(x1), Math.round(y1));
        float ux = dx / len, uy = dy / len, a = Math.min(4f, len * 0.4f);
        g.drawLine(Math.round(x1), Math.round(y1), Math.round(x1 - a * (ux - uy * 0.5f)), Math.round(y1 - a * (uy + ux * 0.5f)));
        g.drawLine(Math.round(x1), Math.round(y1), Math.round(x1 - a * (ux + uy * 0.5f)), Math.round(y1 - a * (uy - ux * 0.5f)));
    }

    private static Color speedColor(float r) {
        float t = Math.max(0f, Math.min(1f, r / 1.6f));
        // blue → cyan → green (t = 0.625 ↔ speed U) → yellow → red
        float[][] stops = {{0, 30, 60, 160}, {0.3f, 40, 170, 210}, {0.625f, 60, 180, 80}, {0.8f, 230, 210, 60}, {1, 210, 50, 40}};
        for (int k = 1; k < stops.length; k++)
            if (t <= stops[k][0]) {
                float a = (t - stops[k - 1][0]) / (stops[k][0] - stops[k - 1][0]);
                return new Color(lerp(stops[k - 1][1], stops[k][1], a), lerp(stops[k - 1][2], stops[k][2], a), lerp(stops[k - 1][3], stops[k][3], a));
            }
        return new Color(210, 50, 40);
    }

    private static Color curlColor(float t) {
        t = Math.max(-1f, Math.min(1f, t));
        return t >= 0 ? new Color(255, lerp(255, 60, t), lerp(255, 60, t)) : new Color(lerp(255, 60, -t), lerp(255, 90, -t), 255);
    }

    private static Color mix(Color a, Color b, float t) {
        return new Color(lerp(a.getRed(), b.getRed(), t), lerp(a.getGreen(), b.getGreen(), t), lerp(a.getBlue(), b.getBlue(), t));
    }

    private static int lerp(float a, float b, float t) {
        return Math.round(a + (b - a) * t);
    }
}
