package com.vims.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vims.app.VimsApplication
import com.vims.app.data.AccountState
import com.vims.app.data.AppSettings
import com.vims.app.data.ChecklistConfig
import com.vims.app.data.ChecklistEdits
import com.vims.app.data.ChecklistEngine
import com.vims.app.data.CompanyProfile
import com.vims.app.data.CoverChoice
import com.vims.app.data.CustomSection
import com.vims.app.data.Finding
import com.vims.app.data.Findings
import com.vims.app.data.InspStatus
import com.vims.app.data.Inspection
import com.vims.app.data.InspectionBundle
import com.vims.app.data.Inspector
import com.vims.app.data.ItemDef
import com.vims.app.data.Photo
import com.vims.app.data.Plan
import com.vims.app.data.Role
import com.vims.app.data.SecStatus
import com.vims.app.data.SectionAnswers
import com.vims.app.data.SectionDef
import com.vims.app.data.SectionOverride
import com.vims.app.data.Session
import com.vims.app.data.WizardSelections
import com.vims.app.report.ReportPdfGenerator
import com.vims.app.services.AuthResult
import com.vims.app.services.trialDaysLeft
import com.vims.app.ui.components.NetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

data class WizardState(val step: Int = 1, val sel: WizardSelections = WizardSelections(), val editingId: String? = null)

data class ToastMsg(val text: String, val id: Long = System.nanoTime())

/** Created by `MainActivity` only after `VimsApplication.ready` (the container's startup work runs in the background). */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as VimsApplication).container
    val repo = container.repo
    val config: ChecklistConfig = container.config
    /** App files dir, derived from the repository root (Context.getFilesDir() stats the disk; composables use this instead). */
    val filesDir: File = repo.root.parentFile!!

    val session: StateFlow<Session?> = repo.session
    val account: StateFlow<AccountState> = repo.account
    val company: StateFlow<CompanyProfile> = repo.company
    val settings: StateFlow<AppSettings> = repo.settings
    val edits: StateFlow<ChecklistEdits> = repo.edits
    val inspections: StateFlow<Map<String, InspectionBundle>> = repo.inspections
    val platform: StateFlow<com.vims.app.data.PlatformSettings> = repo.platform

    /** The client's EULA (assets/legal/eula.json). */
    val eula: com.vims.app.data.Eula = container.eulaResult.getOrElse { com.vims.app.data.Eula() }
    /** Non-null when the EULA couldn't be loaded — shown instead of a blank agreement. */
    val eulaError: String? = container.eulaResult.exceptionOrNull()?.let { "${it::class.java.simpleName}: ${it.message}" }
    /** VIMS default inspection agreement (assets/legal/inspection-agreement.json), loaded at startup. */
    val agreement: com.vims.app.data.InspectionAgreement = container.agreementResult.getOrElse { com.vims.app.data.InspectionAgreement() }
    val agreementError: String? = container.agreementResult.exceptionOrNull()?.let { "${it::class.java.simpleName}: ${it.message}" }
    /** Debug-only override of the current EULA version (to exercise the re-acceptance screen). */
    var debugEulaVersion by androidx.compose.runtime.mutableStateOf<String?>(null)
    val currentEulaVersion: String get() = debugEulaVersion ?: eula.version.ifBlank { "unavailable" }

    fun acceptEula() = viewModelScope.launch { repo.acceptEula(currentEulaVersion); toast("License agreement accepted") }

    /**
     * VIMS master admin: a `support.platformOwners` email whose owner code was entered on this device (shared support.ownerCode;
     * the repository only sets the flag then). Composables read `session.platformOwner` from collected state.
     */
    val isPlatformOwner: Boolean get() = session.value?.platformOwner == true

    /** A platform-owner email that hasn't entered the owner code: Settings shows its "Master admin code" row. */
    fun ownerCodeRowShown(s: Session?): Boolean = s != null && !s.platformOwner && container.owners.isOwner(s.email)

    /** Compares off the main thread (200,000 PBKDF2 rounds); [onResult] true = saved and master admin is on. */
    fun submitOwnerCode(code: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val def = container.ownerCode
        val ok = withContext(Dispatchers.Default) { com.vims.app.util.OwnerCode.matches(code, def.saltHex, def.iterations, def.hashHex) }
        if (ok) { repo.verifyOwner(); toast("Master admin is on for this account") }
        onResult(ok)
    }

    /** features.companyJoin (data v1.18): false until a server can carry a join code to another device. */
    val companyJoinEnabled: Boolean = config.features.companyJoin
    /** features.planEditing (data v1.18): false = prices are the store's, so Plans & pricing is read-only. */
    val planEditingEnabled: Boolean = config.features.planEditing

    /** VIMS plans (platform-level, data v1.11): the shipped ones, plus a master admin's edits only while plans can be edited. */
    fun pricing(p: com.vims.app.data.PlatformSettings = platform.value): com.vims.app.data.Pricing =
        (if (planEditingEnabled) p else com.vims.app.data.PlatformSettings()).pricing(config.subscription)

    /* ------------------------------------------------------------------ store billing (shared subscription.store) */

    val billing: com.vims.app.services.BillingManager = container.billing
    val memberEmails: StateFlow<Set<String>> = repo.memberEmails

    fun loadPlans() = billing.loadPlans()
    fun restorePurchases() = billing.restore()
    fun buy(activity: android.app.Activity, kind: com.vims.app.services.PlanKind) = billing.purchase(activity, kind)

    /** Play's own subscription page (the one place to cancel, change payment or leave an account hold). */
    fun manageSubscriptionUrl(): String {
        val pkg = getApplication<Application>().packageName
        val sub = config.subscription.store.android.subscription
        return if (billing.status.value.token != null) "https://play.google.com/store/account/subscriptions?sku=$sub&package=$pkg"
        else "https://play.google.com/store/account/subscriptions"
    }

    /** "App only · Monthly" for the Plans and Settings status. */
    fun planName(s: com.vims.app.services.BillingStatus): String {
        val ids = config.subscription.store.android
        val name = config.subscription.plans.firstOrNull { it.id == "app" }?.name ?: "App only"
        return when (s.basePlan) { ids.monthlyBasePlan -> "$name · Monthly"; ids.yearlyBasePlan -> "$name · Yearly"; else -> name }
    }

    /** Owner-only: Report quality copy (sent by the VIMS server, client Oct 30; features.reportCopy). The address is validated by the screen. */
    fun saveReportBcc(on: Boolean, email: String) {
        repo.updatePlatform { it.copy(reportBccOn = on, reportBccEmail = email.trim()) }
        toast(when {
            !reportCopyEnabled -> "Address saved. No copies are being sent yet."
            on -> "Quality copies will be sent to ${email.trim()}"
            else -> "Report quality copy turned off"
        })
    }

    val engine: StateFlow<ChecklistEngine> = repo.edits.map { ChecklistEngine(config, it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ChecklistEngine(config, repo.edits.value))

    /* ------------------------------------------------------------------ connectivity + auto-sync (team QA Oct 22) */

    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private fun onlineNow(): Boolean = try {
        connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) { false }
    private val _online = MutableStateFlow(onlineNow())
    /** The device has a network with internet (default network; updated by a ConnectivityManager callback). */
    val online: StateFlow<Boolean> = _online.asStateFlow()
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _online.value = onlineNow() }
        override fun onLost(network: Network) { _online.value = onlineNow() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { _online.value = onlineNow() }
    }

    /** `features.sync` (data v1.10): false in Phase 1 — no sync UI, wording or automatic sync stub (the code stays for Phase 2). */
    val syncEnabled: Boolean = config.features.sync
    /** features.reportCopy (data v1.17): false until the VIMS server can send the Report quality copy. */
    val reportCopyEnabled: Boolean = config.features.reportCopy

    val net: StateFlow<NetState> = combine(repo.inspections, repo.settings, _online) { m, s, on ->
        NetState(pending = m.values.count { it.inspection.pendingSync }, synced = s.lastSyncAt != null, online = on, shown = syncEnabled)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NetState(0, false, shown = syncEnabled))

    private val syncLock = Mutex()
    private var autoSyncJob: Job? = null

    /**
     * "Auto-sync when online": queued inspections sync on their own — when the device comes back online (ConnectivityManager
     * callback), when the app returns to the foreground, after sign-in, and shortly after a save / report — without Sync now.
     * Off = manual only. TODO(backend): still the local stub ([com.vims.app.services.LocalSyncService]) until the server exists.
     */
    fun requestAutoSync(delayMs: Long = 1500) {
        if (!syncEnabled) return // Phase 1: nothing syncs
        autoSyncJob?.cancel()
        autoSyncJob = viewModelScope.launch {
            delay(delayMs)
            if (session.value != null && settings.value.autoSync && _online.value && repo.inspections.value.values.any { it.inspection.pendingSync }) {
                syncLock.withLock { container.sync.syncNow() }
            }
        }
    }

    /** MainActivity.onResume: the app is back in the foreground. */
    fun onAppResume() {
        billing.refreshAsync()
        if (!syncEnabled) return
        _online.value = onlineNow(); requestAutoSync(600)
    }

    init {
        // Start: ask the store (the first resume can run before this view model exists).
        billing.refreshAsync()
        viewModelScope.launch {
            billing.events.collect { e ->
                when (e) {
                    com.vims.app.services.BillingEvent.SubscriptionStarted -> toast("Subscription active")
                    com.vims.app.services.BillingEvent.CreditAdded -> toast("Report credit added")
                    com.vims.app.services.BillingEvent.Pending -> toast("Payment pending. Access starts once Google Play confirms it.")
                    com.vims.app.services.BillingEvent.AlreadyOwned -> toast("You already own this on Google Play")
                    com.vims.app.services.BillingEvent.Failed -> toast("Google Play couldn't finish that. Try again.")
                    is com.vims.app.services.BillingEvent.Restored -> toast(if (e.found) "Purchases restored" else "No purchases to restore")
                    com.vims.app.services.BillingEvent.RestoreFailed -> toast("Google Play can't be reached right now. Try again.")
                }
            }
        }
        // The connectivity watch only drives the sync stub, so Phase 1 (features.sync = false) doesn't register it.
        if (syncEnabled) {
            try { connectivity?.registerDefaultNetworkCallback(netCallback) } catch (_: Exception) {}
            // Coming back online (and the first check at launch) and every sign-in start an auto-sync.
            viewModelScope.launch { _online.collect { if (it) requestAutoSync(800) } }
            viewModelScope.launch { session.map { it?.userId }.distinctUntilChanged().collect { if (it != null) requestAutoSync(1500) } }
        }
    }

    override fun onCleared() {
        if (syncEnabled) try { connectivity?.unregisterNetworkCallback(netCallback) } catch (_: Exception) {}
        super.onCleared()
    }

    private val _toast = MutableStateFlow<ToastMsg?>(null)
    val toast: StateFlow<ToastMsg?> = _toast.asStateFlow()
    fun toast(text: String) { _toast.value = ToastMsg(text) }

    /** Free-look splash — shown at every sign-in while the trial is running. */
    private val _splash = MutableStateFlow(false)
    val splash: StateFlow<Boolean> = _splash.asStateFlow()
    fun closeSplash() { _splash.value = false }
    /** [force]: debug launches (`--ez splash true`) show it also for a subscribed company (QA screenshots). */
    fun maybeShowSplash(force: Boolean = false) {
        val b = billing.status.value
        if (force || (!b.active && !isPlatformOwner && !(trialDaysLeft() == 0 && b.credits > 0))) _splash.value = true
    }

    fun trialDaysLeft(): Int = account.value.let { trialDaysLeft(it.trialDays, it.trialStartEpochDay) }

    /**
     * Shared subscription.store.access ([com.vims.app.services.Access]). Without it NEW inspections are blocked and the plans screen
     * shows; opening, editing, exporting and emailing what's saved is never blocked. Checked by every way into a new inspection
     * (Home +, New inspection buttons, side menu, the wizard itself and Build checklist), in every build type.
     */
    fun canStartInspection(): Boolean = billing.status.value.let {
        com.vims.app.services.Access.canStartNewInspection(isPlatformOwner, trialDaysLeft(), it.active, it.credits)
    }

    /** What generating this inspection's report costs. A report generated once regenerates free. */
    fun reportGate(i: Inspection): com.vims.app.services.ReportGate = billing.status.value.let {
        com.vims.app.services.Access.reportGate(isPlatformOwner, trialDaysLeft(), it.active, it.credits, alreadyGenerated = i.reportGeneratedAt != null)
    }

    /**
     * A generated report is always available. A PDF from "Preview report format" (which generates no report and uses no credit) is
     * only viewable in the preview when generating the report would cost a credit; otherwise it would be a free report.
     */
    fun exportableReport(id: String): File? = bundle(id)?.inspection?.takeIf { reportGate(it) == com.vims.app.services.ReportGate.FREE }?.let { reportFile(id) }

    private val _subscribePrompt = MutableStateFlow(false)
    /** Asks VimsRoot to show the plans screen. */
    val subscribePrompt: StateFlow<Boolean> = _subscribePrompt.asStateFlow()
    fun closeSubscribePrompt() { _subscribePrompt.value = false }
    fun promptSubscribe() { if (!isPlatformOwner) _subscribePrompt.value = true }

    /** New inspection: opens the wizard, or the plans screen without access. */
    fun newInspection(nav: androidx.navigation.NavHostController) {
        if (canStartInspection()) nav.navigate(WizardR()) else _subscribePrompt.value = true
    }

    fun bundle(id: String): InspectionBundle? = inspections.value[id]

    /* ------------------------------------------------------------------ auth */

    /** Auth errors come back through `onError` so the form can show them inline under the right field. */
    fun signIn(email: String, password: String, onError: (AuthResult.Error) -> Unit, onOk: () -> Unit) = viewModelScope.launch {
        when (val r = container.auth.signIn(email.trim(), password)) {
            is AuthResult.Error -> onError(r)
            is AuthResult.Success -> { repo.activate(r.session); onOk(); maybeShowSplash() }
        }
    }

    fun createAccount(name: String, companyName: String, email: String, password: String, onError: (AuthResult.Error) -> Unit, onOk: () -> Unit) = viewModelScope.launch {
        when (val r = container.auth.createAccount(name.trim(), companyName.trim(), email.trim(), password, currentEulaVersion)) {
            is AuthResult.Error -> onError(r)
            is AuthResult.Success -> { repo.activate(r.session); onOk(); maybeShowSplash() }
        }
    }

    fun joinCompany(name: String, email: String, code: String, password: String, onError: (AuthResult.Error) -> Unit, onOk: () -> Unit) = viewModelScope.launch {
        when (val r = container.auth.joinCompany(name.trim(), email.trim(), code, password, currentEulaVersion)) {
            is AuthResult.Error -> onError(r)
            is AuthResult.Success -> {
                repo.activate(r.session)
                toast("Linked to ${company.value.name.ifBlank { "your company" }}")
                onOk()
            }
        }
    }

    fun accountOnDevice(email: String, onResult: (Boolean) -> Unit) = viewModelScope.launch { onResult(container.auth.accountOnDevice(email)) }

    /** Reset password, after the device credential was confirmed on screen. */
    fun resetPassword(email: String, password: String, onError: (AuthResult.Error) -> Unit, onOk: () -> Unit) = viewModelScope.launch {
        val e = container.auth.resetPassword(email, password)
        if (e != null) onError(e) else { toast("Password updated"); onOk() }
    }

    /** Clears every user/company value from memory; the next user only ever loads their own data. */
    fun signOut(onOk: () -> Unit) = viewModelScope.launch { container.auth.signOut(); repo.activate(null); _splash.value = false; onOk() }

    /* ------------------------------------------------------------------ wizard */

    private val _wizard = MutableStateFlow(WizardState())
    val wizard: StateFlow<WizardState> = _wizard.asStateFlow()

    fun startWizard(editId: String?) {
        val existing = editId?.let { bundle(it) }
        _wizard.value = if (existing != null) WizardState(1, editSelections(existing.inspection.selections), editId)
        else {
            // Prefill today's date and the next half hour.
            val now = LocalTime.now()
            val mins = ((now.hour * 60 + now.minute + 29) / 30 * 30) % (24 * 60)
            val sel = engine.value.defaultSelections(settings.value.defaultDepth)
            val time = String.format(Locale.US, "%02d:%02d", mins / 60, mins % 60)
            // Inspector License # defaults to the lead inspector's license from the Company profile.
            val license = company.value.license.trim()
            // Client Nov 4: so does License state, from the same place (`wizard._licenseStateAbout`).
            val licenseState = company.value.licenseState.trim().uppercase()
            // City / ZIP keys present = the split address (client Oct 17), see WizardSelections.splitAddress.
            val prefill = mapOf(WizardSelections.F_DATE to LocalDate.now().toString(), WizardSelections.F_TIME to time,
                WizardSelections.F_CITY to "", WizardSelections.F_ZIP to "") +
                (if (license.isNotEmpty()) mapOf(WizardSelections.F_LICENSE to license) else emptyMap()) +
                (if (licenseState.isNotEmpty()) mapOf(WizardSelections.F_LICENSE_STATE to licenseState) else emptyMap())
            WizardState(1, sel.copy(fields = sel.fields + prefill), null)
        }
        if (debugWizardStep > 1) { _wizard.update { it.copy(step = debugWizardStep) }; debugWizardStep = 1 }
    }

    /**
     * Edit wizard: an inspection made before the split address shows its "Street, City, ZIP" text in the new Inspection address /
     * City / ZIP code fields (saved only on Update checklist; until then the inspection keeps its text as it was). A phone saved
     * formatted ("(801) 555-0134") is shown from its digits. Chimney saved under exterior shows under Utility & systems.
     */
    private fun editSelections(sel: WizardSelections): WizardSelections {
        var f = sel.fields
        if (!sel.splitAddress) {
            val (street, city, zip) = WizardSelections.splitLegacy(sel.address, sel.state)
            f = f + mapOf(WizardSelections.F_ADDRESS to street, WizardSelections.F_CITY to city, WizardSelections.F_ZIP to zip)
        }
        f[WizardSelections.F_CLIENT_PHONE]?.let { p -> f = f + (WizardSelections.F_CLIENT_PHONE to com.vims.app.util.Filters.phone(p)) }
        return sel.copy(fields = f).chimneyMovedToUtilities()
    }

    /** Debug-only (screenshots): open the wizard / cover picker at a given step. */
    var debugWizardStep = 1
    var debugCoverStep = 1

    fun wizardStep(step: Int) = _wizard.update { it.copy(step = step.coerceIn(1, 4)) }
    fun updateSel(f: (WizardSelections) -> WizardSelections) = _wizard.update { it.copy(sel = f(it.sel)) }

    /**
     * Wizard step 1 "State" (stateRules `_about`): a rule's `type` is auto-selected; changing to a state without that
     * rule while the inspection is still on the auto type reverts it to the default type (none since data v1.9.1, so the
     * inspector picks one).
     * Changing the state clears the state-documents acknowledgment and resets "Send the report to the real estate agent"
     * to the state's `agentCopyDefault` (unchecked for NH, checked elsewhere).
     */
    fun setInspState(code: String) = updateSel { s ->
        if (s.state == code) return@updateSel s
        val prev = config.stateRule(s.state)?.type
        val next = config.stateRule(code)?.type
        var type = s.inspType
        if (prev != null && type == prev && next != prev) type = config.wizard.defaults.inspType.orEmpty()
        if (next != null && next in config.wizard.inspectionTypes) type = next
        s.copy(state = code, inspType = type, stateDocsAck = false, stateDocsAckAt = null, sendToAgent = config.stateRule(code)?.agentCopy ?: true)
    }

    /** Step 1 "Send the report to the real estate agent" — saved on the inspection with the rest of the selections. */
    fun setSendToAgent(on: Boolean) = updateSel { it.copy(sendToAgent = on) }

    /** "Provided to the client with the inspection agreement" — stored with a timestamp on the inspection. */
    fun ackStateDocs(on: Boolean) = updateSel { it.copy(stateDocsAck = on, stateDocsAckAt = if (on) System.currentTimeMillis() else null) }

    /** "Build checklist": creates the inspection (or rebuilds an edited one) and returns its id. */
    fun buildChecklist(): String? {
        val w = _wizard.value
        if (w.sel.address.isBlank()) { toast("Enter the inspection address"); _wizard.update { it.copy(step = 1) }; return null }
        if (w.sel.splitAddress && w.sel.city.isBlank()) { toast("Enter the city"); _wizard.update { it.copy(step = 1) }; return null }
        if (w.sel.state.isBlank()) { toast("Select the property's state"); _wizard.update { it.copy(step = 1) }; return null }
        if (w.sel.inspType.isBlank()) { toast("Select the type of inspection"); _wizard.update { it.copy(step = 1) }; return null }
        // No access: no new inspection, whatever path reached this button (editing an existing one is fine).
        if (w.editingId == null && !canStartInspection()) { _subscribePrompt.value = true; return null }
        if (config.stateRule(w.sel.state)?.docs.orEmpty().isNotEmpty() && !w.sel.stateDocsAck) {
            toast("Confirm the required state notice was given to the client"); _wizard.update { it.copy(step = 1) }; return null
        }
        val eng = engine.value
        val groups = eng.buildGroups(w.sel)
        val editing = w.editingId?.let { bundle(it) }
        return if (editing != null) {
            repo.updateInspection(editing.id) { it.copy(selections = w.sel, groups = groups, pendingSync = true) }
            repo.updateDefs(editing.id, eng.snapshot(groups, editing.defs))
            toast("Checklist updated — ${w.sel.structure}")
            requestAutoSync()
            editing.id
        } else {
            val id = UUID.randomUUID().toString()
            repo.putBundle(
                InspectionBundle(
                    inspection = Inspection(id = id, createdAt = System.currentTimeMillis(), status = InspStatus.IN_PROGRESS, selections = w.sel, groups = groups, cover = settings.value.defaultCover),
                    defs = eng.snapshot(groups),
                )
            )
            toast("Checklist built — ${w.sel.structure}")
            requestAutoSync()
            id
        }
    }

    /* ------------------------------------------------------------------ section entry */

    private fun touch(id: String) {
        repo.updateInspection(id) { i -> i.copy(pendingSync = true, status = if (i.status == InspStatus.SCHEDULED || i.status == InspStatus.QUEUED) InspStatus.IN_PROGRESS else i.status) }
    }

    fun editSection(id: String, section: String, f: (SectionAnswers) -> SectionAnswers) {
        repo.updateAnswers(id, section) { a -> f(a).let { if (it.status == SecStatus.TODO) it.copy(status = SecStatus.PROG) else it } }
        touch(id)
    }

    fun saveSection(id: String, section: String) {
        // Data v1.14 `notes` sections (Planned Maintenance) have no Overall condition: Save only marks them Done (blank is fine).
        val notes = sectionDef(id, section)?.notes == true
        repo.updateAnswers(id, section) { it.copy(status = SecStatus.DONE, overall = if (notes) it.overall else it.overall ?: config.overallConditionDefault) }
        touch(id)
        requestAutoSync()
    }

    fun nextSection(id: String, section: String): String? {
        val leaves = bundle(id)?.inspection?.leafSections ?: return null
        val i = leaves.indexOf(section)
        return if (i >= 0 && i < leaves.size - 1) leaves[i + 1] else null
    }

    /**
     * Data v1.9 `prefill` (Wind Mitigation owner information / inspector, …): on opening a section, every item with a prefill key
     * and no answer yet starts with the inspection's or company's value. Typed values are never overwritten; a cleared field
     * stays as the inspector left it once the section has been started.
     */
    fun prefillSection(id: String, section: String) {
        val b = bundle(id) ?: return
        val def = sectionDef(id, section) ?: return
        val depth = ChecklistEngine.effectiveDepth(def, b.inspection.selections.depth)
        val keyed = ChecklistEngine.keyed(ChecklistEngine.itemsFor(def, depth))
        val a = b.answers[section] ?: SectionAnswers()
        // Data v1.12 `defaultFromRoomNumber` (client Oct 29): "Bathroom No." in "Bathroom 2" starts answered "2". Only an item
        // never answered (no key yet: a deselected answer stays cleared), never in a section already saved Done, and only when
        // the number is one of its options. Written without changing the section's status — progress counts sections saved
        // with Save / Save & next, so a pre-answer never makes a section "In progress" or "Done" on its own.
        val room = ChecklistEngine.roomNumber(section)
        val roomAdd = if (room == null || depth == "fast" || a.status == SecStatus.DONE) emptyMap() else keyed
            .filter { (k, it) -> k != null && it.defaultFromRoomNumber == true && it.type == "single" && k !in a.values &&
                room in ChecklistEngine.choiceOptions(it, b.inspection.selections.counts) }
            .associate { (k, _) -> k!! to listOf(room) }
        if (roomAdd.isNotEmpty()) repo.updateAnswers(id, section) { s -> s.copy(values = s.values + roomAdd.filterKeys { it !in s.values }) }
        val items = keyed.filter { (k, it) -> k != null && it.prefill != null }
        if (items.isEmpty()) return
        if (a.status != SecStatus.TODO) return
        val sel = b.inspection.selections
        val legacy = if (sel.splitAddress) null else WizardSelections.splitLegacy(sel.address, sel.state)
        val c = company.value
        fun value(key: String): String = when (key) {
            "client" -> sel.clientName
            "street" -> sel.street
            "city" -> legacy?.second ?: sel.city
            "zip" -> legacy?.third ?: sel.zip
            "clientPhone" -> sel.field(WizardSelections.F_CLIENT_PHONE).filter { it.isDigit() }.let { com.vims.app.util.formatPhone(it) }
            "clientEmail" -> sel.clientEmail
            // No license-type field exists yet: VIMS inspectors are home inspectors (editable on the form).
            "licenseType" -> "Home Inspector"
            "initials" -> c.inspectorName.ifBlank { session.value?.name.orEmpty() }.split(" ").filter { it.isNotBlank() && it.first().isLetter() }.joinToString("") { it.first().uppercase() }.take(4)
            else -> ""
        }
        val add = items.mapNotNull { (k, it) -> if (a.inputs[k!!].isNullOrBlank()) value(it.prefill!!).trim().takeIf { v -> v.isNotEmpty() }?.let { v -> k to v } else null }.toMap()
        if (add.isNotEmpty()) repo.updateAnswers(id, section) { it.copy(inputs = it.inputs + add) }
    }

    fun sectionDef(id: String, section: String): SectionDef? =
        bundle(id)?.defOf(section) ?: engine.value.def(section)

    /* ------------------------------------------------------------------ photos */

    fun newPhotoFile(id: String): Pair<String, File> {
        val pid = UUID.randomUUID().toString()
        return pid to File(repo.inspectionDir(id), "photos/$pid.jpg").apply { parentFile?.mkdirs() }
    }

    fun addPhoto(id: String, section: String, cat: String, pid: String, file: File): Photo {
        val rel = file.relativeTo(getApplication<Application>().filesDir).path
        val p = Photo(pid, section, cat, rel)
        repo.updatePhotos(id) { it + p }
        touch(id)
        return p
    }

    /** Photo Picker fallback: copy + downscale the picked image into the inspection's photo folder. */
    suspend fun importPhoto(id: String, section: String, cat: String, uri: Uri): Photo? = withContext(Dispatchers.IO) {
        val (pid, file) = newPhotoFile(id)
        val ok = try {
            val cr = getApplication<Application>().contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2048) sample *= 2
            val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            if (bmp == null) false else {
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }; bmp.recycle()
                // The source's EXIF rotation (phone photos, Drive files) is applied, and the long side capped at 2048 px like captures.
                val rotation = try { cr.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Exception) { 1 }
                com.vims.app.util.Images.normalizeJpeg(file, orientation = rotation)
                true
            }
        } catch (_: Exception) { false }
        if (ok) withContext(Dispatchers.Main) { addPhoto(id, section, cat, pid, file) } else null
    }

    fun deletePhoto(id: String, photoId: String) {
        val p = bundle(id)?.photos?.firstOrNull { it.id == photoId } ?: return
        repo.updatePhotos(id) { l -> l.filterNot { it.id == photoId } }
        viewModelScope.launch(Dispatchers.IO) { repo.photoFile(p).delete() }
        toast("Photo deleted")
    }

    fun saveMarkup(id: String, photoId: String, flattened: Bitmap?, quick: String, custom: String, onDone: () -> Unit) = viewModelScope.launch {
        val p = bundle(id)?.photos?.firstOrNull { it.id == photoId } ?: return@launch
        if (flattened != null) withContext(Dispatchers.IO) { FileOutputStream(repo.photoFile(p)).use { flattened.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        repo.updatePhotos(id) { l -> l.map { if (it.id == photoId) it.copy(quickComment = quick, customComment = custom, createdAt = it.createdAt) else it } }
        photoVersion.update { it + 1 }
        touch(id)
        toast("Markup saved to photo")
        requestAutoSync()
        onDone()
    }

    /** Bumped when a photo file is rewritten so thumbnails reload. */
    val photoVersion = MutableStateFlow(0)

    /* ------------------------------------------------------------------ findings */

    /**
     * Saves a finding with its custom comment and quick comment as separate parts ([Finding.custom] / [Finding.quick]);
     * [Finding.text] keeps the combined "custom — quick" line. A Concern finding's custom part is "<item>: <description>",
     * or just "<item>" when no description was typed.
     */
    fun addFinding(id: String, cat: Int, custom: String, quick: String, section: String, photoId: String?, item: String? = null) {
        val c = custom.trim().let { if (item == null) it else if (it.isEmpty()) item else "$item: $it" }
        val q = quick.trim()
        val text = listOf(c, q).filter { it.isNotEmpty() }.joinToString(" — ").ifEmpty { "Finding noted" }
        // Client Nov 30: flagging a photo (or a checklist item's Concern) that already has a finding UPDATES that finding — its
        // category and comments — instead of adding a second one, so a finding moved from Category 2 to 1 leaves Category 2 on
        // the Summary and in the report (also one generated again after the report was finished). Its place and time stay.
        val existing = bundle(id)?.let { b -> Findings.existing(b.findings, section, photoId, item) }
        repo.updateFindings(id) { l ->
            if (existing == null) l + Finding(UUID.randomUUID().toString(), cat, text, section, photoId, item = item, custom = c, quick = q)
            else Findings.replace(l, existing.id, cat, text, c, q)
        }
        if (photoId != null) repo.updatePhotos(id) { l -> l.map { if (it.id == photoId) it.copy(flag = cat) else it } }
        touch(id)
        toast(if (existing == null) "Finding added to summary" else "Finding updated · Category $cat")
        requestAutoSync()
    }

    /** The finding a photo (or a section's checklist item) already has, for the Flag-a-finding sheet to show and update. */
    fun existingFinding(id: String, section: String, photoId: String?, item: String? = null): Finding? =
        bundle(id)?.let { Findings.existing(it.findings, section, photoId, item) }

    fun deleteFinding(id: String, findingId: String) {
        repo.updateFindings(id) { l -> l.filterNot { it.id == findingId } }
        toast("Finding removed")
    }

    /* ------------------------------------------------------------------ report */

    fun setCover(id: String, cover: CoverChoice) = repo.updateInspection(id) { it.copy(cover = cover) }

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    fun generateReport(id: String, markDone: Boolean, onDone: (File) -> Unit) = viewModelScope.launch {
        val b = bundle(id) ?: return@launch
        // Shared reportCredit: the first report with no subscription and no trial uses a credit; none left offers the purchase here.
        val gate = if (markDone) reportGate(b.inspection) else com.vims.app.services.ReportGate.FREE
        if (gate == com.vims.app.services.ReportGate.NEEDS_PURCHASE) {
            toast("This report needs a report credit or a subscription")
            _subscribePrompt.value = true
            return@launch
        }
        _generating.value = true
        try {
            val out = withContext(Dispatchers.IO) {
                ReportPdfGenerator(getApplication(), config, repo).generate(b, company.value)
            }
            repo.updateInspection(id) {
                it.copy(reportFile = out.file.relativeTo(getApplication<Application>().filesDir).path, reportPages = out.pages,
                    reportGeneratedAt = if (markDone) System.currentTimeMillis() else it.reportGeneratedAt,
                    status = if (markDone) InspStatus.DONE else it.status, pendingSync = true)
            }
            // Only after the report exists, so a failed build costs nothing.
            if (gate == com.vims.app.services.ReportGate.USES_CREDIT && billing.spendCredit()) {
                val left = billing.status.value.credits
                toast("1 report credit used · $left left")
            }
            onDone(out.file)
            requestAutoSync()
        } catch (e: Exception) {
            toast("Could not generate the report")
        } finally { _generating.value = false }
    }

    fun reportFile(id: String): File? = bundle(id)?.inspection?.reportFile?.let { File(getApplication<Application>().filesDir, it) }?.takeIf { it.exists() }

    /**
     * Deletes one of the signed-in inspector's own inspections (checklist, photos, report) from this device.
     * TODO(backend): once the VIMS server is live, reports are retained server-side (reports 3 yrs, agreements 5 yrs),
     * so this only frees device space.
     */
    fun deleteInspection(id: String) = viewModelScope.launch {
        toast(if (repo.deleteInspection(id)) "Inspection deleted" else "Only the inspector who owns this inspection can delete it")
    }

    /* ------------------------------------------------------------------ settings / company / admin */

    fun setDefaultDepth(depth: String) = repo.updateSettings { it.copy(defaultDepth = depth) }
    fun setAutoSync(on: Boolean) { if (!syncEnabled) return; repo.updateSettings { it.copy(autoSync = on) }; if (on) requestAutoSync(300) }
    fun syncNow() = viewModelScope.launch {
        if (!syncEnabled) return@launch
        if (!_online.value) {
            val n = net.value.pending
            toast(if (n > 0) "You're offline — $n ${if (n == 1) "inspection stays" else "inspections stay"} queued until you're back online" else "You're offline")
            return@launch
        }
        syncLock.withLock { container.sync.syncNow() }; toast("Synced to portal")
    }

    /** Saves the profile form; the logo and agreement (upload / edit) are managed by their own actions and kept as they are. */
    fun saveCompany(p: CompanyProfile) {
        if (!isAdmin) return // plain inspectors see the profile read-only
        repo.updateCompany { cur -> p.copy(logoFile = cur.logoFile, agreementName = cur.agreementName, agreementFile = cur.agreementFile, agreementText = cur.agreementText, agreementEditedAt = cur.agreementEditedAt) }
        toast("Company profile saved")
    }

    /* ---- profile photo (per user, never the company logo) ---- */
    val userPhoto: StateFlow<String?> = repo.userPhoto
    val memberPhotos: StateFlow<Map<String, String>> = repo.memberPhotos
    fun setUserPhoto(uri: Uri) = viewModelScope.launch {
        val s = session.value ?: return@launch
        val f = File(repo.root, "users/${s.userId}/profile.jpg")
        val ok = withContext(Dispatchers.IO) { com.vims.app.util.saveSquareAvatar(getApplication<Application>().contentResolver, uri, f) }
        if (ok) { repo.setUserPhoto(f.relativeTo(getApplication<Application>().filesDir).path); logoVersion.update { it + 1 }; toast("Profile photo updated") } else toast("Could not read that image")
    }
    fun removeUserPhoto() = viewModelScope.launch {
        val s = session.value ?: return@launch
        withContext(Dispatchers.IO) { File(repo.root, "users/${s.userId}/profile.jpg").delete() }
        repo.setUserPhoto(null); toast("Profile photo removed")
    }
    fun removeLogo() {
        if (!isAdmin) return
        val f = company.value.logoFile?.let { File(getApplication<Application>().filesDir, it) }
        repo.updateCompany { it.copy(logoFile = null) }; f?.delete(); logoVersion.update { it + 1 }; toast("Logo removed")
    }

    /* ---- account deletion / ownership ---- */
    fun deleteAccount(onError: (String) -> Unit, onOk: () -> Unit) = viewModelScope.launch {
        val err = repo.deleteAccount()
        if (err != null) { onError(err); return@launch }
        _splash.value = false
        toast("Account deleted"); onOk()
    }

    /** True when the signed-in user is the company's current owner (the inspectors list decides; the session role is the fallback). */
    fun iAmOwner(a: AccountState = account.value): Boolean {
        val s = session.value ?: return false
        return a.inspectors.firstOrNull { it.email.equals(s.email, ignoreCase = true) }?.owner ?: (s.role == Role.OWNER)
    }

    /**
     * Owner hands the company to another inspector (they become Owner · Admin; the old owner stays Admin). Only the CURRENT
     * owner can transfer — so the new owner can hand it back, but a previous owner can't take it back themselves.
     */
    fun makeOwner(inspectorId: String) = viewModelScope.launch {
        if (!iAmOwner()) { toast("Only the owner can transfer ownership."); return@launch }
        val target = account.value.inspectors.firstOrNull { it.id == inspectorId } ?: return@launch
        if (target.owner || target.email.equals(session.value?.email, ignoreCase = true)) return@launch
        // The repository moves the signed-in user's role to Admin (it follows the inspectors list) and saves it.
        repo.updateAccount { a -> a.copy(inspectors = a.inspectors.map { i -> if (i.id == inspectorId) i.copy(owner = true, admin = true) else if (i.owner) i.copy(owner = false, admin = true) else i }) }
        toast("${target.name} is now the owner")
    }

    fun importLogo(uri: Uri) = viewModelScope.launch {
        if (!isAdmin) return@launch
        val ok = withContext(Dispatchers.IO) {
            try {
                val bmp = getApplication<Application>().contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@withContext false
                val scale = minOf(1f, 512f / maxOf(bmp.width, bmp.height))
                val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                val f = File(repo.companyDir(), "logo.png")
                FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                true
            } catch (_: Exception) { false }
        }
        val rel = File(repo.companyDir(), "logo.png").relativeTo(getApplication<Application>().filesDir).path
        if (ok) { repo.updateCompany { it.copy(logoFile = rel) }; logoVersion.update { it + 1 }; toast("Logo updated") } else toast("Could not read that image")
    }
    val logoVersion = MutableStateFlow(0)

    fun importAgreement(uri: Uri, name: String) = viewModelScope.launch {
        if (!isAdmin) return@launch
        // The stored file's extension comes from the picked document's MIME type (a Drive file's name may have none), so it opens
        // later with the right viewer; the name's own extension is the fallback.
        val type = getApplication<Application>().contentResolver.getType(uri).orEmpty()
        val ext = when {
            type == "application/pdf" -> "pdf"
            type == "application/msword" -> "doc"
            type.contains("wordprocessingml") -> "docx"
            type == "image/jpeg" -> "jpg"
            type == "image/png" -> "png"
            type.startsWith("image/") -> type.substringAfter('/').substringBefore('+').ifEmpty { "jpg" }
            else -> name.substringAfterLast('.', "pdf").lowercase().takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) } ?: "pdf"
        }
        val ok = withContext(Dispatchers.IO) {
            try {
                val f = File(repo.companyDir(), "agreement.$ext")
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(f).use { input.copyTo(it) } } != null
            } catch (_: Exception) { false }
        }
        val rel = File(repo.companyDir(), "agreement.$ext").relativeTo(getApplication<Application>().filesDir).path
        if (ok) {
            val old = company.value.agreementFile
            // An upload replaces an edited agreement as the one in use.
            repo.updateCompany { it.copy(agreementName = name, agreementFile = rel, agreementText = null, agreementEditedAt = null) }
            if (old != null && old != rel) withContext(Dispatchers.IO) { File(filesDir, old).delete() }
            toast("Your agreement is now in use")
        } else toast("Could not read that file")
    }

    /** The company's own uploaded agreement file, or null when it uses the VIMS agreement. */
    fun ownAgreementFile(): File? = company.value.agreementFile?.takeIf { company.value.agreementName != null }?.let { File(filesDir, it) }

    /** "Use VIMS agreement": back to the default agreement; the uploaded file and any edited text are removed from the device. */
    fun useDefaultAgreement() = viewModelScope.launch {
        if (!isAdmin) return@launch
        val old = company.value.agreementFile
        repo.updateCompany { it.copy(agreementName = null, agreementFile = null, agreementText = null, agreementEditedAt = null) }
        if (old != null) withContext(Dispatchers.IO) { File(filesDir, old).delete() }
        toast("Using the VIMS agreement")
    }

    /**
     * Edit agreement → Save (admins only): the company's edited copy becomes the agreement in use and replaces an uploaded
     * file. The VIMS agreement itself never changes. TODO(backend): sync the edited agreement to the server.
     */
    fun saveAgreementText(text: String) = viewModelScope.launch {
        if (!isAdmin) return@launch
        val old = company.value.agreementFile
        repo.updateCompany { it.copy(agreementText = text, agreementEditedAt = System.currentTimeMillis(), agreementName = null, agreementFile = null) }
        if (old != null) withContext(Dispatchers.IO) { File(filesDir, old).delete() }
        toast("Your edited agreement is now in use")
    }

    /**
     * What the agreement viewer shows: the company's edited version (whole, never filtered by state — saved blocks, or a
     * plain-text edit from before v0.16.0) with the locked VIMS form block after its title, else the VIMS agreement.
     */
    fun agreementPieces(c: CompanyProfile, state: String, fill: com.vims.app.data.AgreementFillInput? = null): List<com.vims.app.data.AgreementPiece> {
        val pieces = c.editedAgreement?.let { stored ->
            val form = agreement.formLines(c.name)
            com.vims.app.data.AgreementBlocks.decode(stored)?.let { com.vims.app.data.AgreementBlocks.pieces(it, form) } ?: com.vims.app.data.AgreementText.pieces(stored, form)
        } ?: agreement.pieces(c.name, state, config::stateName)
        // Data v1.15 agreementPrefill: opened from an inspection (wizard / inspection screen) → filled in. Not when the company
        // uses its own uploaded agreement (the VIMS text is then only shown for reference; the upload is what gets emailed).
        // Client Nov 11: the Day-of cancellation fee comes from this company profile (viewer and PDF alike), not the inspection.
        return if (fill == null || c.uploadedAgreement != null) pieces
        else com.vims.app.data.AgreementFill.apply(pieces, config.agreementPrefill, com.vims.app.data.AgreementFill.withCompany(fill, c))
    }

    /**
     * Data v1.15 agreementPrefill: the values the agreement is filled from — a saved inspection's selections or the wizard's
     * current (unsaved) ones. Inspector = the signed-in account's full name.
     */
    fun agreementFillInput(sel: WizardSelections): com.vims.app.data.AgreementFillInput =
        com.vims.app.data.AgreementFill.input(sel, session.value?.name?.takeIf { it.isNotBlank() } ?: company.value.inspectorName, config.wizard.unitMixDefault, config.wizard.areasLocked(sel.inspType))

    /** The locked form block (read-only in Edit agreement; the same lines the viewer boxes). */
    fun agreementFormLines(): List<String> = agreement.formLines(company.value.name)

    /**
     * Editor prefill as blocks: the company's edited version (saved blocks, or an older plain-text edit split into blocks
     * with any copy of the form lines left out), else the VIMS agreement (every state, company name filled in).
     */
    fun agreementEditorBlocks(): List<com.vims.app.data.AgreementDocBlock> = company.value.let { c ->
        c.editedAgreement?.let { com.vims.app.data.AgreementBlocks.load(it, agreement.formLines(c.name)) }
            ?: com.vims.app.data.AgreementBlocks.fromVims(agreement, c.name, config::stateName)
    }

    /** Unsaved editor blocks by editor visit, kept here (not in saved instance state — they can be ~100 KB) across rotation. */
    val agreementDrafts = HashMap<String, androidx.compose.runtime.snapshots.SnapshotStateList<com.vims.app.data.AgreementEditBlock>>()

    data class AgreementPdfFile(val file: File, val pages: Int)

    /**
     * Download / Email inspection agreement: renders what the viewer shows (filled in when [fill] is given) into
     * cache/agreement/Inspection-Agreement-<Company-Name>.pdf — or …-<Client-Name>.pdf when filled for a client (data v1.15)
     * — shared via FileProvider.
     */
    suspend fun buildAgreementPdf(state: String, fill: com.vims.app.data.AgreementFillInput? = null): AgreementPdfFile? = withContext(Dispatchers.IO) {
        val c = company.value
        val dir = File(getApplication<Application>().cacheDir, "agreement")
        val f = File(dir, if (fill != null) com.vims.app.data.AgreementFill.pdfName(fill.clientName, c.name) else agreementPdfName(c.name))
        try {
            dir.listFiles()?.forEach { it.delete() } // only the latest download is kept
            AgreementPdfFile(f, com.vims.app.report.AgreementPdf(getApplication()).write(agreementPieces(c, state, fill), c.name, f))
        } catch (t: Throwable) {
            android.util.Log.e("VIMS-Agreement", "Could not build the agreement PDF", t); null
        }
    }

    /**
     * Email inspection agreement with the company's own uploaded agreement: the file unchanged, copied to cache/agreement/
     * under its uploaded name (so the client sees "Smith-Agreement.pdf", not "agreement.pdf"). Null if it isn't on the device.
     */
    suspend fun ownAgreementAttachment(): File? = withContext(Dispatchers.IO) {
        val src = ownAgreementFile()?.takeIf { it.isFile } ?: return@withContext null
        val name = company.value.agreementName.orEmpty().replace(Regex("[\\\\/:*?\"<>|\\s]+"), "-").trim('-').ifEmpty { src.name }
            .let { if (it.contains('.')) it else "$it.${src.extension}" }
        val dir = File(getApplication<Application>().cacheDir, "agreement")
        try {
            dir.listFiles()?.forEach { it.delete() }
            dir.mkdirs()
            File(dir, name).also { src.copyTo(it, overwrite = true) }
        } catch (t: Throwable) {
            android.util.Log.e("VIMS-Agreement", "Could not copy the uploaded agreement", t); null
        }
    }

    /** Save to device: copies the generated PDF to the document the user picked (ACTION_CREATE_DOCUMENT). */
    fun saveAgreementPdf(src: File, uri: Uri) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) {
            try { getApplication<Application>().contentResolver.openOutputStream(uri, "w")?.use { out -> src.inputStream().use { it.copyTo(out) } } != null } catch (_: Exception) { false }
        }
        toast(if (ok) "Saved ${src.name}" else "Could not save the PDF")
    }

    fun saveFeedbackEmail(email: String): Boolean {
        val v = email.trim()
        if (v.isEmpty() || !v.contains("@")) { toast("Enter a valid email"); return false }
        repo.updatePlatform { it.copy(feedbackEmail = v) }; toast("Feedback email saved"); return true
    }

    // Checklist admin -------------------------------------------------------

    fun saveSectionItems(name: String, high: Boolean, items: List<ItemDef>) {
        if (!isAdmin) return
        val eng = engine.value
        val custom = repo.edits.value.custom.firstOrNull { it.def.name == name }
        val shared = config.section(name)
        repo.updateEdits { e ->
            if (custom != null) e.copy(custom = e.custom.map { if (it.def.name == name) it.copy(def = if (high) it.def.copy(itemsHigh = items) else it.def.copy(items = items)) else it })
            else {
                val o = e.overrides[name] ?: SectionOverride()
                // Saving the VIMS items unchanged is not an edit (no "Edited" tag): that tier's override is dropped.
                val n = if (high) o.copy(itemsHigh = items.takeIf { it != shared?.itemsHigh && !(shared?.itemsHigh == null && it == shared?.items) })
                        else o.copy(items = items.takeIf { it != shared?.items })
                e.copy(overrides = if (n.items == null && n.itemsHigh == null) e.overrides - name else e.overrides + (name to n))
            }
        }
        if (eng.def(name) != null) toast("Checklist updated")
    }

    /**
     * Client Oct 28 — Manage checklist → Restore original (company admins). A VIMS section loses the company's item edits and
     * goes back to the VIMS default from the shared JSON; a section the company added is removed. Inspections already started
     * keep the checklist saved with them (their snapshot); only new inspections use the restored version.
     */
    fun restoreSection(name: String) {
        if (!isAdmin) return
        val custom = repo.edits.value.custom.any { it.def.name == name }
        repo.updateEdits { e -> e.copy(overrides = e.overrides - name, custom = e.custom.filterNot { it.def.name == name },
            restored = if (name in e.overrides) e.restored + name else e.restored) }
        toast(if (custom) "Removed “${com.vims.app.data.sectionTitle(name)}”" else "“${com.vims.app.data.sectionTitle(name)}” restored to the VIMS original")
    }

    /**
     * Client Oct 28 (2nd email) — "Restore selected checklists": each section is one checklist. Restores every chosen edited
     * VIMS section and removes every chosen company-added section in one write, with one toast.
     */
    fun restoreSections(names: Collection<String>) {
        if (!isAdmin || names.isEmpty()) return
        val set = names.toSet()
        repo.updateEdits { e -> e.copy(overrides = e.overrides - set, custom = e.custom.filterNot { it.def.name in set },
            restored = e.restored + set.filter { it in e.overrides }) }
        toast(if (set.size == 1) "1 checklist restored to the VIMS original" else "${set.size} checklists restored to the VIMS original")
    }

    /** Restore entire checklist to original: every item edit and every added section of the company is removed. */
    fun restoreChecklist() {
        if (!isAdmin) return
        repo.updateEdits { e -> ChecklistEdits(restored = e.restored + e.overrides.keys) }
        toast("Checklist restored to the VIMS original")
    }

    fun addCustomSection(name: String, group: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) { toast("Enter a section name"); return false }
        if (engine.value.def(n) != null) { toast("A section named “$n” already exists"); return false }
        val def = SectionDef(name = n, number = 99, photoCategories = listOf("Overview", "Concerns"),
            items = listOf(ItemDef(q = "Condition", type = "single", options = listOf("Good", "Fair", "Poor", "N/A"))))
        repo.updateEdits { it.copy(custom = it.custom + CustomSection(group, def)) }
        toast("Added “$n”")
        return true
    }

    // Subscription / inspectors / plans -------------------------------------

    fun addInspector(name: String, email: String): Boolean {
        if (!companyJoinEnabled) return false
        if (name.isBlank()) { toast("Enter a name"); return false }
        repo.updateAccount { it.copy(inspectors = it.inspectors + Inspector(UUID.randomUUID().toString(), name.trim(), email.trim()), seats = maxOf(it.seats, it.inspectors.size + 1)) }
        val period = pricing().period(account.value)
        toast("Inspector added · +${com.vims.app.util.Fmt.money(pricing().extra(period))}${com.vims.app.data.BillingPeriod.unit(period)}")
        return true
    }

    /** Inspectors → Remove (confirmed on screen; owner / admins only, never the owner or yourself). */
    fun removeInspector(inspectorId: String) {
        val ins = account.value.inspectors.firstOrNull { it.id == inspectorId } ?: return
        if (!isAdmin || ins.owner || ins.email.equals(session.value?.email, ignoreCase = true)) return
        repo.updateAccount { a ->
            val l = a.inspectors.filterNot { it.id == inspectorId }
            a.copy(inspectors = l, seats = maxOf(1, minOf(a.seats, l.size)))
        }
        toast("${ins.name} removed")
    }

    fun toggleAdmin(inspectorId: String) {
        val ins = account.value.inspectors.firstOrNull { it.id == inspectorId } ?: return
        if (ins.owner || !isAdmin) return
        repo.updateAccount { a -> a.copy(inspectors = a.inspectors.map { if (it.id == inspectorId) it.copy(admin = !it.admin) else it }) }
        toast(if (!ins.admin) "${ins.name} is now an admin" else "${ins.name} is no longer an admin")
    }

    /* Plans & pricing — VIMS master admins only (client Oct 28). Platform-level: one set of plans for every company. */

    private fun editPlans(f: (List<Plan>) -> List<Plan>) {
        if (!isPlatformOwner || !planEditingEnabled) return
        repo.updatePlatform { p -> p.copy(plans = f(p.pricing(config.subscription).plans)) }
    }

    fun setPlanPrice(planId: String, price: Double) {
        if (!isPlatformOwner) return
        editPlans { l -> l.map { if (it.id == planId) it.copy(price = price) else it } }
        pricing().plans.firstOrNull { it.id == planId }?.let { toast("${it.name} → ${com.vims.app.util.Fmt.money(price)}${it.unit ?: "/mo"}") }
    }

    fun setPlanYearly(planId: String, price: Double) {
        if (!isPlatformOwner) return
        editPlans { l -> l.map { if (it.id == planId) it.copy(priceYearly = price) else it } }
        pricing().plans.firstOrNull { it.id == planId }?.let { toast("${it.name} → ${com.vims.app.util.Fmt.money(price)}/yr") }
    }

    /** Plans & pricing → Delete (confirmed on screen). The last plan can't be deleted; companies on it fall back to the first plan left. */
    fun deletePlan(planId: String) {
        if (!isPlatformOwner) return
        val plans = pricing().plans
        val plan = plans.firstOrNull { it.id == planId } ?: return
        if (plans.size <= 1) { toast("Keep at least one plan"); return }
        editPlans { l -> l.filterNot { it.id == planId } }
        toast("Deleted “${plan.name}”")
    }

    fun setExtraRate(v: Double) {
        if (!isPlatformOwner || !planEditingEnabled) return
        repo.updatePlatform { it.copy(extraInspectorMonthly = v) }; toast("Additional inspector → ${com.vims.app.util.Fmt.money(v)}/mo")
    }

    fun setExtraYearly(v: Double) {
        if (!isPlatformOwner || !planEditingEnabled) return
        repo.updatePlatform { it.copy(extraInspectorYearly = v) }; toast("Additional inspector → ${com.vims.app.util.Fmt.money(v)}/yr")
    }

    fun addPlan(name: String, price: String, yearly: String, desc: String): Boolean {
        if (!isPlatformOwner || !planEditingEnabled) return false
        val p = com.vims.app.util.Num.parse(price)
        val y = yearly.takeIf { it.isNotBlank() }?.let { com.vims.app.util.Num.parse(it) }
        if (name.isBlank()) { toast("Enter a plan name"); return false }
        if (p == null || p < 0) { toast("Enter a valid price"); return false }
        editPlans { l -> l + Plan("plan${l.size + 1}-${System.currentTimeMillis() % 10000}", name.trim(), p, desc.trim().replace(Regex("\n{2,}"), "\n").ifEmpty { "Custom plan" }, priceYearly = y) }
        toast("Added “${name.trim()}”")
        return true
    }

    val isAdmin: Boolean get() = session.value?.role != Role.INSPECTOR

    companion object {
        /** "Inspection-Agreement-<Company-Name>.pdf" (letters and digits kept, everything else becomes "-"). */
        fun agreementPdfName(company: String): String =
            "Inspection-Agreement" + company.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').let { if (it.isEmpty()) "" else "-$it" } + ".pdf"
    }

    /** Debug-only (trial QA, `--ez trialEnded true`): the signed-in company's free look ended yesterday, no subscription. */
    fun debugEndTrial() {
        if (!com.vims.app.BuildConfig.DEBUG) return
        repo.updateAccount { it.copy(trialStartEpochDay = LocalDate.now().toEpochDay() - it.trialDays - 1) }
    }
    /** Debug-only (testers, `--ez resetDeviceTrial true`): forget this device's free-trial record, so the next new company gets a trial. */
    fun debugResetDeviceTrial() {
        if (!com.vims.app.BuildConfig.DEBUG) return
        container.deviceTrial.clear()
        toast("Device free trial reset")
    }

    /** Debug-only helper (screenshots): force an inspection's depth. */
    fun debugSetDepth(id: String, depth: String) = repo.updateInspection(id) { it.copy(selections = it.selections.copy(depth = depth)) }
    /** Debug-only helper (screenshots / QA): set an inspection's property state (docs marked as provided). */
    fun debugSetState(id: String, state: String) = repo.updateInspection(id) {
        val docs = config.stateRule(state)?.docs.orEmpty().isNotEmpty()
        it.copy(selections = it.selections.copy(state = state.uppercase(), stateDocsAck = docs, stateDocsAckAt = if (docs) System.currentTimeMillis() else null,
            sendToAgent = config.stateRule(state)?.agentCopy ?: true))
    }
    /** Debug-only helper (cover QA): set an inspection's cover from "Color|Category|Option|Style" (old "Solid" category → Solid + No picture). */
    fun debugSetCover(id: String, spec: String) = repo.updateInspection(id) {
        // "raw:" keeps the spec as given (QA: saves a pre-v1.8 "Solid" category cover to test the migration on the next launch).
        val raw = spec.startsWith("raw:")
        val p = spec.removePrefix("raw:").split("|")
        val c = CoverChoice(p.getOrNull(0).orEmpty().ifBlank { "Blue" }, p.getOrNull(1).orEmpty().ifBlank { "Activities" },
            p.getOrNull(2).orEmpty().ifBlank { CoverChoice.NO_PICTURE }, p.getOrNull(3).orEmpty().ifBlank { "Framed" })
        it.copy(cover = if (raw) c else c.normalized())
    }
    /**
     * Debug-only (form QA): answers from filesDir/debug-answers.txt (copied in with `adb shell run-as`), one per line:
     * `Section::Question=value` — single / multi values joined with " + " (countChoice "GFCI:4 + Standard:6"), other types as text (dates ISO). `Section::!done`
     * marks the section done. The file is deleted after it is applied.
     */
    fun debugApplyAnswers(id: String) {
        if (!com.vims.app.BuildConfig.DEBUG) return
        val f = File(getApplication<Application>().filesDir, "debug-answers.txt").takeIf { it.isFile } ?: return
        f.readLines().filter { "::" in it }.forEach { line ->
            val sec = line.substringBefore("::").trim(); val rest = line.substringAfter("::")
            if (rest.trim() == "!done") { saveSection(id, sec); return@forEach }
            val q = rest.substringBefore("=").trim(); val v = rest.substringAfter("=", "").trim()
            val def = sectionDef(id, sec) ?: return@forEach
            val (key, item) = ChecklistEngine.keyed(ChecklistEngine.itemsFor(def, bundle(id)?.inspection?.selections?.depth ?: "standard")).firstOrNull { it.first != null && it.second.q == q } ?: return@forEach
            // countChoice (data v1.13): "GFCI:4 + Standard:6" / "GFCI" / "None" — applied through the same tap / count rules as the UI.
            if (item.isCountChoice) {
                editSection(id, sec) { a0 -> v.split(" + ").map { it.trim() }.filter { it.isNotEmpty() }.fold(a0) { a, part ->
                    val o = part.substringBefore(":").trim(); val n = part.substringAfter(":", "").trim()
                    val t = if (o in a.countSelected(key!!)) a else com.vims.app.data.CountChoice.tap(a, key, item, o)
                    if (n.isEmpty()) t else com.vims.app.data.CountChoice.setCount(t, key, item, o, n)
                } }
                return@forEach
            }
            editSection(id, sec) { a -> if (item.isChoice) a.copy(values = a.values + (key!! to v.split(" + ").map { it.trim() }.filter { it.isNotEmpty() })) else a.copy(inputs = a.inputs + (key!! to v)) }
        }
        f.delete()
    }

    /** Debug-only helper (cover QA): set an inspection's type (e.g. Texas, 4 Point Inspection) to pick the report layout. */
    fun debugSetInspType(id: String, type: String) = repo.updateInspection(id) { it.copy(selections = it.selections.copy(inspType = type)) }
    suspend fun debugSignIn() {
        if (session.value != null) return
        val r = container.auth.signIn(com.vims.app.demo.DemoSeed.DEMO_EMAIL, com.vims.app.demo.DemoSeed.DEMO_PASSWORD)
        if (r is AuthResult.Success) repo.activate(r.session)
    }
}
