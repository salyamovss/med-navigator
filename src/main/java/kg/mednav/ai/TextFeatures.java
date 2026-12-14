package kg.mednav.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Превращает жалобу в признаки для классификатора.
 * Слова ("w:живот") + символьные 3- и 4-граммы ("c:живо"): n-граммы ловят окончания русского
 * и кыргызского ("ооруйт", "ооруп"), опечатки и разные формы одного слова без лемматизатора.
 */
public final class TextFeatures {
    private TextFeatures() {}

    public static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{Nd}]+", " ")
                .strip();
    }

    public static List<String> words(String text) {
        String n = normalize(text);
        List<String> out = new ArrayList<>();
        if (n.isEmpty()) return out;
        for (String w : n.split(" ")) if (w.length() > 1) out.add(w);
        return out;
    }

    public static List<String> features(String text) {
        List<String> out = new ArrayList<>();
        for (String w : words(text)) {
            out.add("w:" + w);
            String padded = "_" + w + "_";
            for (int n = 3; n <= 4; n++) {
                for (int i = 0; i + n <= padded.length(); i++) out.add("c:" + padded.substring(i, i + n));
            }
        }
        return out;
    }
}
