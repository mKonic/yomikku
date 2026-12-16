package mihon.core.migration.migrations

import eu.kanade.tachiyomi.network.NetworkPreferences
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext

/**
 * Turns DNS over HTTPS off for users who picked Mullvad, which shut down its DoH service (mihonapp/mihon#4452).
 * The version is this app's versionCode (10000 + commit count) when the option was removed.
 */
class MullvadDohMigration : Migration {
    override val version: Float = 21139f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val networkPreferences = migrationContext.get<NetworkPreferences>() ?: return false
        val dohProvider = networkPreferences.dohProvider()
        if (dohProvider.get() == MULLVAD) {
            dohProvider.delete()
        }
        return true
    }

    companion object {
        private const val MULLVAD = 9
    }
}
