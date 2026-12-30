package com.dbdesk.ui;

import com.dbdesk.core.Settings;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 저장할 파일의 경로를 직접 적는 창. 지난번에 저장한 폴더가 미리 적혀 있고 파일 이름이 선택된 채로 열린다.
 * 폴더/파일이 있는지는 백그라운드에서 본다 (응답 없는 네트워크 경로를 적어도 화면이 멈추지 않게).
 */
final class SavePathDialog extends JDialog {
    private static final Pattern ENV = Pattern.compile("%([^%]+)%");
    private static final Pattern EXT = Pattern.compile("\\.[A-Za-z][A-Za-z0-9]{0,4}$");

    private final String fileName;
    private final Path base;
    private final JTextField field = new JTextField(58);
    private final JLabel hint = new JLabel();
    private final JButton save = new JButton("저장");
    private File result;
    private boolean closed;

    /** 경로를 받는다. fileName 은 확장자까지 붙은 기본 파일 이름. 취소하면 null. */
    static File choose(Component parent, String title, String fileName) {
        SavePathDialog d = new SavePathDialog(parent, title, fileName);
        d.setVisible(true); // 모달: 닫힐 때까지 기다린다
        return d.result;
    }

    private SavePathDialog(Component parent, String title, String fileName) {
        super(SwingUtilities.getWindowAncestor(parent), title, Dialog.ModalityType.APPLICATION_MODAL);
        this.fileName = fileName;
        this.base = startFolder();
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JButton browse = new JButton("찾아보기");
        browse.addActionListener(e -> browse());
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(field, BorderLayout.CENTER);
        row.add(browse, BorderLayout.EAST);

        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.add(new JLabel("저장할 파일 경로"), BorderLayout.NORTH);
        body.add(row, BorderLayout.CENTER);
        body.add(hint, BorderLayout.SOUTH);

        JButton cancel = new JButton("취소");
        cancel.addActionListener(e -> dispose());
        save.addActionListener(e -> check());
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        south.add(save);
        south.add(cancel);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));
        root.add(body, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(save);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { help(); }
            public void removeUpdate(DocumentEvent e) { help(); }
            public void changedUpdate(DocumentEvent e) { }
        });
        show(base.resolve(fileName));
        pack();
        setLocationRelativeTo(getOwner());
        SwingUtilities.invokeLater(field::requestFocusInWindow);
    }

    @Override
    public void dispose() {
        closed = true;
        super.dispose();
    }

    /** 지난번에 저장한 폴더. 처음이면 문서 폴더. */
    private static Path startFolder() {
        try {
            Path p = Paths.get(Settings.csvDir);
            if (p.isAbsolute()) return p;
        } catch (InvalidPathException ignored) {
            // 아래 기본 폴더
        }
        return javax.swing.filechooser.FileSystemView.getFileSystemView().getDefaultDirectory().toPath().toAbsolutePath();
    }

    /** 경로를 적고, 이름만 바로 바꿔 칠 수 있게 확장자 앞까지 선택한다. */
    private void show(Path p) {
        String s = p.toString();
        field.setText(s);
        int from = s.length() - (p.getFileName() == null ? 0 : p.getFileName().toString().length());
        int dot = s.lastIndexOf('.');
        field.setCaretPosition(from);
        field.moveCaretPosition(dot > from ? dot : s.length());
    }

    private void help() {
        hint.setForeground(Ui.gray());
        hint.setText("탐색기에서 복사한 경로를 그대로 붙여넣어도 됩니다. 폴더만 적으면 기본 파일 이름으로 저장합니다.");
    }

    private void fail(String msg) {
        hint.setForeground(Ui.danger());
        hint.setText(msg);
        field.requestFocusInWindow();
    }

    private void browse() {
        JFileChooser fc = new JFileChooser();
        try {
            Path p = parse(field.getText(), base);
            fc.setSelectedFile(p.toFile());
        } catch (IllegalArgumentException e) {
            fc.setSelectedFile(base.resolve(fileName).toFile());
        }
        if (fc.showDialog(this, "선택") == JFileChooser.APPROVE_OPTION) show(fc.getSelectedFile().toPath());
        field.requestFocusInWindow();
    }

    // ------------------------------------------------------------------ 저장 누름

    private void check() {
        String text = field.getText();
        Path typed;
        try {
            typed = parse(text, base);
        } catch (IllegalArgumentException e) {
            fail(e.getMessage());
            return;
        }
        busy(true);
        boolean[] is = new boolean[2]; // 폴더가 있는지, 파일이 있는지
        Ui.bg(() -> {
            Path f = target(typed, endsWithSeparator(text) || Files.isDirectory(typed), fileName);
            is[0] = Files.isDirectory(f.getParent());
            if (!is[0] && !Files.isDirectory(f.getRoot())) {
                throw new IOException(f.getRoot() + " 에 연결할 수 없습니다. 드라이브나 네트워크 경로를 확인하세요.");
            }
            is[1] = Files.exists(f);
            return f;
        }, f -> {
            if (closed) return;
            busy(false);
            if (!is[0]) {
                if (Ui.confirm(this, getTitle(), "폴더가 없습니다. 새로 만들어 저장할까요?\n" + f.getParent())) createFolder(f);
            } else if (!is[1] || Ui.confirm(this, getTitle(), "같은 이름의 파일이 있습니다. 덮어쓸까요?\n" + f)) {
                done(f);
            }
        }, this::failed);
    }

    private void createFolder(Path f) {
        busy(true);
        Ui.bg(() -> Files.createDirectories(f.getParent()), p -> {
            if (!closed) done(f);
        }, this::failed);
    }

    private void failed(Throwable e) {
        if (closed) return;
        busy(false);
        fail(Ui.message(e).replace('\n', ' '));
    }

    private void done(Path f) {
        Settings.csvDir = f.getParent().toString();
        Settings.save();
        result = f.toFile();
        dispose();
    }

    private void busy(boolean on) {
        save.setEnabled(!on);
        if (on) {
            hint.setForeground(Ui.gray());
            hint.setText("경로 확인 중 ...");
        } else {
            help();
        }
    }

    // ------------------------------------------------------------------ 적은 글 → 경로

    /** 적은 글을 절대 경로로. 이름만 적으면 base 폴더 기준. 쓸 수 없는 경로면 이유를 담은 예외. */
    static Path parse(String text, Path base) {
        String s = clean(text);
        if (s.isEmpty()) throw new IllegalArgumentException("저장할 경로를 입력하세요.");
        Path p;
        try {
            p = base.resolve(s);
        } catch (InvalidPathException e) {
            if (s.startsWith("\\\\") && String.valueOf(e.getReason()).contains("UNC")) {
                throw new IllegalArgumentException("네트워크 경로는 \\\\서버\\공유폴더 까지 적어 주세요.");
            }
            throw new IllegalArgumentException("경로에 쓸 수 없는 글자가 있습니다. ( * ? \" < > | 는 쓸 수 없음 )");
        }
        if (!p.isAbsolute()) throw new IllegalArgumentException("드라이브는 D:\\ 처럼 \\ 까지 적어 주세요.");
        return p.normalize();
    }

    /** 앞뒤 공백과 따옴표(탐색기의 '경로로 복사')를 떼고 %USERPROFILE% 같은 환경 변수를 푼다. */
    private static String clean(String text) {
        String s = text.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1).trim();
        Matcher m = ENV.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String v = System.getenv(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static boolean endsWithSeparator(String text) {
        String s = clean(text);
        return s.endsWith("\\") || s.endsWith("/");
    }

    /** 실제로 쓸 파일: 폴더면 그 안의 기본 이름으로, 확장자를 안 적었으면 기본 이름의 확장자를 붙인다. */
    static Path target(Path p, boolean folder, String fileName) {
        if (folder || p.getFileName() == null) return p.resolve(fileName);
        String n = p.getFileName().toString();
        if (EXT.matcher(n).find()) return p;
        int dot = fileName.lastIndexOf('.');
        return p.resolveSibling(n + (dot < 0 ? "" : fileName.substring(dot)));
    }

    /** 결과 탭 이름 등을 파일 이름으로 쓸 수 있게. */
    static String safeName(String s) {
        String n = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (n.length() > 80) n = n.substring(0, 80).trim();
        while (n.endsWith(".")) n = n.substring(0, n.length() - 1);
        return n.isEmpty() ? "result" : n;
    }
}
