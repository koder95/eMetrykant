package pl.koder95.eme.bootstrap;

import lombok.Getter;
import lombok.extern.java.Log;
import pl.koder95.eme.Main;
import pl.koder95.eme.application.AppCloseService;
import pl.koder95.eme.application.IndexManagementService;
import pl.koder95.eme.application.IndexReloadService;
import pl.koder95.eme.application.AutoAssignmentPolicy;
import pl.koder95.eme.application.IndexChangeNotifier;
import pl.koder95.eme.application.LifeEventReader;
import pl.koder95.eme.application.MatchSuggestionFinder;
import pl.koder95.eme.application.NameCollisionDetector;
import pl.koder95.eme.application.PersonIdentityService;
import pl.koder95.eme.application.PersonMatchAnalyzer;
import pl.koder95.eme.application.PersonMerger;
import pl.koder95.eme.application.PersonRegistrySynchronizer;
import pl.koder95.eme.application.PersonalDataQueryService;
import pl.koder95.eme.domain.person.PersonAppearanceExtractor;
import pl.koder95.eme.domain.person.PersonRegistry;
import pl.koder95.eme.io.FilePersonStore;
import pl.koder95.eme.core.IndexListDataSource;
import pl.koder95.eme.core.NoOpDataTarget;
import pl.koder95.eme.core.SimpleCabinetAnalyzer;
import pl.koder95.eme.core.SuggestionProvider;
import pl.koder95.eme.core.TreeFilingCabinet;
import pl.koder95.eme.core.spi.CabinetAnalyzer;
import pl.koder95.eme.core.spi.FilingCabinet;
import pl.koder95.eme.core.spi.MutableIndexRepository;
import pl.koder95.eme.fx.DataManagementViewFactory;
import pl.koder95.eme.fx.FxDialogs;
import pl.koder95.eme.io.IndexRepositories;

import java.util.logging.Level;

/**
 * Prosty kontener IoC aplikacji.
 *
 * <p>Skupia tworzenie i utrzymywanie zależności w jednym miejscu,
 * aby ograniczyć tworzenie obiektów w warstwie UI.</p>
 */
@Log
public class ApplicationContext {

    private static final CabinetAnalyzer DEFAULT_CABINET_ANALYZER = createCabinetAnalyzer();
    private final MutableIndexRepository indexRepository;
    private final CabinetAnalyzer cabinetAnalyzer;
    private final PersonalDataQueryService personalDataQueryService;
    private final IndexReloadService indexReloadService;
    private final IndexManagementService indexManagementService;
    private final PersonIdentityService personIdentityService;
    @Getter
    private final AppConfig appConfig;
    @Getter
    private final FxDialogs dialogs;
    @Getter
    private final AppCloseService appCloseService;
    private final DataManagementViewFactory dataManagementViewFactory;
    private volatile boolean initialized;

    public ApplicationContext(CabinetAnalyzer analyzer) {
        this.cabinetAnalyzer = analyzer;
        this.indexRepository = IndexRepositories.createDefault();
        this.personalDataQueryService = new PersonalDataQueryService(cabinetAnalyzer, indexRepository);
        IndexChangeNotifier indexChangeNotifier = new IndexChangeNotifier();
        this.indexReloadService = new IndexReloadService(indexRepository, indexChangeNotifier);
        this.indexManagementService = new IndexManagementService(indexRepository, indexChangeNotifier);
        this.personIdentityService = createPersonIdentityService(indexRepository);
        // indeksy są źródłem prawdy: każda ich zapisana zmiana przebudowuje rejestr osób (people.xml)
        indexChangeNotifier.addListener(() -> {
            if (initialized) {
                personIdentityService.rebuild();
            }
        });
        this.appConfig = new AppConfig(Main.BUNDLE, Main.POLISH, Main.DEFAULT_COLLATOR);
        this.dialogs = new FxDialogs();
        this.appCloseService = new AppCloseService(appConfig, dialogs);
        this.dataManagementViewFactory = new DataManagementViewFactory(indexManagementService, dialogs, appConfig.bundle());
        this.initialized = false;
    }

    private static PersonIdentityService createPersonIdentityService(MutableIndexRepository indexRepository) {
        LifeEventReader lifeEventReader = new LifeEventReader(indexRepository);
        NameCollisionDetector collisionDetector = new NameCollisionDetector(lifeEventReader);
        return new PersonIdentityService(indexRepository, new PersonRegistry(), new FilePersonStore(),
                new PersonAppearanceExtractor(),
                new PersonRegistrySynchronizer(lifeEventReader),
                new PersonMatchAnalyzer(lifeEventReader, collisionDetector, new AutoAssignmentPolicy()),
                new MatchSuggestionFinder(lifeEventReader, collisionDetector),
                new PersonMerger(lifeEventReader));
    }

    public ApplicationContext() {
        this(DEFAULT_CABINET_ANALYZER);
    }

    private static CabinetAnalyzer createCabinetAnalyzer() {
        FilingCabinet cabinet = new TreeFilingCabinet();
        SuggestionProvider suggestionProvider = new SuggestionProvider(cabinet);
        SimpleCabinetAnalyzer analyzer = new SimpleCabinetAnalyzer(cabinet, suggestionProvider);
        analyzer.setDataTarget(new NoOpDataTarget());
        return analyzer;
    }

    public PersonalDataQueryService getPersonalDataQueryService() {
        ensureInitialized();
        return personalDataQueryService;
    }

    public IndexReloadService getIndexReloadService() {
        ensureInitialized();
        return indexReloadService;
    }

    public IndexManagementService getIndexManagementService() {
        ensureInitialized();
        return indexManagementService;
    }

    public DataManagementViewFactory getDataManagementViewFactory() {
        ensureInitialized();
        return dataManagementViewFactory;
    }

    public PersonIdentityService getPersonIdentityService() {
        ensureInitialized();
        return personIdentityService;
    }

    /**
     * Inicjalizuje kontekst po konstrukcji (wywoływane np. z {@code App.init()}).
     * Metoda musi zostać wywołana po utworzeniu kontekstu i przed użyciem beanów zależnych od danych.
     *
     * @throws IllegalStateException gdy kontekst został już zainicjalizowany
     */
    public synchronized void initialize() {
        if (initialized) {
            throw new IllegalStateException("ApplicationContext został już zainicjalizowany.");
        }
        indexRepository.reloadAll();
        cabinetAnalyzer.setDataSource(new IndexListDataSource(indexRepository));
        cabinetAnalyzer.load();
        try {
            personIdentityService.rebuild();
        } catch (RuntimeException ex) {
            log.log(Level.WARNING, "Nie udało się przebudować rejestru osób", ex);
        }
        initialized = true;
    }

    private void ensureInitialized() {
        if (!initialized) {
            throw new IllegalStateException("ApplicationContext musi zostać zainicjalizowany przez initialize().");
        }
    }
}
