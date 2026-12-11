import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.util.*;
import javax.imageio.ImageIO;

/**
 * Draws the Echo icon, the same as Android's launcher icon: a point of sound and three rings
 * fading as they travel, white on a black rounded square. Writes icon.png (512) for the window
 * and tray, and icon.ico (16..256) for the installer and the .exe.
 *
 * Run from the repository root: java tools/IconGen.java
 */
public class IconGen {
    static BufferedImage draw(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        // Edge to edge, like the other icons on the taskbar and desktop: any margin made Echo
        // look smaller than its neighbours.
        double inset = 0;
        double box = size - 2 * inset;
        g.setColor(new Color(0x0C0C0D));
        g.fill(new RoundRectangle2D.Double(inset, inset, box, box, box * 0.45, box * 0.45));
        g.setColor(new Color(255, 255, 255, 40));
        g.setStroke(new BasicStroke((float) Math.max(1, size / 256.0)));
        g.draw(new RoundRectangle2D.Double(inset + 0.5, inset + 0.5, box - 1, box - 1, box * 0.45, box * 0.45));

        // In the Android vector (108 units) the mark spans x 35..77.5 and y 25.5..82.5:
        // centre it by those bounds and let it fill most of the box (more at small sizes).
        double s = box * (size <= 32 ? 0.80 : 0.70) / 57.0;
        double cx = size / 2.0, cy = size / 2.0;
        double ox = cx - 56.25 * s, oy = cy - 54 * s;
        g.setColor(Color.WHITE);
        g.fill(new Ellipse2D.Double(ox + 35 * s, oy + 48 * s, 12 * s, 12 * s));
        float[] alphas = {1f, 0.6f, 0.3f};
        int[] radii = {14, 24, 34};
        g.setStroke(new BasicStroke((float) (5 * s), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 3; i++) {
            g.setColor(new Color(1f, 1f, 1f, alphas[i]));
            double r = radii[i] * s;
            g.draw(new Arc2D.Double(ox + 41 * s - r, oy + 54 * s - r, 2 * r, 2 * r, -50, 100, Arc2D.OPEN));
        }
        g.dispose();
        return img;
    }

    static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        File dir = new File("desktop/icons");
        dir.mkdirs();
        ImageIO.write(draw(512), "png", new File("desktop/src/main/resources/icon.png"));
        int[] sizes = {16, 20, 24, 32, 40, 48, 64, 128, 256};
        java.util.List<byte[]> images = new ArrayList<>();
        for (int sz : sizes) images.add(png(draw(sz)));
        // ICO with PNG-compressed entries (Windows Vista and later).
        ByteArrayOutputStream ico = new ByteArrayOutputStream();
        ByteBuffer head = ByteBuffer.allocate(6 + 16 * sizes.length).order(ByteOrder.LITTLE_ENDIAN);
        head.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        int offset = 6 + 16 * sizes.length;
        for (int i = 0; i < sizes.length; i++) {
            int sz = sizes[i];
            head.put((byte) (sz >= 256 ? 0 : sz)).put((byte) (sz >= 256 ? 0 : sz)).put((byte) 0).put((byte) 0);
            head.putShort((short) 1).putShort((short) 32).putInt(images.get(i).length).putInt(offset);
            offset += images.get(i).length;
        }
        ico.write(head.array());
        for (byte[] b : images) ico.write(b);
        try (FileOutputStream f = new FileOutputStream(new File(dir, "icon.ico"))) { ico.writeTo(f); }
        System.out.println("ok");
    }
}
