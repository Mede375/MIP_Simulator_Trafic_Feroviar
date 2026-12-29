package ro.rail.server.report;

import java.time.LocalDateTime;

/** Transformă un {@link ReportData} într-un document gata de scris în fișier. */
public interface ReportGenerator {

    /** Formatul pe care îl produce acest generator. */
    ReportFormat format();

    /**
     * @param data        datele raportului
     * @param generatedAt momentul generării, afișat în raport
     * @return conținutul documentului (pentru Markdown, text UTF-8)
     */
    byte[] generate(ReportData data, LocalDateTime generatedAt);
}