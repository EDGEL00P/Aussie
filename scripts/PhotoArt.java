import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Cuts every photograph in res/raw/art_photos.tsv to the size the app draws it at,
 * and writes licenses/ART-CREDITS.md from the same rows. Run from the project root:
 *
 *   java scripts/PhotoArt.java <photoDir>
 *
 * The photo directory must hold every `src` name in the list. Rows with
 * kind "backdrop" become 1920x1080 (16:9) with the highlights pulled down so the
 * cream type reads on top; rows with kind "sky" become 1440x1800 (4:5) ungraded,
 * because the weather panel paints its own shade over them.
 */
public class PhotoArt {

    static final Path LIST = Paths.get("app/src/main/res/raw/art_photos.tsv");
    static final Path RES = Paths.get("app/src/main/res/drawable-nodpi");
    static final Path CREDITS = Paths.get("licenses/ART-CREDITS.md");

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: java scripts/PhotoArt.java <photoDir>");
            System.exit(2);
        }
        File photos = new File(args[0]);
        List<String[]> rows = rows();
        Files.createDirectories(RES);
        for (String[] row : rows) {
            File in = new File(photos, row[0]);
            if (!in.isFile()) {
                System.err.println("missing photo " + row[0]);
                continue;
            }
            boolean sky = row[4].equals("sky");
            int w = sky ? 1440 : 1920;
            int h = sky ? 1800 : 1080;
            BufferedImage art = cut(ImageIO.read(in), w, h, Float.parseFloat(row[2]), Float.parseFloat(row[3]));
            if (!sky) art = grade(art);
            write(art, RES.resolve(row[1]).toFile());
            System.out.println(row[1] + " <- " + row[0]);
        }
        writeCredits(rows);
    }

    static List<String[]> rows() throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(LIST, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] row = line.split("\t");
            if (row.length < 10) {
                System.err.println("bad row: " + line);
                continue;
            }
            rows.add(row);
        }
        return rows;
    }

    /** Crop to the target ratio around a focal point, then downscale in halves. */
    static BufferedImage cut(BufferedImage photo, int w, int h, float fx, float fy) {
        double want = (double) w / h;
        int cw = photo.getWidth();
        int ch = (int) Math.round(cw / want);
        if (ch > photo.getHeight()) {
            ch = photo.getHeight();
            cw = (int) Math.round(ch * want);
        }
        int cx = Math.max(0, Math.min(photo.getWidth() - cw, Math.round(photo.getWidth() * fx - cw / 2f)));
        int cy = Math.max(0, Math.min(photo.getHeight() - ch, Math.round(photo.getHeight() * fy - ch / 2f)));

        BufferedImage img = photo.getSubimage(cx, cy, cw, ch);
        while (img.getWidth() / 2 >= w) img = scale(img, img.getWidth() / 2, img.getHeight() / 2);
        if (img.getWidth() != w || img.getHeight() != h) img = scale(img, w, h);
        return img;
    }

    static BufferedImage scale(BufferedImage src, int w, int h) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    /**
     * Pulls the highlights down (a soft shoulder above 0.80) and lifts contrast a
     * little. The launcher scrim supplies the dark, cool tone, so no hue moves.
     */
    static BufferedImage grade(BufferedImage src) {
        int[] lut = new int[256];
        for (int v = 0; v < 256; v++) {
            double f = v / 255.0;
            double soft = f <= 0.80 ? f : 0.80 + (f - 0.80) * 0.55;
            lut[v] = (int) Math.round(Math.max(0, Math.min(1, (soft - 0.45) * 1.06 + 0.45)) * 255);
        }
        BufferedImage dst = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int rgb = src.getRGB(x, y);
                int graded = (lut[(rgb >> 16) & 255] << 16) | (lut[(rgb >> 8) & 255] << 8) | lut[rgb & 255];
                dst.setRGB(x, y, graded);
            }
        }
        return dst;
    }

    static void writeCredits(List<String[]> rows) throws Exception {
        StringBuilder md = new StringBuilder();
        md.append("# Art credits\n\n");
        md.append("Every photograph the app draws is listed here and in the app itself\n");
        md.append("(Options, About, \"Photo credits\"). Both read the same rows:\n");
        md.append("`app/src/main/res/raw/art_photos.tsv`. `scripts/PhotoArt.java` cuts the\n");
        md.append("images from the source photographs and rewrites this file.\n\n");
        md.append("| File | Used for | Photograph | Author | Licence | Source |\n");
        md.append("| --- | --- | --- | --- | --- | --- |\n");
        for (String[] r : rows) {
            md.append("| `").append(r[1]).append("` | ").append(r[5])
                .append(" | ").append(r[6])
                .append(" | ").append(r[7])
                .append(" | ").append(r[8])
                .append(" | [file page](").append(r[9]).append(") |\n");
        }
        md.append("\nThe holiday icons (`holiday_*.png`) are Microsoft Fluent Emoji 3D, MIT\n");
        md.append("licence. `drawable/holiday_anzac.xml` is an original vector poppy by this\n");
        md.append("project.\n");
        Files.createDirectories(CREDITS.getParent());
        Files.writeString(CREDITS, md.toString(), StandardCharsets.UTF_8);
    }

    static void write(BufferedImage img, File out) throws Exception {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = writer.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(0.86f);
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(img, null, null), p);
        }
        writer.dispose();
    }
}
