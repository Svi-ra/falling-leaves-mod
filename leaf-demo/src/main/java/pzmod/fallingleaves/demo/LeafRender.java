package pzmod.fallingleaves.demo;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.leaf.LeafParticles;
import pzmod.fallingleaves.core.scene.LeafScenes.Scene;
import pzmod.fallingleaves.core.scene.WindScenes.Region;

/**
 * Top view of a leaf scene: obstacles grey (taller = darker), lying leaves as a brown layer (thickness, log scale),
 * flying leaves orange, sliding leaves yellow, metric regions as white frames. One pixel per 0.125 m subcell × 2.
 */
final class LeafRender {
    private static final int PX = 2;

    private LeafRender() {}

    static void write(Scene s, DepositGrid d, LeafParticles leaves, float time, Path file) throws IOException {
        ObstacleGrid g = s.grid();
        int w = g.width * PX, h = g.height * PX;
        BufferedImage img = new BufferedImage(w, h + 22, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int j = 0; j < g.height; j++) {
            for (int i = 0; i < g.width; i++) {
                int rgb;
                float oh = g.obstacleHeight(i, j);
                int c = d.count(i, j);
                if (!d.hasFloor(i, j)) rgb = 0x303030;
                else {
                    int ground = g.surface(i, j) == ObstacleGrid.SURFACE_ASPHALT ? 0x6e7378
                            : oh > 1f ? 0x9a9a9a : oh > 0f ? 0xb4b9a0 : 0xa8c48c;
                    if (c > 0) {
                        // 1 leaf faint, ~100 leaves (6 cm) full brown, deeper darker
                        float t = (float) Math.min(1.0, Math.log1p(c) / Math.log1p(100));
                        int leaf = c > 150 ? 0x6b3a12 : 0xa8561c;
                        rgb = mix(ground, leaf, 0.25f + 0.75f * t);
                    } else rgb = ground;
                }
                for (int k = 0; k < PX; k++) row[i * PX + k] = rgb;
            }
            for (int k = 0; k < PX; k++) img.setRGB(0, 22 + j * PX + k, w, 1, row, 0, w);
        }
        Graphics2D gr = img.createGraphics();
        for (int k = 0; k < leaves.count(); k++) {
            int px = Math.round(leaves.x(k) / g.cell * PX), py = 22 + Math.round(leaves.y(k) / g.cell * PX);
            gr.setColor(leaves.state(k) == LeafParticles.FLYING ? new Color(255, 120, 20) : new Color(255, 230, 40));
            gr.fillRect(px - 1, py - 1, 3, 3);
        }
        gr.setColor(Color.WHITE);
        for (Region r : s.regions())
            gr.drawRect(Math.round(r.x0() / g.cell * PX), 22 + Math.round(r.y0() / g.cell * PX),
                    Math.round((r.x1() - r.x0()) / g.cell * PX), Math.round((r.y1() - r.y0()) / g.cell * PX));
        gr.fillRect(0, 0, w, 22);
        gr.setColor(Color.BLACK);
        gr.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        gr.drawString(String.format(Locale.ROOT, "%s  t=%.0f s  wind %.1f m/s →  lying %d  moving %d (orange flying, yellow sliding)",
                s.name(), time, Math.hypot(s.windX(), s.windY()), d.total(), leaves.count()), 4, 16);
        gr.dispose();
        ImageIO.write(img, "png", file.toFile());
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }
}
