# Simulator de trafic feroviar

Aplicație client–server în Java pentru simularea circulației trenurilor într-o rețea feroviară: gestionarea întârzierilor, propagarea lor pe opririle următoare, detectarea conflictelor în gări și generarea de rapoarte de punctualitate.

## Funcționalități

- **Model de domeniu**: gări, trenuri, trasee cu opriri, circulații zilnice (`TrainRun`) și evenimente de întârziere.
- **Persistență**: bază de date SQL cu acces prin JDBC (DAO-uri, `PreparedStatement`, tranzacții cu rollback).
- **Import JSON**: datele inițiale se încarcă dintr-un fișier JSON, cu validare completă înainte de prima scriere.
- **Protocol client–server**: mesaje JSON pe linie (UTF-8, max. 64 KB) peste socket-uri; server multi-client cu pool de fire.
- **Autentificare și permisiuni**: utilizatori cu roluri, parole stocate ca hash PBKDF2 cu salt, sesiuni cu token, permisiuni verificate pe server.
- **Propagarea întârzierilor**: o întârziere introdusă la o oprire se aplică opririlor următoare; orar planificat vs. efectiv.
- **Conflicte în gări**: model de ocupare a liniilor și regulă deterministă de prioritate; conflictele produc întârzieri suplimentare.
- **Administrare date (CRUD)**: gări, trenuri, trasee și utilizatori, cu protejarea simulării active.
- **Client textual**: meniu în consolă pentru autentificare, consultare, introducerea întârzierilor, conflicte și rapoarte.
- **Rapoarte**: Markdown și PDF, pentru ziua curentă și ultima săptămână.

## Arhitectură

Proiect Maven multi-modul:

```
rail-simulator/
├── common/   # model de domeniu, protocol (Request, Response, Operation, ErrorCode)
├── server/   # RailServer, servicii, DAO-uri, simulare, rapoarte
├── client/   # client textual (meniu în consolă)
└── pom.xml
```

Clientul nu conține reguli de simulare: toate validările și regulile rulează pe server.

## Cerințe

- JDK `<versiunea folosită>` sau mai nou
- Maven 3.9+
- Baza de date: `<tipul bazei de date folosite>`

## Compilare

```bash
mvn clean install
```

Comanda compilează toate cele 3 module și rulează testele.

## Rulare

### Server

```bash
# prima pornire: creează schema și importă datele din JSON
java -jar server/target/<nume-jar-server>.jar --init <cale/către/date.json>

# porniri ulterioare
java -jar server/target/<nume-jar-server>.jar
```

Opțiuni de inițializare:

| Opțiune | Comportament |
|---|---|
| `--init` | Creează schema și importă datele. Este refuzată, fără modificări, dacă baza de date conține deja date. |
| `--reset` | Șterge datele existente și le reimportă, doar la cerere explicită. Dacă importul eșuează, datele vechi rămân intacte. |

### Client

```bash
java -jar client/target/<nume-jar-client>.jar [host] [port]
```

## Regula de prioritate în conflicte

`<De completat după task-ul T20: când o linie este ocupată (sosire → plecare), cine are prioritate la conflict și cum se rezolvă egalitatea.>`

## Rapoarte

Rapoartele se generează la cerere în directorul `reports/`, doar pentru utilizatorii cu permisiunea `GENERATE_REPORTS`.

## Testare

```bash
mvn test
```

Testele acoperă importul JSON și CRUD, propagarea întârzierilor, conflictele, orarul efectiv și limita zilei, autentificarea și autorizarea, protocolul, accesul concurent al mai multor clienți și generarea rapoartelor.

## Proces de lucru

Backlog-ul este gestionat în Jira (10 epice, 40 de task-uri). Fiecare task are criterii de acceptare și Definition of Done (implementat, validat pe server, persistat corect, testat, revizuit). Fiecare task se lucrează pe o ramură separată, `KAN-<număr>-<descriere>`, și se integrează în `main` printr-un Pull Request.

## Autor

`<Numele dvs.>`

## Circulația zilnică

Orarul unui tren este același în fiecare zi. Pentru fiecare zi există câte o circulație (TrainRun) per tren,
cu orele efective egale cu cele planificate (întârzieri zero).

- La import (`--init` / `--reset`) se generează circulațiile zilei curente și se salvează
  `current_service_date` în tabela `app_meta`.
- Trecerea la ziua următoare generează circulațiile zilei `curentă + 1` doar pentru trenurile care nu au încă
  una, apoi mută data curentă. Operația e atomică (tranzacție): la eroare data rămâne neschimbată.
- Circulațiile și întârzierile zilelor trecute se păstrează pentru rapoarte; repetarea operației nu duplică nimic.
