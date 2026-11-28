package eu.kanade.tachiyomi.extension

import android.content.Context
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.core.content.ContextCompat
import eu.kanade.domain.extension.interactor.TrustExtension
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.api.ExtensionApi
import eu.kanade.tachiyomi.extension.api.ExtensionUpdateNotifier
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.model.LoadResult
import eu.kanade.tachiyomi.extension.model.findListing
import eu.kanade.tachiyomi.extension.model.findUpdate
import eu.kanade.tachiyomi.extension.util.ExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.domain.extension.model.ChangedExtensionStore
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.model.StubSource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale

/**
 * The manager of extensions installed as another apk which extend the available sources. It handles
 * the retrieval of remotely available extensions as well as installing, updating and removing them.
 * To avoid malicious distribution, every extension must be signed and it will only be loaded if its
 * signature is trusted, otherwise the user will be prompted with a warning to trust it before being
 * loaded.
 */
class ExtensionManager(
    private val context: Context,
    private val preferences: SourcePreferences = Injekt.get(),
    private val trustExtension: TrustExtension = Injekt.get(),
) {

    val scope = CoroutineScope(SupervisorJob())

    private val isInitialized = MutableStateFlow(false)

    /**
     * API where all the available extensions can be found.
     */
    private val api = ExtensionApi()

    /**
     * The installer which installs, updates and uninstalls the extensions.
     */
    private val installer by lazy { ExtensionInstaller(context) }

    private val iconMap = mutableMapOf<String, Drawable>()

    private val installedExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Installed>())
    val installedExtensionsFlow = installedExtensionMapFlow.mapExtensionsOnceInitialized()

    private val availableExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Available>())

    val availableExtensionsFlow = availableExtensionMapFlow.map { it.values.toList() }
        .stateIn(scope, SharingStarted.Lazily, availableExtensionMapFlow.value.values.toList())

    private val untrustedExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Untrusted>())
    val untrustedExtensionsFlow = untrustedExtensionMapFlow.mapExtensionsOnceInitialized()

    private val failedExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Failed>())
    val failedExtensionsFlow = failedExtensionMapFlow.mapExtensionsOnceInitialized()

    init {
        // KMK -->
        scope.launch(Dispatchers.IO) {
            initExtensions()
            ExtensionInstallReceiver(InstallationListener()).register(context)
        }
        // KMK <--
    }

    private var subLanguagesEnabledOnFirstRun = preferences.enabledLanguages().isSet()

    fun getInstalledExtension(sourceId: Long): Extension.Installed? {
        return installedExtensionMapFlow.value.values.find { extension ->
            extension.sources.any { it.id == sourceId }
        }
    }

    fun getExtensionPackage(sourceId: Long): String? = getInstalledExtension(sourceId)?.pkgName

    fun getExtensionPackageAsFlow(sourceId: Long): Flow<String?> {
        return installedExtensionsFlow.map { extensions ->
            extensions.find { extension ->
                extension.sources.any { it.id == sourceId }
            }
                ?.pkgName
        }
    }

    fun getAppIconForSource(sourceId: Long): Drawable? {
        val pkgName = getExtensionPackage(sourceId)
        if (pkgName != null) {
            return iconMap[pkgName] ?: iconMap.getOrPut(pkgName) {
                ExtensionLoader.getExtensionPackageInfoFromPkgName(context, pkgName)!!.applicationInfo!!
                    .loadIcon(context.packageManager)
            }
        }

        return null
    }

    private var availableExtensionsSourcesData: Map<Long, StubSource> = emptyMap()

    private fun setupAvailableExtensionsSourcesDataMap(extensions: List<Extension.Available>) {
        if (extensions.isEmpty()) return
        availableExtensionsSourcesData = extensions
            .flatMap { ext -> ext.sources.map { it.toStubSource() } }
            .associateBy { it.id }
    }

    fun getSourceData(id: Long) = availableExtensionsSourcesData[id]

    /**
     * Loads and registers the installed extensions.
     */
    private fun initExtensions() {
        val extensions = ExtensionLoader.loadExtensions(context)

        installedExtensionMapFlow.value = extensions
            .filterIsInstance<LoadResult.Success>()
            .associate { it.extension.pkgName to it.extension }

        untrustedExtensionMapFlow.value = extensions
            .filterIsInstance<LoadResult.Untrusted>()
            .associate { it.extension.pkgName to it.extension }

        failedExtensionMapFlow.value = extensions
            .filterIsInstance<LoadResult.Failed>()
            .associate { it.extension.pkgName to it.extension }

        isInitialized.value = true
    }

    // KMK -->
    /**
     * Re-scan packages after visibility permission is granted. Publishing the maps also
     * refreshes AndroidSourceManager and the installed/untrusted extension lists.
     */
    suspend fun reloadInstalledExtensions() = withIOContext {
        iconMap.clear()
        initExtensions()
        val available = availableExtensionMapFlow.value.values.toList()
        if (available.isNotEmpty()) {
            updatedInstalledExtensionsStatuses(available)
        } else {
            updatePendingUpdatesCount()
        }
    }
    // KMK <--

    // Keys of the stores whose listing failed in the last fetch: their extensions may still be listed
    @Volatile
    private var failedSigningKeys = emptySet<String>()

    /**
     * Tells the user about saved stores whose URL now serves another store, signed by another key. Their
     * extensions aren't listed until the user removes the store and adds it again.
     */
    suspend fun warnAboutChangedStores(stores: List<ChangedExtensionStore>) {
        if (stores.isEmpty()) return
        withUIContext {
            stores.distinctBy { it.store.indexUrl }.forEach {
                context.toast(
                    context.stringResource(KMR.strings.ext_store_signing_key_changed, it.store.name, it.servedName),
                    Toast.LENGTH_LONG,
                )
            }
        }
    }

    /**
     * Finds the available extensions in the [api] and updates [availableExtensionMapFlow].
     */
    suspend fun findAvailableExtensions() {
        val extensions: List<Extension.Available> = try {
            api.findExtensions()
                .also { warnAboutChangedStores(it.changedStores) }
                .also { failedSigningKeys = it.failedSigningKeys }
                .extensions
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            withUIContext { context.toast(MR.strings.extension_api_error) }
            return
        }

        enableAdditionalSubLanguages(extensions)

        // KMK -->
        availableExtensionMapFlow.value = extensions
            .groupBy { "${it.pkgName}_${it.signatureHash}" }
            .mapValues { (_, listings) ->
                listings.maxWith(compareBy<Extension.Available> { it.versionCode }.thenBy { it.libVersion })
            }
        // KMK <--
        updatedInstalledExtensionsStatuses(availableExtensionMapFlow.value.values.toList())
        setupAvailableExtensionsSourcesDataMap(extensions)
    }

    /**
     * Enables the additional sub-languages in the app first run. This addresses
     * the issue where users still need to enable some specific languages even when
     * the device language is inside that major group. As an example, if a user
     * has a zh device language, the app will also enable zh-Hans and zh-Hant.
     *
     * If the user have already changed the enabledLanguages preference value once,
     * the new languages will not be added to respect the user enabled choices.
     */
    private fun enableAdditionalSubLanguages(extensions: List<Extension.Available>) {
        if (subLanguagesEnabledOnFirstRun || extensions.isEmpty()) {
            return
        }

        // Use the source lang as some aren't present on the extension level.
        val availableLanguages = extensions
            .flatMap(Extension.Available::sources)
            .distinctBy(Extension.Available.Source::lang)
            .map(Extension.Available.Source::lang)

        val deviceLanguage = Locale.getDefault().language
        val defaultLanguages = preferences.enabledLanguages().defaultValue()
        val languagesToEnable = availableLanguages.filter {
            it != deviceLanguage && it.startsWith(deviceLanguage)
        }

        preferences.enabledLanguages().set(defaultLanguages + languagesToEnable)
        subLanguagesEnabledOnFirstRun = true
    }

    /** Updates both loaded extensions and installed APKs whose sources could not load. */
    private fun updatedInstalledExtensionsStatuses(availableExtensions: List<Extension.Available>) {
        installedExtensionMapFlow.value = installedExtensionMapFlow.value.mapValues { (_, extension) ->
            val listing = extension.findListing(availableExtensions)
            extension.copy(
                hasUpdate = extension.findUpdate(availableExtensions) != null,
                // A store that failed to load says nothing about whether its extensions are still listed
                isObsolete = if (listing == null && extension.signatureHash in failedSigningKeys) {
                    extension.isObsolete
                } else {
                    listing == null
                },
                store = listing?.store ?: extension.store,
                storeName = extension.storeName ?: listing?.storeName,
            )
        }
        untrustedExtensionMapFlow.value = untrustedExtensionMapFlow.value.mapValues { (_, extension) ->
            extension.copy(hasUpdate = extension.findUpdate(availableExtensions) != null)
        }
        failedExtensionMapFlow.value = failedExtensionMapFlow.value.mapValues { (_, extension) ->
            extension.copy(hasUpdate = extension.findUpdate(availableExtensions) != null)
        }
        updatePendingUpdatesCount()
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is installed or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be installed.
     */
    fun installExtension(extension: Extension.Available): Flow<InstallStep> {
        return installer.downloadAndInstall(extension.apkUrl, extension)
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is updated or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be updated.
     */
    fun updateExtension(extension: Extension.OnDevice): Flow<InstallStep> {
        val availableExt = extension.findUpdate(availableExtensionMapFlow.value.values) ?: return emptyFlow()
        // A privately installed extension can only be replaced by the private installer, whatever
        // the user picked in Settings -> Advanced -> Installer (mihonapp/mihon#3614).
        return installer.downloadAndInstall(
            availableExt.apkUrl,
            availableExt,
            isUpdateForPrivatelyInstalled = !extension.isShared,
        )
    }

    fun cancelInstallUpdateExtension(extension: Extension) {
        val signature = (extension as? Extension.OnDevice)
            ?.findUpdate(availableExtensionMapFlow.value.values)
            ?.signatureHash ?: extension.signatureHash
        installer.cancelInstall("${extension.pkgName}_$signature")
    }

    /**
     * Sets to "installing" status of an extension installation.
     *
     * @param downloadId The id of the download.
     */
    fun setInstalling(downloadId: Long) {
        installer.updateInstallStep(downloadId, InstallStep.Installing)
    }

    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        installer.updateInstallStep(downloadId, step)
    }

    /**
     * Uninstalls the extension that matches the given package name.
     *
     * @param extension The extension to uninstall.
     */
    fun uninstallExtension(extension: Extension) {
        installer.uninstallApk(extension.pkgName)
    }

    /**
     * Adds the given extension to the list of trusted extensions. It also loads in background the
     * now trusted extensions.
     *
     * @param extension the extension to trust
     */
    suspend fun trust(extension: Extension.Untrusted) {
        untrustedExtensionMapFlow.value[extension.pkgName] ?: return

        trustExtension.trust(extension.pkgName, extension.versionCode, extension.signatureHash)

        when (val result = ExtensionLoader.loadExtensionFromPkgName(context, extension.pkgName)) {
            is LoadResult.Success -> registerNewExtension(result.extension.withUpdateCheck())
            is LoadResult.Failed -> registerFailedExtension(result.extension)
            else -> return
        }
        updatePendingUpdatesCount()
    }

    /**
     * Registers the given extension in this and the source managers.
     *
     * @param extension The extension to be registered.
     */
    private fun registerNewExtension(extension: Extension.Installed) {
        untrustedExtensionMapFlow.value -= extension.pkgName
        failedExtensionMapFlow.value -= extension.pkgName
        installedExtensionMapFlow.value += extension
    }

    private fun registerFailedExtension(extension: Extension.Failed) {
        installedExtensionMapFlow.value -= extension.pkgName
        untrustedExtensionMapFlow.value -= extension.pkgName
        failedExtensionMapFlow.value += extension.copy(
            hasUpdate = extension.findUpdate(availableExtensionMapFlow.value.values) != null,
        )
    }

    /**
     * Registers the given updated extension in this and the source managers previously removing
     * the outdated ones.
     *
     * @param extension The extension to be registered.
     */
    private fun registerUpdatedExtension(extension: Extension.Installed) {
        registerNewExtension(extension)
    }

    /**
     * Unregisters the extension in this and the source managers given its package name. Note this
     * method is called for every uninstalled application in the system.
     *
     * @param pkgName The package name of the uninstalled application.
     */
    private fun unregisterExtension(pkgName: String) {
        installedExtensionMapFlow.value -= pkgName
        untrustedExtensionMapFlow.value -= pkgName
        failedExtensionMapFlow.value -= pkgName
    }

    /**
     * Listener which receives events of the extensions being installed, updated or removed.
     */
    private inner class InstallationListener : ExtensionInstallReceiver.Listener {

        override fun onExtensionInstalled(extension: Extension.Installed) {
            registerNewExtension(extension.withUpdateCheck())
            updatePendingUpdatesCount()
        }

        override fun onExtensionUpdated(extension: Extension.Installed) {
            registerUpdatedExtension(extension.withUpdateCheck())
            updatePendingUpdatesCount()
        }

        override fun onExtensionUntrusted(extension: Extension.Untrusted) {
            installedExtensionMapFlow.value -= extension.pkgName
            failedExtensionMapFlow.value -= extension.pkgName
            untrustedExtensionMapFlow.value += extension.copy(
                hasUpdate = extension.findUpdate(availableExtensionMapFlow.value.values) != null,
            )
            updatePendingUpdatesCount()
        }

        override fun onExtensionFailed(extension: Extension.Failed) {
            registerFailedExtension(extension)
            updatePendingUpdatesCount()
        }

        override fun onPackageUninstalled(pkgName: String) {
            ExtensionLoader.uninstallPrivateExtension(context, pkgName)
            unregisterExtension(pkgName)
            updatePendingUpdatesCount()
        }
    }

    private fun Extension.Installed.withUpdateCheck(): Extension.Installed =
        copy(hasUpdate = findUpdate(availableExtensionMapFlow.value.values) != null)

    private fun updatePendingUpdatesCount() {
        val pendingUpdateCount = installedExtensionMapFlow.value.values.count { it.hasUpdate } +
            untrustedExtensionMapFlow.value.values.count { it.hasUpdate } +
            failedExtensionMapFlow.value.values.count { it.hasUpdate }
        preferences.extensionUpdatesCount().set(pendingUpdateCount)
        if (pendingUpdateCount == 0) {
            ExtensionUpdateNotifier(context).dismiss()
        }
    }

    private operator fun <T : Extension> Map<String, T>.plus(extension: T) = plus(extension.pkgName to extension)

    /**
     * Extensions load in the background, and [stateIn] would replay the empty map the flow was
     * seeded with at construction, so this only starts emitting once that load has finished.
     */
    private fun <T : Extension> StateFlow<Map<String, T>>.mapExtensionsOnceInitialized(): Flow<List<T>> {
        return onStart { isInitialized.first { it } }.map { it.values.toList() }
    }
}
