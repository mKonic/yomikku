# Changelog

All notable changes to this project will be documented in this file.

The format is a modified version of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
- `Added` - for new features.
- `Changed ` - for changes in existing functionality.
- `Improved` - for enhancement or optimization in existing functionality.
- `Removed` - for now removed features.
- `Fixed` - for any bug fixes.
- `Other` - for technical stuff.

## [Unreleased]

## [v1.12.0] - 2027-01-01

### Added

- Kitsu start and finish dates now include the time.
- Library updates can show progress as a Live Update on Android 16.

### Changed

- Migrating custom entry info now copies edited details as well as the cover.

### Improved

- Startup reads each private extension's manifest only once.
- Exporting the library writes the list in one go, reports when it fails and can replace an earlier export.
- A source that only changes its chapter links no longer loses reading progress, bookmarks and downloads.

### Fixed

- Reading offline keeps the original tracking dates. Starting on a later chapter and marking an entry Completed fill in
  missing dates without replacing dates you chose. Removing a date on MyAnimeList clears it in the app too.
- Expected updates and tracker dates keep their calendar day across time zones. Tomorrow's releases no longer show as due today.
- Changing the device clock no longer changes reading time or delays the app lock.
- Local EPUBs use the publication date when the book gives a date without a time or a timestamp in UTC.
- Replacing an export or image no longer leaves the end of the old file behind. Reopening the app keeps the day's log.
- Restoring a backup keeps the date added when an entry is already on the device.
- Sync includes entries added directly to the library and repairs old refresh times that could override a library change.
- Read aloud keeps comparison and multiplication signs in expressions such as `HP<30%` and `3*4`.
- Sites opened in WebView no longer see a phone when a source, or the default user agent setting, asks for a computer or
  a tablet.
- Cloudflare: sources and WebView now connect from the same address, so a solved check keeps working. Redirected
  sites are solved where they lead, and a source that asks for a computer's browser retries as a phone when refused.
- Requests to one site no longer wait on each other forever while a Cloudflare check is open.
- Discord Rich Presence reconnects after losing the connection, stops with a message when Discord refuses the login,
  keeps showing the chapter being read after turning the screen, and hides entries from 18+ sources. Removing the
  account in use switches to another saved one.
- Discord logins are stored as private settings, left out of backups and sync unless private settings are included.
- Choosing a cover or a backup file still works when Android closes the app behind the file picker.
- An extension install left unanswered, for example by going to the home screen, no longer blocks the ones after it.
- Resuming from History skips chapters hidden by the entry's filters.
- A tracker request that ends after an entry was removed or switched to another one no longer brings the old one back
  or sends its chapter to the new one. Changing the progress or status drops an older chapter still waiting to be sent.
- An extension install with the legacy installer no longer stays on Installing when its prompt closes without an answer.
- Installing an extension no longer crashes the app when the device is too busy to start the install in time.
- Refreshing only the chapters keeps the source's choice to skip an entry in library updates.

### Other

- Updated the image decoder and its libraries. JPEG XL images use a new decoder.

## [v1.11.1] - 2026-12-18
### Fixed
- The splash screen shows the logo on its own again; the ringed icon was clipped into a polygon on some phones and
  to a thin sliver on others.
- The entry screen's cover-based theme follows the cover as soon as it loads, and wide covers get their wide layout.
  Covers of Local source entries colour the theme too.
- Google Drive sync could miss the file it had uploaded and keep adding new ones, or upload over other devices'
  changes when looking it up failed.
- Library entries restored from old backups were left out of sync.
- A library search that hides the open category returns to it once the search is cleared.
- The update errors notification goes away once every failed title has updated.
- Editing a Local source entry's artist or genres could bring the old ones back on the next refresh.

## [v1.11.0] - 2026-12-17
### Changed
- The library update's "skip completed" restriction also skips cancelled entries.

### Improved
- What's new, What's coming and the update screen open and scroll smoothly however long the release notes are.
- Reading aloud skips decorative symbols such as stars, squares and brackets around system messages instead of
  saying their names.
- Global search over many sources no longer pins the CPU or freezes: results are added in batches, sorted once per
  batch, instead of re-sorting the whole list for every source on every IO thread.
- Tablet sheets fade out before closing and fit screens narrower than their usual width.

### Fixed
- The ring around the app icon and splash screen is a true circle; its traced outline had flat spots and a corner.
- A global search over many sources could hang browsing, searching and covers across the app until a restart: a burst
  of database transactions took every IO thread.
- Starting a new global search while the previous one's results were still arriving could mix old results in.
- A global search started right after the app opened found nothing, and could reset the Pinned filter to All.
- Theme, dark mode, pure black and custom colour changes, including those from a restored backup, apply at once
  instead of after a restart.
- Restoring a backup could fail just after it started, and its progress could jump back, when steps finished together.
- Shikimori: logging in failed since Shikimori stopped sending the token's creation time.
- MangaUpdates: an entry added to the wish list showed chapter 1 as read.
- A Cloudflare challenge that failed on an outdated WebView could crash instead of suggesting a WebView update.
- Long text in category names, text settings, source filters and the extra migration search didn't scroll with the
  cursor.
- The cleared-cache, database-entry and new-chapter counts use singular forms where they apply.
- The password dialog's eye icon showed the current state instead of what a tap does.
- A setting slider over a single value crashed.
- An extension that throws an internal error (instead of a network one) shows as failed in browse, global search,
  migration and the novel screen instead of crashing the app.
- An extension cancelling its own request silently stopped a download or migration; it now fails that item.
- Switching the global search source filter while results were arriving dropped the ones still queued.
- What's new from the just-updated dialog never opened if the screen rotated or the theme changed while it loaded.
- Reading aloud to the end of the last chapter, or with "continue to the next chapter" off, left that chapter unread.
- Local source: Order by date sorted by title.
- Restoring a backup lost when entries were added to the library, which sync relies on.
- A chapter downloaded for a source sharing its folder with another (an obsolete copy of the same extension) only
  showed as downloaded after a restart.
- A long status or source name pushed the novel header's row off screen.
- Closing a WebView left its other open windows running.
- Opening an entry from the duplicates sheet left the sheet open over it.

### Removed
- Mullvad DNS over HTTPS, which Mullvad shut down; anyone using it goes back to no DNS over HTTPS.

## [v1.10.0] - 2026-12-07
### Added
- Extension stores show their own icon when their index names one.

### Improved
- Backups are created several times faster for large libraries: the chapters, categories, tracking and history
  of 500 entries at a time come from one query each, instead of a query per entry and kind.
- The default user agent and WebView client hints follow the installed WebView's Chrome version, so sites see the
  same browser in both; third-party cookies are allowed in WebView, which some login flows need.
- Kitsu: requests keep to Kitsu's rate limit instead of running into Cloudflare challenges.

### Fixed
- Opening a link, file or setting no installed app can handle showed a crash; it now says no app was found.
- Lists that hold rows with the same title (extensions, history, upcoming, downloads, tracker search) could crash or
  drop rows.
- Saving a track after reading threw away changes the tracker had made to it.
- Saving a cover with nothing to save said it was saved.
- The extension language filter showed nothing when it failed to load; it now shows the error.
- Up from a reader opened from a notification or shortcut closed the app instead of opening the novel.
- Extensions whose sources implement Source directly moved their downloads on every launch and were missing from the
  language filter and migration.
- Local source: one unreadable EPUB hid every other file of the novel.
- Rows of a source's home screen vanished when fast scrolling.
- Refreshing the library under a category filter updated only the Default category.
- Preview builds whose tag is not a build number failed the update check.
- Sheets with a text field were covered by the keyboard.
- The splash screen and the large notification icon now match each build's launcher icon (blue ring for release,
  yellow for debug, purple for preview); notifications showed Komikku's old logo, and the release build's
  notification accent was Komikku's red.
- Related titles were missing for extensions whose code is minified.
- Two backups made within the same minute got the same name, and the second one no longer opened with the app.
- Settings search showed breadcrumbs reversed in right-to-left languages.
- A downloaded app update stayed in the cache after it was installed.

## [v1.9.0] - 2026-11-29
### Added
- Reader: text selection in both reading modes, with Remove text and Replace text in the selection menu, which add a
  text replacement for every chapter (as LNReader does).
- Reader: pulling a little further past the end of a chapter opens the next one at its title, and past the start
  opens the previous one at its end, with a haptic tick when letting go will switch; pulling back below that point
  calls it off.
- Reader: continuous scrolling (now an option, off by default) also carries on up into the previous chapter; after
  reading into the next chapter, the one before stays above it.
- Reader: search in the chapter, Refresh chapter (fetches it again past the cache), Open in browser and Share, a
  Scroll to top button, and previous/next chapter in the bottom bar in both modes.
- Reader settings from LNReader: bionic reading, centre and right alignment, LNReader's fonts (Lora, Nunito, Noto
  Sans, Open Sans, Arbutus Slab, Domine, Lato, PT Serif, OpenDyslexic) and colour presets, swipe between chapters,
  a horizontal seekbar option, page turns without animation, a voice choice and whether reading aloud continues into
  the next chapter.
- Images open full screen, with pinch and double-tap zoom.

### Changed
- Reader taps follow LNReader: in scroll mode a tap opens the menus unless Tap to scroll is on (off by default), which
  scrolls three quarters of a screen, as do the volume keys; in paged mode the side thirds always turn pages. A tap
  that stops a fling, dismisses a selection or opens a link no longer also opens the menus.
- Turning back past the first page in paged mode opens the previous chapter at its last page, and a swipe on a
  chapter's transition page opens the chapter beyond it, as tapping already did.
- A chapter opened by turning or pulling to it slides in from that side, and paged mode gives a haptic tick when a
  turn goes into another chapter.
- Paged mode shows the page number and page count instead of a percentage.
- Text is left-aligned by default, as in LNReader; hyphenation follows the novel's language rather than the phone's.

### Removed
- The JavaScript engine inherited from Tachiyomi's extension API, which nothing in Yomikku or its extensions used.

### Fixed
- Reader: the menu icons and text were dark and hard to see with a dark app theme.
- A source's home rows said "No results found" when loading failed; they now say why (a Cloudflare challenge, no
  connection).

## [v1.8.0] - 2026-11-28
### Added
- Custom smart-update intervals, and the library filter for them, in release builds.
- A warning when a saved extension repo now points to a repo signed by a different key, which is no longer updated
  until it is removed and added again.
- Confirmation before resetting the info of selected library entries.

### Improved
- Requests queued behind a failed Cloudflare challenge fail at once instead of each opening its own WebView.

### Fixed
- MyAnimeList: logging in failed when Android stopped the app while the browser was open.
- Resuming from History started from the first chapter when chapter filters hid the last read one or it was gone;
  double-tapping the History tab could resume an entry hidden by the search or filters.
- Extensions showed as obsolete when their repo failed to load, and a repo saved without a key listed nothing until
  its first refresh.
- Global search and migration search hid one of two sources sharing a name and language.
- Sync restored chapters, tracking, history, edited info and private settings even when the sync settings left them
  out, undid library additions and removals made on the other device, and rolled back notes and memo.
- Chapters sent to trackers twice when the last page was reached twice in a row.
- Updates could replace an entry's source cover URL with its custom cover.
- Sources sharing a download folder lost their link to it after a restart.
- Migration: migrating an entry onto itself deleted its downloads, failed migrations were silent, the Migrate tab
  could load forever, and its obsolete filter and descending sort were wrong.
- An app lock time range crossing midnight never locked the app.
- Browse > Sources crashed on a source category named "lastused", and a source feed row whose saved search was gone
  crashed the feed; a 21st feed row could be added.
- Long-press range selection could go out of bounds after the list changed.
- Editing a local entry's info with the status left on Default cleared its status; reset custom info came back after
  a restart.
- Closing a chapter selection flashed the remove-bookmark button.
- WebView: JavaScript dialogs of a page could pop up after its screen closed, header names were matched
  case-sensitively and a source URL with upper-case letters lost its headers.
- Startup crash on Android TV devices without Chrome.
- Cover colours: a cover was copied into memory even when its colours were known, and the colour map wasn't
  thread-safe.

## [v1.7.0] - 2026-11-07
### Added
- An "All" download option, on the entry page and for library selections, that queues every chapter not yet
  downloaded, read or not.
- Extensions are found on ROMs that hide the list of installed apps behind an extra permission (such as Honor's
  MagicOS): the app asks for it.

### Changed
- Edit info and the download queue are redrawn in Material 3, matching the rest of the app. Edit info shows the
  entry's cover, which can be changed or reset there.

### Fixed
- Reader: the status and navigation bar icons were white over the Light and Sepia themes in dark mode.
- Reset info on a local source entry didn't clear its author, artist, description or status.
- The library update could stay at 0% forever when it couldn't start as a foreground job (seen on Android 8).
- Applying source filters after clearing the search field searched the previous query again.
- A store refresh could replace a saved store with a different store, listing its extensions under the wrong store,
  and re-enabled a disabled store whose address had moved.
- An extension update signed by a different key now stops with a message instead of failing to install.
- A cover that the device's image decoder failed on could crash the app while reading its colours.

### Other
- The remaining XML screens moved to Jetpack Compose; the FlexibleAdapter library is gone.

## [v1.6.0] - 2026-10-31
### Changed
- Covers and images decode with the same image decoder Mihon uses, which makes the app about 11 MB smaller.

### Improved
- The browse feed refreshes once each time the browse tab is opened, not on every navigation back to it.

### Fixed
- Read downloads of entries in no category were deleted even with the Default category excluded from deletion.
- A failed extension update could leave the extension uninstalled.
- Tab badges disappeared when the tab label was too long.
- An exclusion search in the library (`-word`) hid every local source entry.

## [v1.5.0] - 2026-10-24
### Added
- A setting under Advanced to keep credentials out of logged request headers (on by default).

### Improved
- Library updates start with the sources that hold the most entries.

### Fixed
- A library update that found new chapters for many entries could freeze the app while it posted their notifications.
- Removing a novel from the library reloaded its cover everywhere it was shown.
- With the feed tab hidden, opening extensions from a notification opened Migrate.
- Leaving a source's listing while a page loaded could show it as failed.
- The tracking sheet closed on an outside tap or back while on its search screen.

## [v1.4.0] - 2026-10-19
### Added
- Text replacements (Settings → Reader): change or remove words and lines in every chapter, as plain text or a
  regular expression. A paragraph left empty is dropped, and reading aloud reads the result.
- A custom reader theme with your own background and text colours.
- Auto-scroll from the reader menu: the text scrolls by itself at a speed you set, or the page turns on a timer in
  paged mode. It pauses while the menu is open and carries on into the next chapter.
- An optional line with the time and battery level while reading.

### Improved
- Reading aloud now behaves like other audio: it stops for a phone call, when another app starts playing, or when
  headphones are unplugged.
- Reading aloud skips divider lines such as "* * *" and no longer says "quote" around quoted paragraphs.
- When a source repeats the chapter's title at the top of its text, the repeat is left out.
- Text can be made larger, up to 50.

### Fixed
- Sources that set an Origin header made the WebView close as soon as it opened.
- Opening a link to another site in the WebView sent it the source's headers.
- Downloads were not found for a source sharing its name with an uninstalled source.
- Loading cover colours could leave files open.
- WebDAV sync failed to upload to servers that check ETags strictly, and reported success when the upload was
  rejected.

## [v1.3.0] - 2026-10-15
### Added
- Extensions that fail to load are listed under Installed with the reason, and can be updated from their store,
  which is often what makes them load again.

### Improved
- Chapter numbers are recognized from the whole chapter list: a number every chapter name shares is no longer taken
  as the chapter number, volumes are no longer read as chapter numbers, and chapters without a number are numbered
  from the chapters around them.
- Starting a download right away no longer reads the database on the main thread.

### Fixed
- Downloading new chapters after a refresh cleared the chapters selected on the novel screen.
- A novel with a blank title was listed as a duplicate of every library entry.
- A download stopped just after it finished was downloaded again.
- Novels added to the library without being opened never got their details from a library update.
- The downloads index could be left half written if the app was killed while saving it.
- Delete after read left the downloads of duplicate chapters that were marked read along with it.
- Kitsu and Shikimori could refresh an expired login twice when several requests found it expired at once.
- A chapter refresh that failed partway could leave the chapter list half updated.
- Opening a link to a chapter the app had not loaded yet could fail to find the chapter.
- Restoring a backup that listed a chapter twice could lose its read, bookmark or progress state.
- Chapter numbers could be misread with the device set to a language that writes decimals with a comma, and a chapter
  name holding "#" could crash number recognition.
- Sites that put a Cloudflare challenge on a request other than a page load (like a search) were never solved.
- A source filter or setting whose saved choice no longer exists crashed the screen.
- Installing several extensions at once could drop some installs, and a device with no install confirmation screen
  crashed instead of failing the install.
- Updates were offered from a store signed with a different key than the installed extension, which cannot replace it.
- An extension store removed while the stores were refreshing came back.
- Some Samsung devices on Android 9 to 11 crashed at startup.
- On tablets, the empty area beside the chapter selection actions blocked taps.
- Downloaded chapter images could show up in gallery apps.
- Chapter count badges on library covers were cut off at larger font sizes.
- Deleting a category used in the Updates filter left the filter active with nothing to uncheck.

## [v1.2.0] - 2026-10-09
### Improved
- Novels showing the same cover share one load instead of each downloading and decoding it.
- Chapter and update lists look up the download queue once per list.

### Fixed
- Content read from local archives could fail to load when it was read in chunks.
- Restoring a backup lost the names of sources that are not installed.
- A damaged app image could crash every launch on Android versions before 17.
- Range selection in the library crashed when the last selected novel was in another category.
- A restored screen could be drawn together with its original during navigation.
- The tracking start date taken from reading history was shifted by the timezone.
- Settings search did not match preference group headings.

## [v1.1.0] - 2026-10-05
### Added
- Sponsor button on the More screen, linking to Ko-fi.

### Fixed
- "Skip duplicate chapters" merged every chapter without a number into one.
- Restoring a backup counted reading time more than once for a chapter listed twice.
- Restoring a backup over an existing track paired the backup's remote entry with the stored one's title and link.
- Global search could drop a source's results when several finished at once.
- Entries tracked with a tracker that sets no remote id were all marked as duplicates of each other.
- Tapping around the buttons in tracker search changed the selected result.
- The chapter header showed a missing chapter count with missing chapter indicators hidden.
- Download error notifications kept the first one's time and the previous warning's text.
- A novel's categories and the updates list could come back out of order.

## [v1.0.1] - 2026-09-24
### Fixed
- Syncing no longer restores the whole library again and again when nothing changed. Novels were matched by title and author as well as source and address, a synced novel's original title was never saved, and a chapter whose state matched but whose version was newer was skipped, so each device kept finding the other's library changed. A sync also restored every kind of data whatever the sync settings said.
- Syncing a large library no longer runs out of memory while uploading, and when memory does run out the sync says so instead of staying on "running".
- Covers downloaded without a disk cache no longer come out partly drawn. The cover colours were read from the same download the image was being decoded from, and each reader took part of it.
- The updates and lock screen widgets no longer fail when they have only text to show (no recent updates, or the app locked).
- Library search from a source name's long press menu finds that source's novels. It searched for the name as shown, which can carry the source's language, and no novel's source matched it.
- Scrolling through a source no longer leaves every novel it passed watching the database for the rest of the visit.

## [v1.0.0]
First release: a light-novel reader built on Komikku, with a native text reader, EPUB import and export, and Kotlin extensions ported from LNReader's plugins.

### Added
- Export a novel's downloaded chapters as an EPUB from the novel screen's menu; it runs in the background with a progress notification.
- Downloaded chapters keep their images, so they read fully offline.
- Each novel can have its own reading mode, scroll or paged, from the reader's settings.
- Read chapters aloud with the system's text to speech; the reader follows the paragraph being spoken and carries on into the next chapter.
- Add your own TrueType or OpenType font files to read in.
- Scroll mode reads on into the next chapter without stopping, which can be turned off in the reader settings.

### Changed
- Local EPUBs are split into the chapters their table of contents lists, joining or splitting files as needed, and pages with no text are left out.
- Tracker searches on AniList, MyAnimeList, Kitsu, MangaUpdates, Shikimori and Bangumi find the novel instead of its manga adaptations.
- Shikimori is reached at its new shikimori.io address.
- The text reader shows the chapter transition, loading and error screens the image readers had.
- Related titles are off by default, so opening a novel doesn't send a burst of searches to its site.
