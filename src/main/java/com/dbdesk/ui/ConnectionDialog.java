package com.dbdesk.ui;

import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.DbType;
import com.dbdesk.core.DriverRegistry;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;

/** 접속 추가/편집 창. */
public class ConnectionDialog extends JDialog {
    private final ConnectionInfo info;
    private boolean saved;

    private final JTextField name = new JTextField(28);
    private final JComboBox<DbType> type = new JComboBox<>(DbType.values());
    private final JTextField host = new JTextField(20);
    private final JTextField port = new JTextField(6);
    private final JLabel dbLabel = new JLabel();
    private final JTextField database = new JTextField(20);
    private final JCheckBox sid = new JCheckBox("SID 사용");
    private final JTextField user = new JTextField(20);
    private final JPasswordField password = new JPasswordField(20);
    private final JCheckBox savePassword = new JCheckBox("비밀번호 저장");
    private final JTextField schema = new JTextField(20);
    private final JTextField props = new JTextField(28);
    private final JCheckBox customUrl = new JCheckBox("URL 직접 입력");
    private final JTextField url = new JTextField(36);
    private final JCheckBox autoCommit = new JCheckBox("자동 커밋 (기본값)");
    private final JCheckBox production = new JCheckBox("운영 DB (변경 SQL 실행 전 확인, 빨간색 표시)");
    private DbType lastType;

    public ConnectionDialog(JFrame owner, ConnectionInfo src, boolean isNew) {
        super(owner, isNew ? "새 접속" : "접속 편집 - " + src.name, true);
        this.info = src.copy();

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(12, 14, 6, 14));
        int r = 0;
        row(form, r++, "이름", name);
        row(form, r++, "종류", type);
        JPanel hp = new JPanel(new BorderLayout(6, 0));
        hp.add(host, BorderLayout.CENTER);
        JPanel pp = new JPanel(new BorderLayout(4, 0));
        pp.add(new JLabel("포트"), BorderLayout.WEST);
        pp.add(port, BorderLayout.CENTER);
        hp.add(pp, BorderLayout.EAST);
        row(form, r++, "호스트", hp);
        JPanel dp = new JPanel(new BorderLayout(6, 0));
        dp.add(database, BorderLayout.CENTER);
        dp.add(sid, BorderLayout.EAST);
        rowLabel(form, r++, dbLabel, dp);
        row(form, r++, "사용자", user);
        JPanel pw = new JPanel(new BorderLayout(6, 0));
        pw.add(password, BorderLayout.CENTER);
        pw.add(savePassword, BorderLayout.EAST);
        row(form, r++, "비밀번호", pw);
        row(form, r++, "기본 스키마", schema);
        row(form, r++, "추가 속성", props);
        row(form, r++, "", hint("예) characterEncoding=UTF-8;sslMode=disable   (key=value 를 ; 로 구분)"));
        row(form, r++, "", customUrl);
        row(form, r++, "JDBC URL", url);
        row(form, r++, "", autoCommit);
        row(form, r++, "", production);

        JButton test = new JButton("연결 테스트");
        JButton ok = new JButton("저장");
        JButton cancel = new JButton("취소");
        test.addActionListener(e -> test());
        ok.addActionListener(e -> save());
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.setBorder(BorderFactory.createEmptyBorder(6, 12, 12, 12));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(test);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(ok);
        right.add(cancel);
        buttons.add(left, BorderLayout.WEST);
        buttons.add(right, BorderLayout.EAST);

        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(ok);
        Ui.key(getRootPane(), "ESCAPE", "close", this::dispose);

        load();
        type.addActionListener(e -> typeChanged());
        customUrl.addActionListener(e -> updateUrl());
        DocumentListener dl = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { updateUrl(); }
            public void removeUpdate(DocumentEvent e) { updateUrl(); }
            public void changedUpdate(DocumentEvent e) { updateUrl(); }
        };
        for (JTextField f : new JTextField[]{host, port, database}) f.getDocument().addDocumentListener(dl);
        sid.addActionListener(e -> updateUrl());

        pack();
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    private static JLabel hint(String s) {
        JLabel l = new JLabel(s);
        l.setForeground(Ui.gray());
        return l;
    }

    private static void row(JPanel p, int r, String label, JComponent c) {
        rowLabel(p, r, new JLabel(label), c);
    }

    private static void rowLabel(JPanel p, int r, JLabel label, JComponent c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = r;
        g.gridx = 0;
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(3, 0, 3, 10);
        p.add(label, g);
        g.gridx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        g.insets = new Insets(3, 0, 3, 0);
        p.add(c, g);
    }

    private void load() {
        name.setText(info.name);
        type.setSelectedItem(info.type);
        lastType = info.type;
        host.setText(info.host);
        port.setText(info.port > 0 ? String.valueOf(info.port) : "");
        database.setText(info.database);
        sid.setSelected(info.oracleSid);
        user.setText(info.user);
        password.setText(info.password);
        savePassword.setSelected(info.savePassword);
        schema.setText(info.defaultSchema);
        props.setText(info.props);
        customUrl.setSelected(info.url != null && !info.url.isBlank());
        url.setText(info.jdbcUrl());
        autoCommit.setSelected(info.autoCommit);
        production.setSelected(info.production);
        applyTypeLabels();
        updateUrl();
    }

    private void typeChanged() {
        DbType t = (DbType) type.getSelectedItem();
        if (t == null) return;
        String p = port.getText().trim();
        if (p.isEmpty() || (lastType != null && p.equals(String.valueOf(lastType.defaultPort)))) {
            port.setText(t.defaultPort > 0 ? String.valueOf(t.defaultPort) : "");
        }
        lastType = t;
        applyTypeLabels();
        updateUrl();
    }

    private void applyTypeLabels() {
        DbType t = (DbType) type.getSelectedItem();
        sid.setVisible(t == DbType.ORACLE);
        boolean server = t != DbType.H2;
        host.setEnabled(server);
        port.setEnabled(server);
        switch (t) {
            case ORACLE: dbLabel.setText("서비스명/SID"); break;
            case MARIADB: dbLabel.setText("데이터베이스"); break;
            case POSTGRESQL: dbLabel.setText("데이터베이스"); break;
            default: dbLabel.setText("경로 (mem:이름)"); break;
        }
    }

    private void updateUrl() {
        url.setEditable(customUrl.isSelected());
        if (!customUrl.isSelected()) {
            fill(info);
            info.url = "";
            url.setText(info.jdbcUrl());
        }
    }

    /** 화면 값을 c 에 넣는다. */
    private void fill(ConnectionInfo c) {
        c.name = name.getText().trim();
        c.type = (DbType) type.getSelectedItem();
        c.host = host.getText().trim();
        try {
            c.port = Integer.parseInt(port.getText().trim());
        } catch (NumberFormatException e) {
            c.port = c.type.defaultPort;
        }
        c.database = database.getText().trim();
        c.oracleSid = sid.isSelected();
        c.user = user.getText().trim();
        c.password = new String(password.getPassword());
        c.savePassword = savePassword.isSelected();
        c.defaultSchema = schema.getText().trim();
        c.props = props.getText().trim();
        c.url = customUrl.isSelected() ? url.getText().trim() : "";
        c.autoCommit = autoCommit.isSelected();
        c.production = production.isSelected();
    }

    private void test() {
        ConnectionInfo c = info.copy();
        fill(c);
        c.sessionPassword = c.password; // 저장 안 함이어도 테스트에는 입력값 사용
        if (!c.savePassword) c.savePassword = true;
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        Ui.bg(() -> {
            long t0 = System.currentTimeMillis();
            try (Connection con = DriverRegistry.connect(c)) {
                DatabaseMetaData md = con.getMetaData();
                return md.getDatabaseProductName() + " " + md.getDatabaseProductVersion()
                        + "\n드라이버: " + md.getDriverName() + " " + md.getDriverVersion()
                        + "\n" + (System.currentTimeMillis() - t0) + " ms";
            }
        }, msg -> {
            setCursor(null);
            Ui.showText(this, "연결 성공", msg, JOptionPane.INFORMATION_MESSAGE);
        }, err -> {
            setCursor(null);
            Ui.error(this, "연결 실패", err);
        });
    }

    private void save() {
        fill(info);
        if (info.name.isEmpty()) {
            info.name = (info.type == DbType.H2 ? info.database : info.host + "/" + info.database);
        }
        if (!info.savePassword) {
            info.sessionPassword = info.password.isEmpty() ? null : info.password;
            info.password = "";
        }
        saved = true;
        dispose();
    }

    /** 저장했으면 편집된 사본, 취소했으면 null. */
    public ConnectionInfo result() {
        return saved ? info : null;
    }
}
