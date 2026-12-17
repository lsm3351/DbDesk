package com.dbdesk.core;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 저장 비밀번호 암호화 (AES-GCM). 키는 %USERPROFILE%\.dbdesk\secret.key 에 있다.
 * 설정 파일만 유출됐을 때 비밀번호가 바로 보이지 않게 하는 정도이며, 같은 PC 사용자에게는 보호가 되지 않는다.
 */
public final class Crypto {
    private static final String PREFIX = "enc:";
    private static SecretKey key;

    private Crypto() {
    }

    private static synchronized SecretKey key() throws Exception {
        if (key != null) return key;
        Path f = AppPaths.dataFile("secret.key");
        if (Files.exists(f)) {
            key = new SecretKeySpec(Files.readAllBytes(f), "AES");
        } else {
            KeyGenerator g = KeyGenerator.getInstance("AES");
            g.init(128);
            key = g.generateKey();
            Files.write(f, key.getEncoded());
        }
        return key;
    }

    public static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return PREFIX + Base64.getEncoder().encodeToString(all);
        } catch (Exception e) {
            throw new IllegalStateException("비밀번호 암호화 실패: " + e.getMessage(), e);
        }
    }

    public static String decrypt(String s) {
        if (s == null || s.isEmpty()) return "";
        if (!s.startsWith(PREFIX)) return s;
        try {
            byte[] all = Base64.getDecoder().decode(s.substring(PREFIX.length()));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return ""; // 키 파일이 바뀌었으면 비밀번호를 다시 입력해야 한다
        }
    }
}
