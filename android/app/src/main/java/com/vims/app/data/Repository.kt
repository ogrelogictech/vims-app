package com.vims.app.data

import com.vims.app.data.db.AnswerEntity
import com.vims.app.data.db.FindingEntity
import com.vims.app.data.db.InspectionEntity
import com.vims.app.data.db.KvEntity
import com.vims.app.data.db.PhotoEntity
import com.vims.app.data.db.VimsDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/**
 * Offline-first local store scoped to the signed-in user. After [activate] the StateFlows hold ONLY that user's
 * inspections and that user's company (profile, plans, inspectors, subscription, checklist edits); signing out
 * clears them. Writes update memory immediately and are persisted to Room in order on a background thread.
 */
interface VimsRepository {
    val root: File
    val session: StateFlow<Session?>
    val account: StateFlow<AccountState>
    val company: StateFlow<CompanyProfile>
    val settings: StateFlow<AppSettings>
    val edits: StateFlow<ChecklistEdits>
    val inspections: StateFlow<Map<String, InspectionBundle>>
    /** Platform-level settings (not scoped to a user or company). */
    val platform: StateFlow<PlatformSettings>
    fun updatePlatform(f: (PlatformSettings) -> PlatformSettings)

    /** Loads the user's + company's data (or clears everything for null). `persist` remembers it for the next launch. */
    suspend fun activate(session: Session?, persist: Boolean = true)

    fun updateAccount(f: (AccountState) -> AccountState)
    fun updateCompany(f: (CompanyProfile) -> CompanyProfile)
    fun updateSettings(f: (AppSettings) -> AppSettings)
    fun updateEdits(f: (ChecklistEdits) -> ChecklistEdits)

    fun putBundle(bundle: InspectionBundle)
    fun updateInspection(id: String, f: (Inspection) -> Inspection)
    fun updateAnswers(id: String, section: String, f: (SectionAnswers) -> SectionAnswers)
    fun updatePhotos(id: String, f: (List<Photo>) -> List<Photo>)
    fun updateFindings(id: String, f: (List<Finding>) -> List<Finding>)
    fun updateDefs(id: String, defs: Map<String, SectionDef>)

    /** vims/users/<userId>/inspections/<id> */
    fun inspectionDir(id: String): File
    /** vims/companies/<companyId> (logo, agreement) */
    fun companyDir(): File
    fun photoFile(photo: Photo): File = File(root.parentFile, photo.file)
    /** Company members' profile photos by lowercased email (for the Inspectors list); includes the signed-in user. */
    val memberPhotos: StateFlow<Map<String, String>>
    /** Lowercased emails of the company's accounts on this device (users rows, unlike the inspectors list). */
    val memberEmails: StateFlow<Set<String>>
    /** Shared support.ownerCode was entered: the signed-in account is verified from now on, on this device. */
    suspend fun verifyOwner()
    /** The signed-in user's own profile photo (relative to filesDir), or null → initials. */
    val userPhoto: StateFlow<String?>
    fun setUserPhoto(relative: String?)
    /**
     * Deletes one of the signed-in inspector's own inspections from this device: the Room rows (answers, photos, findings)
     * and its files (vims/users/<userId>/inspections/<id>/ — photos/ and report/). Returns false when it isn't theirs.
     */
    suspend fun deleteInspection(id: String): Boolean
    /** Deletes the signed-in user (and, for a sole owner, the company). Returns an error message when blocked. */
    suspend fun deleteAccount(): String?

    /** Records the signed-in user's EULA acceptance. */
    suspend fun acceptEula(version: String)
    /** Waits until every queued write has reached the database (tests / sign-out). */
    suspend fun flush()
}

@OptIn(ExperimentalCoroutinesApi::class)
class RoomRepository(
    filesDir: File, private val dao: VimsDao, private val owners: PlatformOwners = PlatformOwners(emptyList()),
    /** Current checklist sections, for [ChecklistEngine.upgradePickers] on stored snapshots. */
    private val currentSections: List<SectionDef> = emptyList(),
    /** Frozen v1.12.0 lists of the sections changed by v1.13.0 ([ChecklistLoader.loadLegacy]). */
    private val legacySections: Map<String, SectionDef> = emptyMap(),
    /** Shared checklist data, for [ChecklistEngine.addNotesGroups] (data v1.14 Planned Maintenance) on stored inspections. */
    private val config: ChecklistConfig? = null,
    /** Frozen v1.27.1 lists of the sections changed by v1.28.0 ([ChecklistLoader.loadNov30Legacy], client Nov 30). */
    private val nov30Sections: Map<String, SectionDef> = emptyMap(),
    /** Frozen v1.28.2 lists of the sections changed by v1.29.0 ([ChecklistLoader.loadDec2Legacy], client Dec 2). */
    private val dec2Sections: Map<String, SectionDef> = emptyMap(),
) : VimsRepository {
    override val root: File = File(filesDir, "vims").apply { mkdirs() }
    private val json = ChecklistLoader.json
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val io = CoroutineScope(SupervisorJob() + writer)

    private val _session = MutableStateFlow<Session?>(null)
    private val _account = MutableStateFlow(AccountState())
    private val _company = MutableStateFlow(CompanyProfile())
    private val _settings = MutableStateFlow(AppSettings())
    private val _edits = MutableStateFlow(ChecklistEdits())
    private val _inspections = MutableStateFlow<Map<String, InspectionBundle>>(emptyMap())
    private val _platform = MutableStateFlow(PlatformSettings())
    private val _memberPhotos = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _userPhoto = MutableStateFlow<String?>(null)
    private val _memberEmails = MutableStateFlow<Set<String>>(emptySet())
    override val memberEmails = _memberEmails.asStateFlow()
    override val memberPhotos = _memberPhotos.asStateFlow()
    override val userPhoto = _userPhoto.asStateFlow()

    override val session = _session.asStateFlow()
    override val account = _account.asStateFlow()
    override val company = _company.asStateFlow()
    override val settings = _settings.asStateFlow()
    override val edits = _edits.asStateFlow()
    override val inspections = _inspections.asStateFlow()
    override val platform = _platform.asStateFlow()

    /**
     * Loads platform settings from the kv table, seeding them from the shared JSON defaults the first time. Stored addresses
     * that still equal an old shipped default ([replaced], data v1.9.2) move to the current default and are written back.
     */
    suspend fun loadPlatform(defaults: PlatformSettings, replaced: ReplacedDefaultsDef = ReplacedDefaultsDef()) = withContext(writer) {
        val stored = dao.kv(KEY_PLATFORM)?.let { dec(PlatformSettings.serializer(), it, defaults) }
        val value = stored?.replacingOldDefaults(defaults, replaced) ?: defaults
        if (value != stored) dao.putKv(KvEntity(KEY_PLATFORM, enc(PlatformSettings.serializer(), value)))
        _platform.value = value
    }

    override fun updatePlatform(f: (PlatformSettings) -> PlatformSettings) {
        if (_session.value?.platformOwner != true) return // only the VIMS platform owner may change these
        _platform.update(f); val v = enc(PlatformSettings.serializer(), _platform.value); write { dao.putKv(KvEntity(KEY_PLATFORM, v)) }
    }

    private val defsSer = MapSerializer(String.serializer(), SectionDef.serializer())
    private fun <T> enc(ser: KSerializer<T>, v: T) = json.encodeToString(ser, v)
    private fun <T> dec(ser: KSerializer<T>, s: String, fallback: T): T = try { json.decodeFromString(ser, s) } catch (_: Exception) { fallback }

    private val uid get() = _session.value?.userId
    private val cid get() = _session.value?.companyId

    override suspend fun activate(session: Session?, persist: Boolean) = withContext(writer) {
        if (session == null) {
            if (persist) dao.deleteKv(KEY_SESSION)
            clearMemory()
            return@withContext
        }
        val user = dao.user(session.userId)
        val co = dao.company(session.companyId)
        if (user == null || co == null) { clearMemory(); return@withContext }
        // Shared support.ownerCode: a platformOwners email is a normal user until the code was entered once for this account on this
        // device ([verifyOwner]). platformOwner on the session means verified, so every owner check everywhere respects it.
        // TODO(backend): the platform-owner flag comes from the server.
        val acct = dec(AccountState.serializer(), co.accountJson, AccountState())
        // The role always follows the company's inspectors list (Make admin / Make owner), also for a session restored at launch.
        @Suppress("NAME_SHADOWING") val session = session.copy(platformOwner = owners.isOwner(user.email) && dao.kv(ownerKey(user.id)) != null, eulaVersion = user.eulaVersion, role = roleIn(acct, session.email, session.role))
        val ins = dao.inspectionsFor(user.id)
        val answers = dao.answersFor(user.id).groupBy { it.inspectionId }
        val photos = dao.photosFor(user.id).groupBy { it.inspectionId }
        val findings = dao.findingsFor(user.id).groupBy { it.inspectionId }
        val migrated = linkedMapOf<String, Inspection>()
        val migratedDefs = linkedMapOf<String, Map<String, SectionDef>>()
        val migratedAnswers = linkedMapOf<String, Map<String, SectionAnswers>>()
        val repairedFindings = linkedMapOf<String, List<Finding>>()
        // Sections the company admin edited (Manage checklist), added, or edited and later restored (client Oct 28) never get
        // data-added items merged in (admin edits apply to new inspections only; started inspections keep their checklist).
        val storedEdits = dec(ChecklistEdits.serializer(), co.editsJson, ChecklistEdits())
        val noMerge = storedEdits.let { ed -> ed.overrides.keys + ed.custom.map { it.def.name } + ed.restored }
        // Data v1.12: overrides saved under a renamed item's old label take the new label (in memory; written with the next edit).
        val edits = ChecklistEngine.upgradeEdits(storedEdits, currentSections)
        val notesEngine = config?.let { ChecklistEngine(it, edits) }
        val bundles = ins.mapNotNull { e ->
            var insp = try { json.decodeFromString(Inspection.serializer(), e.json) } catch (_: Exception) { return@mapNotNull null }
            // Client Oct 17: covers saved with the old "Solid" category become style Solid + No picture (written back below).
            if (insp.cover.isLegacySolid) { insp = insp.copy(cover = insp.cover.normalized()); migrated[insp.id] = insp }
            var stored = dec(defsSer, e.defsJson, emptyMap())
            // Data v1.14 (client Oct 30): a not-yet-reported standard-layout inspection gets the blank "Planned Maintenance"
            // group before Summary and its section's definition in the STORED snapshot (written back below, so it stays after
            // the report is generated). Nothing else in the stored layout / snapshot / answers changes; the in-memory upgrades
            // below (incl. the v0.25.0 legacy receptacle lists) run on the stored snapshot exactly as before.
            if (config != null && notesEngine != null) ChecklistEngine.addNotesGroups(insp, stored, config, notesEngine::def)?.let { (i, d) ->
                insp = i; stored = d; migrated[i.id] = i; migratedDefs[i.id] = d
            }
            var saved = answers[e.id].orEmpty().associate { it.section to dec(SectionAnswers.serializer(), it.json, SectionAnswers()) }
            // Client Nov 30 (data v1.28.0): a not-yet-reported inspection whose saved checklist is an unedited 0.40.x one gets the
            // client's renamed / retyped / removed questions, and its old answers carried over (`_nov30About`). Written back once
            // (defs + the changed sections' answers; old answer keys are kept), so it stays after the report is generated.
            // Reported inspections keep the checklist their report was made from.
            if (insp.status != InspStatus.DONE) ChecklistEngine.nov30Upgrade(stored, currentSections, nov30Sections, noMerge)?.let { d ->
                val moved = ChecklistEngine.nov30Answers(stored, d, saved)
                saved = saved + moved
                stored = d; migratedDefs[insp.id] = d
                if (moved.isNotEmpty()) migratedAnswers[insp.id] = moved
            }
            // Client Dec 2 (data v1.29.0), the same way: an unedited 0.41.x Roof / Attic list takes the v1.29.0 order and lines (Roof
            // install / age / remaining life moved up; Attic 'Sheathing type' + 'Roof Sheathing Condition'), and the moved answers follow
            // (`_dec2About`: an old 'Roof sheathing' answer lands on 'Roof sheathing condition', never on 'Sheathing type'). Written back once.
            if (insp.status != InspStatus.DONE) ChecklistEngine.dec2Upgrade(stored, currentSections, dec2Sections, noMerge)?.let { d ->
                val moved = ChecklistEngine.dec2Answers(stored, d, saved)
                saved = saved + moved
                stored = d; migratedDefs[insp.id] = d
                if (moved.isNotEmpty()) migratedAnswers[insp.id] = migratedAnswers[insp.id].orEmpty() + moved
            }
            // Then the moved Roof / Attic answers sit under their new keys only (old keys removed, a newer answer never overwritten).
            if (insp.status != InspStatus.DONE) ChecklistEngine.dec2MoveAnswers(stored, saved).takeIf { it.isNotEmpty() }?.let { moved ->
                saved = saved + moved
                migratedAnswers[insp.id] = migratedAnswers[insp.id].orEmpty() + moved
            }
            val defs = ChecklistEngine.upgradePickers(stored, currentSections, noMerge, legacySections)
            InspectionBundle(
                inspection = insp,
                // Data v1.9.1: answers of a split item (Meth "Test date and time") move to its new items, in memory; they are
                // written with the section's next edit.
                answers = ChecklistEngine.upgradeAnswers(defs, saved),
                photos = photos[e.id].orEmpty().mapNotNull { p -> try { json.decodeFromString(Photo.serializer(), p.json) } catch (_: Exception) { null } },
                findings = findings[e.id].orEmpty().mapNotNull { f -> try { json.decodeFromString(Finding.serializer(), f.json) } catch (_: Exception) { null } }
                    // Client Nov 30: a photo flagged again under 0.40.x kept its old finding too; only its newest stays (written back).
                    .let { l -> Findings.withoutSuperseded(l)?.also { fixed -> repairedFindings[insp.id] = fixed } ?: l },
                defs = defs,
            )
        }.associateBy { it.id }
        _company.value = dec(CompanyProfile.serializer(), co.profileJson, CompanyProfile()).copy(agreementText = co.agreementText, agreementEditedAt = co.agreementEditedAt)
        _account.value = acct
        _edits.value = edits
        _settings.value = dec(AppSettings.serializer(), user.settingsJson, AppSettings()).let { st ->
            if (!st.defaultCover.isLegacySolid) st else st.copy(defaultCover = st.defaultCover.normalized()).also { dao.updateUserSettings(user.id, enc(AppSettings.serializer(), it)) }
        }
        migrated.values.forEach { i -> dao.updateInspectionJson(i.id, user.id, enc(Inspection.serializer(), i), System.currentTimeMillis()) }
        migratedDefs.forEach { (id, d) -> dao.updateDefs(id, user.id, enc(defsSer, d)) }
        repairedFindings.forEach { (id, l) -> dao.replaceFindings(id, user.id, l.mapIndexed { i, x -> FindingEntity(x.id, id, user.id, i, enc(Finding.serializer(), x)) }) }
        if (repairedFindings.isNotEmpty()) android.util.Log.i("VIMS-Findings", "Superseded photo findings removed in ${repairedFindings.size} inspection(s)")
        migratedAnswers.forEach { (id, m) -> dao.upsertAnswers(m.map { (sec, a) -> AnswerEntity(id, sec, user.id, enc(SectionAnswers.serializer(), a)) }) }
        if (migratedDefs.isNotEmpty()) android.util.Log.i("VIMS-Checklist", "Checklist updated for ${migratedDefs.size} inspection(s) (Planned Maintenance / Nov 30 / Dec 2), answers carried in ${migratedAnswers.size}")
        _inspections.value = bundles
        _userPhoto.value = user.photoFile
        val members = dao.usersInCompany(co.id)
        _memberPhotos.value = members.mapNotNull { u -> u.photoFile?.let { u.email.lowercase() to it } }.toMap()
        _memberEmails.value = members.map { it.email.lowercase() }.toSet()
        _session.value = session
        if (persist) dao.putKv(KvEntity(KEY_SESSION, enc(Session.serializer(), session)))
        if (com.vims.app.BuildConfig.DEBUG) android.util.Log.i("VIMS-Session", "activate ${session.email} role=${session.role} masterAdmin=${session.platformOwner}")
    }

    private fun clearMemory() {
        _session.value = null
        _userPhoto.value = null; _memberPhotos.value = emptyMap(); _memberEmails.value = emptySet()
        _inspections.value = emptyMap()
        _account.value = AccountState(); _company.value = CompanyProfile(); _settings.value = AppSettings(); _edits.value = ChecklistEdits()
    }

    /** Restores the last session (app start). */
    suspend fun restore(): Session? {
        val raw = withContext(writer) { dao.kv(KEY_SESSION) } ?: return null
        val s = try { json.decodeFromString(Session.serializer(), raw) } catch (_: Exception) { return null }
        activate(s)
        return _session.value
    }

    override suspend fun flush() { withContext(writer) {} }

    override suspend fun verifyOwner() = withContext(writer) {
        val s = _session.value ?: return@withContext
        if (!owners.isOwner(s.email)) return@withContext
        // A kv row needs no Room migration, and a deleted and re-created account (a new user id) starts unverified.
        dao.putKv(KvEntity(ownerKey(s.userId), s.email))
        val n = s.copy(platformOwner = true)
        _session.value = n
        dao.putKv(KvEntity(KEY_SESSION, enc(Session.serializer(), n)))
    }

    override fun setUserPhoto(relative: String?) {
        val s = _session.value ?: return
        _userPhoto.value = relative
        _memberPhotos.update { m -> if (relative == null) m - s.email.lowercase() else m + (s.email.lowercase() to relative) }
        write { dao.updateUserPhoto(s.userId, relative) }
    }

    override suspend fun deleteAccount(): String? = withContext(writer) {
        val s = _session.value ?: return@withContext "Not signed in"
        val others = dao.usersInCompany(s.companyId).filter { it.id != s.userId }
        val acct = _account.value
        val isOwner = acct.inspectors.firstOrNull { it.email.equals(s.email, true) }?.owner == true || s.role == Role.OWNER
        if (isOwner && others.isNotEmpty()) return@withContext "Make another admin the owner first (Inspectors → Make owner)."
        dao.deleteInspectionsOf(s.userId) // answers, photos, findings cascade
        dao.deleteKv(ownerKey(s.userId))
        File(root, "users/${s.userId}").deleteRecursively()
        if (isOwner) {
            // Sole owner: the company goes too (its users row cascades). A store subscription stays with the Google account (shared deleteAccount).
            dao.deleteCompany(s.companyId)
            File(root, "companies/${s.companyId}").deleteRecursively()
        } else {
            dao.deleteUser(s.userId)
            val updated = acct.copy(inspectors = acct.inspectors.filterNot { it.email.equals(s.email, true) })
            dao.updateCompanyAccount(s.companyId, enc(AccountState.serializer(), updated))
        }
        dao.deleteKv(KEY_SESSION)
        clearMemory()
        null
    }

    override suspend fun deleteInspection(id: String): Boolean {
        val u = uid ?: return false
        // Only the inspector who owns it: the in-memory map holds the signed-in user's inspections only, and the DAO
        // deletes by (id, userId). TODO(backend): once the VIMS server is live, reports are retained server-side
        // (reports 3 years, agreements 5 years), so deleting here only frees space on this device.
        val b = _inspections.value[id] ?: return false
        _inspections.update { it - id }
        // On the serial writer, so every write already queued for this inspection lands first and nothing re-creates it.
        return withContext(writer) {
            val ok = dao.deleteInspection(id, u)
            val userDir = File(root, "users/$u").canonicalFile
            fun inUserDir(f: File) = f.canonicalFile.let { it.path.startsWith(userDir.path + File.separator) }
            // Files referenced from the data (photos, generated report) — normally inside the folder below.
            (b.photos.map { photoFile(it) } + listOfNotNull(b.inspection.reportFile?.let { File(root.parentFile, it) }))
                .filter { inUserDir(it) }.forEach { it.delete() }
            File(userDir, "inspections/$id").takeIf { inUserDir(it) }?.deleteRecursively()
            ok
        }
    }

    override suspend fun acceptEula(version: String) = withContext(writer) {
        val s = _session.value ?: return@withContext
        dao.acceptEula(s.userId, version, System.currentTimeMillis())
        val n = s.copy(eulaVersion = version)
        _session.value = n
        dao.putKv(KvEntity(KEY_SESSION, enc(Session.serializer(), n)))
    }

    private fun write(block: suspend () -> Unit) { io.launch { block() } }

    override fun updateAccount(f: (AccountState) -> AccountState) {
        val c = cid ?: return; _account.update(f); val v = enc(AccountState.serializer(), _account.value); write { dao.updateCompanyAccount(c, v) }
        // Make admin / Make owner on the signed-in user's own row (or a transfer away from them) changes their role right away.
        _session.value?.let { s ->
            val role = roleIn(_account.value, s.email, s.role)
            if (role != s.role) { val n = s.copy(role = role); _session.value = n; write { dao.putKv(KvEntity(KEY_SESSION, enc(Session.serializer(), n))) } }
        }
    }

    /** Owner / Admin / Inspector from the company's inspectors list; [fallback] when the user isn't on it. */
    private fun roleIn(a: AccountState, email: String, fallback: Role): Role {
        val me = a.inspectors.firstOrNull { it.email.equals(email, ignoreCase = true) } ?: return fallback
        return when { me.owner -> Role.OWNER; me.admin -> Role.ADMIN; else -> Role.INSPECTOR }
    }
    override fun updateCompany(f: (CompanyProfile) -> CompanyProfile) {
        val c = cid ?: return; _company.update(f); val p = _company.value; val v = enc(CompanyProfile.serializer(), p)
        // The edited agreement lives in its own columns (not in profileJson). TODO(backend): sync the edited agreement to the server.
        write { dao.updateCompanyRecord(c, v, p.agreementText, p.agreementEditedAt) }
    }
    override fun updateSettings(f: (AppSettings) -> AppSettings) {
        val u = uid ?: return; _settings.update(f); val v = enc(AppSettings.serializer(), _settings.value); write { dao.updateUserSettings(u, v) }
    }
    override fun updateEdits(f: (ChecklistEdits) -> ChecklistEdits) {
        val c = cid ?: return; _edits.update(f); val v = enc(ChecklistEdits.serializer(), _edits.value); write { dao.updateCompanyEdits(c, v) }
    }

    override fun inspectionDir(id: String): File = File(root, "users/${uid ?: "_"}/inspections/$id").apply { mkdirs() }
    override fun companyDir(): File = File(root, "companies/${cid ?: "_"}").apply { mkdirs() }

    private fun entities(b: InspectionBundle, userId: String, companyId: String) = Triple(
        InspectionEntity(b.id, userId, companyId, enc(Inspection.serializer(), b.inspection), enc(defsSer, b.defs), System.currentTimeMillis()),
        b.answers.map { (sec, a) -> AnswerEntity(b.id, sec, userId, enc(SectionAnswers.serializer(), a)) },
        b.photos.mapIndexed { i, p -> PhotoEntity(p.id, b.id, userId, i, enc(Photo.serializer(), p)) } to
            b.findings.mapIndexed { i, f -> FindingEntity(f.id, b.id, userId, i, enc(Finding.serializer(), f)) },
    )

    override fun putBundle(bundle: InspectionBundle) {
        val u = uid ?: return; val c = cid ?: return
        _inspections.update { it + (bundle.id to bundle) }
        val (i, a, pf) = entities(bundle, u, c)
        write { dao.putBundle(i, a, pf.first, pf.second) }
    }

    private fun mutate(id: String, f: (InspectionBundle) -> InspectionBundle): InspectionBundle? {
        var out: InspectionBundle? = null
        _inspections.update { map -> val b = map[id] ?: return@update map; val n = f(b); out = n; map + (id to n) }
        return out
    }

    override fun updateInspection(id: String, f: (Inspection) -> Inspection) {
        val u = uid ?: return
        mutate(id) { it.copy(inspection = f(it.inspection)) }?.let { b -> val v = enc(Inspection.serializer(), b.inspection); write { dao.updateInspectionJson(id, u, v, System.currentTimeMillis()) } }
    }

    override fun updateAnswers(id: String, section: String, f: (SectionAnswers) -> SectionAnswers) {
        val u = uid ?: return
        mutate(id) { b -> b.copy(answers = b.answers + (section to f(b.answers[section] ?: SectionAnswers()))) }
            ?.let { b -> val v = enc(SectionAnswers.serializer(), b.answers.getValue(section)); write { dao.upsertAnswer(AnswerEntity(id, section, u, v)) } }
    }

    override fun updatePhotos(id: String, f: (List<Photo>) -> List<Photo>) {
        val u = uid ?: return
        mutate(id) { it.copy(photos = f(it.photos)) }?.let { b ->
            val rows = b.photos.mapIndexed { i, p -> PhotoEntity(p.id, id, u, i, enc(Photo.serializer(), p)) }
            write { dao.replacePhotos(id, u, rows) }
        }
    }

    override fun updateFindings(id: String, f: (List<Finding>) -> List<Finding>) {
        val u = uid ?: return
        mutate(id) { it.copy(findings = f(it.findings)) }?.let { b ->
            val rows = b.findings.mapIndexed { i, x -> FindingEntity(x.id, id, u, i, enc(Finding.serializer(), x)) }
            write { dao.replaceFindings(id, u, rows) }
        }
    }

    override fun updateDefs(id: String, defs: Map<String, SectionDef>) {
        val u = uid ?: return
        mutate(id) { it.copy(defs = defs) }?.let { b -> val v = enc(defsSer, b.defs); write { dao.updateDefs(id, u, v) } }
    }

    companion object {
        const val KEY_SESSION = "session"; const val KEY_PLATFORM = "platformSettings"
        fun ownerKey(userId: String) = "ownerVerified.$userId"
    }
}

/**
 * VIMS platform owners (system admins) = `support.platformOwners` in vims-checklists.json (data v1.5), matched
 * case-insensitively on the trimmed email. Several addresses are allowed so there are always at least two system admins.
 * No password is stored or seeded for them: the owner creates an account / signs in with that email and their own
 * password, and is a "Master admin" (client Oct 28): a Master admin section in the side menu and Settings with Plans &
 * pricing, Report quality copy (BCC) and Feedback & support, plus a Master admin badge. Only the exact addresses count —
 * another domain (masteradmin@vimsinspection.com) is not an owner. This class only matches the email: shared support.ownerCode makes
 * such an account a normal user until the code is entered ([Session.platformOwner] = matched and verified).
 * TODO(backend): the server owns this list and sends the flag with the session.
 */
class PlatformOwners(emails: List<String>) {
    private val set: Set<String> = emails.map { it.trim().lowercase(java.util.Locale.US) }.filter { it.isNotEmpty() }.toSet()
    fun isOwner(email: String): Boolean = email.trim().lowercase(java.util.Locale.US) in set
}
