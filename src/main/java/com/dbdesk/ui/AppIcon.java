package com.dbdesk.ui;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * 프로그램 아이콘 (파란 바탕의 DB 원통 + 실행 표시). 이미지 파일 없이 코드로 그린다.
 * 창과 작업 표시줄은 images() 를, exe 는 Build.java 가 main() 으로 만든 .ico 를 쓴다.
 */
public final class AppIcon {
    private static final int[] SIZES = {16, 20, 24, 32, 40, 48, 64, 128, 256};

    private AppIcon() {
    }

    /** 크기별 그림. 윈도우가 자리(제목 줄, 작업 표시줄, Alt+Tab)에 맞는 것을 고른다. */
    static List<Image> images() {
        List<Image> l = new ArrayList<>();
        for (int s : SIZES) l.add(draw(s));
        return l;
    }

    static BufferedImage draw(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        boolean small = size < 32;
        double u = size / 256.0;

        double m = small ? 0 : 8 * u;
        g.setPaint(new GradientPaint(0, 0, new Color(0x4B8BFF), 0, size, new Color(0x1D4FC4)));
        g.fill(new RoundRectangle2D.Double(m, m, size - 2 * m, size - 2 * m, 60 * u, 60 * u));

        if (small) disks(g, size); else cylinder(g, u);
        g.dispose();
        return img;
    }

    /** 작은 크기: 선이 번지지 않게 픽셀에 딱 맞춘 원판 세 장만. */
    private static void disks(Graphics2D g, int size) {
        int h = size < 20 ? 3 : 4;
        int gap = size < 24 ? 1 : 2;
        int w = size / 2 + 2;
        int x = (size - w) / 2;
        int y = (size - 3 * h - 2 * gap) / 2;
        for (int i = 0; i < 3; i++) {
            g.setColor(i == 0 ? Color.WHITE : new Color(0xDCE8FF));
            g.fill(new RoundRectangle2D.Double(x, y + i * (h + gap), w, h, h, h));
        }
    }

    /** 큰 크기: 원판 세 장으로 된 원통과 오른쪽 아래의 실행 표시. u 는 256 기준 배율. */
    private static void cylinder(Graphics2D g, double u) {
        double w = Math.round(140 * u);
        double x = Math.round(50 * u);
        double e = 42 * u; // 타원 높이
        double gap = Math.max(2, Math.round(10 * u));
        double step = Math.round(52 * u);
        double h = step - gap;
        double top = Math.floor(36 * u) + e / 2;
        for (int i = 0; i < 3; i++) {
            double y = top + i * step;
            Area disk = new Area(new Rectangle2D.Double(x, y, w, h));
            disk.add(new Area(new Ellipse2D.Double(x, y + h - e / 2, w, e)));
            Ellipse2D lid = new Ellipse2D.Double(x, y - e / 2, w, e);
            if (i > 0) disk.subtract(new Area(lid));
            g.setColor(new Color(i == 0 ? 0xD5E4FF : i == 1 ? 0xE6EFFF : 0xF4F8FF));
            g.fill(disk);
            if (i == 0) {
                g.setColor(Color.WHITE);
                g.fill(lid);
            }
        }
        double r = 46 * u;
        double cx = 190 * u;
        double cy = 188 * u;
        double ring = Math.max(1.5, 9 * u);
        g.setColor(new Color(0x2458CF));
        g.fill(new Ellipse2D.Double(cx - r - ring, cy - r - ring, 2 * (r + ring), 2 * (r + ring)));
        g.setColor(new Color(0x22B455));
        g.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        Path2D p = new Path2D.Double();
        p.moveTo(cx - 14 * u, cy - 24 * u);
        p.lineTo(cx + 26 * u, cy);
        p.lineTo(cx - 14 * u, cy + 24 * u);
        p.closePath();
        g.setColor(Color.WHITE);
        g.fill(p);
    }

    /** 윈도우 아이콘 파일 내용. 256 은 PNG, 나머지는 어디서나 읽히는 32비트 비트맵으로 넣는다. */
    static byte[] ico() throws IOException {
        List<byte[]> data = new ArrayList<>();
        int total = 6 + 16 * SIZES.length;
        for (int s : SIZES) {
            byte[] b = s >= 256 ? png(draw(s)) : bitmap(draw(s));
            data.add(b);
            total += b.length;
        }
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) SIZES.length);
        int at = 6 + 16 * SIZES.length;
        for (int i = 0; i < SIZES.length; i++) {
            byte side = (byte) (SIZES[i] >= 256 ? 0 : SIZES[i]); // 0 = 256
            out.put(side).put(side).put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32);
            out.putInt(data.get(i).length).putInt(at);
            at += data.get(i).length;
        }
        for (byte[] b : data) out.put(b);
        return out.array();
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bos);
        return bos.toByteArray();
    }

    private static byte[] bitmap(BufferedImage img) {
        int n = img.getWidth();
        int mask = (n + 31) / 32 * 4 * n; // 투명도는 알파로 주므로 마스크는 0 으로 둔다
        ByteBuffer b = ByteBuffer.allocate(40 + n * n * 4 + mask).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(40).putInt(n).putInt(n * 2).putShort((short) 1).putShort((short) 32);
        b.putInt(0).putInt(n * n * 4 + mask).putInt(0).putInt(0).putInt(0).putInt(0);
        for (int y = n - 1; y >= 0; y--) for (int x = 0; x < n; x++) b.putInt(img.getRGB(x, y));
        return b.array();
    }

    /** Build.java 가 exe 를 만들 때 부른다: args[0] 에 .ico 를 쓴다. */
    public static void main(String[] args) throws IOException {
        Path p = Paths.get(args[0]);
        Files.write(p, ico());
        System.out.println("[build] icon: " + p);
    }
}
