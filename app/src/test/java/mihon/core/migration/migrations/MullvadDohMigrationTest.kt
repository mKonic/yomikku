package mihon.core.migration.migrations

import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.network.PREF_DOH_QUAD9
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import mihon.core.migration.MigrationContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton

class MullvadDohMigrationTest {

    private val networkPreferences get() = Companion.networkPreferences

    @BeforeEach
    fun setUp() {
        dohProvider.delete()
    }

    private fun migrate() = runBlocking<Unit> {
        MullvadDohMigration()(MigrationContext(dryrun = false))
    }

    @Test
    fun `Mullvad is set back to disabled`() {
        networkPreferences.dohProvider().set(9)

        migrate()

        networkPreferences.dohProvider().get() shouldBe -1
        networkPreferences.dohProvider().isSet() shouldBe false
    }

    @Test
    fun `other providers are kept`() {
        networkPreferences.dohProvider().set(PREF_DOH_QUAD9)

        migrate()

        networkPreferences.dohProvider().get() shouldBe PREF_DOH_QUAD9
    }

    private companion object {
        // One preference instance registered once: Injekt keeps the first singleton of a type, and the migration
        // must read the value set here
        val dohProvider = InMemoryPreferenceStore.InMemoryPreference("doh_provider", null, -1)
        val networkPreferences = NetworkPreferences(
            mockk<PreferenceStore> { every { getInt("doh_provider", -1) } returns dohProvider },
        ).also { Injekt.addSingleton<NetworkPreferences>(it) }
    }
}
