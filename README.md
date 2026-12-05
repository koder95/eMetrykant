# eMetrykant ![churchoval32](https://user-images.githubusercontent.com/9617256/29318380-09eff3be-81d0-11e7-91df-2b651c8eba94.png) ![eme32](https://user-images.githubusercontent.com/9617256/29318628-3f54a94a-81d1-11e7-9fdb-92d5d1631a10.png)

Program do odczytywania i przeszukiwania bazy danych dot. metryk parafialnych.

eMetrykant to aplikacja okienkowa (JavaFX) dla kancelarii parafialnych. Pozwala szybko odnaleźć
numer aktu w księgach metrykalnych po nazwisku i imieniu oraz prowadzić indeksy tych ksiąg.
Obsługuje cztery księgi:

| Księga                 | Akt         |
|------------------------|-------------|
| Księga ochrzczonych    | chrzest     |
| Księga bierzmowanych   | bierzmowanie|
| Księga zaślubionych    | ślub        |
| Księga zmarłych        | pogrzeb     |

## Funkcje

- **Wyszukiwanie osoby** — po wpisaniu nazwiska i imienia (z podpowiedziami) program pokazuje numery
  aktów chrztu, bierzmowania, ślubu i pogrzebu tej osoby.
- **Zarządzanie danymi** (*Dane → Zarządzaj...*) — dodawanie, modyfikowanie, usuwanie i filtrowanie
  rekordów każdej księgi oraz zapis zmian.
- **Ponowne wczytanie danych** (*Plik → Ponownie wczytaj dane*) — odświeża indeksy z dysku bez
  zamykania programu.
- **Rejestr osób** (`people.xml`) — program łączy akty dotyczące tej samej osoby (np. chrzest i zgon)
  z zachowaniem reguł integralności: chrzest jest pierwszy i jedyny, zgon ostatni, bierzmowanie nie
  później niż ślub, uwzględniana jest zmiana nazwiska po ślubie, porównywane są daty, miejsca i rodzice.
  Rejestr jest pochodną indeksów i jest przebudowywany przy starcie oraz po każdym zapisie lub ponownym
  wczytaniu danych. *Na razie nie ma widoku do przeglądania rejestru.*
- **Automatyczna aktualizacja** — przy starcie program sprawdza, czy na GitHubie jest nowsze wydanie,
  i proponuje jego instalację.

## Wymagania

- Java 21 (JDK do budowania, JRE do uruchamiania). JavaFX i pozostałe biblioteki są dołączane przez Maven.
- Maven 3 — tylko do budowania ze źródeł.

## Instalacja

Wydania są publikowane w zakładce [Releases](https://github.com/koder95/eMetrykant/releases).
Program (`eMetrykant-<wersja>.jar` razem z katalogiem `lib/`) umieść w katalogu, w którym mają
leżeć dane parafii, albo zbuduj go ze źródeł.

## Budowanie ze źródeł

```bash
mvn -B package
```

W katalogu `target/` powstaje `eMetrykant-<wersja>.jar`, a zależności trafiają do `target/lib/`.

- Testy (JUnit 5) uruchamiają się podczas `package`. Wymagają środowiska z kodowaniem UTF-8
  (np. `LANG=C.UTF-8`), bo tworzą pliki o polskich nazwach.
- Budowanie bez testów: `mvn -B -DskipTests package`.
- `maven-javadoc-plugin` wymaga ustawionej zmiennej `JAVA_HOME`.

## Uruchamianie

```bash
java -jar target/eMetrykant-<wersja>.jar
```

Program szuka danych w **bieżącym katalogu roboczym**, więc uruchamiaj go z katalogu z danymi.

Opcje wiersza poleceń:

| Opcja | Działanie                          |
|-------|------------------------------------|
| `-v`  | wypisuje wersję programu i kończy  |
| `-u`  | uruchamia aktualizację programu    |

## Dane

Pliki w katalogu roboczym:

| Plik             | Rola                                                                       |
|------------------|----------------------------------------------------------------------------|
| `indices.xml`    | indeksy wszystkich ksiąg — **źródło prawdy**                               |
| `<księga>.csv`   | alternatywne źródło: używane, gdy nie ma `indices.xml` (np. `Księga ochrzczonych.csv`) |
| `templates.xml`  | opis pól każdej księgi (etykiety i kolejność w oknie zarządzania danymi)  |
| `people.xml`     | rejestr osób wyliczany z indeksów oraz ręczne decyzje; tworzony automatycznie |

Gdy nie ma ani `indices.xml`, ani plików CSV, program tworzy pusty `indices.xml`.

### `indices.xml`

```xml
<indices>
    <book name="Księga ochrzczonych">
        <index an="1000/1998" surname="Kowalski" name="Jan"/>
    </book>
    <book name="Księga zaślubionych">
        <index an="12/2020"
               husband-surname="Nowak" husband-name="Adam"
               wife-surname="Kowalska" wife-name="Maria"/>
    </book>
</indices>
```

- `an` to numer aktu w postaci `numer/rok`.
- Chrzest, bierzmowanie i zgon używają atrybutów `surname` i `name`; ślub — `husband-*` i `wife-*`.
- Pozostałe atrybuty (daty, miejsca, rodzice itd.) są opisane w `templates.xml`.

### Przykładowe dane

Archiwum `data - przykładowe dane.zip` zawiera przykładowe księgi w CSV (bez nagłówka, separator `;`):

- chrzest, bierzmowanie, zgon: `nazwisko;imię;numer;rok`;
- ślub: `nazwisko męża;imię męża;nazwisko żony;imię żony;numer;rok`.

Aby ich użyć, rozpakuj pliki CSV z katalogu `data/` do katalogu roboczego (bez `indices.xml`).

## Struktura projektu

Kod jest w `src/main/java/pl/koder95/eme/`:

| Pakiet          | Zawartość                                                          |
|-----------------|--------------------------------------------------------------------|
| `bootstrap`     | składanie zależności aplikacji (`ApplicationContext`)              |
| `application`   | serwisy aplikacyjne: zarządzanie indeksami, tożsamość osób        |
| `domain`        | model domeny: księgi, indeksy, numery aktów, osoby i reguły       |
| `core`          | wyszukiwanie, podpowiedzi, konwersja danych osobowych             |
| `io`, `xml`     | odczyt i zapis `indices.xml`, CSV, `templates.xml`, `people.xml`  |
| `fx`            | interfejs JavaFX (widoki FXML są w `src/main/resources`)          |
| `git`, `au`     | sprawdzanie wydań na GitHubie i samoaktualizacja                  |

Szczegóły architektury, reguł łączenia osób i listę nieużywanego kodu opisuje [AGENTS.md](AGENTS.md).

## CI/CD

- `ci.yml` — budowanie i testy (`mvn -B package`) przy każdym pushu i pull requeście.
- `cd.yml` — po wypchnięciu tagu `v*` buduje program i publikuje wydanie na GitHubie.

## Licencja

Projekt jest udostępniany na licencji [GNU GPL 3.0](LICENSE).
Autor: Kamil Mularski. Zasady współpracy: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

Projekt można wesprzeć przez [GitHub Sponsors](https://github.com/sponsors/koder95).
