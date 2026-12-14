package kg.mednav;

import com.fasterxml.jackson.databind.ObjectMapper;
import kg.mednav.data.DrugService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DrugSearchTest {
    private final DrugService drugs = new DrugService(new ObjectMapper());

    @SuppressWarnings("unchecked")
    private List<String> names(String ocrText) {
        var items = (List<Map<String, Object>>) drugs.fromText(ocrText).get("items");
        return items.stream().map(m -> ((DrugService.Drug) m.get("drug")).inn()).distinct().toList();
    }

    @Test
    void catalogWithoutQueryShowsAll() {
        assertEquals(49, drugs.search("", null).size());
        assertTrue(drugs.search("", "Сердце и давление").size() >= 6);
    }

    @Test
    void latinPrescription() {
        List<String> found = names("Rp.: Amoxicillini 125 mg/5 ml\nD.S. по 5 мл 3 раза в день\nRp.: Omeprazoli 20 mg");
        assertTrue(found.contains("Амоксициллин"), found.toString());
        assertTrue(found.contains("Омепразол"), found.toString());
    }

    @Test
    void noisyPackagePhoto() {
        // OCR путает буквы: «Бисопрол0л», «Аторвастатнн»
        List<String> found = names("БИСОПРОЛ0Л 10 мг таблетки №30\nАторвастатнн Санто");
        assertTrue(found.contains("Бисопролол"), found.toString());
        assertTrue(found.contains("Аторвастатин"), found.toString());
    }

    @Test
    void unrelatedTextFindsNothing() {
        assertTrue(names("Общий анализ крови гемоглобин 120 г/л лейкоциты").isEmpty());
    }
}
