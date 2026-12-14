package kg.mednav.data;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.mednav.model.Clinic;
import kg.mednav.model.Example;
import kg.mednav.model.LabNorm;
import kg.mednav.model.Specialty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Загружает демо-данные (клиники, специальности, нормы анализов, датасеты) из classpath. */
@Component
public class DataStore {
    private final List<Specialty> specialties;
    private final Map<String, Specialty> specialtyById = new LinkedHashMap<>();
    private final List<Clinic> clinics;
    private final List<LabNorm> labNorms;

    public DataStore(ObjectMapper mapper) {
        specialties = read(mapper, "data/specialties.json", new TypeReference<>() {});
        clinics = read(mapper, "data/clinics.json", new TypeReference<>() {});
        labNorms = read(mapper, "data/lab_norms.json", new TypeReference<>() {});
        specialties.forEach(s -> specialtyById.put(s.id(), s));
    }

    private static <T> T read(ObjectMapper mapper, String path, TypeReference<T> type) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return mapper.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать " + path, e);
        }
    }

    public static String readText(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать " + path, e);
        }
    }

    /** Читает TSV вида "label\ttext" с заголовком. */
    public static List<Example> readExamples(String path) {
        List<Example> out = new ArrayList<>();
        String[] lines = readText(path).split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].strip();
            int tab = line.indexOf('\t');
            if (tab > 0) out.add(new Example(line.substring(0, tab), line.substring(tab + 1)));
        }
        return out;
    }

    public List<Specialty> specialties() { return specialties; }
    public Specialty specialty(String id) { return specialtyById.get(id); }
    public List<Clinic> clinics() { return clinics; }
    public Optional<Clinic> clinic(int id) { return clinics.stream().filter(c -> c.id() == id).findFirst(); }
    public List<LabNorm> labNorms() { return labNorms; }
}
