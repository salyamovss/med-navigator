package kg.mednav.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.mednav.ai.ChatService;
import kg.mednav.ai.ModelRegistry;
import kg.mednav.ai.RedFlagRules;
import kg.mednav.ai.TriageService;
import kg.mednav.ai.Urgency;
import kg.mednav.data.DataStore;
import kg.mednav.model.Specialty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * AI-агент подбора врача: языковая модель ведёт разговор (уточняет, объясняет состояние),
 * а решения, которые нельзя отдавать модели, принимает сервер:
 * опасные признаки (жёсткие правила → 103), список специальностей, лекарства и цены из нашего каталога,
 * клиники из нашей базы. Без модели возвращает mode=offline, и чат идёт по готовым вопросам.
 */
@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    static final int MAX_USER_TURNS = 5;
    private static final List<String> ORDER = List.of("ROUTINE", "SOON", "TODAY", "EMERGENCY");

    public record Turn(String role, String text) {}

    public record Reply(String mode, String provider, String reply, List<String> options, boolean done,
                        ChatService.Outcome result, String problem) {
        Reply(String mode, String provider, String reply, List<String> options, boolean done, ChatService.Outcome result) {
            this(mode, provider, reply, options, done, result, null);
        }
    }

    private final LlmClient llm;
    private final TriageService triage;
    private final ChatService chat;
    private final ModelRegistry models;
    private final DataStore data;
    private final ObjectMapper mapper;

    public AgentService(LlmClient llm, TriageService triage, ChatService chat, ModelRegistry models, DataStore data, ObjectMapper mapper) {
        this.llm = llm;
        this.triage = triage;
        this.chat = chat;
        this.models = models;
        this.data = data;
        this.mapper = mapper;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("gemini", llm.geminiConfigured() ? llm.geminiModel() : null);
        m.put("ollama", llm.ollamaModel());
        m.put("lastError", llm.lastError());
        return m;
    }

    public Reply step(List<Turn> turns, boolean kg) {
        String userText = turns.stream().filter(t -> "user".equals(t.role())).map(Turn::text).collect(Collectors.joining(". "));
        long userTurns = turns.stream().filter(t -> "user".equals(t.role())).count();

        // Опасные признаки проверяем правилами, а не моделью: здесь ошибаться нельзя.
        TriageService.Result tr = triage.triage(userText, kg, false);
        List<String> flags = tr.redFlags().stream().map(RedFlagRules.Flag::message).toList();

        List<LlmClient.Message> dialog = turns.stream().map(t -> new LlmClient.Message(t.role(), t.text())).toList();
        Optional<LlmClient.Answer> ans = llm.complete(systemPrompt(tr, kg, userTurns >= MAX_USER_TURNS || !flags.isEmpty()), dialog);
        if (ans.isEmpty()) return new Reply("offline", null, null, List.of(), false, null, llm.lastError());

        JsonNode j;
        try {
            j = mapper.readTree(stripFence(ans.get().json()));
        } catch (Exception e) {
            log.warn("Модель вернула не JSON: {}", e.getMessage());
            return new Reply("offline", null, null, List.of(), false, null);
        }
        String reply = j.path("reply").asText("");
        List<String> options = new ArrayList<>();
        j.path("options").forEach(o -> { if (!o.asText().isBlank() && options.size() < 5) options.add(o.asText()); });
        boolean done = j.path("done").asBoolean(false) || !flags.isEmpty() || userTurns > MAX_USER_TURNS;
        if (!done) return new Reply("llm", ans.get().provider(), reply, options, false, null);
        String version = ans.get().provider().equals("gemini") ? "Gemini " + llm.geminiModel() : "Ollama " + llm.ollamaModel();
        return new Reply("llm", ans.get().provider(), reply, List.of(), true, outcome(userText, tr, j, flags, kg, version));
    }

    private ChatService.Outcome outcome(String userText, TriageService.Result tr, JsonNode j, List<String> flags, boolean kg, String version) {
        Specialty spec = data.specialty(j.path("specialty").asText(""));
        if (spec == null) spec = tr.specialty();
        if (tr.child() && !spec.id().equals("dentist")) spec = data.specialty("pediatrician");

        String urgency = ORDER.contains(j.path("urgency").asText()) ? j.path("urgency").asText() : "SOON";
        urgency = max(urgency, tr.urgency());
        List<String> allFlags = new ArrayList<>(flags);
        j.path("redFlags").forEach(f -> { if (!f.asText().isBlank()) allFlags.add(f.asText()); });
        if (!flags.isEmpty()) urgency = "EMERGENCY";
        if ("EMERGENCY".equals(urgency) && allFlags.isEmpty()) allFlags.add(kg ? "Абал коркунучтуу болушу мүмкүн" : "Состояние может быть опасным");

        // Без врача — только если так решила модель И это разрешают наши правила (срочность, флаги, ребёнок).
        int days = Math.max(1, Math.min(14, j.path("selfCareDays").asInt(5)));
        boolean doctorNeeded = j.path("doctorNeeded").asBoolean(true)
                || !ChatService.selfCareAllowed(days, urgency, allFlags, tr.child(), Map.of());

        List<ChatService.ConditionView> views = new ArrayList<>();
        int i = 0;
        for (JsonNode c : j.path("conditions")) {
            if (i++ >= 3) break;
            List<ChatService.MedView> meds = new ArrayList<>();
            if (!doctorNeeded) for (JsonNode d : c.path("drugs")) {
                String q = d.path("name").asText(d.asText(""));
                if (!q.isBlank() && meds.size() < 4) meds.add(chat.med(q.strip(), d.path("note").asText("")));
            }
            Specialty cs = data.specialty(c.path("specialty").asText(""));
            views.add(new ChatService.ConditionView("llm" + i, c.path("name").asText(""),
                    Math.max(0, Math.min(100, c.path("likelihood").asInt(0))), c.path("about").asText(""),
                    blankToNull(c.path("serious").asText("")), c.path("home").asText(""), c.path("treat").asText(""),
                    c.path("doctor").asText(""), cs == null ? spec : cs, urgency, meds));
        }
        Urgency u = Urgency.valueOf(urgency);
        String id = models.logReferral(userText, spec.id(), tr.confidence());
        return new ChatService.Outcome(spec, urgency, u.label(kg), u.advice(kg), urgency.equals("EMERGENCY"), allFlags, views,
                tr.top3(), id, version, List.of(), doctorNeeded, doctorNeeded ? null : days);
    }

    String systemPrompt(TriageService.Result tr, boolean kg, boolean finish) {
        String specs = data.specialties().stream().map(s -> s.id() + " — " + s.name()).collect(Collectors.joining("\n"));
        String hints = tr.top3().stream().map(c -> c.specialty().id() + " " + Math.round(c.probability() * 100) + "%")
                .collect(Collectors.joining(", "));
        String lang = kg ? "Пиши ТОЛЬКО на кыргызском языке (кириллица), простыми словами."
                : "Пиши на русском языке, простыми словами.";
        return """
                Ты — медицинский AI-помощник сервиса «Мед-навигатор» (Кыргызстан). Человек описывает жалобу своими словами.
                Твоя задача: коротко уточнить детали, затем честно и конкретно объяснить, что это может быть, что делать и к какому врачу идти.
                %s

                Сначала пойми, что именно написал человек, и действуй по контексту:
                1) Общий вопрос, а не описание своих симптомов («что такое гастрит», «какой врач лечит щитовидку»,
                   «можно ли ибупрофен при гастрите», «чем опасно высокое давление»): сразу ответь по существу в "reply"
                   (3–6 предложений, конкретно), done=false, options — 0–3 коротких уточнения, которые человек может захотеть спросить дальше.
                   Не задавай встречных вопросов, если они не нужны для ответа.
                2) Жалоба уже понятна (ясно что, где, как давно, нет признаков, которые меняют вывод), или это простое лёгкое состояние
                   (насморк и чихание, мозоль, изжога после еды, ушиб без отёка): вопросов не задавай, сразу итог done=true.
                3) Жалоба расплывчатая или от деталей зависит срочность и врач: задай уточняющий вопрос.

                Правила уточняющих вопросов:
                - ОДИН короткий вопрос за раз, всего не больше 3. Задавай вопрос, только если от ответа реально меняется вывод
                  (другой врач, другая срочность, другое вероятное состояние). Не спрашивай «для галочки».
                - Вопрос должен прямо относиться к этой жалобе. Например, при боли в груди важны характер боли, связь с нагрузкой и одышка;
                  при жажде и частом мочеиспускании — потеря веса, сухость во рту, сахар в крови; при сыпи — зуд, где сыпь, новые продукты или лекарства.
                - Никогда не спрашивай то, что человек уже написал или что следует из его слов (длительность, температура, возраст, место боли).
                  Перед вопросом перечитай весь диалог.
                - К каждому вопросу дай 2–5 коротких вариантов ответа в "options", подходящих именно к этому вопросу
                  (человек может ответить и своими словами).
                - Как только информации достаточно — сразу итог (done=true), не тяни.
                %s

                Правила итога (done=true):
                - Назови 1–3 наиболее вероятных состояния. Пиши достоверно и конкретно, как хороший врач на приёме, даже если вывод неприятный.
                  Не успокаивай без оснований и не пугай без оснований.
                - Для каждого: about (что это и почему похоже, 2–3 предложения), serious (какое опасное состояние с похожими признаками надо исключить и по каким признакам),
                  home (что можно сделать сейчас), treat (как это обычно лечат), doctor (при каких признаках срочно к врачу или 103).
                - doctorNeeded: false, только если это лёгкое состояние, которое взрослый обычно лечит дома сам (простуда, растяжение мышц,
                  изжога, лёгкое отравление и т.п.), и нет признаков, требующих осмотра. Тогда selfCareDays — через сколько дней идти к врачу,
                  если не станет лучше (обычно 3–7). Если сомневаешься — doctorNeeded: true.
                - drugs: заполняй только при doctorNeeded=false. Только безрецептурные препараты по международному названию (например "ибупрофен", "парацетамол", "омепразол") с короткой заметкой,
                  как принимать в общем виде. Рецептурные препараты (антибиотики, гормоны и т.п.) не называй в drugs — пиши в treat, что их назначает врач.
                - specialty: ровно один id из списка ниже — к кому идти в первую очередь.
                - urgency: EMERGENCY (звонить 103 сейчас), TODAY (сегодня), SOON (1–3 дня), ROUTINE (планово).
                - redFlags: опасные признаки из слов человека, если есть.
                - Ребёнку — педиатр. Мужчине не предлагай гинеколога.
                - Не утверждай диагноз окончательно: окончательный диагноз ставит врач после осмотра.

                Специальности (id — название):
                %s

                Справочник состояний, проверенный в сервисе (используй, если подходит, но не ограничивайся им):
                %s
                Безрецептурные препараты в нашем каталоге с ценами аптек (в drugs по возможности выбирай из них, пиши название вещества):
                %s
                Подсказка встроенной модели по тексту жалобы (может ошибаться): %s.

                Отвечай строго JSON без пояснений вокруг:
                {"reply": "текст сообщения человеку", "options": ["вариант", ...], "done": false,
                 "specialty": "id", "urgency": "SOON", "redFlags": [], "doctorNeeded": true, "selfCareDays": 5,
                 "conditions": [{"name": "", "likelihood": 60, "specialty": "id", "about": "", "serious": "", "home": "", "treat": "", "doctor": "",
                                 "drugs": [{"name": "ибупрофен", "note": ""}]}]}
                Пока done=false, поля specialty, urgency и conditions можно не заполнять. При done=true reply — короткое резюме в 1–2 предложения.
                """.formatted(lang,
                finish ? "- СЕЙЧАС дай итог: done=true." : "",
                specs, chat.kbSummary(), chat.catalogSummary(), hints);
    }

    private static String stripFence(String s) {
        String t = s.strip();
        if (t.startsWith("```")) t = t.replaceFirst("^```(json)?", "").replaceFirst("```\\s*$", "");
        int a = t.indexOf('{'), b = t.lastIndexOf('}');
        return a >= 0 && b > a ? t.substring(a, b + 1) : t;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String max(String a, String b) {
        return ORDER.indexOf(b) > ORDER.indexOf(a) ? b : a;
    }
}
