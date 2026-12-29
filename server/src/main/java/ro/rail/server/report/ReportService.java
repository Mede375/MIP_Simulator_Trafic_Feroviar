package ro.rail.server.report;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Generează un raport la cerere și îl scrie în directorul de rapoarte ({@code reports/}).
 *
 * <p>Pașii: se calculează {@link ReportData} (citire coerentă din baza de date), generatorul formatului cerut
 * produce documentul, apoi acesta se scrie întâi într-un fișier temporar și abia după aceea primește numele
 * final. La orice eroare nu rămâne niciun fișier pe jumătate scris. Un raport existent nu se suprascrie niciodată:
 * dacă numele e luat, se adaugă un sufix ({@code -2}, {@code -3} ...).
 *
 * <p>Numele fișierului: {@code raport-zi-2026-12-29-130512.pdf} sau {@code raport-saptamana-...}, cu ziua curentă a
 * simulării și ora generării.
 */
public final class ReportService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmmss");

    /** Un raport scris: fișierul și ce conține. */
    public record GeneratedReport(Path file, ReportFormat format, ReportPeriod period, LocalDate from,
                                  LocalDate to, long bytes) {
    }

    private final ReportDataService data;
    private final Map<ReportFormat, ReportGenerator> generators = new EnumMap<>(ReportFormat.class);
    private final Path directory;
    private final Clock clock;

    public ReportService(ReportDataService data, List<ReportGenerator> generators, Path directory, Clock clock) {
        this.data = Objects.requireNonNull(data, "data");
        for (ReportGenerator g : Objects.requireNonNull(generators, "generators")) {
            this.generators.put(g.format(), g);
        }
        this.directory = Objects.requireNonNull(directory, "directory");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws IllegalArgumentException            dacă nu există generator pentru format
     * @throws IllegalStateException               dacă baza nu are o zi curentă
     * @throws ro.rail.server.db.DatabaseException la eroare de citire din baza de date
     * @throws ReportException                     dacă fișierul nu se poate scrie
     */
    public synchronized GeneratedReport generate(ReportPeriod period, ReportFormat format) {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(format, "format");
        ReportGenerator generator = generators.get(format);
        if (generator == null) {
            throw new IllegalArgumentException("Formatul " + format + " nu este disponibil");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        ReportData report = data.build(period);
        byte[] content = generator.generate(report, now);
        Path file = write(content, baseName(report, now), format);
        return new GeneratedReport(file, format, period, report.from(), report.to(), content.length);
    }

    /** Directorul în care se scriu rapoartele. */
    public Path directory() {
        return directory;
    }

    private static String baseName(ReportData report, LocalDateTime now) {
        String period = report.period() == ReportPeriod.DAY ? "zi" : "saptamana";
        return "raport-" + period + "-" + report.to() + "-" + now.format(TIME);
    }

    private Path write(byte[] content, String baseName, ReportFormat format) {
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, ".raport-", ".tmp");
            Files.write(temp, content);
            for (int attempt = 1; ; attempt++) {
                String name = baseName + (attempt == 1 ? "" : "-" + attempt) + "." + format.extension();
                Path target = directory.resolve(name);
                try {
                    Files.move(temp, target); // fără REPLACE_EXISTING: un raport existent nu se pierde
                    temp = null;
                    return target;
                } catch (FileAlreadyExistsException taken) {
                    // numele e luat, se încearcă următorul sufix
                }
            }
        } catch (IOException e) {
            throw new ReportException("Nu s-a putut scrie raportul în " + directory + ": " + e.getMessage(), e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // fișierul temporar rămas nu strică nimic
                }
            }
        }
    }
}