package kg.mednav.ai;

import java.util.List;
import java.util.regex.Pattern;

/** Срочность визита. EMERGENCY ставят только красные флаги, остальное здесь по правилам. */
public enum Urgency {
    EMERGENCY("Срочно: звоните 103", "Не ждите записи. Звоните 103 или езжайте в приёмное отделение."),
    TODAY("Сегодня", "Покажитесь врачу сегодня: дежурная клиника, травмпункт или приёмный покой."),
    SOON("В ближайшие 1–3 дня", "Запишитесь на приём в ближайшие дни. Если станет хуже, звоните 103."),
    ROUTINE("Планово, в течение 1–2 недель", "Можно записаться в удобное время.");

    public final String label;
    public final String advice;

    Urgency(String label, String advice) {
        this.label = label;
        this.advice = advice;
    }

    private static final Pattern TODAY_P = Pattern.compile(
        "(яичк|мошонк|яйц[оа]? )\\S*.{0,12}(бол|ноет|ноют|опух)|(бол\\S*|ноет|ноют|опух\\S*) (лев\\S* |прав\\S* )?(яичк|яйц|мошонк)|справа (внизу|снизу) живота|(внизу|снизу) живота справа|правый бок.*сильн|сломал|перелом|кровь в моче|в моче кровь|глубок\\S* пор[её]з|"
        + "(ребен|ребён|сын|доч|малыш).*температур\\S* 39|температур\\S* 39.*(ребен|ребён|малыш)", Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);
    private static final Pattern SOON_P = Pattern.compile(
        "температур\\S* (38|39)|ысык|сильн|стреляет|давлени\\S* (1[6-9]\\d|2\\d\\d)|до 1[7-9]\\d|гной|нагно|опухл|не проходит|ухудш",
        Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE);

    public static Urgency of(String text, List<RedFlagRules.Flag> flags) {
        if (!flags.isEmpty()) return EMERGENCY;
        String t = text.toLowerCase().replace('ё', 'е');
        if (TODAY_P.matcher(t).find()) return TODAY;
        if (SOON_P.matcher(t).find()) return SOON;
        return ROUTINE;
    }
}
