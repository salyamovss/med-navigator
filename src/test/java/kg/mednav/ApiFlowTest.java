package kg.mednav;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Доступы по ролям, изоляция чужих данных, запись в клинику и заказ в несколько аптек. */
@SpringBootTest(properties = "mednav.data-dir=target/test-api-data")
@AutoConfigureMockMvc
class ApiFlowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private JsonNode call(MockHttpServletRequestBuilder req, String token, Object body, int expected) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        ResultActions r = mvc.perform(req).andExpect(status().is(expected));
        String s = r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return s.isBlank() ? null : json.readTree(s);
    }

    private JsonNode demo(String role) throws Exception {
        return call(post("/api/auth/demo"), null, Map.of("role", role), 200);
    }

    private String register(String role, Map<String, Object> extra) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("role", role, "name", "Тест " + role,
                "email", UUID.randomUUID() + "@test.kg", "phone", "+996700000000", "password", "password-123"));
        body.putAll(extra);
        return call(post("/api/auth/register"), null, body, 200).path("token").asText();
    }

    @Test
    void privateSectionsNeedLoginAndRole() throws Exception {
        call(get("/api/me/bookings"), null, null, 401);
        call(get("/api/admin/users"), null, null, 401);
        String patient = demo("PATIENT").path("token").asText();
        call(get("/api/admin/users"), patient, null, 403);
        call(get("/api/clinic/panel"), patient, null, 403);
        call(get("/api/pharmacy/panel"), patient, null, 403);
        call(post("/api/doctor/feedback"), patient, Map.of("referralId", "R1", "correct", "therapist"), 403);
        String admin = demo("ADMIN").path("token").asText();
        assertThat(call(get("/api/admin/metrics"), admin, null, 200).path("fresh").path("n").asInt()).isGreaterThan(50);
    }

    @Test
    void wrongPasswordAndDuplicateEmail() throws Exception {
        String email = UUID.randomUUID() + "@test.kg";
        Map<String, Object> reg = Map.of("role", "PATIENT", "name", "Асель", "email", email, "password", "password-123");
        call(post("/api/auth/register"), null, reg, 200);
        call(post("/api/auth/register"), null, reg, 409);
        call(post("/api/auth/login"), null, Map.of("email", email, "password", "wrong-pass"), 401);
        assertThat(call(post("/api/auth/login"), null, Map.of("email", email, "password", "password-123"), 200)
                .path("user").path("role").asText()).isEqualTo("PATIENT");
        call(post("/api/auth/register"), null, Map.of("role", "ADMIN", "name", "Хакер", "email", "x" + email, "password", "password-123"), 400);
    }

    @Test
    void unverifiedDoctorIsBlockedUntilAdminApproves() throws Exception {
        String doctor = register("DOCTOR", Map.of("license", "KG-1", "specialty", "neurologist", "workplace", "ЦСМ"));
        call(get("/api/doctor/referrals"), doctor, null, 403);
        JsonNode me = call(get("/api/auth/me"), doctor, null, 200);
        assertThat(me.path("status").asText()).isEqualTo("PENDING");
        String admin = demo("ADMIN").path("token").asText();
        call(post("/api/admin/users/" + me.path("id").asText() + "/status"), admin, Map.of("status", "ACTIVE"), 200);
        // после проверки сессии сбрасываются: врач входит заново
        String again = call(post("/api/auth/login"), null, Map.of("email", me.path("email").asText(), "password", "password-123"), 200).path("token").asText();
        call(get("/api/doctor/referrals"), again, null, 200);
    }

    @Test
    void bookingsAreVisibleOnlyToOwnerAndOwnClinic() throws Exception {
        JsonNode clinicSession = demo("CLINIC");
        String clinic = clinicSession.path("token").asText();
        int clinicId = clinicSession.path("user").path("clinicId").asInt();
        JsonNode c = call(get("/api/clinics/" + clinicId), null, null, 200).path("clinic");
        String specialty = c.path("services").get(0).path("specialty").asText();
        JsonNode day = call(get("/api/clinics/" + clinicId + "/slots?specialty=" + specialty), null, null, 200).get(0);

        String alice = register("PATIENT", Map.of());
        String bob = register("PATIENT", Map.of());
        JsonNode b = call(post("/api/me/bookings"), alice, Map.of("clinicId", clinicId, "specialty", specialty,
                "date", day.path("date").asText(), "time", day.path("times").get(0).asText(), "phone", "+996555000111"), 200);
        String code = b.path("code").asText();

        assertThat(call(get("/api/me/bookings"), bob, null, 200).size()).isZero();
        call(post("/api/me/bookings/" + code + "/cancel"), bob, Map.of(), 404);
        // тот же слот второй раз не занять
        call(post("/api/me/bookings"), bob, Map.of("clinicId", clinicId, "specialty", specialty,
                "date", day.path("date").asText(), "time", day.path("times").get(0).asText(), "phone", "+996555000222"), 409);

        JsonNode panel = call(get("/api/clinic/panel"), clinic, null, 200);
        assertThat(panel.path("bookings").findValuesAsText("code")).contains(code);
        call(post("/api/clinic/bookings/" + code + "/status"), clinic, Map.of("status", "CONFIRMED"), 200);
        assertThat(call(get("/api/me/bookings"), alice, null, 200).get(0).path("status").asText()).isEqualTo("CONFIRMED");

        // другая клиника не видит и не меняет чужую заявку
        String email = UUID.randomUUID() + "@test.kg";
        JsonNode otherUser = call(post("/api/auth/register"), null, Map.of("role", "CLINIC", "name", "Другая клиника",
                "email", email, "password", "password-123", "clinicId", clinicId == 1 ? 2 : 1), 200).path("user");
        String admin = demo("ADMIN").path("token").asText();
        call(post("/api/admin/users/" + otherUser.path("id").asText() + "/status"), admin, Map.of("status", "ACTIVE"), 200);
        String other = call(post("/api/auth/login"), null, Map.of("email", email, "password", "password-123"), 200).path("token").asText();
        assertThat(call(get("/api/clinic/panel"), other, null, 200).path("bookings").findValuesAsText("code")).doesNotContain(code);
        call(post("/api/clinic/bookings/" + code + "/status"), other, Map.of("status", "DECLINED"), 404);
    }

    @Test
    void orderGoesToSeveralPharmaciesAndPatientChoosesOne() throws Exception {
        JsonNode phSession = demo("PHARMACY");
        String pharmacy = phSession.path("token").asText();
        String myPh = phSession.path("user").path("pharmacyId").asText();
        String drug = call(get("/api/drugs?q=парацетамол"), null, null, 200).get(0).path("drug").path("id").asText();
        JsonNode quotes = call(post("/api/pharmacies/quotes"), null, Map.of("items", List.of(Map.of("drugId", drug, "qty", 2)), "city", "Бишкек"), 200);
        assertThat(quotes.size()).isGreaterThan(5);
        String other = quotes.get(0).path("pharmacy").path("id").asText().equals(myPh)
                ? quotes.get(1).path("pharmacy").path("id").asText() : quotes.get(0).path("pharmacy").path("id").asText();

        String patient = register("PATIENT", Map.of());
        Map<String, Object> order = Map.of("items", List.of(Map.of("drugId", drug, "qty", 2)), "pharmacyIds", List.of(myPh, other),
                "delivery", false, "phone", "+996555000333");
        JsonNode o = call(post("/api/me/orders"), patient, order, 200);
        String id = o.path("id").asText();
        assertThat(o.path("requests").size()).isEqualTo(2);

        // больше пяти аптек нельзя, без телефона нельзя
        call(post("/api/me/orders"), patient, Map.of("items", order.get("items"), "pharmacyIds", List.of("ph1", "ph2", "ph3", "ph4", "ph5", "ph6"), "phone", "+996555000333"), 400);
        call(post("/api/me/orders"), patient, Map.of("items", order.get("items"), "pharmacyIds", List.of("ph1"), "phone", "12"), 400);

        // выбрать аптеку, которая ещё не ответила, нельзя
        call(post("/api/me/orders/" + id + "/choose"), patient, Map.of("pharmacyId", myPh), 409);
        call(post("/api/pharmacy/orders/" + id + "/respond"), pharmacy, Map.of("answer", "AVAILABLE", "total", 300), 200);
        JsonNode chosen = call(post("/api/me/orders/" + id + "/choose"), patient, Map.of("pharmacyId", myPh), 200);
        assertThat(chosen.path("status").asText()).isEqualTo("CHOSEN");
        for (JsonNode r : chosen.path("requests"))
            assertThat(r.path("status").asText()).isEqualTo(r.path("pharmacyId").asText().equals(myPh) ? "CHOSEN" : "CANCELLED");

        call(post("/api/pharmacy/orders/" + id + "/status"), pharmacy, Map.of("status", "ISSUED"), 409);
        call(post("/api/pharmacy/orders/" + id + "/status"), pharmacy, Map.of("status", "READY"), 200);
        assertThat(call(post("/api/pharmacy/orders/" + id + "/status"), pharmacy, Map.of("status", "ISSUED"), 200)
                .path("status").asText()).isEqualTo("DONE");

        // чужой пациент заказа не видит
        String stranger = register("PATIENT", Map.of());
        assertThat(call(get("/api/me/orders"), stranger, null, 200).size()).isZero();
        call(post("/api/me/orders/" + id + "/cancel"), stranger, Map.of(), 404);
    }

    @Test
    void kyrgyzAnswers() throws Exception {
        JsonNode r = call(post("/api/triage?lang=kg"), null, Map.of("text", "тишим ооруйт"), 200);
        assertThat(r.path("specialty").path("id").asText()).isEqualTo("dentist");
        assertThat(r.path("urgencyLabel").asText()).doesNotContain("Планово");
        JsonNode labs = call(post("/api/labs/parse?lang=kg"), null, Map.of("text", "Гемоглобин 90 г/л"), 200);
        assertThat(labs.path("items").get(0).path("name").asText()).isNotBlank();
        call(post("/api/triage?lang=kg"), null, Map.of("text", " "), 400);
    }

    @Test
    void clinicsAcrossRegions() throws Exception {
        JsonNode places = call(get("/api/places"), null, null, 200);
        assertThat(places.size()).isGreaterThanOrEqualTo(8);
        JsonNode osh = call(get("/api/clinics?city=Ош"), null, null, 200);
        assertThat(osh.size()).isPositive();
        for (JsonNode c : osh) assertThat(c.path("city").asText()).isEqualTo("Ош");
        JsonNode chui = call(get("/api/clinics?region=Чуйская область"), null, null, 200);
        for (JsonNode c : chui) assertThat(c.path("region").asText()).isEqualTo("Чуйская область");
    }

    /** Проходит чат подбора, отвечая первым вариантом, и возвращает итог. */
    private JsonNode chatResult(String text) throws Exception {
        Map<String, String> answers = new java.util.HashMap<>();
        for (int i = 0; i < 8; i++) {
            JsonNode d = call(post("/api/chat"), null, Map.of("text", text, "answers", answers), 200);
            if (d.path("status").asText().equals("result")) return d.path("result");
            answers.put(d.path("question").path("id").asText(), d.path("question").path("options").path(0).path("id").asText());
        }
        throw new AssertionError("чат не закончился");
    }

    @Test
    void doctorLabelsAndRetrainsOnlyOwnSpecialty() throws Exception {
        // демо-врач — терапевт; одна жалоба уходит к терапевту, другая к стоматологу
        JsonNode cold = chatResult("першит горло, насморк, температура 37");
        assertThat(cold.path("specialty").path("id").asText()).isEqualTo("therapist");
        String own = cold.path("referralId").asText();
        JsonNode tooth = chatResult("болит зуб ночью");
        assertThat(tooth.path("specialty").path("id").asText()).isEqualTo("dentist");

        String doctor = demo("DOCTOR").path("token").asText();
        JsonNode list = call(get("/api/doctor/referrals"), doctor, null, 200);
        assertThat(list.path("scope").path("id").asText()).isEqualTo("therapist");
        list.path("referrals").forEach(r -> assertThat(r.path("predicted").asText()).isEqualTo("therapist"));

        call(post("/api/doctor/feedback"), doctor, Map.of("referralId", tooth.path("referralId").asText(), "correct", "dentist"), 403);
        call(post("/api/doctor/feedback"), doctor, Map.of("referralId", own, "correct", "therapist"), 200);
        JsonNode v = call(post("/api/doctor/retrain"), doctor, Map.of(), 200);
        assertThat(v.path("scope").asText()).isEqualTo("therapist");
        assertThat(v.path("newExamples").asInt()).isEqualTo(1);
        // новых отметок нет — переобучать нечего
        if (v.path("promoted").asBoolean()) call(post("/api/doctor/retrain"), doctor, Map.of(), 409);
    }
}
