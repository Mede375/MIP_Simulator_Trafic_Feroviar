package ro.rail.server.report;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/**
 * Scrie raportul în Markdown: titlu, rezumat, evoluția pe zile (la raportul pe săptămână), trenurile
 * întârziate, conflictele și orarul planificat față de cel efectiv al ultimei zile.
 *
 * <p>Marcaje: 🔴 întârziere de peste {@value PunctualityStats#PUNCTUAL_LIMIT_MINUTES} minute,
 * 🟡 întârziere de 1-5 minute, 🟢 la timp, ⚠️ conflict de capacitate. Orele efective care diferă de plan
 * sunt îngroșate. Documentul este text UTF-8.
 */
public final class MarkdownReportGenerator implements ReportGenerator {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Locale RO = Locale.forLanguageTag("ro-RO");
    private static final String NONE = "–";

    @Override
    public ReportFormat format() {
        return ReportFormat.MARKDOWN;
    }

    @Override
    public byte[] generate(ReportData data, LocalDateTime generatedAt) {
        return render(data, generatedAt).getBytes(StandardCharsets.UTF_8);
    }

    /** Raportul ca text Markdown. */
    public String render(ReportData data, LocalDateTime generatedAt) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(generatedAt, "generatedAt");
        StringBuilder out = new StringBuilder();
        title(out, data);
        out.append("Generat la: ").append(generatedAt.format(STAMP)).append("\n\n");
        if (data.stats().trains() == 0) {
            out.append("_Nu există circulații în perioada aleasă._\n");
            return out.toString();
        }
        summary(out, data.stats());
        if (data.period() == ReportPeriod.WEEK) {
            perDay(out, data.days());
        }
        delayedTrains(out, data.delayedTrains());
        conflicts(out, data.conflicts());
        schedule(out, data);
        legend(out);
        return out.toString();
    }

    private static void title(StringBuilder out, ReportData data) {
        out.append("# Raport de punctualitate - ");
        if (data.period() == ReportPeriod.DAY) {
            out.append("ziua ").append(data.to());
        } else {
            out.append("ultima săptămână (").append(data.from()).append(" – ").append(data.to()).append(')');
        }
        out.append("\n\n");
    }

    private static void summary(StringBuilder out, PunctualityStats s) {
        out.append("## Rezumat\n\n");
        out.append("| Indicator | Valoare |\n|---|---:|\n");
        row(out, "Trenuri circulate", String.valueOf(s.trains()));
        row(out, "Trenuri punctuale (cel mult " + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min)",
                s.punctualTrains() + " (" + percent(s) + ")");
        row(out, "Trenuri întârziate (peste " + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min)",
                String.valueOf(s.lateTrains()));
        row(out, "Întârziere medie", minutes(s.averageDelay()));
        row(out, "Întârziere maximă", s.maxDelay() + " min");
        row(out, "Conflicte de capacitate", (s.conflicts() > 0 ? "⚠️ " : "") + s.conflicts());
        out.append('\n');
    }

    private static void perDay(StringBuilder out, List<DayStats> days) {
        out.append("## Evoluția pe zile\n\n");
        out.append("| Data | Trenuri | Punctuale | Întârziere medie | Conflicte |\n|---|---:|---:|---:|---:|\n");
        for (DayStats d : days) {
            PunctualityStats s = d.stats();
            out.append("| ").append(d.date())
                    .append(" | ").append(s.trains())
                    .append(" | ").append(s.punctualTrains()).append(" (").append(percent(s)).append(')')
                    .append(" | ").append(minutes(s.averageDelay()))
                    .append(" | ").append(s.conflicts() > 0 ? "⚠️ " + s.conflicts() : "0")
                    .append(" |\n");
        }
        out.append('\n');
    }

    private static void delayedTrains(StringBuilder out, List<TrainDelay> delayed) {
        out.append("## Trenuri întârziate\n\n");
        if (delayed.isEmpty()) {
            out.append("_Niciun tren nu a ajuns cu întârziere la destinație._ 🟢\n\n");
            return;
        }
        out.append("| Data | Tren | Traseu | Întârziere la destinație | Întârziere maximă |\n|---|---|---|---:|---:|\n");
        for (TrainDelay t : delayed) {
            out.append("| ").append(t.date())
                    .append(" | ").append(trainLabel(t.trainId(), t.trainName()))
                    .append(" | ").append(cell(t.from())).append(" → ").append(cell(t.to()))
                    .append(" | ").append(mark(t.delay())).append(" **+").append(t.delay()).append(" min**")
                    .append(" | +").append(t.maxDelay()).append(" min")
                    .append(" |\n");
        }
        out.append('\n');
    }

    private static void conflicts(StringBuilder out, List<Conflict> conflicts) {
        out.append("## Conflicte de capacitate\n\n");
        if (conflicts.isEmpty()) {
            out.append("_Niciun conflict de capacitate în perioadă._ 🟢\n\n");
            return;
        }
        out.append("| Data | Gara | Tren | Ora dorită | Ora acordată | Întârziere suplimentară |\n|---|---|---|---|---|---:|\n");
        for (Conflict c : conflicts) {
            out.append("| ").append(c.date())
                    .append(" | ⚠️ ").append(cell(c.stationId()))
                    .append(" | ").append(cell(c.trainId()))
                    .append(" | ").append(c.desiredTime().format())
                    .append(" | ").append(c.grantedTime().format())
                    .append(" | +").append(c.extraDelayMinutes()).append(" min")
                    .append(" |\n");
        }
        out.append('\n');
    }

    private static void schedule(StringBuilder out, ReportData data) {
        out.append("## Orar planificat vs efectiv - ").append(data.to()).append("\n\n");
        if (data.lastDayRuns().isEmpty()) {
            out.append("_Ziua nu are circulații._\n\n");
            return;
        }
        for (TrainRun run : data.lastDayRuns()) {
            int delay = PunctualityStats.destinationDelay(run);
            Set<Integer> conflictSeqs = data.conflicts().stream()
                    .filter(c -> c.date().equals(run.date()) && c.trainId().equals(run.train().id()))
                    .map(Conflict::seq)
                    .collect(Collectors.toSet());
            out.append("### ").append(trainLabel(run.train().id(), run.train().name()))
                    .append(" (").append(cell(run.stops().get(0).stationId())).append(" → ")
                    .append(cell(run.stops().get(run.stops().size() - 1).stationId())).append(") ")
                    .append(delay > 0 ? mark(delay) + " +" + delay + " min" : "🟢 la timp")
                    .append("\n\n");
            out.append("| Oprire | Gara | Sosire plan. | Sosire efectivă | Plecare plan. | Plecare efectivă | Întârziere | Observații |\n");
            out.append("|---:|---|---|---|---|---|---:|---|\n");
            for (RunStop s : run.stops()) {
                int d = s.delayMinutes();
                out.append("| ").append(s.seq())
                        .append(" | ").append(cell(s.stationId()))
                        .append(" | ").append(time(s.plannedArrival()))
                        .append(" | ").append(actual(s.plannedArrival(), s.actualArrival()))
                        .append(" | ").append(time(s.plannedDeparture()))
                        .append(" | ").append(actual(s.plannedDeparture(), s.actualDeparture()))
                        .append(" | ").append(d > 0 ? mark(d) + " +" + d + " min" : "0")
                        .append(" | ").append(conflictSeqs.contains(s.seq()) ? "⚠️ conflict de capacitate" : "")
                        .append(" |\n");
            }
            out.append('\n');
        }
    }

    private static void legend(StringBuilder out) {
        out.append("---\n\n");
        out.append("Legendă: 🟢 la timp · 🟡 întârziere de 1-").append(PunctualityStats.PUNCTUAL_LIMIT_MINUTES)
                .append(" min · 🔴 întârziere de peste ").append(PunctualityStats.PUNCTUAL_LIMIT_MINUTES)
                .append(" min · ⚠️ conflict de capacitate · orele efective diferite de plan sunt **îngroșate**.\n");
    }

    // ---- ajutătoare --------------------------------------------------------------------------------

    private static void row(StringBuilder out, String label, String value) {
        out.append("| ").append(label).append(" | ").append(value).append(" |\n");
    }

    private static String percent(PunctualityStats s) {
        return String.format(RO, "%.1f%%", s.punctualPercent());
    }

    private static String minutes(double value) {
        return String.format(RO, "%.1f min", value);
    }

    private static String mark(int delay) {
        return delay > PunctualityStats.PUNCTUAL_LIMIT_MINUTES ? "🔴" : "🟡";
    }

    private static String time(DayTime time) {
        return time == null ? NONE : time.format();
    }

    private static String actual(DayTime planned, DayTime actual) {
        if (actual == null) {
            return NONE;
        }
        return actual.equals(planned) ? actual.format() : "**" + actual.format() + "**";
    }

    private static String trainLabel(String id, String name) {
        return name == null || name.isBlank() ? cell(id) : cell(id) + " - " + cell(name);
    }

    /** Un text pus într-o celulă de tabel: bara verticală și rândurile noi ar rupe tabelul. */
    private static String cell(String text) {
        return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}