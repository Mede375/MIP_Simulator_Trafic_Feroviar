package ro.rail.server.service;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Modelul temporal al liniilor unei gări, conform {@code docs/ocupare-linii-si-prioritate.md}.
 *
 * <p>Fiecare linie (numerotată de la 1) ține o listă de ocupări {@code [from, to)} (început închis,
 * sfârșit deschis), în minute, care nu se suprapun niciodată. Un tren poate deci intra pe linie chiar
 * în minutul în care alt tren o părăsește.
 *
 * <p>Obiectul trăiește doar pe durata unei recalculări și nu este sincronizat: îl folosește un singur fir.
 */
public final class StationOccupancy {

    /** O ocupare {@code [from, to)} a unei linii. */
    public record Occupation(int from, int to) {
    }

    private final List<List<Occupation>> lines; // lines.get(0) = linia 1; fiecare listă e sortată după from

    public StationOccupancy(int lines) {
        if (lines < 1) {
            throw new IllegalArgumentException("O gară are cel puțin o linie, primit: " + lines);
        }
        this.lines = new ArrayList<>(lines);
        for (int i = 0; i < lines; i++) {
            this.lines.add(new ArrayList<>());
        }
    }

    public int lines() {
        return lines.size();
    }

    /**
     * Cea mai mică linie fără nicio ocupare care se suprapune cu {@code [from, to)}.
     *
     * @return numărul liniei (de la 1) sau gol dacă toate liniile sunt ocupate pe o parte din interval
     * @throws IllegalArgumentException dacă {@code from >= to}
     */
    public OptionalInt firstFreeLine(int from, int to) {
        requireInterval(from, to);
        for (int line = 1; line <= lines.size(); line++) {
            if (isFree(lines.get(line - 1), from, to)) {
                return OptionalInt.of(line);
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Înregistrează ocuparea {@code [from, to)} pe linia dată.
     *
     * @throws IllegalArgumentException dacă linia nu există, {@code from >= to} sau intervalul se
     *                                  suprapune cu o ocupare existentă a liniei (starea rămâne neschimbată)
     */
    public void occupy(int line, int from, int to) {
        if (line < 1 || line > lines.size()) {
            throw new IllegalArgumentException("Linia " + line + " nu există (gara are " + lines.size() + " linii)");
        }
        requireInterval(from, to);
        List<Occupation> occupations = lines.get(line - 1);
        if (!isFree(occupations, from, to)) {
            throw new IllegalArgumentException(
                    "Linia " + line + " este deja ocupată în intervalul [" + from + ", " + to + ")");
        }
        int index = 0;
        while (index < occupations.size() && occupations.get(index).from() < from) {
            index++;
        }
        occupations.add(index, new Occupation(from, to));
    }

    /**
     * Cel mai mic minut {@code t >= from} în care măcar o linie este liberă, adică pentru care
     * {@code firstFreeLine(t, t + 1)} nu e gol. Dacă la {@code from} e o linie liberă, întoarce {@code from}.
     * Poate depăși 1439 (după ultima ocupare); apelantul tratează depășirea zilei.
     */
    public int earliestRelease(int from) {
        int t = from;
        while (true) {
            int nextCandidate = Integer.MAX_VALUE;
            for (List<Occupation> occupations : lines) {
                Occupation covering = covering(occupations, t);
                if (covering == null) {
                    return t; // linia aceasta e liberă la minutul t
                }
                nextCandidate = Math.min(nextCandidate, covering.to());
            }
            t = nextCandidate; // toate liniile sunt ocupate; cea mai devreme eliberare
        }
    }

    /** Ocupările unei linii, în ordine cronologică (copie nemodificabilă). */
    public List<Occupation> occupations(int line) {
        if (line < 1 || line > lines.size()) {
            throw new IllegalArgumentException("Linia " + line + " nu există (gara are " + lines.size() + " linii)");
        }
        return List.copyOf(lines.get(line - 1));
    }

    private static Occupation covering(List<Occupation> occupations, int minute) {
        for (Occupation o : occupations) {
            if (o.from() <= minute && minute < o.to()) {
                return o;
            }
        }
        return null;
    }

    private static boolean isFree(List<Occupation> occupations, int from, int to) {
        for (Occupation o : occupations) {
            if (o.from() < to && from < o.to()) {
                return false;
            }
        }
        return true;
    }

    private static void requireInterval(int from, int to) {
        if (from >= to) {
            throw new IllegalArgumentException("Interval invalid [" + from + ", " + to + "): from trebuie să fie < to");
        }
    }
}