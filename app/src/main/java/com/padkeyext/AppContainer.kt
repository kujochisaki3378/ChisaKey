package com.padkeyext

import android.content.Context
import com.padkeyext.core.AndroidEngineLogger
import com.padkeyext.core.Clock
import com.padkeyext.core.EngineLog
import com.padkeyext.core.EngineLogger
import com.padkeyext.core.NoOpEngineLogger
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.english.EnglishBigramIndex
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.japanese.JapaneseEngine
import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import com.padkeyext.data.net.OkHttpTransport
import com.padkeyext.data.pinyin.AppLatticeLexiconBackend
import com.padkeyext.data.pinyin.AppPinyinDisplayHooks
import com.padkeyext.data.pinyin.AppVModeDataProvider
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.ClipboardTransientLexicon
import com.padkeyext.data.pinyin.CloudPinyinClient
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.ExternalGramManager
import com.padkeyext.data.pinyin.LatticeLexiconBackend
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinDisplayFormatter
import com.padkeyext.data.pinyin.PinyinDisplayHooks
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinLatticeDecoder
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.VModeDataProvider
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.GithubMirrorRouter
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolPackManager
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.data.sync.CloudSyncManager
import com.padkeyext.ime.SoftTouchSpatialGuard

/**
 * Lightweight zero-reflection manual constructor-DI container for ChisaKey.
 *
 * Production creates a single instance in [PadKeyExtApp.onCreate] via [createProduction] and
 * registers it via [install], ensuring every runtime path (IME service, Settings UI, overlay
 * panels, `:core-engine` SPI adapters, and `NetworkClient.defaultTransport`) shares one cohesive
 * dependency graph with zero dual state and zero cold-start reflection overhead.
 *
 * Unit tests can either instantiate any component directly with fake dependencies (`Clock`,
 * `HttpTransport`, `BinaryBufferSource`, `SharedPreferences`, temp `File` dirs) or construct a
 * fully isolated [AppContainer] without mutating global state.
 */
class AppContainer(
    val clock: Clock = Clock.SYSTEM,
    val httpTransport: HttpTransport = OkHttpTransport(
        baseClient = NetworkClient.sharedClient,
        defaultUserAgent = NetworkClient.DEFAULT_USER_AGENT
    ),
    val engineLogger: EngineLogger = NoOpEngineLogger,
    val mirrorRouter: GithubMirrorRouter = GithubMirrorRouter(),
    val customLexiconStore: CustomLexiconStore = CustomLexiconStore(),
    val pinyinDictIndex: PinyinDictIndex = PinyinDictIndex(),
    val pinyinBigramIndex: PinyinBigramIndex = PinyinBigramIndex(clock = clock),
    val pinyinCollocationLm: PinyinCollocationLm = PinyinCollocationLm(),
    val chineseScriptConverter: ChineseScriptConverter = ChineseScriptConverter(),
    val englishDictIndex: EnglishDictIndex = EnglishDictIndex(),
    val englishBigramIndex: EnglishBigramIndex = EnglishBigramIndex(),
    val japaneseDictIndex: JapaneseDictIndex = JapaneseDictIndex(),
    initialAppPrefs: AppPrefs? = null
) {
    val collocationLm: PinyinCollocationLm get() = pinyinCollocationLm

    val t9PinyinEngine: T9PinyinEngine get() = T9PinyinEngine

    val clipboardTransientLexicon: ClipboardTransientLexicon = ClipboardTransientLexicon(
        defaultPinyinLookup = { ch -> pinyinDictIndex.lookupPinyinsForChar(ch) },
        scriptConverterProvider = { chineseScriptConverter },
        clock = clock
    )

    val appPrefs: AppPrefs = initialAppPrefs ?: AppPrefs(
        onTransientLexiconDisabled = { clipboardTransientLexicon.clear() }
    )

    val radicalDictIndex: RadicalDictIndex = RadicalDictIndex(
        settingsProvider = { appPrefs.settings.value }
    )

    val symbolAssetsIndex: SymbolAssetsIndex = SymbolAssetsIndex(
        customLexiconStoreProvider = { customLexiconStore }
    )

    val symbolPackManager: SymbolPackManager = SymbolPackManager(
        httpTransport = httpTransport,
        mirrorRouter = mirrorRouter,
        symbolAssetsIndexProvider = { symbolAssetsIndex }
    )

    val symbolRepository: SymbolRepository = SymbolRepository(
        customLexiconStore = customLexiconStore,
        symbolAssetsIndex = symbolAssetsIndex,
        symbolPackManager = symbolPackManager,
        radicalDictIndex = radicalDictIndex,
        settingsProvider = { appPrefs.settings.value }
    )

    val clipboardRepository: ClipboardRepository = ClipboardRepository(
        transientLexicon = clipboardTransientLexicon,
        settingsProvider = { appPrefs.settings.value },
        clock = clock
    )

    val extensionDictManager: ExtensionDictManager = ExtensionDictManager(
        httpTransport = httpTransport,
        mirrorRouter = mirrorRouter,
        pinyinDictIndex = pinyinDictIndex,
        appPrefs = appPrefs
    )

    val englishEngine: EnglishEngine = EnglishEngine(
        dictIndex = englishDictIndex,
        bigramIndex = englishBigramIndex,
        pinyinBigramIndex = pinyinBigramIndex,
        symbolRepositoryProvider = { symbolRepository },
        clock = clock
    )

    val japaneseEngine: JapaneseEngine = JapaneseEngine(
        dictIndex = japaneseDictIndex
    )

    val externalGramManager: ExternalGramManager = ExternalGramManager(
        httpTransport = httpTransport,
        mirrorRouter = mirrorRouter,
        collocationLm = pinyinCollocationLm,
        clock = clock
    )

    val cloudPinyinClient: CloudPinyinClient = CloudPinyinClient(
        httpTransport = httpTransport,
        clock = clock,
        providerSupplier = { appPrefs.settings.value.cloudPinyinProvider }
    )

    val appUpdateChecker: AppUpdateChecker = AppUpdateChecker(
        httpTransport = httpTransport,
        mirrorRouter = mirrorRouter
    )

    val softTouchSpatialGuard: SoftTouchSpatialGuard = SoftTouchSpatialGuard(
        settingsProvider = { appPrefs.settings.value }
    )

    val latticeLexiconBackend: LatticeLexiconBackend = AppLatticeLexiconBackend(
        dictIndex = pinyinDictIndex,
        bigramIndex = pinyinBigramIndex,
        extensionDictManager = extensionDictManager,
        pinyinEngineProvider = { pinyinEngine }
    )

    val pinyinLatticeDecoder: PinyinLatticeDecoder = PinyinLatticeDecoder(
        defaultBackend = latticeLexiconBackend,
        collocationLm = pinyinCollocationLm
    )

    val pinyinEngine: PinyinEngine = PinyinEngine(
        dictIndex = pinyinDictIndex,
        bigramIndex = pinyinBigramIndex,
        collocationLm = pinyinCollocationLm,
        extensionDictManager = extensionDictManager,
        scriptConverter = chineseScriptConverter,
        transientLexicon = clipboardTransientLexicon,
        appPrefs = appPrefs,
        symbolRepository = symbolRepository,
        symbolAssetsIndex = symbolAssetsIndex,
        symbolPackManager = symbolPackManager,
        radicalDictIndex = radicalDictIndex,
        englishDictIndex = englishDictIndex,
        englishEngine = englishEngine,
        latticeDecoderProvider = { pinyinLatticeDecoder },
        clock = clock
    )

    val pinyinDisplayHooks: PinyinDisplayHooks = AppPinyinDisplayHooks(
        dictIndex = pinyinDictIndex,
        appPrefs = appPrefs,
        radicalDictIndex = radicalDictIndex
    )

    val vModeDataProvider: VModeDataProvider = AppVModeDataProvider(
        customLexiconStore = customLexiconStore,
        symbolAssetsIndex = symbolAssetsIndex,
        symbolRepository = symbolRepository
    )

    val cloudSyncManager: CloudSyncManager = CloudSyncManager(
        appPrefs = appPrefs,
        customLexiconStore = customLexiconStore,
        pinyinEngineProvider = { pinyinEngine },
        pinyinBigramIndex = pinyinBigramIndex,
        englishEngine = englishEngine,
        clock = clock
    )

    /**
     * Centralizes binding of `NetworkClient.defaultTransport` and all `:core-engine` runtime
     * adapters so `PadKeyExtApp.onCreate()` never scatters global wiring across unrelated modules.
     */
    fun bindRuntimeAdapters() {
        NetworkClient.defaultTransport = httpTransport
        EngineLog.logger = engineLogger
        PinyinCollocationLm.defaultInstance = pinyinCollocationLm
        PinyinLatticeDecoder.defaultInstance = pinyinLatticeDecoder
        PinyinLatticeDecoder.defaultBackend = latticeLexiconBackend
        PinyinDisplayFormatter.hooks = pinyinDisplayHooks
        VModeEngine.dataProvider = vModeDataProvider
    }

    companion object {
        @Volatile
        private var _current: AppContainer? = null

        val current: AppContainer
            get() = _current ?: synchronized(this) {
                _current ?: AppContainer().also {
                    _current = it
                    it.bindRuntimeAdapters()
                }
            }

        fun install(container: AppContainer) {
            synchronized(this) {
                _current = container
                container.bindRuntimeAdapters()
            }
        }

        fun createIsolated(
            httpTransport: HttpTransport = OkHttpTransport(
                baseClient = NetworkClient.sharedClient,
                defaultUserAgent = NetworkClient.DEFAULT_USER_AGENT
            ),
            clock: Clock = Clock.SYSTEM,
            initialAppPrefs: AppPrefs? = null
        ): AppContainer = AppContainer(
            clock = clock,
            httpTransport = httpTransport,
            initialAppPrefs = initialAppPrefs
        )

        fun createProduction(context: Context): AppContainer {
            val appCtx = context.applicationContext
            val container = AppContainer(engineLogger = AndroidEngineLogger)
            install(container)
            runCatching { container.appPrefs.init(appCtx) }
            runCatching { container.mirrorRouter.init(appCtx) }
            return container
        }
    }
}
