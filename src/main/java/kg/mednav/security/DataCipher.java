package kg.mednav.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Шифрование данных на диске: AES-256-GCM (шифрует и защищает от подмены).
 * Ключ — переменная окружения MEDNAV_ENC_KEY (32 байта в base64). Без неё используется демо-ключ
 * и в лог пишется предупреждение. Формат строки: "ENC1:" + base64(nonce 12 байт + шифртекст с тегом).
 * Нешифрованные строки (старые файлы) читаются как есть и при следующей записи шифруются.
 */
@Component
public class DataCipher {
    private static final Logger log = LoggerFactory.getLogger(DataCipher.class);
    static final String PREFIX = "ENC1:";
    private static final int NONCE = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();
    private final boolean demoKey;

    public DataCipher(@Value("${mednav.enc-key:${MEDNAV_ENC_KEY:}}") String encKey) {
        byte[] k;
        String v = encKey == null ? "" : encKey.strip();
        if (v.isEmpty()) {
            k = sha256("mednav-demo-key-not-for-production");
            demoKey = true;
            log.warn("Шифрование: MEDNAV_ENC_KEY не задан, используется ДЕМО-ключ. Для реальных данных задайте ключ: openssl rand -base64 32");
        } else {
            byte[] decoded = null;
            try { decoded = Base64.getDecoder().decode(v); } catch (IllegalArgumentException ignored) { }
            // 32 байта в base64 — ключ как есть; любая другая строка превращается в ключ через SHA-256
            k = decoded != null && decoded.length == 32 ? decoded : sha256(v);
            demoKey = false;
            log.info("Шифрование: AES-256-GCM, ключ из MEDNAV_ENC_KEY");
        }
        key = new SecretKeySpec(k, "AES");
    }

    public boolean demoKey() {
        return demoKey;
    }

    public String encrypt(String plain) {
        if (plain == null) return null;
        try {
            byte[] nonce = new byte[NONCE];
            random.nextBytes(nonce);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(NONCE + ct.length).put(nonce).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ошибка шифрования", e);
        }
    }

    /** Расшифровать строку; нешифрованная строка возвращается как есть. При неверном ключе — исключение. */
    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) return stored;
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()).strip());
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, NONCE));
            return new String(c.doFinal(all, NONCE, all.length - NONCE), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Не удалось расшифровать данные: другой ключ или файл повреждён", e);
        }
    }

    public static boolean encrypted(String s) {
        return s != null && s.startsWith(PREFIX);
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
