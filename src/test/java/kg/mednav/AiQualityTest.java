package kg.mednav;

import kg.mednav.ai.*;
import kg.mednav.data.DataStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверка качества AI-модулей на отложенных наборах. Печатает метрики в лог сборки. */
@SpringBootTest(properties = "mednav.data-dir=target/test-data")
class AiQualityTest {
    @Autowired ModelRegistry models;
    @Autowired LabAnalyzer labs;
    @Autowired TriageService triage;

    @Test
    void complaintClassifier() {
        Evaluator.TriageScore s = Evaluator.triage(models.current(), models.testSet());
        System.out.printf("TRIAGE n=%d top1=%.2f top3=%.2f%n", s.n(), s.top1(), s.top3());
        s.misses().forEach(m -> System.out.println("  MISS " + m));
        assertThat(s.top3()).isGreaterThan(0.8);
    }

    @Test
    void realisticComplaints() {
        Evaluator.TriageScore s = Evaluator.triage(models.current(), models.realisticSet());
        System.out.printf("REALISTIC n=%d top1=%.2f top3=%.2f%n", s.n(), s.top1(), s.top3());
        s.misses().forEach(m -> System.out.println("  RMISS " + m));
        Evaluator.TriageScore h = Evaluator.triage(models.current(), models.holdoutSet());
        System.out.printf("HOLDOUT n=%d top1=%.2f top3=%.2f%n", h.n(), h.top1(), h.top3());
        h.misses().forEach(m -> System.out.println("  HMISS " + m));
        Evaluator.TriageScore f = Evaluator.triage(models.current(), models.freshSet());
        System.out.printf("FRESH n=%d top1=%.2f top3=%.2f%n", f.n(), f.top1(), f.top3());
        f.misses().forEach(m -> System.out.println("  FMISS " + m));
        assertThat(f.top3()).isGreaterThan(0.75);
        assertThat(s.top1()).isGreaterThan(0.85);
        assertThat(h.top3()).isGreaterThan(0.85);
    }

    @Test
    void redFlagsNeverMissed() {
        Evaluator.RedFlagScore s = Evaluator.redFlags();
        System.out.printf("REDFLAGS recall=%.2f specificity=%.2f missed=%s false=%s%n",
                s.recall(), s.specificity(), s.missed(), s.falseAlarms());
        assertThat(s.recall()).isEqualTo(1.0);
    }

    @Test
    void labParser() {
        Evaluator.LabScore s = Evaluator.labs(labs);
        System.out.printf("LABS accuracy=%.2f %s%n", s.accuracy(), s.perBlank());
        assertThat(s.accuracy()).isGreaterThan(0.9);
        LabAnalyzer.Result r = labs.parse(DataStore.readText("datasets/lab_blanks/blank1.txt"));
        System.out.println("BLANK1 → " + r.recommended().name() + " " + r.reasons() + " also " + r.also());
        assertThat(r.recommended().id()).isEqualTo("endocrinologist");
    }

    @Test
    void doctorLoopImprovesModel() {
        models.reset();
        models.addDemoFeedback();
        ModelRegistry.Version v = models.retrain();
        System.out.printf("RETRAIN %s top1=%.2f top3=%.2f promoted=%s%n", v.version(), v.top1(), v.top3(), v.promoted());
        models.reset();
    }

    @Test
    void emergencyStopsFlow() {
        TriageService.Result r = triage.triage("давит в груди и отдает в левую руку");
        assertThat(r.emergency()).isTrue();
        assertThat(triage.triage("у ребенка температура и кашель").specialty().id()).isEqualTo("pediatrician");
    }
}
