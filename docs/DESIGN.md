# Archive TG for Android

Build a native, read-only viewer for one self-hosted Archive-TG server.
A reader can connect, browse backups, find a message, play media and share a permitted file.
The app contacts only the selected archive. External links and Maps open on a user action.
Use the [HTTP contract](API.md) for payloads and the [parity checklist](PARITY.md) for acceptance.

The baseline is [iOS 01c778d](https://github.com/GeiserX/Archive-TG-iOS/tree/01c778d).
Use shipped behavior where its [design history](https://github.com/GeiserX/Archive-TG-iOS/blob/01c778d/docs/DESIGN.md) records several iterations.
Tablet layouts, the bundled demo and Ogg playback all shipped.

## Platform decisions

| Decision | Reason |
|---|---|
| Keep the display name Archive TG and use `io.github.geiserx.tgarchive` for namespace and application ID. | The package matches the iOS identifier and the product stays recognizable. |
| Use Kotlin, Compose and Material 3 in a single `:app` module. | One activity and a small set of related screens need no separate build boundaries. |
| Follow the [scaffold](https://github.com/GeiserX/Archive-TG-Android/tree/f3c8e7a7118203ddf0243035ec9cb54f3d17e88b). Use its Gradle wrapper, version catalog, JVM 17, compile SDK 37.2 and target 37. | The scaffold pins compatible tools and exposes current platform behavior. |
| Use minSdk 26 (Android 8.0). | This matches CashPilot and Pumperly, supplies native `java.time` and covers 99.0% of the reported device distribution. |
| Keep a real dark scheme and a light scheme. Use dynamic colors from API 31 and teal fallbacks below it. | System appearance should work in every pane, dialog, loading state and error. |
| Use coroutines, immutable screen state, ViewModels and lifecycle-aware StateFlow collection. | Screen work cancels cleanly and survives configuration changes. |
| Have `TGArchiveApp` own one manual `AppContainer`. Pass dependencies and event callbacks down. | Explicit constructors support fakes without Hilt or a service locator in every composable. |
| Use OkHttp, kotlinx.serialization, Coil 3 and Media3. | One HTTP stack enforces the same access and caching rules for every type of content. |
| Ship no Play Services, analytics, ads, remote fonts, proprietary map SDK or WebView. | The app can work on F-Droid devices and keeps archive data with the chosen server. |
| Keep pages in memory. Persist only the session, user preferences and bounded, disposable media caches. | Reopening content must respect current server permissions. |

### Device coverage

On 12 December 2026 the [Google distribution feed](https://dl.google.com/android/studio/metadata/distributions.json)
summed to 0.990 for `apiLevel >= 26`.
The [dated table for 1 October 2026](https://composables.com/android-distribution-chart) reports 99.4% at 24,
99.0% at 26 and 97.0% at 28. These are distribution estimates. They do not measure every F-Droid device.

- [AndroidX](https://developer.android.com/jetpack/androidx/versions) defaults to 24. Core [ExoPlayer audio and video](https://developer.android.com/media/media3/exoplayer/supported-devices) require 23. Verify actual Compose and Media3 artifacts with the merged manifest in CI. Neither use case justifies dropping Android 8.
- [Coil animated WebP](https://coil-kt.github.io/coil/api/coil-gif/coil3.gif/index.html) needs 28. A still or emoji covers 26–27 and retains two percentage points of reach.
- [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) supports document creation from 19. The [photo picker](https://developer.android.com/training/data-storage/shared/photo-picker) selects input. A read-only viewer needs no import flow or storage permission.
- Use AndroidX Back with [predictive back](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture) on supported systems from 33. Keep ordinary Back below 33. AppCompat also supports [per-app locales](https://developer.android.com/guide/topics/resources/app-languages) on older devices.
- Request INTERNET. When targeting 37 or higher, Android also requires [local network permission](https://developer.android.com/privacy-and-security/local-network-permission) on Android 17+ for LAN access. Request it only when the user connects locally. Explain denial and allow retry. Keep remote servers and demo usable without it.

## File ownership and merge order

Paths below start at `app/src/main/java/io/github/geiserx/tgarchive/` unless they name a repository path or resource.
Test packages mirror production under `app/src/test/java/` and `app/src/androidTest/java/`.
Each feature owner writes its own unit and Compose tests. Lane I owns shared test infrastructure and cross-screen scenarios.
The bootstrap PR creates the initial files. After it lands, each file has one owner.

| Lane | Exclusive paths after bootstrap | Why |
|---|---|---|
| A · HTTP and session | `api/**` including `api/model/**`, `session/**`, `feature/connect/**`, `feature/signin/**`, `app/src/test/resources/fixtures/**` | Login, transport, validation and data shapes must agree. |
| B · Lists | `feature/chats/**`, `feature/topics/**`, `ui/shared/{Avatar,PreviewText,RelativeDate}.kt` | Lists, headers and search reuse one title, preview, service and date implementation. |
| C · Thread | `feature/thread/**` including `cells/**`, `MessageContent.kt` and `EntityText.kt` | The thread owns pagination, row layout and every cell including playback controls. |
| D · Media | `media/**`, `feature/media/**` and `app/src/main/res/xml/share_paths.xml` | One owner handles protected images, players, file lifetime and viewer gestures. |
| E · Search | `feature/search/**` | Global search has its own query, paging, highlighting and cancellation rules. |
| F · Demo and settings | `demo/**`, `app/src/main/assets/DemoArchive/**`, `feature/settings/**` and `feature/about/**` | Settings, demo state and bundled data must stay coherent. |
| G · Navigation and integration | `TGArchiveApp.kt`, `AppContainer.kt`, `MainActivity.kt`, `ui/navigation/**`, `ui/theme/**`, `ui/PlaceholderScreen.kt`, `ui/shared/ErrorBanner.kt`, manifest, network policy, color and theme XML | One owner registers screens, permissions, FileProvider and cleanup callbacks. |
| H · Languages | `app/src/main/res/values*/strings.xml`, `res/xml/locales_config.xml`, `res/resources.properties`, `ui/locale/**` | Shared keys and format arguments must stay synchronized. |
| I · Build and verification | Gradle files and wrapper, `app/proguard-rules.pro`, `AppVersion.kt`, `.github/**`, `scripts/**`, test packages `support/**` and `smoke/**`, launcher resources, `fastlane/**`, `fdroid/**`, release notes and privacy text | CI, signing, versioning and distribution need a single source of truth. |

1. Merge scaffold first so every branch starts with the same package and CI. Land these docs alongside it.
2. Lane I enables the catalog dependencies and serialization plugin in one build change. Include `media3-datasource-okhttp`, `coil-gif`, AndroidX AppCompat, MockWebServer and coroutine tests. Leave MapLibre unlinked. This avoids parallel Gradle edits.
3. Merge A's models, repository, session interfaces and source types next. G publishes the route types and shared banner. H publishes both string tables. These contracts unblock the features. Introduce resource references or a narrow temporary lint exclusion for pending keys and remove it before release.
4. Lane A finishes session and forms while B, D, E, F, G and I work in parallel. C can start its state and cells against the published contracts. B and D land shared UI and playback before C and E integrate those views. Use fakes in tests. Keep each PR buildable.
5. G alone wires finished screens into the shell and removes the placeholder. H removes obsolete scaffold copy after that change. Lane I runs the integrated smoke, proof and release gates. A lane requests a change from the owner of a shared file instead of editing it twice.

## Shared Kotlin contracts

Use the [wire names and nullability](API.md) in `api/model`. Use camelCase properties, e.g. `replyToMsgId`.
`Instant` means `java.time.Instant`. IDs use Long except opaque keys. Counts use Long and checked UI sizes use Int.
Unwrap simple list envelopes in A. F supplies a second repository using the same models.
Every suspend call either returns its declared type or throws `ArchiveException` with a typed `ApiError`.
Propagate `CancellationException` unchanged so discarded work cannot surface as an error.

```kotlin
// api/ArchiveRepository.kt
sealed interface Cursor {
    data object Newest : Cursor
    data class Before(val date: Instant, val id: Long) : Cursor
    data class BeforeId(val id: Long) : Cursor
    data class After(val id: Long) : Cursor
}
data class MessagePage(val messages: List<Message>, val dropped: Int)
sealed interface MediaRequest {
    data class Original(val ref: String, val key: String) : MediaRequest
    data class Thumb(val ref: String, val key: String, val size: Int = 400) : MediaRequest
    data class Avatar(val ref: String, val messageId: Long? = null) : MediaRequest
}
sealed interface MediaSource {
    data class Remote(val url: HttpUrl) : MediaSource
    data class Asset(val path: String) : MediaSource
    data object Missing : MediaSource
}
interface ArchiveRepository {
    suspend fun chats(limit: Int = 50, offset: Int = 0, search: String? = null,
                      archived: Boolean? = false, folderId: Long? = null): ChatsPage
    suspend fun chat(ref: String): Chat
    suspend fun folders(): List<Folder>
    suspend fun archivedCount(): Long
    suspend fun topics(ref: String): List<Topic>
    suspend fun messages(ref: String, limit: Int = 50, cursor: Cursor = Cursor.Newest,
                         topicId: Long? = null): MessagePage
    suspend fun search(query: String, limit: Int = 20, offset: Int = 0): SearchPage
    suspend fun stats(): ArchiveStats
    fun source(request: MediaRequest): MediaSource
}
interface ArchiveApi : ArchiveRepository {
    suspend fun health(): Health
    suspend fun authCheck(): AuthCheck
    suspend fun login(username: String, password: String): LoginResponse
    suspend fun tokenLogin(token: String): LoginResponse
    suspend fun logout()
}
```

A's `session/SessionStore.kt` exposes `val phase: StateFlow<Phase>` with Restoring, Connect, SignIn and Ready.
Ready carries a `Session`. SignIn carries the server and optional end reason.
Keep form inputs in memory outside routes. G supplies a demo factory from F. This keeps the core independent of assets.

```kotlin
data class Session(val generation: Long, val repository: ArchiveRepository,
                   val host: String?, val username: String?, val role: Role,
                   val noDownload: Boolean, val isDemo: Boolean)
enum class Role { MASTER, VIEWER, TOKEN, ANONYMOUS }
interface SessionActions {
    suspend fun restore()
    suspend fun connect(input: String)
    suspend fun signIn(username: String, password: String)
    suspend fun signInWithToken(token: String)
    suspend fun startDemo()
    suspend fun signOut()
    suspend fun sessionEnded(generation: Long)
    suspend fun clearCache()
}
```

G owns `ui/navigation/Route.kt`. Mark each route and the sealed type `@Serializable` for typed navigation.
Use callbacks `onOpen: (Route) -> Unit` and `onBack: () -> Unit`.
Pass `session: Session` to signed-in screen entry points. Keep titles in screen state.
Lane A owns root phases outside this stack so Back cannot resurrect a previous login.

```kotlin
sealed interface Route {
    data object Chats : Route
    data object Archived : Route
    data class Topics(val ref: String) : Route
    data class Thread(val ref: String, val topicId: Long? = null,
                      val anchor: Long? = null) : Route
    data class Viewer(val ref: String, val messageId: Long, val key: String) : Route
    data object Search : Route
    data object Settings : Route
    data object About : Route
}
```

C owns `feature/thread/MessageContent.kt`. Text, service rows and metadata remain on Message so captions survive.
Lane A supplies `MessageMedia`, `RawData`, `Contact` and `Poll`. D defines `MediaTarget` for the viewer callback. C constructs it on a cell tap.

```kotlin
sealed interface MessageContent {
    data object None : MessageContent
    data class Photo(val media: MessageMedia) : MessageContent
    data class Video(val media: MessageMedia) : MessageContent
    data class Animation(val media: MessageMedia) : MessageContent
    data class VideoNote(val media: MessageMedia) : MessageContent
    data class Voice(val media: MessageMedia) : MessageContent
    data class Audio(val media: MessageMedia) : MessageContent
    data class Document(val media: MessageMedia) : MessageContent
    data class Sticker(val media: MessageMedia, val emoji: String?) : MessageContent
    data class Location(val kind: String, val raw: RawData?, val media: MessageMedia?) : MessageContent
    data class ContactCard(val contact: Contact?) : MessageContent
    data class PollCard(val poll: Poll?) : MessageContent
    data class Unsupported(val kind: String) : MessageContent
}
// media/MediaTarget.kt (D)
data class MediaTarget(val ref: String, val messageId: Long, val media: MessageMedia)
interface Playback {
    val state: StateFlow<PlaybackState>
    fun toggle(target: MediaTarget)
    fun stop()
}
data class PlaybackState(val target: MediaTarget?, val status: PlaybackStatus,
                         val elapsedMs: Long, val durationMs: Long?)
enum class PlaybackStatus { IDLE, LOADING, PLAYING, PAUSED, UNSUPPORTED, FAILED }
```

Use `fun Message.content(): MessageContent` and `onMedia: (MediaTarget) -> Unit`.
D resolves the original and thumbnail through `session.repository.source`. Reject missing IDs and restricted targets before resolution.
G retains the selected target above the thread while the viewer is open. Only ref, ID and key travel in navigation. Revalidate or close if the target no longer exists after recreation.
B supplies `@Composable fun Avatar(ref: String, title: String, messageId: Long?, enabled: Boolean, modifier: Modifier = Modifier)`
using the active session's image loader. Here enabled means an avatar URL exists.
G passes the loader via a scoped CompositionLocal. This avoids making list cells construct clients.

## Entry and exit

1. **Restore.** Show progress once per process. Store the sanitized base, cookie and expiry, role, name and download flag atomically in app-private, backup-excluded storage protected by Android Keystore. Keep last-server and last-username hints separately. A corrupt record returns to Connect. Uninstall removes local state, so Android cannot run the iOS Keychain reinstall logout. A stranded server session expires naturally.
2. **Verify.** Expired cookies go directly to Sign In with an expiry notice. Otherwise show the session and check it in the background. Refresh current permissions before unlocking newly allowed actions. Preserve the session on transport failure because a network outage says nothing about revocation.
3. **Connect.** Show introduction, docs, address, Paste, Continue and Try the Demo. Trim surrounding whitespace. Accept a host, optional port and path prefix, or HTTP(S) URL. Default to HTTPS. Reject embedded whitespace, missing hosts and other schemes. Allow plain HTTP only for explicitly local destinations. Check local names and resolved addresses before connecting because user-selected LAN servers need no public certificate. Keep platform certificate checks and honor Secure cookies. Require HTTPS if a LAN server marks its cookie Secure.
4. **Paste.** Only a user action reads the clipboard. Take the first nonblank item and probe its sanitized base immediately. Split the fragment at `&` and take a nonempty `token=` value verbatim. Keep percent escapes, case and plus signs. Ignore query tokens. A bare token belongs only in Sign In. Show the actual destination. A full link for another base must go through Change Server before submission so a token cannot reach the wrong archive.
5. **Discover.** Probe `/api/auth/check` without a cookie. Setup links to access docs. Proxy identity shows an unsupported notice. Anonymous mode saves a cookieless session. Otherwise show Account or preselect Share link. Changing server can be cancelled. A new server, pasted link or end reason resets the form to avoid stale input.
6. **Submit.** Show host, session explanation, account and link tabs, field help and progress. Trim usernames and surrounding token whitespace. Preserve typed passwords. Disable empty and in-flight submissions. Serialize session changes. Wait for previous cleanup, release an old session, post once and verify. Disable transparent replay for login POSTs. Save only the verified session. Clear sensitive fields when done. Never save passwords, links or tokens in bundles, logs, analytics or navigation. Apply [error rules](API.md#requests-and-failure-rules) to both methods.
7. **Leave.** Confirm Sign Out or Disconnect from the initiating row. Exit Demo is immediate. Hide private screens and invalidate persisted state immediately. Keep the old jar only for best-effort logout within five seconds. A transport failure gets a one-time local-only notice. Return account and link users to Sign In. Return anonymous and demo users to Connect. This releases a scarce session slot whenever the server is reachable.
8. **Wipe.** End a revoked generation only once, without another logout. Cancel its work and reject later requests as cancelled. Drain writes before evicting caches. Stop players, clear decoded data, temporary files, cookie, pages, banners and navigation. Wait before installing another session. Stale callbacks cannot wipe the replacement. Clear Cache runs the media cleanup alone and shows confirmation while keeping the login.

## Screens and navigation

| Screen | Flow and behavior | Why |
|---|---|---|
| Chats and Archived | Load 50 at a time. Fetch folders and archived count concurrently on the unfiltered first page. Offer All, folder emoticon and title, pull refresh and server title search. Debounce typing by 300 ms. Apply folder changes immediately. Show Archived only for a positive count on the unfiltered root. Exclude folders on the archived page. | Server-side filtering and opaque refs preserve account scope. An optional side request should never hide the chat list. |
| Chat row | Use title, joined names, @username, then Deleted account. Keep names with a deletion badge. Show forum icon, relative preview date and a single preview line. Use the same service and kind labels as the thread. | Two private chats can have the same name. The preview already reflects access and deletion filters. |
| Topics | A forum opens topics in the list pane. Drop hidden rows and stably partition pinned first. Show emoji or RGB glyph, title fallback, count, last date, pin and lock. Allow closed topics to open. | Archived topics stay readable. Passing topic ID on every request prevents unrelated messages appearing. |
| Thread | Load optional chat metadata and first page together. Show a local-day header, sender runs, selectable text, captions, replies, forwards, reactions and marks. Open media through the viewer callback. | A metadata failure must not hide readable messages. One row identity keeps the user's place. |
| Search | Debounce by 300 ms. Trim and cap at 500 Unicode code points on a grapheme boundary. Empty clears immediately. Page 20 results. Dedupe by ref and ID. Open even a forum hit directly in its thread. | The hit has a topic title but no topic ID. A global query must never invent one. |
| Search results | Show sender, topic, chat, avatar, date, deleted and transcript indicators. Collapse whitespace. Highlight complete words matching any letter or number prefix. Fold case, accents and width. Show up to 180 characters. When the first match starts past 60, keep 40 before it. Mark clipped ends with ellipses. | Highlighting should explain a server match even in long messages. |
| Settings | Show host and role. Show username for owner and viewer. Show the link label or generic role for tokens. Show open-server and demo states distinctly. Show download restrictions. Fetch stats on open, pull or retry. Respect show_stats and omit absent values. Offer Clear Cache, About and the applicable exit action. | The user needs to know where data lives and why an action may be missing. |
| About | Show icon, name, version name and code, independence disclosure and links to Android privacy policy, source and GPL-3.0-or-later license. | A recipient can identify the build and find its corresponding source. |

Each list distinguishes first load, empty, no matches, refreshing, loading more and error.
Only global search has the missing-index explanation and offset-limit hint.
Replace work on a changed query. Cancel calls and ignore stale generations because cancellation can race a response.
Preserve rows on refresh failure. Clear unrelated results on a failed new query.
Retry the failed page and query. A dismissed connection banner must leave an inline retry.
Treat a 404 on a thread as unavailable. Alert once, clear that detail on acknowledgment and invalidate all chat lists.
Do not drop the session.

### Reading a thread

- Use one oldest-first `LazyColumn` keyed by message ID per route. Merge overlapping pages by ID, keeping the newer copy. Sort on date then ID for stable order when dates tie.
- Place the newest message once after initial measurement. On prepend retain the top visible ID and pixel offset. Reserve media dimensions before decoding so loaded images cannot shift the viewport.
- Follow [cursor rules](API.md#messages). Serialize loads. A replacement pane waits for unfinished work and retries the sentinel when idle. Track the failed direction. Otherwise an edge spinner can outlive the only request.
- Start a search jump with `before_id=anchor+1`. If the hit ends the page, load newer context before centring it. Highlight the hit. Hold automatic newer paging until initial placement finishes. A missing hit falls back to the newest loaded row. Jump to Latest replaces the window with a fresh newest page so it cannot leave a gap.
- Break runs on local day, service row, direction or sender ID change. Use sender name when the ID is absent. Show incoming names and avatars only at the start of group runs. Reserve the column for later rows. Keep outgoing on the trailing side. This follows the current iOS model, which excludes private chats and channels.
- Render service actions as centred capsules. Prefer the stored sentence. Otherwise reuse the preview action table with the sender when known. Use a neutral event glyph for unknown actions so no invented action appears.
- Compose spans on the original UTF-16 text. Validate ranges without integer overflow. Reject split surrogate pairs. Combine overlapping styles. Only open HTTP(S) with a host or email links. Add HTTPS for bare domains. Leave unsupported entities as text because entity loss must never erase the message.
- Suppress replies to the topic or thread root. Otherwise show the sender and two lines of quote or media label. Use raw forward name. Show edited when `(editDate != null && editHide != true) || versionCount > 0` with absent count treated as zero. Keep muted deletions, pin and local time visible. See [row details](PARITY.md#thread-and-text).
- Dispatch on valid media type first. With no media row try raw or snapshot poll, venue, live point, geo, contact in order. Prefer each non-null poll snapshot field. Match results by option and divide by the larger of total voters and summed counts. Zero denominator means no fill. This also handles multiple-choice polls.

## Adaptive layout and input

Use one resizable edge-to-edge activity. Recompute [Material 3 adaptive list-detail](https://developer.android.com/develop/ui/compose/layouts/adaptive/list-detail)
directives from the **window** and separating folds. Never lock orientation.
Use a bottom bar on compact widths and a rail when space permits.
Compact (<600 dp) and medium (600–839 dp) default to one pane.
Expanded (≥840 dp) shows list and detail if both fit on safe sides of any hinge.
Keep a single navigation model above changing pane layouts so resizing preserves identity.

| Failure seen on iOS | Android rule and regression test |
|---|---|
| A phone layout wastes a tablet. A narrow list truncates names. | Give Chats and Search separate `ListDetailPaneScaffold` state. Aim for a 340 dp list within 300–420 dp. Allow two title lines. Centre forms to 640 dp, thread to 760 dp and bubbles to 520 dp. Clamp all widths to available space. Check narrow tablet, fold and freeform windows. |
| A sidebar Back action loses the detail or a renamed row loses selection. | Keep Archived and Topics on the Chats list stack. Replacing detail leaves that stack intact. Key selection by ref, topic and anchor. Use distinct empty detail prompts and selected semantics. Collapse to the current detail with Back to its owner. Use AndroidX back dispatch for overlays, detail and root stacks in order. |
| [#23](https://github.com/GeiserX/Archive-TG-iOS/issues/23) covered Back and titles with the demo banner. | Measure demo and connection banners in a column above navigation. Apply safe drawing, cutout and caption insets once. Give Exit Demo a 48 dp target and compact text with full TalkBack semantics. Keep bars opaque and interactive at maximum font scale. Test taps on Back, search and the first row. |
| [#25](https://github.com/GeiserX/Archive-TG-iOS/issues/25) and [#31](https://github.com/GeiserX/Archive-TG-iOS/pull/31) replayed an obsolete scroll target. | Save the hit until a user scroll, then a stable visible ID and offset. Ignore transient empty measurements. Use the same ≤1 dp tolerance for deciding to relayout and discarding a pending target. Preserve interrupted placement until completed. Test 0.5, 1 and 1.5 dp changes. |
| Rotating mixed-height threads could loop, drift or end in blank space. | Let the outer pane take its new bounds immediately. Keep `LazyListState` and stable keys. Observe settled size outside composition. Place once after measured rows exist and verify the target. Cancel obsolete placement on user input. Never continuously bind scroll to a row or trigger layout from a visibility callback. Test repeated rotations, paging and a search keyboard closing mid-open. |
| A photo or file closed when its cell left composition. | Host viewer and file actions above the list. Keep selection and playback position through recreation. Verify viewer stays open and content refits after returning to portrait. |
| [#31](https://github.com/GeiserX/Archive-TG-iOS/pull/31) hid password and token after rotation. | Set `windowSoftInputMode="adjustResize"`. Consume scaffold padding and [IME insets](https://developer.android.com/develop/ui/compose/system/insets-ui) once with `imePadding()`. Give the scrollable form a measured viewport. Request focused-field visibility via `BringIntoViewRequester` after layout, keyed to focus, size and IME bottom. Ignore scroll offset so hand drags stay put. |
| [#32](https://github.com/GeiserX/Archive-TG-iOS/pull/32) hid a second long paste. | Key visibility to the measured field height too. Bound Share link to one through four lines and make the field itself scroll if less height remains. Keep the caret visible. Pin Submit above the IME outside the scroll viewport when height is scarce. Test paste, turn, paste again on both sides at large text. |
| [#38](https://github.com/GeiserX/Archive-TG-iOS/pull/38) addressed missing password paste. | Preserve system paste. Add an explicit paste button that trims only outer whitespace on that action. Add help and a show/hide button. Toggle masking on the same focused field so the selection and IME survive. Username Next focuses password. Password Go submits once. Disable correction and capitalization. |

Use `SavedStateHandle` or `rememberSaveable` for tab, list paths, folder, non-secret form mode, focused-field ID and scroll anchors.
Scope everything to the active session. Restore only after validating the session identity.
Keep search text, message objects, full server input, credentials and link drafts in ViewModel memory through rotation.
Never serialize private content. Recreate missing pages after process death.
Hide the keyboard on navigation without requiring a second tap on a row.

## Media and files

### One transport

Lane A constructs one `OkHttpClient` per active session. Give that exact client to `coil-network-okhttp` and
Media3 `OkHttpDataSource.Factory`. D uses the same client for file streams.
Use an origin-scoped persistent CookieJar and an app-private bounded disk `Cache` (start at 300 MiB as on iOS).
Pass the client to D in the session-scoped factory. Use a session generation on callbacks. This prevents media failures from affecting a later login.

Confirmed in [OkHttp 5.5.1 sources](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp-jvm/5.5.1/okhttp-jvm-5.5.1-sources.jar).
`CacheStrategy` can store a completed cacheable GET 200 with `Cache-Control: private, no-cache`.
It cannot reuse that response as fresh. With an ETag it sends `If-None-Match` on the next ordinary GET.
`CacheInterceptor` merges a network 304 with the cached body. A denial never returns the old bytes.
A **request** carrying no-cache can bypass the validator path. Reserve no-store for JSON and range reads.

Watch [Coil 3.7.0 NetworkFetcher](https://repo.maven.apache.org/maven2/io/coil-kt/coil3/coil-network-core/3.7.0/coil-network-core-3.7.0-sources.jar).
Disabling disk reads through its request policy can inject `no-cache, no-store`.
Use a dedicated ImageLoader with a null Coil disk cache, normal network/disk request policy and no pre-network memory hits.
Make the network fetcher attempt the selected server even on a LAN without validated Internet.
Never use cache-only fallback. Coalesce identical in-flight requests by generation, URL and pixel size.
Cancel when the last observer leaves. Reuse decoded pixels only after validation with the same ETag and size.
Downsample and decode off the UI thread. These rules preserve access checks even for a warm avatar.
Use no independent Media3 byte cache. Send ranges through the client and allow 206.
Test a full read followed by a seek because they can share a URL.

### Cells and playback

- Check session and media restrictions first. Suppress file requests and actions for blocked, missing or undownloaded media. Distinguish oversize, filtered, waiting, disabled, unsupported, missing preview and transport failure. Avatars remain available. Server access wins even if an old row allowed downloads.
- Use 400 thumbnail URLs. Bound width to 240 dp and aspect ratio to 0.5–2.2 with 4:3 fallback. Video placeholders remain playable when thumbnail generation fails. Keep a 200 dp round note and a 160 dp sticker within pane width.
- Show a dark full-screen viewer with Done and permission-gated Share. Load a photo thumbnail while decoding the original to at most 4096 px on its long edge. Fit and centre, pinch, bounded pan and double tap at the gesture point between fit and 2.5×. Permit at least 4× zoom. Refit on size change so rotated photos stay reachable.
- Use Media3 ExoPlayer controls for video and round notes. Loop animations muted. Use one active inline voice or audio player. Show loading, play, pause, elapsed time, progress, reset at end and unsupported or failed states. Format rounded time as m:ss or h:mm:ss. Pause on viewer entry or loss of audio focus. Release on dismissal, stop or session change so audio cannot outlive the session.
- Play Ogg/Opus with Media3. Keep the latest nonblank finished transcript selectable under voice, audio or round video. Fold long text (>120 characters) to three lines with More and Less. Keep allowed transcripts readable on codec failure.
- Use Coil for static sticker images and `coil-gif` AnimatedImageDecoder for animated WebP on API 28+. Fall back to a still or emoji on older versions. [The server generator](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/scripts/generate_dummy_db.py) writes real gzipped TGS stickers as `application/x-tgsticker`. For TGS and WebM stickers show the archived emoji or a sticker icon like iOS. This avoids adding a Lottie parser or a player per row for formats the demo omits.
- Use the archive's own static map, matching `map_[0-9a-f]{16}\.(jpg|png)` case-insensitively, with the pin tip at centre. Fall back to valid coordinates at six decimals, title, address and a user-initiated `geo:` intent. Handle no map app and missing points. Treat a live location as the last archived position. iOS uses a still MapKit fallback and Apple Maps. Android skips automatic third-party tiles to keep coordinates private and the demo offline.
- The [MapLibre Native 13.8.0 AAR](https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk/13.8.0/android-sdk-13.8.0.aar) permits API 23 but requires Vulkan and declares location permissions. `unzip -v` shows native libraries alone at 4.36 MiB compressed for arm64 and 17.04 MiB across four ABIs (12.47 and 47.51 MiB unpacked). These packaging estimates exclude app resources and final APK compression. The archive image needs no native renderer, key, external tile service or location access. This simplifies F-Droid builds and avoids filtering devices by GPU.

### Documents and export

Show filename without the numeric storage prefix, MIME icon and human-readable size.
On tap fetch the original again through OkHttp. Stage files under a private cache directory per generation, ref and key.
Use safe generated directory names and a sanitized basename capped at 200 characters.
Strip separators, control characters and leading dots. Fall back to key or a generic name.
Stream to a temporary file and rename on completion. Cancel abandoned downloads and remove partial files.

Use a non-exported FileProvider scoped to that directory. Grant temporary read access to a single content URI.
Use ACTION_VIEW for documents, ACTION_SEND with chooser, preview and MIME for Share,
and ACTION_CREATE_DOCUMENT for Save As. Prefer the supplied MIME, then extension, then generic bytes.
Handle no compatible app and chooser cancellation. Stage the original only on explicit demand.
Recheck the current generation and restrictions before transfer. Never expose the private URL or cookie.
Wipe the staging directory on session end and cache clear. Explain that a user-saved external copy survives.
This replaces Quick Look and the share sheet without broad storage access.

## Demo and languages

F copies [DemoArchive](https://github.com/GeiserX/Archive-TG-iOS/tree/01c778d/TGArchive/Resources/DemoArchive)
verbatim into assets. The snapshot has 15 active chats, one archived chat, two folders, one forum,
402 bundled messages and 45 media assets including three video stills.
Read the supplied stats separately because the fixture is a subset of a synthetic archive.
Index files by `demo-{ref}-{key}` and prefer `-thumb.jpg` for video previews.
Use image assets directly for other thumbnails. Missing avatars and animated stickers use normal fallbacks.
Resolve Media3 asset sources locally and copy documents locally for sharing.
The fixture deliberately omits the ferry clip `434_video` even though its row reports a download.
Assert a local missing-file result for that clip. Require files for the other downloadable rows except TGS and WebM stickers.
An absent asset fails locally. No demo path constructs a network client or persists a session.

Mirror folder membership, title filtering, archived count and cursor behavior.
Filter topics on `reply_to_top_id`. Search local message substrings across both sets in descending date and ID order.
Return topic titles and ordinary message matches. This reproduces the iOS demo without requiring a search engine.
Show the invented-data banner throughout the shell. Exit Demo or cold launch returns to Connect.

H ports all 205 keys in each of [English](https://github.com/GeiserX/Archive-TG-iOS/tree/01c778d/TGArchive/Resources/en.lproj)
and [Spanish](https://github.com/GeiserX/Archive-TG-iOS/tree/01c778d/TGArchive/Resources/es.lproj) to `res/values/strings.xml` and `res/values-es/strings.xml`.
Include the two InfoPlist purpose strings as Android LAN and export explanations.
Keep the product name invariant. Translate platform-specific wording and use device-neutral language.
Drop the format suffix from each iOS key. Replace dots with underscores and split camel case to lowercase snake case.
For example, `signin.password.show` becomes `signin_password_show` and `chat.forwardedFrom %@` becomes `chat_forwarded_from`.
Use indexed `%1$s` and `%1$d` arguments and plurals for inflected counts.
Keep visible labels, error messages, content descriptions and hints in resources.
Expose English, Spanish and system default through `locales_config.xml` and AppCompatDelegate. Use `setApplicationLocales` and opt into AndroidX locale persistence below 33.
G uses AppCompatActivity with a compatible theme for locale changes below API 33.
Format numbers, relative dates and local days with the active locale and device zone.
Use 48 dp touch targets and TalkBack roles. Reflow title, date and action groups at large font scales.

## Verification and distribution

Build and test Android only on GitHub Actions `ubuntu-latest`. The development machines lack the Android SDK.
Use a pinned wrapper, JDK 17, pinned actions and explicit SDK packages. Keep PR jobs read-only and secret-free.
Run separate jobs so a slow emulator never forces a second build of unrelated work.

| Job | Required evidence |
|---|---|
| Lint and unit | `./gradlew :app:lintDebug :app:testDebugUnitTest`. No retries. Check EN/ES keys, formats, plurals, disclosure, metadata, dependency graph and release version scripts. |
| Debug | `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`. Upload both APKs and verify package, SDK and merged permissions. |
| UI phone and tablet | Independent jobs with KVM enabled and `reactivecircus/android-emulator-runner`. Install the same APKs, use AndroidJUnitRunner, capture results and always upload failure diagnostics. Run compact and expanded devices on current Android. Exercise API 26, folding and resizable bounds in the compatibility matrix. |
| `ci-ok` | Run with `always()` and require every upstream result to be success. A cancelled or skipped job cannot satisfy the gate. |

### Test cases

- For every decoder run sanitized `fixtures/v9` JSON and an expected-equivalent `fixtures/v10` set. Mark synthetic compatibility variants separately. Test absent and null fields, mixed flags, ISO offsets, fractional and epoch values, large string IDs, nested malformed data, unknown kinds, poisoned rows and complete fixture coverage. Replace expected v10 fixtures with versioned Rust captures when available.
- With MockWebServer exercise URL prefixes, plus encoding, both login bodies, cancellation, single submission, expiry, stale 401 bursts, offline logout, permission changes, 403, 404, 429 and 503. Verify a second image load sends If-None-Match, consumes 304 and refuses later denial. Include player ranges, cache clear, file cleanup and safe names.
- Use coroutine virtual time and a request-start signal for search cancellation. Test equal dates, duplicate names, overlap, empty pages, offsets, highlight folding, UTF-16, deleted accounts, service tables, poll merging and resize thresholds. [iOS #35](https://github.com/GeiserX/Archive-TG-iOS/pull/35) showed why fixed sleeps race a slow runner.
- Each screen gets Compose tests for successful, empty, loading, failure and retry states where applicable. Cover wrong login, disabled downloads, sign-out, folder selection, topics, all cell kinds, viewer dismissal, settings and links. Verify font scale, both languages, dark appearance and Back. Use semantics and visible bounds so a test cannot tap through navigation chrome.
- Run 12 portrait/landscape cycles alternating sides with the IME up. Check focus and full field bounds after settling and a second later. Paste twice, reveal the password and drag by hand. Check the caret on exceptionally short screens. Verify thread anchors through repeated resizes and rotation mid-load. A measured stall may be logged. Never excuse occlusion or persistent focus loss.
- Start the bundled demo with network forbidden. Read every chat to the top. Exercise a forum, archived row, poll, location, sticker, photo zoom, document, voice and round video using actual bundled files. Verify playback advances. Search, open a hit, load in both directions, jump to latest, clear cache and exit. Relaunch into Connect. [iOS #36](https://github.com/GeiserX/Archive-TG-iOS/pull/36) exposed the danger of testing only image thumbnails.

### Retry and proof gates

Follow [iOS #33](https://github.com/GeiserX/Archive-TG-iOS/pull/33) and the [result gate](https://github.com/GeiserX/Archive-TG-iOS/blob/01c778d/scripts/gate-test-results.sh).
The iOS gate retries each failed UI test once. The Android scaffold can classify emulator stalls separately.
Keep the scaffold’s stricter `scripts/ui-test-gate.sh` rule. Retry the affected profile once on a fresh emulator only
when boot never reached the test script or the device log confirms a stall with no failed tests.
A test failure, app crash or compilation error fails immediately. Never retry unit tests.
Preserve both attempts. Report the first reason and retry outcome in the job summary and a warning.
Require the retry to pass independently. Count unique cases per suite against a checked-in floor such as `MIN_UI_TESTS`.
Raise the floor as coverage grows. Fail on missing or malformed final reports, zero tests, skips,
a count below the floor, an absent retry or a second stall.
Self-test the gate with pass, failure, skipped, missing, duplicate and stalled runs.
Run it even if a test step fails. Check the aggregate job against cancelled, skipped and failed inputs too.
A stalled runner can lose the app process. A missing test is never a pass.

Lane I provides `scripts/capture-proof.sh` as an Actions step. Use only demo data.
Drive deterministic Compose scenarios with system dark mode, fixed locale, font scale and viewport.
Wait for loaded content. Capture `adb exec-out screencap -p` PNGs and `adb shell screenrecord` MP4s.
Capture phone and tablet, portrait and landscape. Show Chats, poll with voice transcript,
zoomed photo, location and anchored search. Include split selection and a rotation in the recording.
Check file count, dimensions, orientation and nonempty playable video. Restore device settings in a trap.
Upload separate proof artifacts per profile. Never use real messages for store assets.

### Release

Follow [CashPilot's release workflow](https://github.com/GeiserX/CashPilot-android/blob/main/.github/workflows/release.yml)
and [Pumperly's version convention](https://github.com/GeiserX/Pumperly-android/blob/main/.github/workflows/release.yml).
Require green CI on the main commit before tagging. On `v*` accept only `vX.Y.Z` matching `gradle.properties` and the changelog.
Compute `VERSION_CODE = major * 10000 + minor * 100 + patch` with minor and patch below 100.
Require monotonic codes so tagged builds and downstream rebuilds agree.
Build signed, shrunk `assembleRelease` APK and `bundleRelease` AAB in the trusted release job.
Limit signing secrets to trusted tag jobs and optional signed main builds. PRs get none. Remove temporary signing material even on failure.
Verify signatures and identity, attest both artifacts and publish the APK, AAB and release notes to GitHub Releases.
Keep unsigned source builds possible. Disable encrypted dependency metadata and make native symbol handling deterministic for F-Droid.

Maintain `fdroid/io.github.geiserx.tgarchive.yml` with tagged source commit, app subdirectory, signer fingerprint,
binary URL and version checks. Keep `fastlane/metadata/android/{en-US,es-ES}/` titles, short and full descriptions,
version-code changelogs and demo images aligned. Use the project's open-ring mark with message rows.
Avoid Telegram branding and the paper plane. State independence and the server's use of the Telegram API in About and store copy.
Publish a privacy policy and link the GPL source. Tell reviewers how to enter the offline demo.
Store submission remains a separate release decision.
