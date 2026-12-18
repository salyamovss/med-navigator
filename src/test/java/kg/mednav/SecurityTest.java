package kg.mednav;

import kg.mednav.security.DataCipher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Шифрование данных на диске, заголовки безопасности и лимит запросов к чату. */
@SpringBootTest(properties = {"mednav.data-dir=target/test-sec-data", "mednav.rate-limit=3",
        "mednav.enc-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="})
@AutoConfigureMockMvc
class SecurityTest {
    @Autowired MockMvc mvc;
    @Autowired DataCipher cipher;

    @Test
    void aesGcmRoundTripAndTamperDetection() {
        String secret = "Пациент: болит голова, тел. +996 555 000 000";
        String a = cipher.encrypt(secret), b = cipher.encrypt(secret);
        assertThat(a).startsWith("ENC1:").doesNotContain("голова").isNotEqualTo(b); // новый nonce каждый раз
        assertThat(cipher.decrypt(a)).isEqualTo(secret);
        assertThat(cipher.decrypt("старая строка")).isEqualTo("старая строка");

        byte[] raw = Base64.getDecoder().decode(a.substring(5));
        raw[raw.length - 1] ^= 1;
        assertThatThrownBy(() -> cipher.decrypt("ENC1:" + Base64.getEncoder().encodeToString(raw)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new DataCipher("другой-ключ").decrypt(a)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void usersFileIsEncryptedOnDisk() throws Exception {
        String email = "sec" + System.nanoTime() + "@test.kg";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Айгуль Тест","email":"%s","phone":"+996700123456","password":"password123","role":"PATIENT"}
                """.formatted(email))).andExpect(status().isOk());
        String onDisk = Files.readString(Path.of("target/test-sec-data/users.json"), StandardCharsets.UTF_8);
        assertThat(onDisk).startsWith("ENC1:").doesNotContain(email).doesNotContain("Айгуль").doesNotContain("700123456");
        assertThat(cipher.decrypt(onDisk.strip())).contains(email);
    }

    @Test
    void securityHeadersAndChatRateLimit() throws Exception {
        mvc.perform(get("/api/specialties"))
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000; includeSubDomains"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().exists("Content-Security-Policy"));
        String body = "{\"text\":\"болит голова\",\"answers\":{}}";
        for (int i = 0; i < 3; i++)
            mvc.perform(post("/api/chat").header("X-Forwarded-For", "10.9.9.9").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk());
        mvc.perform(post("/api/chat").header("X-Forwarded-For", "10.9.9.9").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(429)).andExpect(header().exists("Retry-After"));
        // другой IP не задет
        mvc.perform(post("/api/chat").header("X-Forwarded-For", "10.9.9.10").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }
}
