package mihon.feature.upcoming

import tachiyomi.domain.manga.model.Manga
import java.time.LocalDate

sealed interface UpcomingUIModel {
    val key: String

    data class Header(val date: LocalDate, val mangaCount: Int) : UpcomingUIModel {
        override val key: String get() = "header-$date"
    }

    data class Item(val manga: Manga) : UpcomingUIModel {
        override val key: String get() = "manga-${manga.id}"
    }
}
