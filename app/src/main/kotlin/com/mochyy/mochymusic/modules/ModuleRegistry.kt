// every module mochy has: built in, installed as its own app, added from a link or from a zip (a look, or code of its own), with each one's switch and choices

package com.mochyy.mochymusic.modules

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.mochyy.mochymusic.constants.EnableMonochromeBackendKey
import com.mochyy.mochymusic.eq.mixer.ModuleProcessors
import com.mochyy.mochymusic.lyrics.LyricsProviderRegistry
import com.mochyy.mochymusic.lyrics.ModuleLyricsProvider
import com.mochyy.mochymusic.module.AccountState
import com.mochyy.mochymusic.module.HttpRequest
import com.mochyy.mochymusic.module.HttpResponse
import com.mochyy.mochymusic.module.LookModule
import com.mochyy.mochymusic.module.LyricsModule
import com.mochyy.mochymusic.module.MODULE_API_VERSION
import com.mochyy.mochymusic.module.MetadataModule
import com.mochyy.mochymusic.module.MochyModule
import com.mochyy.mochymusic.module.ModuleArt
import com.mochyy.mochymusic.module.ModuleFeature
import com.mochyy.mochymusic.module.ModuleField
import com.mochyy.mochymusic.module.ModuleFields
import com.mochyy.mochymusic.module.ModuleHost
import com.mochyy.mochymusic.module.ModuleStorage
import com.mochyy.mochymusic.module.applemusic.AppleMusicModule
import com.mochyy.mochymusic.module.bridge.BridgedModule
import com.mochyy.mochymusic.module.jiosaavn.JioSaavnModule
import com.mochyy.mochymusic.module.soundcloud.SoundCloudModule
import com.mochyy.mochymusic.module.monochrome.MonochromeModule
import com.mochyy.mochymusic.modules.code.CodeModules
import com.mochyy.mochymusic.modules.code.CodeSkinModule
import com.mochyy.mochymusic.modules.local.LocalModule
import com.mochyy.mochymusic.modules.security.ModuleSanitizer
import com.mochyy.mochymusic.modules.security.ModuleUrlGuard
import com.mochyy.mochymusic.modules.security.SecretGuard
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.modules.skin.LookValues
import com.mochyy.mochymusic.modules.skin.ModuleMenu
import com.mochyy.mochymusic.modules.skin.ModuleSkin
import com.mochyy.mochymusic.modules.skin.SkinFiles
import com.mochyy.mochymusic.modules.skin.SkinGlass
import com.mochyy.mochymusic.modules.skin.SkinParts
import com.mochyy.mochymusic.modules.skin.SkinSource
import com.mochyy.mochymusic.modules.web.FieldRange
import com.mochyy.mochymusic.modules.web.FieldRanges
import com.mochyy.mochymusic.modules.web.WebModule
import com.mochyy.mochymusic.modules.web.WebModuleManifest
import com.mochyy.mochymusic.utils.SecretVault
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import dagger.hilt.android.qualifiers.ApplicationContext
import dalvik.system.PathClassLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** where a module came from, for its page and for whether it can be removed */
sealed interface ModuleOrigin {
    data object BuiltIn : ModuleOrigin
    data class App(val packageName: String) : ModuleOrigin
    data class Web(val base: String) : ModuleOrigin
    data class File(val fileName: String) : ModuleOrigin
    /** a zip that brought code of its own, signed with mochy's key */
    data class Code(val fileName: String) : ModuleOrigin
}

/** a module as the settings show it */
data class ModuleEntry(
    val module: MochyModule,
    val origin: ModuleOrigin,
    val enabled: Boolean,
    /** choice id to the option picked; a choice not in here is on its first option */
    val picks: Map<String, String>,
    val account: AccountState,
    /** the module's own settings, and what each one is set to now */
    val fields: List<ModuleField> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    /** when it was added, null for built-in ones and ones added before mochy kept the date */
    val addedAt: Long? = null,
    /** when this copy went in: every update moves it, unlike [addedAt], so the store can tell a newer zip from this one */
    val installedAt: Long? = null,
    /** the github project or link it can update from, null for one added from a file */
    val source: ModuleSource? = null,
    /** a newer copy waiting at [source] */
    val update: ModuleUpdate? = null,
    /** when [source] was last asked for a newer copy */
    val checkedAt: Long? = null,
    /** the name of a look above this one that takes some of what it brings, null when nothing of it is covered */
    val coveredBy: String? = null,
    /** the settings drawn as sliders, with their ends */
    val ranges: Map<String, FieldRange> = emptyMap(),
) {
    val id: String get() = module.info.id

    val icon: String? get() = safeArt((module as? ModuleArt)?.icon)

    val banner: String? get() = safeArt((module as? ModuleArt)?.banner)

    // a module's picture is a file inside its own folder or an https link, never anything else
    private fun safeArt(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.startsWith("/")) {
            val path = runCatching { File(value).canonicalPath }.getOrNull() ?: return null
            return path.takeIf { "/module_files/" in it || "/module_data/" in it }
        }
        return value.takeIf(ModuleUrlGuard::isSafeRemoteUrl)
    }

    /** switched on and, when it needs an account, signed in: only then does anything it adds show up */
    val active: Boolean get() = enabled && account is AccountState.SignedIn

    fun adds(feature: ModuleFeature): Boolean = feature in module.adds
}

@Singleton
class ModuleRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
    /** where the mixer finds the effects modules bring */
    private val processors: ModuleProcessors,
) {
    // the same file the switches always lived in, so nobody's choices are lost
    private val prefs = context.getSharedPreferences("source_modules", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val looks = ModuleLooks(context)
    private val updates by lazy { ModuleUpdates(prefs, sandboxClient) }

    private val client by lazy {
        OkHttpClient.Builder()
            .dispatcher(com.mochyy.mochymusic.utils.AppProxy.dispatcher)
            .connectionPool(com.mochyy.mochymusic.utils.AppProxy.connectionPool)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    // locked-down client for modules: no localhost/lan, no cookies, manual redirect checks
    private val sandboxClient by lazy { ModuleUrlGuard.buildSandboxedClient(client) }

    @Volatile
    private var loaded: List<Pair<MochyModule, ModuleOrigin>>? = null

    private val modules: List<Pair<MochyModule, ModuleOrigin>>
        get() = loaded ?: synchronized(this) { loaded ?: load().also { loaded = it } }

    private val _entries = MutableStateFlow<List<ModuleEntry>>(emptyList())

    /** filled by [refresh]; the settings call it when they open */
    val entries: StateFlow<List<ModuleEntry>> = _entries.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** false until the first pass is in, so a page can show a stand-in instead of an empty list */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    // one pass at a time, and only one waiting: a switch flipped on the settings page just queues the work, and ten
    // quick flips cost one rebuild. Before this, every flip read every module's account state on the drawing thread.
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    // one module's settings reach it in the order they were made, whichever thread is handing them over
    private val fieldLock = Any()

    init {
        // the module player picked last time, kept here beside the switches
        ActiveSkin.restorePick(prefs.getString(PlayerPickKey, null).orEmpty())
        ActiveSkin.onPick = { key -> prefs.edit { putString(PlayerPickKey, key) } }
        scope.launch {
            for (ignored in refreshes) {
                // one bad module must not stop the list from ever loading again, so a failed pass is logged and the
                // collector keeps waiting for the next one
                runCatching { buildEntries() }.onFailure { Timber.tag(Tag).e(it, "Couldn't rebuild the module list") }
            }
        }
        // lyrics modules have to be in the lyrics sources before the first song asks for lyrics
        refresh()
    }

    fun module(id: String): MochyModule? = modules.firstOrNull { it.first.info.id == id }?.first

    fun all(): List<MochyModule> = modules.map { it.first }

    // youtube starts on, modules start off until they're turned on (or signed in to)
    fun isEnabled(id: String): Boolean = prefs.getBoolean("enabled_$id", id == SourceModules.YouTubeId)

    /** Observe the switch, independently of the module's account or server status. */
    fun observeEnabled(id: String) = entries
        .map { isEnabled(id) }
        .distinctUntilChanged()

    // a code module is someone else's code running inside mochy, so the sheet warns once before it is turned on
    fun hasAcknowledgedScriptWarning(id: String): Boolean = prefs.getBoolean("script_warn_ack_$id", false)

    fun acknowledgeScriptWarning(id: String) {
        prefs.edit { putBoolean("script_warn_ack_$id", true) }
    }

    fun setEnabled(id: String, on: Boolean) {
        prefs.edit { putBoolean("enabled_$id", on) }
        // the switch is a tap on the settings page, so the module's own calls and the rebuild go to the io scope: a
        // code module's reactivate, look or account state can take as long as it likes without freezing the page
        scope.launch {
            val module = module(id)
            if (on && module is SoundCloudModule) module.reactivate()
            // a look turned on goes to the top of the looks, so what it brings shows over the others straight away, its first player included
            if (on && module != null && (module as? SkinSource)?.skin?.players?.isNotEmpty() == true) ActiveSkin.pick("$id/")
            if (on && module != null && restyles(module)) raise(id) else refresh()
        }
    }

    /** puts a look above the others, so its settings, player, font and glass win where they meet */
    fun raise(id: String) = setOrder(listOf(id))

    // a look that changes settings, the player, the font or the glass; several can be on, the higher one wins where they meet, a module with only pages doesn't count
    private fun restyles(module: MochyModule): Boolean =
        module is LookModule && ModuleFeature.Look in module.adds && (module.look.isNotEmpty() || (module as? SkinSource)?.skin?.restyles == true)

    fun picks(id: String): Map<String, String> {
        val module = module(id) ?: return emptyMap()
        return module.choices.mapNotNull { choice ->
            prefs.getString("pick_${id}_${choice.id}", null)?.let { choice.id to it }
        }.toMap()
    }

    fun setPick(id: String, choiceId: String, optionId: String) {
        prefs.edit { putString("pick_${id}_$choiceId", optionId) }
        refresh()
    }

    /** what each of a module's own settings is set to, the field's default until someone changes it */
    fun fieldValues(id: String): Map<String, String> = module(id)?.let(::valuesFor).orEmpty()

    private fun valuesFor(module: MochyModule): Map<String, String> {
        val fields = runCatching { (module as? ModuleFields)?.fields }.getOrNull() ?: return emptyMap()
        return fields.associate { field -> field.id to (prefs.getString("field_${module.info.id}_${field.id}", null) ?: field.default) }
    }

    // the module hears every value before its first call, so a song asked for straight after a start already gets them
    private fun handValues(module: MochyModule) {
        // read and handed over under one lock: two quick edits used to race, and the older callback could finish last
        // and put the values it had read back, leaving the page showing one choice and the module using another
        synchronized(fieldLock) {
            val values = valuesFor(module).takeIf { it.isNotEmpty() } ?: return
            runCatching { (module as? ModuleFields)?.onFields(values) }
        }
    }

    /** keeps one of a module's settings; a look that's on changes over to what the new value brings on the refresh */
    fun setField(id: String, fieldId: String, value: String) {
        prefs.edit { putString("field_${id}_$fieldId", value) }
        // onFields is the module's own code and a look that's on rebuilds with it, so both run beside the tap
        scope.launch {
            module(id)?.let(::handValues)
            refresh()
        }
    }

    // the order modules are listed and asked in: what was dragged on the modules page, else the provider order the songs already use
    private fun savedOrder(): List<String> =
        (prefs.getString(ModuleOrderKey, null) ?: prefs.getString("provider_order", null)).orEmpty().split(',').filter { it.isNotBlank() }

    /** a new order for the modules listed; the ones it leaves out keep their places after them */
    fun setOrder(ids: List<String>) {
        prefs.edit { putString(ModuleOrderKey, (ids + savedOrder()).distinct().joinToString(",")) }
        refresh()
    }

    /** asks for the entries to be rebuilt; the list arrives on [entries] once the pass is done */
    fun refresh() {
        refreshes.trySend(Unit)
    }

    /**
     * Waits until [id] is in the list, so a page opened straight after installing finds it. The pass that installs it
     * is queued, not run inline, so without this the page would open on a module that isn't there yet.
     */
    suspend fun awaitEntry(id: String) {
        withTimeoutOrNull(EntryWaitMs) { entries.first { list -> list.any { it.id == id } } }
    }

    private fun buildEntries() {
        val order = savedOrder()
        val list = modules.map { (module, origin) ->
            val id = module.info.id
            ModuleEntry(
                module = module,
                origin = origin,
                enabled = isEnabled(id),
                // choices, settings and the account state are the module's own code: one that throws is left out of
                // its own row instead of taking the page down with it
                picks = runCatching { picks(id) }.getOrDefault(emptyMap()),
                account = runCatching { module.accountState() }.getOrElse { failure ->
                    Timber.tag(Tag).w(failure, "Couldn't read $id's account state")
                    AccountState.SignedOut
                },
                fields = runCatching { (module as? ModuleFields)?.fields }.getOrNull().orEmpty(),
                values = runCatching { valuesFor(module) }.getOrDefault(emptyMap()),
                addedAt = prefs.getLong("added_$id", 0L).takeIf { it > 0L },
                // copies from before this was kept count from when they were first added
                installedAt = prefs.getLong("installed_$id", 0L).takeIf { it > 0L } ?: prefs.getLong("added_$id", 0L).takeIf { it > 0L },
                source = updates.source(id),
                update = updates.update(id),
                checkedAt = updates.checkedAt(id),
                ranges = (module as? FieldRanges)?.ranges.orEmpty(),
            )
        }.sortedBy { entry -> order.indexOf(entry.id).let { if (it < 0) Int.MAX_VALUE else it } }
        // the looks that are on, highest first: where two bring the same setting, player, font or glass, the higher one wins
        val looks = list.filter { it.active && restyles(it.module) }
        _entries.value = list.map { entry -> coveredBy(entry, looks)?.let { entry.copy(coveredBy = it) } ?: entry }
        val glass = looks.firstOrNull { it.glass != null }
        ActiveSkin.publish(
            SkinParts(
                // every look's players can be picked, so they never cover each other
                players = looks.mapNotNull { entry -> entry.skin?.takeIf { it.players.isNotEmpty() }?.let { LookValues(it, entry.values) } },
                font = looks.firstOrNull { it.skin?.font?.wholeApp == true }?.skin,
                glassSkin = glass?.skin,
                glass = glass?.glass,
                bar = looks.firstOrNull { it.skin?.bar != null }?.let { entry -> entry.skin?.let { LookValues(it, entry.values) } },
                mini = looks.firstOrNull { it.skin?.mini != null }?.let { entry -> entry.skin?.let { LookValues(it, entry.values) } },
                // a page can take one of mochy's over from any module that's on, not only a look
                pages = list.filter { it.active }.mapNotNull { entry -> entry.skin?.takeIf { it.takeovers.isNotEmpty() }?.let { LookValues(it, entry.values) } },
            ),
            scope,
        )
        syncLooks(looks)
        LyricsProviderRegistry.setModuleProviders(
            list.filter { it.active && it.adds(ModuleFeature.Lyrics) }.mapNotNull { (it.module as? LyricsModule)?.let(::ModuleLyricsProvider) },
        )
        ModuleMetadata.sources = list.filter { it.active && it.adds(ModuleFeature.Metadata) }.mapNotNull { it.module as? MetadataModule }
        ModuleMenu.publish(list.filter { it.active }.mapNotNull { (it.module as? SkinSource)?.skin })
        publishAudio(list)
        _ready.value = true
    }

    private var audioJob: Job? = null

    // the mixer offers what every module that's on brings; reading scripts and opening libraries stays off the main thread, the latest list wins
    private fun publishAudio(list: List<ModuleEntry>) {
        audioJob?.cancel()
        audioJob = scope.launch {
            processors.keepOnly(list.map { it.id }.toSet())
            for (entry in list) {
                val audio = (entry.module as? AudioModule)?.audio
                processors.publish(entry.id, if (entry.active && audio != null) audio.kinds else emptyList())
            }
        }
    }

    private val ModuleEntry.skin: ModuleSkin? get() = (module as? SkinSource)?.skin

    private val ModuleEntry.glass: SkinGlass? get() = (module as? SkinSource)?.glass

    // what a look brings that another could also bring: its settings by name, and its font, glass, nav bar and mini player; players all stay pickable, so they don't count
    private fun partsOf(entry: ModuleEntry): Set<String> = buildSet {
        (entry.module as? LookModule)?.look?.keys?.let(::addAll)
        if (entry.skin?.font?.wholeApp == true) add("font")
        if (entry.glass != null) add("glass")
        if (entry.skin?.bar != null) add("bar")
        if (entry.skin?.mini != null) add("mini")
    }

    // the first look above [entry] that takes something [entry] also brings, for its page to say so
    private fun coveredBy(entry: ModuleEntry, looks: List<ModuleEntry>): String? {
        val index = looks.indexOfFirst { it.id == entry.id }.takeIf { it > 0 } ?: return null
        val mine = partsOf(entry)
        return looks.take(index).firstOrNull { higher -> partsOf(higher).any { it in mine } }?.module?.info?.name
    }

    // the looks' settings as last handed over, so a refresh that changes nothing about them leaves the settings alone
    @Volatile
    private var syncedLooks: List<Map<String, String>>? = null

    private fun syncLooks(on: List<ModuleEntry>) {
        val wanted = on.mapNotNull { (it.module as? LookModule)?.look }
        if (wanted == syncedLooks) return
        syncedLooks = wanted
        // whichever sync runs last reads the newest looks, so two quick refreshes can't leave an old one on
        scope.launch { syncedLooks?.let { looks.sync(it) } }
    }

    // ---- modules added from a link ------------------------------------------------------------

    /** what a link or a zip turned out to be, for the sheet to say before anything is added */
    sealed interface LinkCheck {
        /** [base] is the service it plays from, null for a look that lives in its file; [from] is what the sheet shows it came from */
        data class Ready(
            val base: String?,
            val manifestText: String,
            val name: String,
            val adds: Set<ModuleFeature>,
            val alreadyAdded: Boolean,
            val from: String,
            // the zip it came in and the manifest's folder inside it, to unpack its pictures and fonts from on install
            val zip: Uri? = null,
            val zipRoot: String = "",
            // the zip's own code, already checked to be signed like mochy, waiting in the cache to be installed
            val code: File? = null,
            // where a newer copy can be found later: the github project or the link it came from
            val source: ModuleSource? = null,
        ) : LinkCheck
        data object NotALink : LinkCheck
        data object Unreachable : LinkCheck
        data object NotAModule : LinkCheck
        data object Website : LinkCheck
        data object NotAZip : LinkCheck
        data object NeedsUrl : LinkCheck
        /** its code isn't signed with this mochy's key, so it can't run here */
        data object NotSigned : LinkCheck
        /** a github project with no published release */
        data object NoRelease : LinkCheck
        /** the newest release has no zip with mochyymodule in its name */
        data object NoModuleInRelease : LinkCheck
    }

    /** fetches the link's manifest.json without adding anything; a github project's link fetches its newest release's module zip instead */
    suspend fun check(link: String): LinkCheck = withContext(Dispatchers.IO) {
        GitHubReleases.parse(link)?.let { return@withContext checkGitHub(it) }
        val base = WebModuleManifest.baseOf(link) ?: return@withContext LinkCheck.NotALink
        if (!ModuleUrlGuard.isSafeRemoteUrl(base)) return@withContext LinkCheck.NotALink
        val text = runCatching {
            ModuleUrlGuard.fetchCappedText(sandboxClient, "$base/manifest.json", MaxManifestBytes) ?: throw IOException("blocked")
        }.getOrElse { return@withContext LinkCheck.Unreachable }
        if (WebModuleManifest.isWebsite(text)) return@withContext LinkCheck.Website
        val manifest = WebModuleManifest.parse(text) ?: return@withContext LinkCheck.NotAModule
        val found = WebModule(base, manifest, context.resources)
        if (found.adds.isEmpty()) return@withContext LinkCheck.NotAModule
        LinkCheck.Ready(
            base, text, found.info.name, found.adds, alreadyAdded = module(found.info.id) != null, from = base.substringAfter("://"),
            source = ModuleSource.Link(base, ModuleUpdates.fingerprint(text)),
        )
    }

    // the release's zip lands in the cache, then it's read exactly like a zip picked from the phone
    private suspend fun checkGitHub(link: GitHubReleases.Link): LinkCheck {
        val found = GitHubReleases.download(client, context.cacheDir, link, preferDebug = PreferDebugZips)
        val zip = when (found) {
            is GitHubReleases.Found.Zip -> found
            is GitHubReleases.Found.Newest -> return LinkCheck.Unreachable
            GitHubReleases.Found.NoRelease -> return LinkCheck.NoRelease
            GitHubReleases.Found.NoModule -> return LinkCheck.NoModuleInRelease
            GitHubReleases.Found.Unreachable -> return LinkCheck.Unreachable
        }
        val result = checkZip(Uri.fromFile(zip.file))
        val source = ModuleSource.GitHub(link.owner, link.repo, zip.release.tag, zip.release.stamp)
        return (result as? LinkCheck.Ready)?.copy(from = zip.from, source = source) ?: result
    }

    /** reads a module's zip without adding anything: its manifest.json, and the service it names when it plays songs or lyrics */
    suspend fun checkZip(uri: Uri): LinkCheck = withContext(Dispatchers.IO) {
        val (text, root) = runCatching { manifestInZip(uri) }.getOrNull() ?: return@withContext LinkCheck.NotAZip
        val manifest = WebModuleManifest.parse(text) ?: return@withContext LinkCheck.NotAModule
        manifest.code?.let { return@withContext checkCode(uri, text, root, manifest, it) }
        val service = manifest.url?.let { WebModuleManifest.baseOf(it) ?: return@withContext LinkCheck.NotALink }
        if (service != null) {
            val found = WebModule(service, manifest, context.resources)
            if (found.adds.isEmpty()) return@withContext LinkCheck.NotAModule
            return@withContext LinkCheck.Ready(service, text, found.info.name, found.adds, module(found.info.id) != null, service.substringAfter("://"), uri, root)
        }
        // songs and lyrics have to come from somewhere, a file on its own can only hold a look
        if (manifest.resourceNames.any { it in ServiceResources }) return@withContext LinkCheck.NeedsUrl
        if (!manifest.changesLook && !manifest.bringsAudio) return@withContext LinkCheck.NotAModule
        val local = LocalModule(manifest, files = null)
        LinkCheck.Ready(null, text, local.info.name, local.adds, module(local.info.id) != null, fileNameOf(uri), uri, root)
    }

    // a zip that brings its own code: checked to be signed like mochy now, so the sheet can say so before anything is added
    private fun checkCode(uri: Uri, text: String, root: String, manifest: WebModuleManifest, code: String): LinkCheck {
        val cleanCode = code.trimStart('/')
        if (cleanCode.isBlank() || '\\' in cleanCode || '\u0000' in cleanCode || cleanCode.split('/').any { it.isEmpty() || it == "." || it == ".." }) return LinkCheck.NotAModule
        val apk = CodeModules.extract(context, uri, root + cleanCode) ?: return LinkCheck.NotAModule
        if (!CodeModules.signedLikeMochy(context, apk)) return LinkCheck.NotSigned
        val adds = buildSet {
            if (manifest.playsSongs) add(ModuleFeature.AudioSource)
            if (manifest.hasLyrics) add(ModuleFeature.Lyrics)
            if (manifest.hasMetadata) add(ModuleFeature.Metadata)
            if (manifest.changesLook) add(ModuleFeature.Look)
            if (manifest.bringsAudio) add(ModuleFeature.AudioProcessor)
        }
        val name = manifest.name.ifBlank { manifest.id }
        return LinkCheck.Ready(null, text, name, adds, module(manifest.id) != null, fileNameOf(uri), uri, root, code = apk)
    }

    // the zip's manifest.json and the folder it sits in, at its root or in the one folder most zip tools wrap things in
    private fun manifestInZip(uri: Uri): Pair<String, String>? = context.contentResolver.openInputStream(uri)?.use { raw ->
        ZipInputStream(raw.buffered()).use { zip ->
            val entry = generateSequence { zip.nextEntry }.take(MaxZipEntries).firstOrNull { entry ->
                val parts = entry.name.trimStart('/').split('/')
                !entry.isDirectory && parts.last() == "manifest.json" && parts.size <= 2 && parts.first() != "__MACOSX"
            } ?: return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                // a manifest is a few kilobytes, anything this big is something else
                if (out.size() > MaxManifestBytes) return null
            }
            out.toString(Charsets.UTF_8.name()) to entry.name.trimStart('/').removeSuffix("manifest.json")
        }
    }

    /** a picked file's name and bytes, read no further than one byte past [limit] so the caller can tell it was too big */
    fun readFile(uri: Uri, limit: Int): Pair<String, ByteArray>? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() <= limit) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            fileNameOf(uri) to out.toByteArray()
        }
    }.getOrNull()

    private fun fileNameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    /** adds a checked link or zip as a module, switched off until the user turns it on; gives back its id, null when a zip's code wouldn't start. unpacks a zip's files, so not on the main thread */
    fun install(ready: LinkCheck.Ready, expectedId: String? = null): String? {
        ready.code?.let { return installCode(ready, it, expectedId) }
        // the sheet read this manifest already, but a second read can still fail on a zip that changed under us
        val manifest = WebModuleManifest.parse(ready.manifestText) ?: return null
        val base = ready.base
        if (base != null && !ModuleUrlGuard.isSafeRemoteUrl(base)) return null
        val newId = if (base != null) WebModuleManifest.idFor(base, manifest) else LocalModule.idFor(manifest)
        // an update can't hijack another module's id
        if (expectedId != null && newId != expectedId) return null
        // the zip's pictures and fonts go in first, so the module is built with them in place; a link brings none, and old ones go
        val files = ready.zip?.let { zip ->
            try {
                SkinFiles.unpack(context, zip, newId, ready.zipRoot)
            } catch (error: Exception) {
                // a zip that reads as a manifest but not as pictures would install a look whose font and shader are
                // missing: nothing is replaced, and the sheet says the file couldn't be read
                Timber.tag(Tag).w(error, "Couldn't unpack ${ready.from}")
                return null
            }
        }
        if (ready.zip == null) SkinFiles.delete(context, newId)
        val (module, origin) = if (base != null) {
            WebModule(base, manifest, context.resources, files) to ModuleOrigin.Web(base)
        } else {
            LocalModule(manifest, files) to ModuleOrigin.File(ready.from)
        }
        val id = module.info.id
        synchronized(this) {
            if (base != null) {
                val saved = savedWebModules().filter { it.optString("base") != base }
                prefs.edit { putString(WebModulesKey, JSONArray(saved + JSONObject().put("base", base).put("manifest", ready.manifestText)).toString()) }
            } else {
                val saved = savedLocalModules().filter { it.optString("id") != id }
                val entry = JSONObject().put("id", id).put("file", ready.from).put("manifest", ready.manifestText)
                prefs.edit { putString(LocalModulesKey, JSONArray(saved + entry).toString()) }
            }
            if (!prefs.contains("added_$id")) prefs.edit { putLong("added_$id", System.currentTimeMillis()) }
            prefs.edit { putLong("installed_$id", System.currentTimeMillis()) }
            module.attach(hostFor(module))
            handValues(module)
            loaded = modules.filter { it.first.info.id != id } + (module to origin)
        }
        updates.installed(id, ready.source)
        refresh()
        return id
    }

    // the zip's code goes in a folder of its own and starts; one already here with the same id stops and is replaced
    private fun installCode(ready: LinkCheck.Ready, apk: File, expectedId: String? = null): String? {
        val manifest = WebModuleManifest.parse(ready.manifestText)
        val key = manifest?.id?.ifBlank { null } ?: ready.name
        val installed = CodeModules.install(context, key, apk, expectedId = expectedId) ?: return null
        val id = installed.module.info.id
        // unpack pictures, fonts, shaders and surface data files sitting beside module.apk in the zip
        val files = ready.zip?.let { SkinFiles.unpack(context, it, id, ready.zipRoot) }
        val fresh = CodeSkinModule.wrap(installed.module, manifest, files, CodeModules.nativeDir(context, installed.folder))
        synchronized(this) {
            val saved = savedCodeModules().filter { it.optString("id") != id }
            val entry = JSONObject()
                .put("id", id)
                .put("folder", installed.folder)
                .put("file", ready.from)
                .put("manifest", ready.manifestText)
            prefs.edit { putString(CodeModulesKey, JSONArray(saved + entry).toString()) }
            // the old copy's folder goes on the next start, its code may still be finishing a call
            closeCodeModule(module(id))
            if (!prefs.contains("added_$id")) prefs.edit { putLong("added_$id", System.currentTimeMillis()) }
            prefs.edit { putLong("installed_$id", System.currentTimeMillis()) }
            fresh.attach(hostFor(fresh))
            handValues(fresh)
            loaded = modules.filter { it.first.info.id != id } + (fresh to ModuleOrigin.Code(ready.from))
        }
        updates.installed(id, ready.source)
        refresh()
        return id
    }

    // a code module runs in a process of its own and has to be stopped before its copy is swapped
    private fun closeCodeModule(module: MochyModule?) {
        when (module) {
            is BridgedModule -> module.close()
            is AutoCloseable -> module.close()
        }
    }

    // ---- updates --------------------------------------------------------------------------------

    /** asks every module's github project or link whether a newer copy is out; [force] skips the wait between checks, [only] checks one */
    suspend fun checkUpdates(force: Boolean, only: String? = null) = withContext(Dispatchers.IO) {
        modules.map { it.first }.filter { only == null || it.info.id == only }.forEach { module ->
            runCatching { updates.check(module.info.id, module.info.version, force, preferDebug = PreferDebugZips) }
        }
        refresh()
    }

    /** fetches the newer copy from where the module came from and puts it in place; its switch and settings stay */
    suspend fun update(id: String): LinkCheck {
        val source = updates.source(id) ?: return LinkCheck.NotALink
        val check = check(source.link)
        if (check !is LinkCheck.Ready) return check
        // a link the author moved to another module can't replace this one
        if (check.code == null && idOf(check) != id) return LinkCheck.NotAModule
        withContext(Dispatchers.IO) { install(check, expectedId = id) } ?: return LinkCheck.NotAModule
        return check
    }

    // the id a checked link or zip turns into once it's added
    private fun idOf(ready: LinkCheck.Ready): String? {
        val manifest = WebModuleManifest.parse(ready.manifestText) ?: return null
        return ready.base?.let { WebModuleManifest.idFor(it, manifest) } ?: LocalModule.idFor(manifest)
    }

    /** takes a module added from a link or a zip away for good, its look, lyrics and files go with it */
    fun remove(id: String) {
        val (module, origin) = modules.firstOrNull { it.first.info.id == id } ?: return
        if (origin !is ModuleOrigin.Web && origin !is ModuleOrigin.File && origin !is ModuleOrigin.Code) return
        val codeFolder = savedCodeModules().firstOrNull { it.optString("id") == id }?.optString("folder")
        scope.launch {
            SkinFiles.delete(context, id)
            folderFor(id).deleteRecursively()
            codeFolder?.let { CodeModules.delete(context, it) }
        }
        module.signOut()
        closeCodeModule(module)
        updates.forget(id)
        synchronized(this) {
            prefs.edit {
                when (origin) {
                    is ModuleOrigin.Web -> putString(WebModulesKey, JSONArray(savedWebModules().filter { it.optString("base") != origin.base }).toString())
                    is ModuleOrigin.Code -> putString(CodeModulesKey, JSONArray(savedCodeModules().filter { it.optString("id") != id }).toString())
                    else -> putString(LocalModulesKey, JSONArray(savedLocalModules().filter { it.optString("id") != id }).toString())
                }
                remove("enabled_$id")
                remove("script_warn_ack_$id")
                remove("added_$id")
                remove("installed_$id")
                module.choices.forEach { remove("pick_${id}_${it.id}") }
                runCatching { (module as? ModuleFields)?.fields }.getOrNull().orEmpty().forEach { remove("field_${id}_${it.id}") }
            }
            context.getSharedPreferences(storageNameFor(id), Context.MODE_PRIVATE).edit { clear() }
            loaded = modules.filter { it.first.info.id != id }
        }
        refresh()
    }

    private fun savedWebModules(): List<JSONObject> = savedList(WebModulesKey)

    private fun savedLocalModules(): List<JSONObject> = savedList(LocalModulesKey)

    private fun savedCodeModules(): List<JSONObject> = savedList(CodeModulesKey)

    private fun savedList(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        (0 until array.length()).map { array.getJSONObject(it) }
    }.getOrDefault(emptyList())

    // ---- loading --------------------------------------------------------------------------------

    private fun load(): List<Pair<MochyModule, ModuleOrigin>> {
        val builtIn = listOf<MochyModule>(AppleMusicModule(), MonochromeModule(), JioSaavnModule(), SoundCloudModule()).map { it to ModuleOrigin.BuiltIn }
        val apps = discover()
        val savedCode = savedCodeModules()
        CodeModules.tidy(context, savedCode.map { it.optString("folder") }.toSet())
        val code = savedCode.mapNotNull { saved ->
            runCatching {
                CodeModules.load(context, saved.optString("folder"))?.let { loadedCode ->
                    val manifest = saved.optString("manifest").takeIf { it.isNotBlank() }?.let(WebModuleManifest::parse)
                    val wrapped = CodeSkinModule.wrap(loadedCode.module, manifest, filesFor(loadedCode.module.info.id), CodeModules.nativeDir(context, loadedCode.folder))
                    wrapped to ModuleOrigin.Code(saved.optString("file"))
                }
            }.onFailure { Timber.tag(Tag).w(it, "Couldn't load a code module") }.getOrNull()
        }
        // sites that got in as modules before they were turned away; they never played a song, so they go
        val (sites, kept) = savedWebModules().partition { WebModuleManifest.isWebsite(it.optString("manifest")) }
        if (sites.isNotEmpty()) prefs.edit { putString(WebModulesKey, JSONArray(kept).toString()) }
        val web = kept.mapNotNull { saved ->
            val base = saved.optString("base").takeIf { it.isNotBlank() && ModuleUrlGuard.isSafeRemoteUrl(it) } ?: return@mapNotNull null
            val manifest = WebModuleManifest.parse(saved.optString("manifest")) ?: return@mapNotNull null
            // the look inside is parsed here, and a manifest written by someone else is not allowed to stop mochy from
            // opening: the module that fails is left out, the rest still load
            runCatching { WebModule(base, manifest, context.resources, filesFor(WebModuleManifest.idFor(base, manifest))) to ModuleOrigin.Web(base) }
                .onFailure { Timber.tag(Tag).w(it, "Couldn't build the web module at $base") }
                .getOrNull()
        }
        val local = savedLocalModules().mapNotNull { saved ->
            val manifest = WebModuleManifest.parse(saved.optString("manifest")) ?: return@mapNotNull null
            runCatching { LocalModule(manifest, filesFor(LocalModule.idFor(manifest))) to ModuleOrigin.File(saved.optString("file")) }
                .onFailure { Timber.tag(Tag).w(it, "Couldn't build a module from a file") }
                .getOrNull()
        }
        // a module app or a zip's code replaces the built-in module with its id, so a module can be updated on its own
        val replacing = (apps + code).map { it.first.info.id }.toSet()
        migrateMonochromeSwitch()
        return (builtIn.filter { it.first.info.id !in replacing } + apps + code + web + local)
            .distinctBy { it.first.info.id }
            .onEach { (module, _) ->
                // a module that throws while attaching or taking its settings keeps its row, without the parts that failed
                runCatching {
                    module.attach(hostFor(module))
                    handValues(module)
                }.onFailure { Timber.tag(Tag).w(it, "Couldn't prepare ${module.info.id}") }
            }
    }

    // the pictures and fonts a module's zip brought, when it came as one
    private fun filesFor(id: String): File? = SkinFiles.folderFor(context, id).takeIf { it.isDirectory }

    // the folder a module keeps its own files in, the scripts or packs people add to it
    private fun folderFor(id: String): File {
        val root = File(context.filesDir, "module_data")
        return ModuleSanitizer.safeChild(root, ModuleSanitizer.safeSegment(id)) ?: File(root, "module")
    }

    private fun storageNameFor(id: String) = "module_${ModuleSanitizer.safeSegment(id)}"

    /** monochrome used to be built into playback with its own switch; it carries over, once */
    private fun migrateMonochromeSwitch() {
        if (prefs.getBoolean("migrated_monochrome", false)) return
        val wasOn = runCatching { context.dataStore.get(EnableMonochromeBackendKey, false) }.getOrDefault(false)
        prefs.edit {
            if (wasOn) putBoolean("enabled_${MonochromeModule.Id}", true)
            putBoolean("migrated_monochrome", true)
        }
    }

    private fun hostFor(module: MochyModule) = object : ModuleHost {
        private val id = module.info.id
        private val safeId = ModuleSanitizer.safeSegment(id)
        private val domain = "module:$safeId"
        private val builtIn = id in BuiltInIds
        private val store = context.getSharedPreferences(storageNameFor(id), Context.MODE_PRIVATE)

        override val storage = object : ModuleStorage {
            override fun get(key: String): String? {
                // lol nice try if a shady module tries probing mochy's creds
                if (!builtIn && SecretGuard.looksLikeSecretProbe(key)) return SecretGuard.LolText
                val raw = store.getString(key, null) ?: return null
                val opened = SecretVault.open(raw, domain) ?: return null
                if (SecretVault.needsUpgrade(raw)) {
                    store.edit { putString(key, SecretVault.seal(opened, domain)) }
                }
                return opened
            }

            override fun set(key: String, value: String?) {
                if (!builtIn && SecretGuard.looksLikeSecretProbe(key)) return
                if (value != null && !builtIn && SecretGuard.containsSecret(value)) return
                store.edit {
                    if (value == null) remove(key) else putString(key, SecretVault.seal(value, domain))
                }
            }
        }

        override fun http(request: HttpRequest): HttpResponse {
            // the module's own switch is also what keeps its calls from going out
            check(id != SoundCloudModule.Id || isEnabled(SoundCloudModule.Id)) {
                "SoundCloud is disabled"
            }
            return ModuleUrlGuard.executeSandboxed(sandboxClient, id, request)
        }

        override fun log(message: String) {
            Timber.tag("Module:$safeId").d(SecretGuard.redact(message))
        }

        override val folder: File by lazy { folderFor(id).also { it.mkdirs() } }
    }

    /** module apps installed on the phone, signed like mochy and built for this api */
    @SuppressLint("QueryPermissionsNeeded")
    private fun discover(): List<Pair<MochyModule, ModuleOrigin>> = runCatching {
        val pm = context.packageManager
        pm.queryIntentServices(Intent(ModuleAction), PackageManager.GET_META_DATA).mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            val pkg = service.packageName
            val entry = service.metaData?.getString(EntryMetaKey) ?: return@mapNotNull null
            // its code runs inside mochy, so only an app signed with mochy's own key is let in
            if (pm.checkSignatures(context.packageName, pkg) != PackageManager.SIGNATURE_MATCH) {
                Timber.tag(Tag).w("Skipping module $pkg: not signed like Mochy")
                return@mapNotNull null
            }
            runCatching {
                val app = service.applicationInfo
                // don't let module apks reach mochy's vault, innertube, or backup classes
                val loader = PathClassLoader(app.sourceDir, app.nativeLibraryDir, ApiOnlyParent(javaClass.classLoader!!))
                val module = loader.loadClass(entry).getDeclaredConstructor().newInstance() as MochyModule
                if (module.info.apiVersion != MODULE_API_VERSION) {
                    Timber.tag(Tag).w("Skipping module $pkg: built for API ${module.info.apiVersion}, Mochy has $MODULE_API_VERSION")
                    null
                } else if (!ModuleSanitizer.isValidModuleId(module.info.id)) {
                    Timber.tag(Tag).w("Skipping module $pkg: bad id ${module.info.id}")
                    null
                } else module to ModuleOrigin.App(pkg)
            }.onFailure { Timber.tag(Tag).w(it, "Couldn't load module $pkg") }.getOrNull()
        }
    }.getOrDefault(emptyList())

    // blocks module apks from touching internal app classes while keeping the module api and kotlin runtime visible
    private class ApiOnlyParent(parent: ClassLoader) : ClassLoader(parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            val isMochyInternal = name.startsWith("com.mochyy.mochymusic.") && !name.startsWith("com.mochyy.mochymusic.module.")
            val isInnerTube = name.startsWith("com.music.innertube.")
            if (isMochyInternal || isInnerTube) throw ClassNotFoundException("lol nope: $name")
            return super.loadClass(name, resolve)
        }
    }

    companion object {
        private val BuiltInIds = setOf(AppleMusicModule.Id, MonochromeModule.Id, JioSaavnModule.Id)
        private const val Tag = "ModuleRegistry"
        private const val WebModulesKey = "web_modules"
        private const val LocalModulesKey = "local_modules"
        private const val CodeModulesKey = "code_modules"
        private const val ModuleOrderKey = "module_order"
        private const val PlayerPickKey = "player_pick"
        // a zip is only searched this far for its manifest, and a manifest bigger than this isn't one
        private const val MaxZipEntries = 200
        private const val MaxManifestBytes = 256 * 1024
        // long enough for a pass that reads every module's state, short enough that a broken module can't hold a page
        private const val EntryWaitMs = 2_000L
        private val ServiceResources = setOf("search", "stream", "lyrics", "metadata")
        // a release with a debug and a release zip: debug, fast and profileable builds are signed with the debug key
        private val PreferDebugZips = com.mochyy.mochymusic.BuildConfig.BUILD_TYPE != "release"
        const val ModuleAction = "com.mochyy.mochymusic.SOURCE_MODULE"
        const val EntryMetaKey = "com.mochyy.mochymusic.module.entry"
    }
}
