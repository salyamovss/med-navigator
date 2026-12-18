package kg.mednav.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Языковая модель для диалога. Сначала Gemini (бесплатный ключ из Google AI Studio),
 * если нет ключа или интернета — локальная модель через Ollama. Если недоступны обе, возвращает пусто,
 * и чат работает на встроенной модели с готовыми вопросами.
 */
@Component
public class LlmClient {
    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    public record Message(String role, String text) {}

    public record Answer(String provider, String json) {}

    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String geminiKey;
    private final String geminiModel;
    /**
     * Запасные модели: Google закрывает старые модели для новых ключей (404), а популярные бывают перегружены (503)
     * или упираются в квоту бесплатного тарифа (429). Тогда пробуем следующую.
     */
    private static final List<String> GEMINI_FALLBACKS = List.of(
            "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.5-flash", "gemini-flash-lite-latest",
            "gemini-flash-latest", "gemini-2.5-flash-lite");
    /** Ответы, при которых имеет смысл попробовать другую модель (ключ и запрос в порядке). */
    private static final java.util.Set<Integer> TRY_NEXT = java.util.Set.of(404, 429, 500, 502, 503, 504);
    private final List<String> geminiModels;
    private volatile String activeGemini;
    private final String geminiUrl;
    private final String ollamaUrl;
    private final String ollamaModel;
    private final boolean ollamaEnabled;

    public LlmClient(ObjectMapper mapper,
                     @Value("${mednav.llm.gemini-key:}") String geminiKey,
                     @Value("${mednav.llm.gemini-model:gemini-3.5-flash-lite}") String geminiModel,
                     @Value("${mednav.llm.gemini-url:https://generativelanguage.googleapis.com}") String geminiUrl,
                     @Value("${mednav.llm.ollama-url:http://localhost:11434}") String ollamaUrl,
                     @Value("${mednav.llm.ollama-model:qwen2.5:7b}") String ollamaModel,
                     @Value("${mednav.llm.ollama-enabled:true}") boolean ollamaEnabled) {
        this.mapper = mapper;
        this.geminiKey = geminiKey == null ? "" : geminiKey.strip().replaceAll("^[\"']|[\"']$", "");
        this.geminiModel = geminiModel == null || geminiModel.isBlank() ? "gemini-3.5-flash-lite" : geminiModel.strip();
        this.geminiModels = new java.util.ArrayList<>(List.of(this.geminiModel));
        for (String m : GEMINI_FALLBACKS) if (!geminiModels.contains(m)) geminiModels.add(m);
        this.activeGemini = this.geminiModel;
        this.geminiUrl = geminiUrl.replaceAll("/+$", "");
        this.ollamaUrl = ollamaUrl.replaceAll("/+$", "");
        this.ollamaModel = ollamaModel;
        this.ollamaEnabled = ollamaEnabled;
        log.info(this.geminiKey.isEmpty()
                ? "Gemini: ключ не задан (local.properties → mednav.llm.gemini-key или GEMINI_API_KEY). Чат будет на Ollama или встроенной модели."
                : "Gemini: ключ найден, модель " + geminiModel);
    }

    private volatile String lastError;

    /** Почему последний запрос к модели не удался (для подсказки в интерфейсе). */
    public String lastError() {
        return lastError;
    }

    public boolean geminiConfigured() {
        return !geminiKey.isEmpty();
    }

    public String geminiModel() {
        return activeGemini;
    }

    public String ollamaModel() {
        return ollamaEnabled ? ollamaModel : null;
    }

    /** Ответ модели в виде JSON-строки, либо пусто, если ни одна модель не ответила. */
    public Optional<Answer> complete(String system, List<Message> dialog) {
        if (geminiConfigured()) {
            try {
                Answer a = new Answer("gemini", gemini(system, dialog));
                lastError = null;
                return Optional.of(a);
            } catch (Exception e) {
                lastError = "Gemini: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                log.warn("Gemini недоступен: {}", e.getMessage());
            }
        }
        if (ollamaEnabled) {
            try {
                return Optional.of(new Answer("ollama", ollama(system, dialog)));
            } catch (Exception e) {
                log.info("Ollama недоступна: {}", e.getMessage());
            }
        }
        return Optional.empty();
    }

    /** Пробует рабочую модель, а если она закрыта, перегружена или кончилась квота — следующие из списка. */
    private String gemini(String system, List<Message> dialog) throws Exception {
        List<String> order = new java.util.ArrayList<>(List.of(activeGemini));
        for (String m : geminiModels) if (!order.contains(m)) order.add(m);
        ModelGone last = null;
        for (String model : order) {
            try {
                String text = gemini(model, system, dialog);
                if (!model.equals(activeGemini)) {
                    log.info("Gemini: модель {} недоступна, работаю на {}", activeGemini, model);
                    activeGemini = model;
                }
                return text;
            } catch (ModelGone e) {
                log.warn("Gemini {}: {}", model, e.getMessage());
                last = e;
            } catch (java.net.http.HttpTimeoutException e) {
                log.warn("Gemini {}: нет ответа вовремя", model);
                last = new ModelGone("нет ответа за 20 сек");
            }
        }
        throw new IllegalStateException(last.getMessage());
    }

    private static final class ModelGone extends Exception {
        ModelGone(String msg) { super(msg); }
    }

    private String gemini(String model, String system, List<Message> dialog) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
        ArrayNode contents = body.putArray("contents");
        for (Message m : dialog)
            contents.addObject().put("role", m.role().equals("assistant") ? "model" : "user")
                    .putArray("parts").addObject().put("text", m.text());
        ObjectNode cfg = body.putObject("generationConfig");
        cfg.put("responseMimeType", "application/json");
        cfg.put("temperature", 0.3);
        HttpRequest req = HttpRequest.newBuilder(URI.create(geminiUrl + "/v1beta/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(20))
                .header("content-type", "application/json")
                .header("x-goog-api-key", geminiKey)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            String msg;
            try { msg = mapper.readTree(res.body()).path("error").path("message").asText(shorten(res.body())); }
            catch (Exception e) { msg = shorten(res.body()); }
            if (TRY_NEXT.contains(res.statusCode())) throw new ModelGone("HTTP " + res.statusCode() + " " + msg);
            throw new IllegalStateException("HTTP " + res.statusCode() + " " + msg);
        }
        JsonNode parts = mapper.readTree(res.body()).path("candidates").path(0).path("content").path("parts");
        StringBuilder sb = new StringBuilder();
        for (JsonNode p : parts) if (!p.path("thought").asBoolean(false)) sb.append(p.path("text").asText(""));
        if (sb.isEmpty()) throw new IllegalStateException("пустой ответ");
        return sb.toString();
    }

    private String ollama(String system, List<Message> dialog) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", ollamaModel);
        body.put("stream", false);
        body.put("format", "json");
        body.putObject("options").put("temperature", 0.3);
        ArrayNode msgs = body.putArray("messages");
        msgs.addObject().put("role", "system").put("content", system);
        for (Message m : dialog) msgs.addObject().put("role", m.role().equals("assistant") ? "assistant" : "user").put("content", m.text());
        HttpRequest req = HttpRequest.newBuilder(URI.create(ollamaUrl + "/api/chat"))
                .timeout(Duration.ofSeconds(120))
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
        HttpResponse<String> res = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).proxy(java.net.ProxySelector.of(null)).build()
                .send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode() + " " + shorten(res.body()));
        String text = mapper.readTree(res.body()).path("message").path("content").asText("");
        if (text.isBlank()) throw new IllegalStateException("пустой ответ");
        return text;
    }

    private static String shorten(String s) {
        return s == null ? "" : s.length() > 200 ? s.substring(0, 200) : s;
    }
}
