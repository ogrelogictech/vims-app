package com.vims.app

import android.app.Application
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import com.vims.app.data.ChecklistConfig
import com.vims.app.data.ChecklistEngine
import com.vims.app.data.ChecklistLoader
import com.vims.app.data.JsonMigration
import com.vims.app.data.RoomRepository
import com.vims.app.data.VimsRepository
import com.vims.app.data.db.VimsDatabase
import com.vims.app.demo.DemoSeed
import com.vims.app.services.AuthService
import com.vims.app.services.LocalAuthService
import com.vims.app.services.LocalSyncService
import com.vims.app.services.SyncService
import com.vims.app.ui.theme.VIcons
import com.vims.app.ui.theme.VimsFonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Simple manual DI container (no framework needed at this size). */
class AppContainer(private val app: Application) {
    val config: ChecklistConfig = ChecklistLoader.load(app)
    /** EULA loaded once at app start, off the main thread, before any screen is shown (survives into every screen / after process death via Application). */
    val eulaResult: Result<com.vims.app.data.Eula> = com.vims.app.data.Eula.load(app)
    /** VIMS default inspection agreement (shared/legal/inspection-agreement.json), loaded here off the main thread like the EULA. */
    val agreementResult: Result<com.vims.app.data.InspectionAgreement> = com.vims.app.data.InspectionAgreement.load(app)
    val db: VimsDatabase = VimsDatabase.open(app)
    private val roomRepo = RoomRepository(app.filesDir, db.dao(), com.vims.app.data.PlatformOwners(config.support.platformOwners), config.sections,
        ChecklistLoader.loadLegacy(app), config, ChecklistLoader.loadNov30Legacy(app),
        ChecklistLoader.loadDec2Legacy(app))
    val repo: VimsRepository = roomRepo
    /** One free trial per device (client Oct 25): app-level record outside every account / company. */
    val deviceTrial = com.vims.app.services.DeviceTrial(app)
    val auth: AuthService = LocalAuthService(db.dao(), config, deviceTrial)
    /** The store: Play in release (src/release); debug builds may switch to a fake store for tests (src/debug). */
    val backend: com.vims.app.services.StoreBackend = com.vims.app.services.BillingFlavor.backend(app, config.subscription.store.android)
    val billing = com.vims.app.services.BillingManager(backend, com.vims.app.services.PrefsBillingStore(app), config.subscription.store.android,
        com.vims.app.services.PurchaseVerifier(BuildConfig.PLAY_LICENSE_KEY), CoroutineScope(SupervisorJob() + Dispatchers.IO))
    /** Set only by the debug test hook in src/debug (a throwaway hash for testing the code check). */
    @Volatile var ownerCodeOverride: com.vims.app.data.OwnerCodeDef? = null
    val ownerCode: com.vims.app.data.OwnerCodeDef get() = ownerCodeOverride ?: config.support.ownerCode
    val owners = com.vims.app.data.PlatformOwners(config.support.platformOwners)
    val sync: SyncService = LocalSyncService(repo)

    fun engine(): ChecklistEngine = ChecklistEngine(config, repo.edits.value)

    /** Startup: one-time JSON → Room import, demo account, then restore the last signed-in user (their data only). */
    suspend fun start() {
        JsonMigration.runIfNeeded(roomRepo.root.parentFile!!, db.dao(), config)
        // DEMO DATA: debug builds only (v0.29.0). A release build never creates the demo account, but an install that already
        // has it keeps it: nothing here (or anywhere else in a release build) removes or rewrites the row, its inspections or its password.
        if (BuildConfig.DEBUG) {
            DemoSeed.ensureDemoAccount(db.dao(), repo, ChecklistEngine(config, com.vims.app.data.ChecklistEdits()))
            DemoSeed.ensureDemoLogo(db.dao(), app.filesDir, app.resources)
        }
        // v0.21.0: installs upgraded from earlier builds record their first (non-demo) company's trial start as the device's trial.
        // v0.22.1: a company owned by a VERIFIED master admin never counts as the device's trial (v0.30.0: an owner email alone is a normal user).
        if (!deviceTrial.used) {
            val dao = db.dao()
            suspend fun verifiedOwner(email: String): Boolean =
                owners.isOwner(email) && dao.userByEmail(email.trim().lowercase())?.let { dao.kv(RoomRepository.ownerKey(it.id)) != null } == true
            deviceTrial.backfill(dao.allCompanies().filter { it.id != DemoSeed.DEMO_COMPANY_ID }.mapNotNull { c ->
                runCatching { ChecklistLoader.json.decodeFromString(com.vims.app.data.AccountState.serializer(), c.accountJson) }.getOrNull()
                    ?.takeIf { a -> a.inspectors.none { it.owner && verifiedOwner(it.email) } }?.trialStartEpochDay
            })
        }
        roomRepo.loadPlatform(com.vims.app.data.PlatformSettings(
            feedbackEmail = config.support.feedbackEmail, reportBccOn = config.support.reportBcc.on, reportBccEmail = config.support.reportBcc.email,
        ), config.support.replacedDefaults)
        roomRepo.restore()
    }
}

class VimsApplication : Application() {
    /** Application-lifetime scope for startup work; never runs on the main thread. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _ready = MutableStateFlow(false)
    /**
     * True once [container] is built and [AppContainer.start] has finished (Room open, one-time JSON → Room migration,
     * demo account, EULA + checklist config + icons loaded, last session restored). Nothing may read [container] before
     * this — `MainActivity` keeps the system splash on screen and only creates the UI / `AppViewModel` once it is true.
     */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    @Volatile private var _container: AppContainer? = null
    val container: AppContainer
        get() = checkNotNull(_container) { "AppContainer read before startup finished — wait for VimsApplication.ready" }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            // Debug only: log any disk read/write that lands on the main thread (startup work must stay off it).
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyLog().build())
        }
        val t0 = SystemClock.uptimeMillis()
        // Startup I/O (DB open, migration, assets) runs in the background so a slow device never ANRs on first launch.
        // An exception here still crashes the app, exactly as the old synchronous start did.
        appScope.launch {
            VimsFonts.init(assets)
            VIcons.init(assets)
            val c = AppContainer(this@VimsApplication)
            c.start()
            _container = c
            _ready.value = true
            if (BuildConfig.DEBUG) Log.i("VIMS-Startup", "ready in ${SystemClock.uptimeMillis() - t0} ms (background)")
        }
    }
}
