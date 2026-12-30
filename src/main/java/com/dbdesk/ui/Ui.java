package com.dbdesk.ui;

import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.DriverRegistry;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/** 화면 공통 도우미. */
public final class Ui {
    private Ui() {
    }

    /** 백그라운드 작업용 스레드 (드라이버 클래스로더를 컨텍스트 로더로 설정). */
    public static ThreadFactory threads(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            t.setContextClassLoader(DriverRegistry.loader());
            return t;
        };
    }

    public static final ExecutorService BG = Executors.newCachedThreadPool(threads("dbdesk-bg"));

    public interface Task<T> {
        T run() throws Exception;
    }

    /** 백그라운드에서 task 를 돌리고 결과를 화면 스레드에서 받는다. */
    public static <T> void bg(Task<T> task, Consumer<T> ok, Consumer<Throwable> err) {
        BG.submit(() -> {
            try {
                T v = task.run();
                SwingUtilities.invokeLater(() -> ok.accept(v));
            } catch (Throwable e) {
                if (err != null) SwingUtilities.invokeLater(() -> err.accept(e));
            }
        });
    }

    public static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && (t.getMessage() == null || t instanceof java.util.concurrent.ExecutionException
                || t instanceof java.lang.reflect.InvocationTargetException)) {
            t = t.getCause();
        }
        String msg = t.getMessage() == null ? t.toString() : t.getMessage().trim();
        if (t instanceof java.nio.file.AccessDeniedException) msg = "이 위치를 쓸 권한이 없습니다.\n" + msg; // 원래는 경로만 나온다
        if (t instanceof SQLException) {
            SQLException s = (SQLException) t;
            if (s.getSQLState() != null) msg += "\n(SQLState " + s.getSQLState() + (s.getErrorCode() != 0 ? ", 코드 " + s.getErrorCode() : "") + ")";
        }
        return msg;
    }

    public static void error(Component parent, String title, Throwable e) {
        showText(parent, title, message(e), JOptionPane.ERROR_MESSAGE);
    }

    /** 복사 가능한 긴 메시지 창. */
    public static void showText(Component parent, String title, String text, int type) {
        JTextArea ta = new JTextArea(text);
        ta.setEditable(false);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        ta.setOpaque(false);
        ta.setBorder(BorderFactory.createEmptyBorder());
        ta.setFont(UIManager.getFont("Label.font"));
        JScrollPane sp = new JScrollPane(ta);
        sp.setBorder(BorderFactory.createEmptyBorder());
        int lines = Math.min(15, Math.max(2, text.split("\n").length + text.length() / 70));
        sp.setPreferredSize(new Dimension(520, lines * 20 + 10));
        JOptionPane.showMessageDialog(parent, sp, title, type);
    }

    /** 비밀번호를 저장하지 않는 접속이면 물어본다. 취소하면 false. */
    public static boolean ensurePassword(Component parent, ConnectionInfo ci) {
        if (!ci.needsPasswordPrompt()) return true;
        JPasswordField pf = new JPasswordField(20);
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.add(new JLabel(ci.name + " (" + ci.user + ") 비밀번호"), BorderLayout.NORTH);
        p.add(pf, BorderLayout.CENTER);
        SwingUtilities.invokeLater(pf::requestFocusInWindow);
        int r = JOptionPane.showConfirmDialog(parent, p, "비밀번호 입력", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return false;
        ci.sessionPassword = new String(pf.getPassword());
        return true;
    }

    public static String html(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '&': sb.append("&amp;"); break;
                case '"': sb.append("&quot;"); break;
                case '\n': sb.append(' '); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    public static Color gray() {
        Color c = UIManager.getColor("Label.disabledForeground");
        return c == null ? Color.GRAY : c;
    }

    public static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    public static boolean dark() {
        Color bg = UIManager.getColor("Panel.background");
        return bg != null && (bg.getRed() + bg.getGreen() + bg.getBlue()) / 3 < 128;
    }

    public static Color danger() {
        return dark() ? new Color(0xE06C75) : new Color(0xC62828);
    }

    public static Color okColor() {
        return dark() ? new Color(0x98C379) : new Color(0x2E7D32);
    }

    public static Color warn() {
        return dark() ? new Color(0xE5C07B) : new Color(0xE65100);
    }

    public static JButton button(String text, Icon icon, String tooltip, Runnable r) {
        JButton b = new JButton(text, icon);
        b.setToolTipText(tooltip);
        b.setFocusable(false);
        b.addActionListener(e -> r.run());
        return b;
    }

    /** 컴포넌트(또는 그 자식)에 포커스가 있을 때 동작하는 단축키. */
    public static void key(JComponent c, String stroke, String name, Runnable r) {
        c.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(stroke), name);
        c.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    /** 창 전체 단축키. */
    public static void globalKey(JComponent c, String stroke, String name, Runnable r) {
        c.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(stroke), name);
        c.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    /** 긴 작업 옆에 띄우는 [중지] 창 (다른 화면을 막지 않음). 누르면 바로 닫힌다. */
    public static JDialog stopDialog(Component parent, String title, JLabel msg, Runnable onStop) {
        JOptionPane pane = new JOptionPane(msg, JOptionPane.INFORMATION_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[]{"중지"});
        JDialog dlg = pane.createDialog(parent, title);
        dlg.setModal(false);
        pane.addPropertyChangeListener(JOptionPane.VALUE_PROPERTY, e -> {
            if (pane.getValue() == null || pane.getValue() == JOptionPane.UNINITIALIZED_VALUE) return;
            onStop.run();
            dlg.dispose();
        });
        dlg.setVisible(true);
        return dlg;
    }

    /**
     * 화면 스레드에서 작업이 끝나기를 기다린다. 금방 끝나지 않으면 안내 창을 띄워, 기다리는 동안에도 화면이 멈추지 않는다.
     * 제한 시간이 지나거나 '그만 기다리기'를 누르면 false.
     */
    public static boolean await(Future<?> f, Component parent, String msg, int seconds) {
        try {
            f.get(300, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            // 아래에서 창을 띄우고 기다린다
        } catch (Exception e) {
            return true;
        }
        JOptionPane pane = new JOptionPane(msg, JOptionPane.INFORMATION_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[]{"그만 기다리기"});
        JDialog dlg = pane.createDialog(parent, "DbDesk");
        long until = System.currentTimeMillis() + seconds * 1000L;
        Timer t = new Timer(100, e -> {
            if (f.isDone() || System.currentTimeMillis() > until) dlg.dispose();
        });
        t.start();
        dlg.setVisible(true); // 모달: 닫힐 때까지 여기서 기다린다
        t.stop();
        return f.isDone();
    }

    /**
     * 목록의 내용을 한 번에 바꾸고 첫 줄을 고른다.
     * 한 줄씩 넣으면 넣을 때마다 모든 줄의 크기를 다시 계산하고(HTML 이라 느림), 몇백 줄만 돼도 화면이 몇 초씩 멈춘다.
     * 줄 높이는 첫 줄로, 폭은 plain 이 주는 글(태그 없는 내용)의 길이로 정해 줄마다 재지 않게 한다.
     */
    static <T> void fillList(JList<T> list, List<T> items, Function<T, String> plain) {
        DefaultListModel<T> model = new DefaultListModel<>();
        model.addAll(items);
        if (!items.isEmpty()) {
            Component c = list.getCellRenderer().getListCellRendererComponent(list, items.get(0), 0, false, false);
            FontMetrics fm = list.getFontMetrics(list.getFont());
            int w = 0;
            for (T t : items) w = Math.max(w, fm.stringWidth(plain.apply(t)));
            list.setFixedCellHeight(c.getPreferredSize().height);
            list.setFixedCellWidth(w + w / 20 + 60); // 아이콘과 여백
        }
        list.setModel(model);
        if (!items.isEmpty()) {
            list.setSelectedIndex(0);
            list.ensureIndexIsVisible(0);
        }
    }

    public static void copy(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    public static boolean confirm(Component parent, String title, String msg) {
        return JOptionPane.showConfirmDialog(parent, msg, title, JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                == JOptionPane.YES_OPTION;
    }
}
