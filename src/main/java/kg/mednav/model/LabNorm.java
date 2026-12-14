package kg.mednav.model;

import java.util.List;

/** Показатель анализа с референсом взрослого человека и тем, к какому врачу вести при отклонении. */
public record LabNorm(String id, String name, List<String> aliases, String unit, double low, double high,
                      String lowText, String lowDoctor, int lowWeight,
                      String highText, String highDoctor, int highWeight) {}
