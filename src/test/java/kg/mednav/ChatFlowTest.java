package kg.mednav;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.mednav.ai.llm.LlmClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Чат подбора врача: готовые вопросы встроенной модели и AI-агент поверх языковой модели. */
@SpringBootTest(properties = "mednav.data-dir=target/test-chat-data")
@AutoConfigureMockMvc
class ChatFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean LlmClient llm;

    private JsonNode post(String url, Object body) throws Exception {
        String s = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(s);
    }

    /** Отвечает первым вариантом, пока чат не выдаст итог. */
    private JsonNode finish(String text, String lang) throws Exception {
        Map<String, String> answers = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            JsonNode d = post("/api/chat" + (lang == null ? "" : "?lang=" + lang), Map.of("text", text, "answers", answers));
            if (d.path("status").asText().equals("result")) return d.path("result");
            answers.put(d.path("question").path("id").asText(), d.path("question").path("options").path(0).path("id").asText());
        }
        throw new AssertionError("чат не закончился");
    }

    @Test
    void chatAsksThenExplains() throws Exception {
        JsonNode first = post("/api/chat", Map.of("text", "болит зуб ночью", "answers", Map.of()));
        assertThat(first.path("status").asText()).isEqualTo("question");
        assertThat(first.path("question").path("options").size()).isGreaterThanOrEqualTo(2);

        JsonNode r = finish("болит зуб ночью", null);
        assertThat(r.path("specialty").path("id").asText()).isEqualTo("dentist");
        JsonNode c = r.path("conditions").path(0);
        assertThat(c.path("about").asText()).isNotBlank();
        assertThat(c.path("treat").asText()).isNotBlank();
        assertThat(c.path("doctor").asText()).isNotBlank();
    }

    @Test
    void ownWordsAnswerAndSecondComplaint() throws Exception {
        Map<String, String> answers = new LinkedHashMap<>(Map.of("back_trigger", "_free:поднимал тяжёлый шкаф вчера"));
        JsonNode d = post("/api/chat", Map.of("text", "болит спина и голова", "answers", answers));
        assertThat(d.path("facts").toString()).contains("шкаф");
        answers.putAll(Map.of("back_leg", "no", "back_red", "none", "duration", "today"));
        JsonNode r = post("/api/chat", Map.of("text", "болит спина и голова", "answers", answers)).path("result");
        assertThat(r.path("alsoMentioned").path(0).path("id").asText()).isEqualTo("head");
        JsonNode head = post("/api/chat", Map.of("text", "болит спина и голова", "answers", Map.of("_group", "head")));
        assertThat(head.path("question").path("id").asText()).startsWith("head");
        // свой ответ с опасным признаком сразу ведёт к 103
        JsonNode e = post("/api/chat", Map.of("text", "болит спина", "answers", Map.of("back_trigger", "_free:онемела промежность и не могу помочиться")));
        assertThat(e.path("status").asText()).isEqualTo("result");
    }

    @Test
    void pillsOnlyWhenNoDoctorNeeded() throws Exception {
        JsonNode cold = finish("першит горло, насморк", null);
        assertThat(cold.path("doctorNeeded").asBoolean()).isFalse();
        assertThat(cold.path("selfCareDays").asInt()).isPositive();
        assertThat(cold.path("conditions").path(0).path("meds").size()).isPositive();

        JsonNode tooth = finish("болит зуб ночью", null);
        assertThat(tooth.path("doctorNeeded").asBoolean()).isTrue();
        tooth.path("conditions").forEach(c -> assertThat(c.path("meds").size()).isZero());
    }

    @Test
    void dangerousComplaintGoesStraightTo103() throws Exception {
        JsonNode d = post("/api/chat", Map.of("text", "давит в груди, отдаёт в левую руку, холодный пот", "answers", Map.of()));
        assertThat(d.path("status").asText()).isEqualTo("result");
        assertThat(d.path("result").path("emergency").asBoolean()).isTrue();
    }

    @Test
    void kyrgyzBackPain() throws Exception {
        JsonNode r = finish("белим ооруйт, суук тийди", "kg");
        assertThat(r.path("conditions").path(0).path("name").asText()).containsIgnoringCase("миозит");
        assertThat(r.path("urgencyLabel").asText()).doesNotContain("Сегодня", "Планово");
    }

    @Test
    void agentFallsBackWhenNoModel() throws Exception {
        when(llm.complete(anyString(), any())).thenReturn(Optional.empty());
        JsonNode d = post("/api/agent", Map.of("messages", List.of(Map.of("role", "user", "text", "болит голова"))));
        assertThat(d.path("mode").asText()).isEqualTo("offline");
    }

    @Test
    void agentAsksWithOptions() throws Exception {
        when(llm.complete(anyString(), any())).thenReturn(Optional.of(new LlmClient.Answer("gemini",
                "```json\n{\"reply\":\"Есть ли температура?\",\"options\":[\"Нет\",\"37–38\",\"Выше 38\"],\"done\":false}\n```")));
        JsonNode d = post("/api/agent", Map.of("messages", List.of(Map.of("role", "user", "text", "болит горло"))));
        assertThat(d.path("mode").asText()).isEqualTo("llm");
        assertThat(d.path("done").asBoolean()).isFalse();
        assertThat(d.path("options").size()).isEqualTo(3);
    }

    @Test
    void agentResultUsesOurCatalogAndRules() throws Exception {
        when(llm.geminiModel()).thenReturn("gemini-test");
        when(llm.complete(anyString(), any())).thenReturn(Optional.of(new LlmClient.Answer("gemini", """
                {"reply":"Похоже на простуду","done":true,"specialty":"такого-нет","urgency":"ROUTINE","doctorNeeded":false,"selfCareDays":5,
                 "conditions":[{"name":"Ангина","likelihood":70,"about":"Воспаление миндалин","serious":"Паратонзиллярный абсцесс",
                   "home":"Тёплое питьё","treat":"Антибиотик назначает врач","doctor":"Трудно глотать слюну",
                   "drugs":[{"name":"парацетамол","note":"при температуре"}]}]}""")));
        JsonNode r = post("/api/agent", Map.of("messages", List.of(Map.of("role", "user", "text", "першит горло и насморк"))))
                .path("result");
        // неизвестную специальность заменяет встроенная модель
        assertThat(r.path("specialty").path("id").asText()).isNotEqualTo("такого-нет").isNotBlank();
        assertThat(r.path("conditions").path(0).path("meds").path(0).path("drugId").isNull()).isFalse();
        assertThat(r.path("modelVersion").asText()).contains("gemini-test");

        // опасные признаки решают правила, а не модель
        JsonNode e = post("/api/agent", Map.of("messages", List.of(Map.of("role", "user", "text", "давит в груди, отдаёт в левую руку"))));
        assertThat(e.path("done").asBoolean()).isTrue();
        assertThat(e.path("result").path("emergency").asBoolean()).isTrue();
        assertThat(e.path("result").path("urgency").asText()).isEqualTo("EMERGENCY");
    }
}
