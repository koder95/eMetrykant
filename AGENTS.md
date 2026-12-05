# AGENTS.md

## Cursor Cloud specific instructions

eMetrykant is a **JavaFX 21 desktop application** (Java 21 + Maven) for browsing and
searching a Polish parish records database (baptism / confirmation / marriage / death
books). Entry point is `pl.koder95.eme.Main`; the UI is defined in FXML under
`src/main/resources/pl/koder95/eme/fx/`. There is no server/backend — it is a single
GUI app.

### Build / test / lint

- Build (also serves as the compile check): `mvn -DskipTests package`. Artifacts land in
  `target/` (`eMetrykant-<version>.jar` plus dependencies copied into `target/lib/`).
- The `maven-javadoc-plugin` runs during `package` and requires `JAVA_HOME` to be set.
  `JAVA_HOME` is exported in `~/.bashrc` (points at `/usr/lib/jvm/java-21-openjdk-amd64`);
  if you invoke Maven from a context that does not source it, prefix the command with
  `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`.
- JUnit 5 tests live in `src/test/java` and run during `package` (CI runs `mvn -B package`).
  Run them with a UTF-8 locale (`LANG=C.UTF-8`): `CsvIndexRepositoryTest` creates files with
  Polish names (`Księga ochrzczonych.csv`) and fails with `InvalidPath` under a non-UTF-8 locale.
  There is **no linter** configured.

### Running the app (GUI)

- A desktop is available on `DISPLAY=:1` (TigerVNC). Export `DISPLAY=:1` before launching.
- Run with: `java -jar target/eMetrykant-<version>.jar`. The startup warning
  `Unsupported JavaFX configuration: classes were loaded from 'unnamed module ...'` is
  harmless (the jar runs from the classpath, not the module path).
- The app reads `indices.xml` from the **current working directory** (`user.dir`). If the
  file is absent it silently creates an empty one, so the window will show 0 acts. To have
  data to browse, launch from a directory that contains a populated `indices.xml`.
- On startup the app checks GitHub for a newer release (`RepositoryInfo`); if one is found
  (or CLI args are passed) it shows a self-update window instead of the main window.

### Data model / sample data

- Sample records ship as CSV inside `data - przykładowe dane.zip` (Polish: "sample data"),
  but the app consumes **XML** (`indices.xml`), not CSV.
- `indices.xml` shape: `<indices><book name="..."><index .../></book>...</indices>`.
  Book names come from `BookType` (e.g. `Księga ochrzczonych`). Each `<index>` needs an
  `an` attribute in `sign/year` form (e.g. `1000/1998`); baptism/confirmation/death indices
  use `name`/`surname`, marriage indices use `husband-*`/`wife-*`.
- To turn the sample CSVs into a usable `indices.xml`, map columns
  `surname;name;number;year` (marriage: `husband-surname;husband-name;wife-surname;wife-name;number;year`)
  into index attributes with `an="number/year"`.

### Unused / unreachable code

Kept on purpose (not removed) — check here before assuming something is wired in, and update
this list when such code gets used or deleted. Found by searching `src/main/java` for references.

No references outside themselves:

- `factory/IndexFactory`, `factory/impl/BasicIndexFactory`, `factory/impl/StandardIndexFactory`
  (added in PR #22): alternative way of building `Index` from a field map; nothing creates them.
- `model/ElementIndex`, `model/ElementRepository`, `model/impl/HashMapElementRepository`,
  `model/impl/InMemoryElementRepository`, `model/impl/MapElementRepository` (added in PR #22):
  generic element repository; only used by each other.
- `model/PersonalData` (PR #21, extended in PR #22) and `service/DataService` (PR #21): no users.
- `UniqueActNumberRegistry.getUnknown()`: used only by tests.

Built but not reachable from the UI:

- The person identity feature (`application/PersonIdentityService`, `application/PersonMatchAnalyzer`,
  `domain/person/*`, `io/FilePersonStore`). `ApplicationContext.initialize()` calls
  `PersonIdentityService.rebuild()` on startup, which writes `people.xml` next to `indices.xml`,
  but `ApplicationContext.getPersonIdentityService()` has no callers. So `merge`, `split`,
  `getSuggestions` and `getPeople` (and `PersonMerger`, used by `merge`) are API waiting for a future
  view for reviewing merge suggestions. Merge suggestions are not persisted.

### Person identity rules

`PersonMatchAnalyzer` handles appearances in date order and only coordinates its collaborators
(all in `application/`, wired in `ApplicationContext.createPersonIdentityService`):
`LifeEventReader` reads dates, places and parents from indices, `NameCollisionDetector` finds
name collisions, `PersonKeyIndex` finds candidates (also by the spouse's surname),
`domain/person/LifeEventConsistency` evaluates each candidate, `AutoAssignmentPolicy` decides
on automatic attachment and `MatchSuggestion.of` builds suggestions. `PersonMerger` validates
manual merges with the same rules. An appearance is attached to an existing person only when there is exactly one
candidate, no contradiction or doubt, and no name collision (two acts on the same day and in the
same place for the same name). Otherwise a new person is created and merge suggestions are produced.
Rules: at most one baptism, confirmation and death per person; baptism comes first and death comes last;
confirmation comes no later than the first marriage; two acts on the same day need the same place and
different roles; known parents' names, baptism data and birth data must agree. Different residences
only block the automatic attachment. From the marriage date onward, a spouse is also matched under the
other spouse's surname. Dates come from the index fields (`baptism-date`, `date`,
`death-date-time`, …) and fall back to the act year.
