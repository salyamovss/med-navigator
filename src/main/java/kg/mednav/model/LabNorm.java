package kg.mednav.model;

import java.util.List;

/** Показатель анализа с референсом взрослого человека и тем, к какому врачу вести при отклонении. Тексты на русском и кыргызском. */
public record LabNorm(String id, String name, String nameKg, List<String> aliases, String unit, double low, double high,
                      String lowText, String lowTextKg, String lowDoctor, int lowWeight,
                      String highText, String highTextKg, String highDoctor, int highWeight) {}
