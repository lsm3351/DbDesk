package com.dbdesk.ui;

import javax.swing.Icon;
import javax.swing.JTabbedPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.dnd.DragSource;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

/**
 * 탭을 마우스로 끌어 좌우 순서를 바꿀 수 있는 탭 창 (탭이 위쪽 한 줄일 때).
 * 끄는 동안 탭 그림이 따라오고 놓일 자리에 선을 그린다. 실제 순서는 놓을 때 한 번만 바꾼다.
 * Esc, 다른 마우스 버튼, 탭 줄에서 멀리 벗어난 곳에 놓기는 취소.
 */
class DragTabbedPane extends JTabbedPane {
    private Component pressed;   // 왼쪽 버튼으로 누른 탭
    private Point pressedAt;
    private boolean dragging;
    private boolean moving;      // 순서를 바꾸는 중 (선택이 바뀐 것이 아님)
    private Point mouse;
    private int target = -1;     // 이 번호의 탭 앞에 놓는다. 놓을 수 없는 곳이면 -1
    private BufferedImage image; // 끌고 있는 탭의 그림
    private Rectangle imageBounds;
    private final Timer scroller = new Timer(30, e -> autoScroll());
    private final KeyEventDispatcher escape = e -> {
        if (e.getKeyCode() != KeyEvent.VK_ESCAPE || e.getID() != KeyEvent.KEY_PRESSED) return false;
        cancelDrag();
        return true; // 에디터의 Esc(실행 취소)까지 가지 않게
    };

    DragTabbedPane() {
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                cancelDrag();
                if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) return;
                int i = indexAtLocation(e.getX(), e.getY());
                if (i < 0 || onCloseButton(i, e.getX())) return;
                pressed = getComponentAt(i);
                pressedAt = e.getPoint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (pressed == null) return;
                if (!dragging) {
                    int limit = Math.max(4, DragSource.getDragThreshold());
                    if (Math.abs(e.getX() - pressedAt.x) < limit || getTabCount() < 2) return;
                    startDrag();
                }
                if (dragging) update(e.getPoint());
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (!dragging || !SwingUtilities.isLeftMouseButton(e)) {
                    cancelDrag();
                    return;
                }
                update(e.getPoint());
                int from = indexOfComponent(pressed);
                int to = target;
                cancelDrag();
                if (from >= 0 && to >= 0) moveTab(from, to > from ? to - 1 : to);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                cancelDrag(); // 버튼을 뗀 것을 놓친 경우
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
    }

    /** 순서만 바꾸는 중이면 true. 선택이 바뀐 것처럼 오는 알림을 걸러낼 때 쓴다. */
    boolean isMoving() {
        return moving;
    }

    /** from 번째 탭을 to 번째로 옮긴다. 보고 있는 탭은 창에서 떼지 않으므로 포커스와 커서가 그대로다. */
    void moveTab(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= getTabCount() || to >= getTabCount()) return;
        moving = true;
        try {
            if (from != getSelectedIndex()) {
                reinsert(from, to);
            } else { // 보고 있는 탭은 두고 사이에 있는 탭들을 반대쪽으로 넘긴다
                int step = to > from ? 1 : -1;
                for (int i = from; i != to; i += step) reinsert(i + step, i);
            }
        } finally {
            moving = false;
        }
    }

    private void reinsert(int from, int to) {
        String title = getTitleAt(from);
        Icon icon = getIconAt(from);
        String tip = getToolTipTextAt(from);
        Component c = getComponentAt(from);
        boolean enabled = isEnabledAt(from);
        removeTabAt(from);
        insertTab(title, icon, c, tip, to);
        setEnabledAt(to, enabled);
    }

    private boolean onCloseButton(int i, int x) {
        Icon close = UIManager.getIcon("TabbedPane.closeIcon");
        Rectangle r = getBoundsAt(i);
        if (close == null || r == null) return false;
        Insets in = UIManager.getInsets("TabbedPane.tabInsets");
        return x >= r.x + r.width - close.getIconWidth() - (in == null ? 0 : in.right);
    }

    private void startDrag() {
        int i = indexOfComponent(pressed);
        Rectangle r = i < 0 ? null : getBoundsAt(i);
        if (r == null || r.width <= 0 || r.height <= 0) {
            cancelDrag();
            return;
        }
        double scale = getGraphicsConfiguration() == null ? 1 : getGraphicsConfiguration().getDefaultTransform().getScaleX();
        BufferedImage img = new BufferedImage((int) Math.ceil(r.width * scale), (int) Math.ceil(r.height * scale), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.scale(scale, scale);
        g.translate(-r.x, -r.y);
        g.setClip(r);
        super.paint(g);
        g.dispose();
        image = img;
        imageBounds = r;
        dragging = true;
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escape);
        scroller.start();
    }

    private void cancelDrag() {
        pressed = null;
        if (!dragging) return;
        dragging = false;
        target = -1;
        image = null;
        scroller.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(escape);
        repaint();
    }

    private void update(Point p) {
        mouse = p;
        target = -1;
        Rectangle strip = strip();
        int away = strip.height * 2; // 이만큼 벗어나면 옮기지 않겠다는 뜻으로 본다
        if (indexOfComponent(pressed) >= 0 && p.y >= strip.y - away && p.y < strip.y + strip.height + away) {
            target = getTabCount();
            for (int i = 0; i < getTabCount(); i++) {
                Rectangle r = getBoundsAt(i);
                if (r != null && p.x < r.x + r.width / 2) {
                    target = i;
                    break;
                }
            }
        }
        repaint(0, strip.y, getWidth(), strip.height);
    }

    /** 탭 줄에서 탭이 보이는 자리. */
    private Rectangle strip() {
        JViewport v = viewport();
        return v != null ? v.getBounds() : new Rectangle(0, imageBounds.y, getWidth(), imageBounds.height);
    }

    private JViewport viewport() {
        for (Component c : getComponents()) if (c instanceof JViewport) return (JViewport) c;
        return null;
    }

    /** 탭이 많아 넘칠 때 양쪽 끝으로 끌면 탭 줄을 민다. */
    private void autoScroll() {
        JViewport v = viewport();
        if (!dragging || v == null || target < 0) return;
        Rectangle b = v.getBounds();
        int edge = Math.min(30, b.width / 4);
        int dx = mouse.x < b.x + edge ? -14 : mouse.x > b.x + b.width - edge ? 14 : 0;
        Point at = v.getViewPosition();
        int max = Math.max(0, v.getViewSize().width - v.getExtentSize().width);
        int x = Math.max(0, Math.min(max, at.x + dx));
        if (x == at.x) return;
        v.setViewPosition(new Point(x, at.y));
        update(mouse);
    }

    @Override
    public void paint(Graphics g) {
        super.paint(g);
        int from = dragging ? indexOfComponent(pressed) : -1; // 끄는 중에 단축키로 닫혔으면 -1
        if (from < 0 || target < 0) return;
        Rectangle strip = strip();
        Graphics2D g2 = (Graphics2D) g.create();
        g2.clipRect(strip.x, strip.y, strip.width, strip.height);
        Color line = UIManager.getColor("TabbedPane.underlineColor");
        if (line == null) line = getForeground();

        Rectangle old = getBoundsAt(from); // 원래 자리는 흐리게
        g2.setColor(getBackground());
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.65f));
        g2.fillRect(old.x, strip.y, old.width, strip.height);

        int x = imageBounds.x + mouse.x - pressedAt.x;
        x = Math.max(strip.x, Math.min(strip.x + strip.width - imageBounds.width, x));
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.93f));
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.drawImage(image, x, strip.y, imageBounds.width, imageBounds.height, null);
        g2.setComposite(AlphaComposite.SrcOver);
        g2.setColor(line);
        g2.drawRect(x, strip.y, imageBounds.width - 1, strip.height - 1);

        if (target != from && target != from + 1) { // 놓일 자리. 제자리면 그리지 않는다
            Rectangle r = getBoundsAt(Math.min(target, getTabCount() - 1));
            int at = target < getTabCount() ? r.x : r.x + r.width;
            at = Math.max(strip.x, Math.min(strip.x + strip.width - 4, at - 2));
            g2.fillRect(at, strip.y, 4, strip.height);
        }
        g2.dispose();
    }
}
