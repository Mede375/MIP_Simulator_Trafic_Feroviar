package ro.rail.server.command;

import com.google.gson.JsonObject;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.server.report.ReportException;
import ro.rail.server.report.ReportFormat;
import ro.rail.server.report.ReportPeriod;
import ro.rail.server.report.ReportService;

/**
 * Handlerul pentru {@code GENERATE_REPORT} (permisiunea {@code GENERATE_REPORTS}, verificată de dispecer).
 *
 * <p>Cerere: {@code {"period":"DAY"|"WEEK","format":"MARKDOWN"|"PDF"}}, ambele obligatorii. Răspuns:
 * {@code {"path":"/cale/completă/raport-zi-2026-12-29-130512.pdf","file":"raport-zi-2026-12-29-130512.pdf",
 * "format":"PDF","period":"DAY","from":"2026-12-29","to":"2026-12-29","bytes":18342}}. Un parametru lipsă sau
 * necunoscut dă {@code VALIDATION}; dacă fișierul nu se poate scrie, {@code INTERNAL_ERROR} cu motivul.
 */
public final class ReportHandlers {

    private ReportHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, ReportService reports) {
        dispatcher.register(Operation.GENERATE_REPORT, (request, connection) -> {
            JsonObject p = request.params();
            ReportPeriod period;
            ReportFormat format;
            try {
                period = ReportPeriod.parse(Params.optString(p, "period"));
                format = ReportFormat.parse(Params.optString(p, "format"));
            } catch (IllegalArgumentException e) {
                throw CommandException.validation(e.getMessage());
            }
            ReportService.GeneratedReport report;
            try {
                report = reports.generate(period, format);
            } catch (ReportException e) {
                throw new CommandException(ErrorCode.INTERNAL_ERROR, e.getMessage());
            }
            JsonObject data = new JsonObject();
            data.addProperty("path", report.file().toAbsolutePath().toString());
            data.addProperty("file", report.file().getFileName().toString());
            data.addProperty("format", report.format().name());
            data.addProperty("period", report.period().name());
            data.addProperty("from", report.from().toString());
            data.addProperty("to", report.to().toString());
            data.addProperty("bytes", report.bytes());
            return data;
        });
    }
}