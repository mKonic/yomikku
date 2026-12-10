package eu.kanade.tachiyomi.ui.base.activity

import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.setAppCompatDelegateThemeMode
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegateImpl
import eu.kanade.tachiyomi.ui.base.delegate.ThemingDelegate
import eu.kanade.tachiyomi.ui.base.delegate.ThemingDelegateImpl
import eu.kanade.tachiyomi.util.system.prepareTabletUiContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import uy.kohesive.injekt.injectLazy

open class BaseActivity :
    AppCompatActivity(),
    SecureActivityDelegate by SecureActivityDelegateImpl(),
    ThemingDelegate by ThemingDelegateImpl() {

    private val uiPreferences: UiPreferences by injectLazy()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.prepareTabletUiContext())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAppTheme(this)
        super.onCreate(savedInstanceState)

        // Theme settings apply as soon as they change, including from a restored backup.
        uiPreferences.themeMode().changes()
            .onEach(::setAppCompatDelegateThemeMode)
            .launchIn(lifecycleScope)
        var recreating = false
        combine(
            uiPreferences.appTheme().changes(),
            uiPreferences.themeDarkAmoled().changes(),
            uiPreferences.colorTheme().changes(),
            uiPreferences.customThemeStyle().changes(),
        ) { theme, amoled, color, style -> listOf(theme, amoled, color, style) }
            .distinctUntilChanged()
            .drop(1)
            .onEach {
                // Several settings can change together (custom colour + theme); recreate once.
                if (!recreating) {
                    recreating = true
                    ActivityCompat.recreate(this)
                }
            }
            .launchIn(lifecycleScope)
    }
}
