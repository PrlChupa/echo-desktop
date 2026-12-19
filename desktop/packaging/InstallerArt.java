import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Draws the installer's pictures (main.wxs), 24-bit BMP as Windows Installer wants them, into
 * desktop/packaging/art. The dark ones lie behind every Echo dialog, edge to edge, and the
 * dialogs' texts are white over them; the light ones are for the few WiX dialogs kept as they are
 * (files in use, no disk space), whose texts stay black.
 *
 *  hero.bmp   welcome, finish, cancelled, error: black, the Echo mark on the left
 *  page.bmp   the other pages: a band for the title with a small mark, black below
 *  flat.bmp   the small questions ("cancel the installation?")
 *  light-banner.bmp, light-dialog.bmp   WiX's own banner and side picture, without WiX's red art
 *
 * A dialog is 370 x 270 installer units; the pictures are drawn at 2 pixels a unit (a 150% screen)
 * and Windows scales them to the screen: lines are 2 pixels wide so none goes missing when it
 * shrinks them for 100% and 125%.
 *
 * Run from the repository root: java desktop/packaging/InstallerArt.java
 */
public class InstallerArt {
    static final int U = 2; // pixels per installer unit
    static final int W = 370 * U, H = 270 * U;
    static final Color BLACK = new Color(0x0C0C0D);
    static final Color BAND = new Color(0x161618);
    static final Color HAIRLINE = new Color(0x2C2C2F);

    /** The Echo mark (tools/IconGen.java): a point of sound and three rings fading as they travel. */
    static void mark(Graphics2D g, double cx, double cy, double height, Color ink, float strength) {
        double s = height / 57.0;
        double ox = cx - 56.25 * s, oy = cy - 54 * s;
        g.setColor(alpha(ink, strength));
        g.fill(new Ellipse2D.Double(ox + 35 * s, oy + 48 * s, 12 * s, 12 * s));
        float[] alphas = {1f, 0.6f, 0.3f};
        int[] radii = {14, 24, 34};
        g.setStroke(new BasicStroke((float) (5 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 3; i++) {
            g.setColor(alpha(ink, strength * alphas[i]));
            double r = radii[i] * s;
            g.draw(new Arc2D.Double(ox + 41 * s - r, oy + 54 * s - r, 2 * r, 2 * r, -50, 100, Arc2D.OPEN));
        }
    }

    static Color alpha(Color c, float a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(255 * Math.max(0, Math.min(1, a))));
    }

    static Graphics2D start(BufferedImage img, Color fill) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(fill);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        return g;
    }

    /** The band under the buttons (from y = 234 units), as on every WiX page. */
    static void buttonBand(Graphics2D g) {
        g.setColor(BAND);
        g.fillRect(0, 234 * U, W, H - 234 * U);
        g.setColor(HAIRLINE);
        g.fillRect(0, 234 * U, W, U);
    }

    static BufferedImage hero() {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(img, BLACK);
        // A faint light behind the mark, so the black isn't flat.
        double cx = 66 * U, cy = 108 * U;
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), 120 * U,
                new float[]{0f, 1f}, new Color[]{new Color(255, 255, 255, 20), new Color(255, 255, 255, 0)}));
        g.fillRect(0, 0, W, 234 * U);
        mark(g, cx, cy, 64 * U, Color.WHITE, 0.92f);
        buttonBand(g);
        g.dispose();
        return img;
    }

    static BufferedImage page() {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(img, BLACK);
        g.setColor(BAND);
        g.fillRect(0, 0, W, 44 * U);
        g.setColor(HAIRLINE);
        g.fillRect(0, 44 * U - U, W, U);
        mark(g, W - 30 * U, 22 * U, 24 * U, Color.WHITE, 0.85f);
        buttonBand(g);
        g.dispose();
        return img;
    }

    static BufferedImage flat() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        start(img, BAND).dispose();
        return img;
    }

    // WiX's own sizes for these two: 493 x 58 and 493 x 312 pixels.
    static BufferedImage lightBanner() {
        BufferedImage img = new BufferedImage(493, 58, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(img, Color.WHITE);
        mark(g, 493 - 40, 29, 32, new Color(0x1C1C1E), 0.9f);
        g.dispose();
        return img;
    }

    static BufferedImage lightDialog() {
        BufferedImage img = new BufferedImage(493, 312, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(img, Color.WHITE);
        g.setColor(new Color(0xF2F2F4));
        g.fillRect(0, 0, 165, 312);
        mark(g, 88, 144, 84, new Color(0x1C1C1E), 0.9f);
        g.dispose();
        return img;
    }

    public static void main(String[] args) throws IOException {
        File dir = new File("desktop/packaging/art");
        dir.mkdirs();
        write(hero(), new File(dir, "hero.bmp"));
        write(page(), new File(dir, "page.bmp"));
        write(flat(), new File(dir, "flat.bmp"));
        write(lightBanner(), new File(dir, "light-banner.bmp"));
        write(lightDialog(), new File(dir, "light-dialog.bmp"));
        System.out.println("ok");
    }

    static void write(BufferedImage img, File file) throws IOException {
        if (!ImageIO.write(img, "bmp", file)) throw new IOException("no BMP writer");
    }
}
