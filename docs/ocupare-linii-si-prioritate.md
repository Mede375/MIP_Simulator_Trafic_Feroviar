# Modelul de ocupare a liniilor și regula de prioritate

Document de proiectare pentru conflictele din gări (KAN-39). Servește ca specificație pentru
`StationOccupancy` (KAN-40) și `ConflictResolver` (KAN-41); exemplele de la final devin teste.

## 1. Termeni

| Termen | Sens |
|---|---|
| Linie | Un loc de garare într-o gară, numerotat de la 1 la `capacitate` (câmpul `lines` al gării). |
| Capacitate | Numărul de linii al gării = numărul maxim de trenuri prezente simultan. |
| Minut | Unitatea de timp (0–1439, ca `DayTime`). Toate calculele sunt pe numere întregi de minute. |
| Oră efectivă | Ora planificată + întârzierea acumulată (manuală și din conflicte). |
| Ocupare | Intervalul în care un tren ține o linie într-o gară. |

## 2. Când este ocupată o linie

Un tren ocupă o linie în gară de la **sosirea efectivă** până la **plecarea efectivă**, ca interval
**închis la început și deschis la sfârșit**: `[sosire, plecare)`.

- La minutul `sosire` linia este deja ocupată; la minutul `plecare` linia este deja liberă.
  Deci un tren poate sosi chiar în minutul în care alt tren pleacă de pe aceeași linie.
- Prima oprire nu are sosire, iar ultima nu are plecare. Pentru ele ocuparea este `[t, t + 1)`,
  unde `t` este plecarea (prima oprire) sau sosirea (ultima oprire).
- Orice ocupare durează cel puțin un minut: dacă `plecare <= sosire`, ocuparea este `[sosire, sosire + 1)`.
- Simplificare asumată: un tren care își termină traseul nu rămâne pe linie după sosire.
- Două ocupări ale **aceleiași linii** nu se pot suprapune niciodată. Ocupări pe linii diferite
  nu se influențează.
- Ocuparea se păstrează pe toată durata opririi: o întârziere deplasează sosirea **și** plecarea
  cu același număr de minute (`DelayPropagator`), deci durata staționării nu se schimbă.

Un conflict apare când un tren ar sosi la un moment în care **toate** cele `capacitate` linii
sunt ocupate pe o parte din intervalul lui de ocupare.

## 3. Modelul `StationOccupancy`

Un obiect pe gară și pe durata unei recalculări (nu se persistă; baza de date reține doar rezultatul).
Linia alocată se salvează în `run_stop.line_no`.

| Operație | Semnificație |
|---|---|
| `StationOccupancy(int lines)` | `lines >= 1`, altfel `IllegalArgumentException`. |
| `OptionalInt firstFreeLine(int from, int to)` | Cea mai mică linie fără nicio ocupare care se suprapune cu `[from, to)`; gol dacă nu există. Cere `from < to`. |
| `void occupy(int line, int from, int to)` | Înregistrează `[from, to)` pe `line`. `IllegalArgumentException` dacă linia nu există, `from >= to` sau intervalul se suprapune cu o ocupare existentă. |
| `int earliestRelease(int from)` | Cel mai mic minut `t >= from` în care măcar o linie este liberă (adică `firstFreeLine(t, t + 1)` nu e gol). Dacă la `from` e o linie liberă, întoarce `from`. Poate depăși 1439; apelantul tratează depășirea. |

Notă față de documentul de proiectare: acolo `firstFreeLine` apare cu un singur parametru. Aici are
`(from, to)`, fiindcă verificarea corectă cere tot intervalul de ocupare, nu doar momentul sosirii.

Alegerea liniei este deterministă: întotdeauna **cea mai mică linie liberă**.

## 4. Regula de prioritate

Trenul care **a ajuns primul și ține linia câștigă**: o ocupare deja înregistrată nu este
întreruptă niciodată (fără preempțiune). Evenimentele de sosire se procesează în ordine, după cheia:

1. **ora efectivă a evenimentului**, crescător (evenimentul = sosirea; la prima oprire, plecarea);
2. la același minut: **întârzierea mai mare** are prioritate (un tren deja întârziat nu este
   penalizat din nou înaintea unuia punctual);
3. la aceeași întârziere: **id-ul trenului**, în ordine alfabetică crescătoare
   (comparare `String.compareTo`);
4. la același tren: **`seq`** crescător (dacă o gară apare de două ori pe traseu).

Cheia este o ordine totală, deoarece id-urile trenurilor sunt unice într-o zi. Din același set de
circulații rezultă deci întotdeauna aceeași soluție, indiferent de ordinea în care au fost citite
din baza de date sau de firul care rulează calculul. Regula 2 se poate schimba într-un singur
comparator, fără să se modifice restul algoritmului.

## 5. Rezolvarea unui conflict

La procesarea unui eveniment (tren `T`, gara `S`, oprirea `seq`, ora dorită `w`, durata ocupării `d`):

1. Dacă `firstFreeLine(w, w + d)` există → `T` primește acea linie, `occupy(linie, w, w + d)`,
   fără conflict.
2. Altfel: `t = earliestRelease(w)`; cât timp `firstFreeLine(t, t + d)` este gol,
   `t = earliestRelease(t + 1)`. Rezultă `t` = cel mai mic minut la care intervalul încape.
3. Se înregistrează un **Conflict** cu `capacity`, `wantedArrival = w`, `grantedArrival = t`,
   `extraDelay = t - w` (mereu `> 0`).
4. Trenul primește `extraDelay` minute prin `DelayPropagator.propagate(run, seq, extraDelay)`:
   sosirea și plecarea de la `seq`, plus toate opririle următoare, se deplasează cu `extraDelay`.
   Se scrie și un `DelayEvent` de tip `CONFLICT`, legat de conflict.
5. Opririle următoare ale trenului se reintroduc în coada de evenimente cu orele noi.
   Se ocupă linia aleasă pe `[t, t + d)`.

Procesarea merge global, în ordinea cheii de la secțiunea 4, pentru toate gările și trenurile zilei
deodată. Deoarece o întârziere mută doar evenimente **viitoare**, un eveniment deja procesat nu mai
este afectat.

### Terminarea

- Un tren este deplasat doar **înainte** în timp, iar timpul este mărginit de 23:59.
- Fiecare eveniment este procesat o singură dată; un conflict reintroduce doar opririle următoare
  ale aceluiași tren, cu ore strict mai mari decât cele de dinainte.
- Bucla de la pasul 2 crește `t` strict la fiecare iterație și se oprește cel târziu după
  sfârșitul ultimei ocupări din gară.
- Dacă vreo oră ar depăși 23:59, `DelayPropagator` aruncă `DayOverflowException`: întreaga comandă
  (inclusiv întârzierea introdusă manual) se respinge cu `DAY_OVERFLOW`, fără nicio modificare.

Prin urmare nu pot apărea bucle infinite, iar capacitatea unei gări nu este depășită niciodată
(fiecare eveniment primește o linie liberă sau este mutat până la una).

## 6. Convenții

- Întârzierile **nu scad**: o întârziere din conflict nu este retrasă dacă motivul conflictului
  dispare ulterior (ca și `DelayPropagator`, care doar adaugă minute).
- Un conflict nu este un eșec: operația reușește, iar conflictul și efectul lui se pot consulta
  (`LIST_CONFLICTS`).
- `Conflict.capacity` este capacitatea gării la momentul detectării.
- Rularea de două ori pe aceeași stare, fără modificări între ele, nu produce conflicte noi.

## 7. Exemple (devin teste)

Gara `S` are 1 linie; toate trenurile au staționare de 5 minute.

**A. Fără conflict la limită.** `A` ocupă `[10:00, 10:05)`. `B` sosește la 10:05 → linia e liberă
(sfârșit deschis) → fără conflict, `B` pe linia 1.

**B. Conflict simplu.** `A` ocupă `[10:00, 10:05)`. `B` vrea `[10:03, 10:08)` →
`earliestRelease(10:03) = 10:05`, intervalul `[10:05, 10:10)` încape →
conflict: `wanted = 10:03`, `granted = 10:05`, `extraDelay = 2`. `B` primește +2 și la opririle următoare.

**C. Același minut, întârzieri diferite.** `A` (întârziere 0) și `B` (întârziere 12) sosesc la 10:00,
capacitate 1. Câștigă `B` (regula 2); `A` primește `extraDelay = 5` (`granted = 10:05`).

**D. Egalitate totală.** `IR1621` și `R2002` sosesc la 10:00, ambele cu întârziere 0, capacitate 1.
Câștigă `IR1621` (ordine alfabetică); `R2002` primește +5.

**E. Capacitate 2.** Trei trenuri sosesc la 10:00, staționare 5 → primele două (după cheia din
secțiunea 4) iau liniile 1 și 2, al treilea primește +5 și linia 1.

**F. Interval care nu încape în gol.** Capacitate 1, `A` ocupă `[10:00, 10:05)` și `C` ocupă
`[10:07, 10:12)`. `B` vrea `[10:03, 10:08)`: `t = 10:05` (liber ca moment), dar `[10:05, 10:10)`
se suprapune cu `C` → `t = earliestRelease(10:06) = 10:06` tot nu încape, … → `t = 10:12`.
`extraDelay = 9`.

**G. Depășirea zilei.** Un conflict ar muta o sosire dincolo de 23:59 → `DAY_OVERFLOW`, nimic
modificat.

**H. Propagare.** Un conflict la oprirea 2 a unui tren cu 4 opriri deplasează opririle 2, 3, 4 cu
`extraDelay`; oprirea 1 rămâne neschimbată.

## 8. Ce trebuie testat

`StationOccupancy`: limita sosire = plecare; ocupare de 1 minut; refuzul suprapunerilor;
`firstFreeLine` ia cea mai mică linie liberă; `earliestRelease` peste mai multe ocupări consecutive;
argumente invalide. `ConflictResolver`: exemplele A–H, ordinea independentă de ordinea listei de
circulații (se amestecă lista de mai multe ori), idempotența (a doua rulare nu produce conflicte),
capacitatea nu este depășită niciodată.