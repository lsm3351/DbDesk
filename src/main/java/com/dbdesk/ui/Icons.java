package com.dbdesk.ui;

import com.dbdesk.core.DbType;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** 외부 이미지 없이 그리는 작은 아이콘들. */
public final class Icons {
    private Icons() {
    }

    private interface Painter {
        void paint(Graphics2D g, int s);
    }

    private static Icon icon(int size, Painter p) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.translate(x, y);
                p.paint(g2, size);
                g2.dispose();
            }

            @Override
            public int getIconWidth() {
                return size;
            }

            @Override
            public int getIconHeight() {
                return size;
            }
        };
    }

    public static Color dbColor(DbType t) {
        switch (t) {
            case ORACLE: return new Color(0xD32F2F);
            case POSTGRESQL: return new Color(0x336791);
            case MARIADB: return new Color(0x00838F);
            default: return new Color(0x757575);
        }
    }

    public static Icon db(DbType t, boolean connected) {
        Color c = dbColor(t);
        return icon(16, (g, s) -> {
            g.setColor(c);
            g.fillRoundRect(3, 2, 10, 12, 4, 4);
            g.setColor(new Color(255, 255, 255, 170));
            g.drawLine(4, 6, 12, 6);
            g.drawLine(4, 10, 12, 10);
            if (connected) {
                g.setColor(new Color(0x43A047));
                g.fillOval(10, 10, 6, 6);
                g.setColor(Color.WHITE);
                g.drawOval(10, 10, 6, 6);
            }
        });
    }

    public static final Icon SCHEMA = icon(16, (g, s) -> {
        g.setColor(new Color(0x7E57C2));
        g.fillRoundRect(2, 3, 12, 10, 3, 3);
        g.setColor(new Color(255, 255, 255, 200));
        g.fillRect(4, 6, 3, 2);
        g.fillRect(9, 6, 3, 2);
        g.fillRect(4, 9, 3, 2);
        g.fillRect(9, 9, 3, 2);
    });

    public static final Icon FOLDER = icon(16, (g, s) -> {
        g.setColor(new Color(0xF2B33D));
        Path2D p = new Path2D.Float();
        p.moveTo(1.5, 4);
        p.lineTo(6, 4);
        p.lineTo(7.5, 5.5);
        p.lineTo(14.5, 5.5);
        p.lineTo(14.5, 13);
        p.lineTo(1.5, 13);
        p.closePath();
        g.fill(p);
    });

    private static Icon grid(Color c) {
        return icon(16, (g, s) -> {
            g.setColor(c);
            g.fill(new RoundRectangle2D.Float(1.5f, 2.5f, 13, 11, 2, 2));
            g.setColor(new Color(255, 255, 255, 220));
            g.fillRect(3, 6, 10, 6);
            g.setColor(c);
            g.drawLine(3, 9, 13, 9);
            g.drawLine(7, 6, 7, 12);
        });
    }

    public static final Icon TABLE = grid(new Color(0x1E88E5));
    public static final Icon VIEW = grid(new Color(0x43A047));

    public static final Icon COLUMN = icon(16, (g, s) -> {
        g.setColor(new Color(0x90A4AE));
        g.fillRoundRect(3, 5, 10, 6, 2, 2);
    });

    public static final Icon KEY = icon(16, (g, s) -> {
        g.setColor(new Color(0xF9A825));
        g.setStroke(new BasicStroke(2f));
        g.drawOval(2, 4, 6, 6);
        g.drawLine(8, 7, 14, 7);
        g.drawLine(12, 7, 12, 10);
        g.drawLine(14, 7, 14, 9);
    });

    public static final Icon RUN = icon(16, (g, s) -> {
        g.setColor(new Color(0x43A047));
        Path2D p = new Path2D.Float();
        p.moveTo(4, 2.5);
        p.lineTo(13.5, 8);
        p.lineTo(4, 13.5);
        p.closePath();
        g.fill(p);
    });

    public static final Icon RUN_ALL = icon(16, (g, s) -> {
        g.setColor(new Color(0x43A047));
        for (int dx : new int[]{0, 6}) {
            Path2D p = new Path2D.Float();
            p.moveTo(1 + dx, 3);
            p.lineTo(8.5 + dx, 8);
            p.lineTo(1 + dx, 13);
            p.closePath();
            g.fill(p);
        }
    });

    public static final Icon STOP = icon(16, (g, s) -> {
        g.setColor(new Color(0xE53935));
        g.fillRoundRect(3, 3, 10, 10, 2, 2);
    });

    public static final Icon COMMIT = icon(16, (g, s) -> {
        g.setColor(new Color(0x43A047));
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(3, 8, 7, 12);
        g.drawLine(7, 12, 13, 4);
    });

    public static final Icon ROLLBACK = icon(16, (g, s) -> {
        g.setColor(new Color(0xE53935));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawArc(3, 4, 10, 9, 90, -250);
        Path2D p = new Path2D.Float();
        p.moveTo(8, 1.5);
        p.lineTo(8, 7);
        p.lineTo(4.5, 4.2);
        p.closePath();
        g.fill(p);
    });

    public static final Icon ADD = icon(16, (g, s) -> {
        g.setColor(new Color(0x43A047));
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(8, 3, 8, 13);
        g.drawLine(3, 8, 13, 8);
    });

    public static final Icon REFRESH = icon(16, (g, s) -> {
        g.setColor(new Color(0x1E88E5));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawArc(3, 3, 10, 10, 30, 280);
        Path2D p = new Path2D.Float();
        p.moveTo(14.5, 2.5);
        p.lineTo(14.5, 7.5);
        p.lineTo(9.5, 7.5);
        p.closePath();
        g.fill(p);
    });

    /** 삭제 (휴지통). */
    public static final Icon TRASH = icon(16, (g, s) -> {
        g.setColor(new Color(0x8A8F98));
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(2, 4, 14, 4);
        g.drawLine(6, 2, 10, 2);
        g.drawLine(4, 4, 5, 14);
        g.drawLine(12, 4, 11, 14);
        g.drawLine(5, 14, 11, 14);
        g.drawLine(7, 7, 7, 11);
        g.drawLine(9, 7, 9, 11);
    });

    public static final Icon SEARCH = icon(16, (g, s) -> {
        g.setColor(new Color(0x757575));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawOval(2, 2, 8, 8);
        g.drawLine(9, 9, 14, 14);
    });

    public static final Icon CONSOLE = icon(16, (g, s) -> {
        g.setColor(new Color(0x546E7A));
        g.fillRoundRect(1, 2, 14, 12, 3, 3);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(4, 6, 6, 8);
        g.drawLine(6, 8, 4, 10);
        g.drawLine(8, 10, 12, 10);
    });

    public static final Icon HISTORY = icon(16, (g, s) -> {
        g.setColor(new Color(0x757575));
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawOval(2, 2, 12, 12);
        g.drawLine(8, 5, 8, 8);
        g.drawLine(8, 8, 11, 10);
    });

    /** SQL 파일 (모서리 접힌 종이 + 줄). */
    public static final Icon FILE_SQL = icon(16, (g, s) -> {
        java.awt.geom.Path2D.Float page = new java.awt.geom.Path2D.Float();
        page.moveTo(3, 1.5f);
        page.lineTo(10, 1.5f);
        page.lineTo(13, 4.5f);
        page.lineTo(13, 14.5f);
        page.lineTo(3, 14.5f);
        page.closePath();
        g.setColor(new Color(0x6E9BD8));
        g.setStroke(new BasicStroke(1.2f));
        g.draw(page);
        g.setColor(new Color(0x3D7EFF));
        g.fillRect(5, 7, 6, 1);
        g.fillRect(5, 9, 5, 1);
        g.fillRect(5, 11, 6, 1);
    });

    /** 다크 테마로 바꾸기 (달). */
    public static final Icon MOON = icon(16, (g, s) -> {
        g.setColor(new Color(0x7E57C2));
        java.awt.geom.Area a = new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Float(2, 2, 12, 12));
        a.subtract(new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Float(6, 0, 11, 11)));
        g.fill(a);
    });

    /** 라이트 테마로 바꾸기 (해). */
    public static final Icon SUN = icon(16, (g, s) -> {
        g.setColor(new Color(0xF2B33D));
        g.fillOval(5, 5, 6, 6);
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 8; i++) {
            double r = Math.PI / 4 * i;
            g.draw(new java.awt.geom.Line2D.Double(8 + Math.cos(r) * 5, 8 + Math.sin(r) * 5, 8 + Math.cos(r) * 7, 8 + Math.sin(r) * 7));
        }
    });

    public static Icon dot(Color c) {
        return icon(10, (g, s) -> {
            g.setColor(c);
            g.fillOval(1, 1, 8, 8);
        });
    }
}
