# iOS parity checklist

Each row describes one acceptance check. See [design and owners](DESIGN.md) and [wire contract](API.md).
iOS paths start at [TGArchive](https://github.com/GeiserX/TG-Archive-iOS/tree/01c778d/TGArchive).
Android Kotlin paths start at `app/src/main/java/io/github/geiserx/tgarchive/`.
Android resource paths start at `app/src/main/`. Android tests, scripts and workflows use repository paths.
The lane built the Android destination. An Android equivalent may use a different platform control.
Status: Done, Partial (what is missing), or Not planned (why). Checked against `main` before v0.1.0.

## Startup, connection and session

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| One application container and restore spinner. Replace the root shell for a new session. | `App/TGArchiveApp.swift`, `App/RootView.swift` | `TGArchiveApp.kt` | G | Done |
| Persist a device-only session and expiry. Drop corrupt records and exclude backups. | `Session/StoredSession.swift`, `Session/KeychainStore.swift` | `session/SessionVault.kt` | A | Done |
| Restore without a new login. Distinguish expired, ended and offline. Verify in the background. | `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |
| Name, archive icon, introduction, docs, server field, help, URL keyboard and Go. | `Features/Connect/ConnectView.swift` | `feature/connect/ConnectScreen.kt` | A | Done |
| Disable empty or busy Connect. Show progress. Probe on explicit paste of the first nonblank string. | `Features/Connect/ConnectModel.swift` | `feature/connect/ConnectViewModel.kt` | A | Done |
| Trim and validate host, scheme, port and proxy prefix. Remove user info, query, trailing slash and fragment. | `Session/ServerAddress.swift` | `session/ServerAddress.kt` | A | Done |
| Extract raw fragment token without decoding or hex checks. Accept a bare token on Sign In. | `Session/ServerAddress.swift`, `Features/SignIn/SignInModel.swift` | `session/ShareLink.kt` | A | Done |
| Use saved base. Probe auth. Explain proxy, setup, wrong server, LAN, TLS and HTTPS errors. Link setup docs. | `Features/Connect/ConnectView.swift`, `Session/SessionStore.swift` | `feature/connect/ConnectScreen.kt` | A | Done |
| Other Server opens Connect with Cancel. Reset form on server, link or reason change. | `App/RootView.swift`, `Features/SignIn/SignInView.swift` | `feature/signin/SignInScreen.kt` | A | Done |
| Destination host, account or link selector, token prefill, last username, field hints and one-session explanation. | `Features/SignIn/SignInView.swift` | `feature/signin/SignInScreen.kt` | A | Done |
| Trim username. Preserve typed password. Require nonblank link or complete account. Submit once and clear after success. | `Features/SignIn/SignInModel.swift` | `feature/signin/SignInViewModel.kt` | A | Done |
| Masked by default. Paste trims outer whitespace. Show and hide preserve focus. Include help and accessible labels. | `Features/SignIn/SignInView.swift`, `Features/SignIn/SignInModel.swift` | `feature/signin/PasswordField.kt` | A | Done |
| Username Next and password Go. Disable corrections. Keep focused field and pinned Submit clear of IME during rotation. | `Features/SignIn/SignInView.swift` | `feature/signin/SignInScreen.kt` | A | Done |
| Wrap one to four lines. Reposition after long paste and second paste after rotation. Preserve manual scroll. | `Features/SignIn/SignInView.swift` | `feature/signin/ShareLinkField.kt` | A | Done |
| Setup and proxy notices take priority. Open anonymous servers without a login. Store the anonymous role. | `API/Models/AuthCheck.swift`, `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |
| Separate account and token JSON requests. Capture viewer_auth and handle anonymous success without cookie. | `API/Models/LoginResponse.swift`, `API/APIClient.swift` | `api/HttpArchiveApi.kt` | A | Done |
| Verify before saving, release failed candidate, prefer check role and restrictions. Replace an existing login only after teardown. | `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |
| Wrong credentials and invalid links have separate messages. After 429 show five-minute advice and disable submission for 60 seconds. | `Features/SignIn/SignInModel.swift`, `API/APIError.swift` | `feature/signin/SignInViewModel.kt` | A | Done |
| End once on protected 401 including files. Ignore stale clients. Preserve session on 403, 404, 429, 503 and offline. | `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |
| Five-second best-effort logout. Wipe on every exit. Account returns to Sign In, with a notice when the server did not confirm the logout. | `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |
| Disconnect an open server locally. Exit Demo returns to Connect without logout. Wait for cleanup before re-entry. | `Session/SessionStore.swift` | `session/SessionStore.kt` | A | Done |

## Networking and shared presentation

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| All 17 routes. Preserve path prefix. Encode segments and literal plus. JSON requests bypass cache. | `API/Endpoint.swift` | `api/Endpoint.kt` | A | Done |
| One scoped client and private persistent jar. Cancel work when a session ends. Reject later loads gracefully. | `API/APIClient.swift` | `api/HttpArchiveApi.kt` | A | Done |
| Snake-case keys, UTC defaults, offsets, fractions, flexible flags, exact numeric or string IDs and value-free diagnostics. | `API/ArchiveDecoder.swift` | `api/ArchiveDecoder.kt` | A | Done |
| Lenient optional branches, unknown media fallback and dropped bad rows counted in page size. | `API/Models/Message.swift`, `API/ArchiveDecoder.swift` | `api/model/Message.kt`, `api/model/OptionalFields.kt` | A | Done (a malformed attachment keeps its message; Android also keeps its kind and name as an unavailable attachment, where iOS drops it) |
| Map validation, auth, access, missing, limited, setup, database, unknown status, timeout, TLS, offline and decoding. Silence cancellation. | `API/APIError.swift` | `api/ApiError.kt` | A | Done |
| Dismissible launch warning plus per-screen Retry. Preserve readable text and stack actions at large font sizes. | `Shared/ErrorBanner.swift`, `App/MainTabView.swift` | `ui/shared/ErrorBanner.kt` | G | Done |
| Chats, Search and Settings with independent stacks. Reserve space for window controls, system bars and banners. | `App/MainTabView.swift`, `Shared/DeviceLayout.swift` | `ui/navigation/ArchiveShell.kt` | G | Done |
| Two panes with per-tab empty prompts. Replace detail while preserving Archived or Topics in the list stack. | `Features/Chats/ChatSplitView.swift`, `Features/Chats/ChatNavigation.swift` | `ui/navigation/ListDetail.kt` | G | Done |
| Selected row tint and semantics ignore title changes. Match ref, topic and hit. Collapse and restore the right detail. | `Features/Chats/Route.swift`, `Features/Chats/ChatNavigation.swift` | `ui/navigation/Route.kt` | G | Done |
| Readable forms and thread widths. Fit narrow panes after landscape. Avoid translucent bars hiding first rows. | `Shared/DeviceLayout.swift`, `Features/Chat/ChatView.swift` | `ui/navigation/ListDetail.kt` | G | Done |
| Project accent, light and dark appearances. Add Android dynamic color. | `Resources/Assets.xcassets/AccentColor.colorset/Contents.json` | `ui/theme/Theme.kt` | G | Done |
| Choose System default, Light or Dark in Settings. Apply it at once and before the first frame, system bars included. Keep it after sign-out. | `Features/Settings/SettingsView.swift` | `ui/theme/AppTheme.kt`, `feature/settings/SettingsScreen.kt` | F | Done |
| Hide the tab bar while a thread covers the list on a phone. Back brings it back with every tab as it was. | `App/MainTabView.swift` | `ui/navigation/ArchiveShell.kt` | G | Done |
| Thread header with Back, avatar, title and a subtitle from the data the archive holds. | `Features/Chat/ChatView.swift` | `feature/thread/ThreadHeader.kt` | C | Done |
| Launch surface matches application theme through cold start. | `Resources/Assets.xcassets/LaunchBackground.colorset/Contents.json` | `res/values/themes.xml` | G | Done |
| Today uses local time, yesterday a label, days two through six a weekday, older dates omit current year. Future dates show full date. | `Shared/RelativeDate.swift` | `ui/shared/RelativeDate.kt` | B | Done |

## Chats, previews and topics

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Page 50. Dedupe repeated refs only. Preserve private copies and shared server rows. Avoid a reload on Back. | `API/Models/Chat.swift`, `Features/Chats/ChatListModel.swift` | `feature/chats/ChatListModel.kt` | B | Done |
| Pull refresh, initial loader, empty state, no matches, inline Retry, paging spinner and failed refresh preserving rows. | `Features/Chats/ChatListView.swift` | `feature/chats/ChatListScreen.kt` | B | Done |
| Debounce typed title query 300 ms. Fetch first load and folder changes immediately. Drop late results. | `Features/Chats/ChatListModel.swift` | `feature/chats/ChatListModel.kt` | B | Done |
| Load folders and archived count independently on default query. Show All, emoticon, title and selected filter. | `API/Models/Folder.swift`, `Features/Chats/ChatListView.swift` | `feature/chats/ChatListScreen.kt` | B | Done. Two accounts can share a folder id, and the server does not say which account a folder is from ([Archive-TG#719](https://github.com/GeiserX/Archive-TG/issues/719)); until it does, folders that share an id show as one combined filter with no count |
| Archived count row only at unfiltered root when positive. Open searchable archived list without folder selection. | `Features/Chats/ChatListView.swift` | `feature/chats/ChatListScreen.kt` | B | Done |
| Title, joined names, @username or deleted fallback. Mark retained deleted name once. Show forum glyph and relative date. | `Features/Chats/ChatRow.swift`, `Features/Chats/PreviewText.swift` | `feature/chats/ChatRow.kt` | B | Done |
| Circular server avatar when available. Use first two initials split at whitespace or @, uppercase or ?. Stable eight-color FNV-1a palette by ref or sender. | `Features/Chats/AvatarView.swift` | `ui/shared/Avatar.kt` | B | Done |
| No preview means no messages. Only outgoing You is localized. Suppress absent sender. Prefer caption to kind label. Plain text has no glyph. | `Features/Chats/PreviewText.swift`, `Features/Chats/ChatRow.swift` | `ui/shared/PreviewText.kt` | B | Done |
| Map photo, video, round video, voice, audio, animation, sticker, document, geo, live, venue, contact and poll to distinct icons and labels. | `Features/Chats/PreviewText.swift` | `ui/shared/PreviewText.kt` | B | Done |
| Cover dice, game, invoice, story, both giveaway kinds, webpage and unsupported. Use generic message for unrecognized previews. | `Features/Chats/PreviewText.swift` | `ui/shared/PreviewText.kt` | B | Done |
| Italic service previews use stored sentence or action and omit sender prefix. Unknown service retains an information glyph. | `Features/Chats/PreviewText.swift`, `Features/Chats/ChatRow.swift` | `ui/shared/PreviewText.kt` | B | Done |
| Localize join by link or request, photo change or removal, rename, group or channel creation, add and remove. Support missing actor and missing title. | `Features/Chats/PreviewText.swift` | `ui/shared/PreviewText.kt` | B | Done |
| Wrap sidebar names. Stack date and expand the preview at large fonts. | `Features/Chats/ChatRow.swift` | `feature/chats/ChatRow.kt` | B | Done |
| Forum opens topics. Other rows open thread. Refresh affected lists after chat loss. | `Features/Chats/ChatListView.swift` | `feature/chats/ChatListScreen.kt` | B | Done |
| Omit hidden topics. Stable pinned-first order. Reload on pull or retry and handle empty or failed lists. | `API/Models/Topic.swift`, `Features/Topics/TopicListModel.swift` | `feature/topics/TopicListModel.kt` | B | Done |
| Emoji or RGB glyph with accent fallback, untitled fallback, pin, closed lock, plural count, date and topic-scoped open. | `Features/Topics/TopicListView.swift` | `feature/topics/TopicsScreen.kt` | B | Done |

## Thread and text

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Fetch optional metadata with first 50 messages. Carry topic filter on every page. Load only once per route. | `Features/Chat/ChatThreadModel.swift` | `feature/thread/ThreadViewModel.kt` | C | Done |
| Merge by ID with later copies winning. Sort by date then ID. Preserve older and newer page flags separately. | `Features/Chat/MessageWindow.swift` | `feature/thread/MessageWindow.kt` | C | Done |
| First placement at bottom. Load older by tuple. Preserve top ID and offset on prepend. Serialize requests and retry the failed direction. | `Features/Chat/ChatView.swift`, `Features/Chat/ChatThreadModel.swift` | `feature/thread/ThreadScreen.kt` | C | Done |
| Search anchor via before_id plus one. Load newer by maximum ID before centring. Highlight hit and offer Jump to Latest. | `Features/Chat/ChatThreadModel.swift`, `Features/Chat/ChatView.swift` | `feature/thread/ThreadViewModel.kt` | C | Done. In imported history (an old date on a new id) a search window can miss a message next to the hit, as on iOS; the fix needs a date-based newer cursor on the server ([Archive-TG#720](https://github.com/GeiserX/Archive-TG/issues/720)) |
| Keep hit until hand scroll, then visible message on resize. Discard tiny changes, resume interrupted placement and avoid scroll loops. | `Features/Chat/ChatView.swift` | `feature/thread/ThreadViewport.kt` | C | Done |
| Show empty, progress and retry. Alert on 404, inform lists and close the correct pane. Use supplied title or metadata and retained deletion badge. | `Features/Chat/ChatView.swift` | `feature/thread/ThreadScreen.kt` | C | Done |
| Local-day headers for today, yesterday or weekday and date with year as needed. Break runs at day, service, sender or direction changes. | `Features/Chat/MessageWindow.swift`, `Features/Chat/MessageRow.swift` | `feature/thread/MessageRow.kt` | C | Done |
| Incoming and outgoing alignment, compact bubble sizing, trailing footer and bare sticker or round note when no context surrounds it. | `Features/Chat/MessageRow.swift` | `feature/thread/MessageRow.kt` | C | Done |
| Group run starts show sender name, deleted account marker and avatar by message ID. Fall back to names and initials. Reserve later avatar space. | `Features/Chat/MessageWindow.swift`, `Features/Chat/MessageRow.swift` | `feature/thread/SenderHeader.kt` | C | Done |
| Show sender and two lines of reply text, kind or generic fallback. Skip empty quotes and topic-root replies. Quote has no tap action. | `Features/Chat/MessageContent.swift`, `Features/Chat/MessageRow.swift` | `feature/thread/MessageRow.kt` | C | Done (Android also jumps to the quoted message on a tap) |
| Show forward name, then media, then selectable original text or caption. Keep original spacing for entity indices. | `Features/Chat/MessageRow.swift` | `feature/thread/MessageRow.kt` | C | Done |
| Centre service or action capsules. Prefer stored sentence, then shared actor-aware wording and glyph fallback. | `Features/Chat/MessageWindow.swift`, `Features/Chat/MessageRow.swift` | `feature/thread/ServiceRow.kt` | C | Done |
| Check UTF-16 offsets and bounds without splitting surrogate pairs. Combine bold, italic, underline, strike, code and pre. | `Features/Chat/EntityText.swift` | `feature/thread/EntityText.kt` | C | Done |
| Plain and text URLs, email and bare domains. Allow only HTTP, HTTPS and mailto. Reject whitespace and bad hosts. | `Features/Chat/EntityText.swift` | `feature/thread/EntityText.kt` | C | Done |
| Tint mention, named mention, hashtag, cashtag and bot command. Keep custom emoji characters and unknown entity text. | `Features/Chat/EntityText.swift` | `feature/thread/EntityText.kt` | C | Done |
| Local time, deleted text and trash with muted bubble, pin glyph and edited mark for visible edit date or positive version count. | `Features/Chat/MessageRow.swift`, `API/Models/Message.swift` | `feature/thread/MessageRow.kt` | C | Done |
| Wrap positive live counts. Replace custom IDs with sparkles. Sum nonnegative removed counts in a separate muted chip even when a reaction returned. | `Features/Chat/MessageContent.swift`, `Features/Chat/MessageRow.swift` | `feature/thread/MessageRow.kt` | C | Done |

## Message cells

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Prefer media type. Recover polls, venues, live and static locations and contacts from raw data even without a media row. | `Features/Chat/MessageContent.swift` | `feature/thread/MessageContent.kt` | C | Done |
| Keep placeholders for restricted, oversized, filtered, pending and unsupported media. Never fetch unavailable bytes. A file the server still serves beats a stale skip reason; cells and viewer share one rule. | `Features/Chat/Cells/MediaPlaceholder.swift`, `Features/Chat/MessageContent.swift` | `feature/thread/cells/MediaCell.kt`, `media/MediaPolicy.kt` | C | Done |
| Reserve aspect ratio within 0.5–2.2. Use 4:3 fallback. Round nonnegative duration to m:ss or h:mm:ss. | `Features/Chat/Cells/MediaPlaceholder.swift` | `feature/thread/cells/MediaCell.kt` | C | Done |
| 400 thumbnail, crop and rounded bounds, then the original at cell size. Tap for the viewer. Draw a photo and video album as one grid. | `Features/Chat/Cells/PhotoCell.swift` | `feature/thread/cells/PictureCells.kt` | C | Done |
| Video still, dark fallback, Play and duration. Preserve tap when server lacks thumbnail support. | `Features/Chat/Cells/VideoCell.swift` | `feature/thread/cells/PictureCells.kt` | C | Done |
| GIF label in place of duration. Open muted looping animation. | `Features/Chat/Cells/VideoCell.swift` | `feature/thread/cells/PictureCells.kt` | C | Done |
| Round video still, play, duration and transcript. Open full-screen player. | `Features/Chat/Cells/VideoNoteCell.swift` | `feature/thread/cells/PictureCells.kt` | C | Done |
| Inline voice toggle, mic, progress, elapsed or total time, disabled reason, loading and codec fallback. | `Features/Chat/Cells/VoiceCell.swift` | `feature/thread/cells/AudioCells.kt` | C | Done |
| Music glyph, cleaned filename or audio label, progress, playback and separate unsupported audio message. | `Features/Chat/Cells/VoiceCell.swift` | `feature/thread/cells/AudioCells.kt` | C | Done |
| Newest nonblank done transcript. Fold long text to three lines above 120 characters with More and Less. Retain it on playback failure. | `Features/Chat/Cells/VoiceCell.swift`, `Features/Chat/Cells/VideoNoteCell.swift` | `feature/thread/cells/AudioCells.kt`, `feature/thread/cells/PictureCells.kt` | C | Done |
| MIME icon, remove leading numeric filename prefix, size, busy state and disabled reason. Prevent duplicate opens. Cancel on departure. | `Features/Chat/Cells/DocumentCell.swift` | `feature/thread/cells/DocumentCell.kt` | C | Done |
| Render static WebP or PNG and supported animated WebP. TGS and WebM use emoji or sticker glyph. Show restricted static tile. | `Features/Chat/Cells/StickerCell.swift`, `Features/Chat/MessageContent.swift` | `feature/thread/cells/PictureCells.kt` | C | Done |
| Static archived picture, centred pin, venue name and address or six-decimal coordinates. Label live position. Fall back to raw geo. | `Features/Chat/Cells/LocationCell.swift`, `Features/Chat/MessageContent.swift` | `feature/thread/cells/LocationCell.kt` | C | Done |
| Validate latitude and longitude. Distinguish details absent from invalid point. Open an installed maps app only for a valid point. | `Features/Chat/Cells/LocationCell.swift` | `feature/thread/cells/LocationCell.kt` | C | Done |
| Joined name or generic contact. Selectable phone. Prefix all-digit numbers with plus. | `Features/Chat/Cells/ContactCell.swift` | `feature/thread/cells/StructuredCells.kt` | C | Done |
| Merge newest poll fields. Preserve question and answer order. Show quiz, multiple choice, closed, correct answer and voter plural. | `Features/Chat/Cells/PollCell.swift`, `Features/Chat/MessageContent.swift` | `feature/thread/cells/StructuredCells.kt` | C | Done |
| Match by option. Show percentage bars, handle zero totals and missing results. Explain absent question and answers. | `Features/Chat/Cells/PollCell.swift` | `feature/thread/cells/StructuredCells.kt` | C | Done |
| Label dice, game, invoice, story, giveaways and unknown types. Keep webpage text and entity links. | `Features/Chat/MessageContent.swift` | `feature/thread/cells/StructuredCells.kt` | C | Done |

## Media and file access

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Authenticated thumbnails, avatars and originals. Coalesce identical requests. Cancel the last abandoned load. Downsample off main. | `Media/MediaLoader.swift`, `Media/RemoteImage.swift` | `ui/navigation/SessionImages.kt` | D | Done (one download per file at a time; the pictures that waited revalidate it through the HTTP cache) |
| Private disk cache. Revalidate each reuse with If-None-Match. Reuse 304 bytes and key decoded pixels by size and ETag only after validation. | `Media/MediaLoader.swift`, `API/APIClient.swift` | `ui/navigation/SessionImages.kt` | D | Done (decoded pictures are not kept, so every reuse revalidates. Avatars are the exception: up to 16 MiB of them stay in memory, until Clear Cache or the end of the session) |
| Loading, missing or undecodable, disabled and failed states. Route protected 401 to current session only. Never show stale images. | `Media/RemoteImage.swift`, `Media/MediaLoader.swift` | `feature/thread/cells/PictureCells.kt`, `ui/shared/Avatar.kt` | D | Done (an avatar that showed once also shows while it loads again or the server does not answer, for as long as its picture stays in memory. A refusal, Clear Cache or a full memory ends that) |
| Same cookie and URL prefix for streaming, range seeks, anonymous playback and local demo assets. Separate unavailable codec from network failure. | `Media/PlayerFactory.swift` | `media/ExoPlayerEngine.kt`, `media/MediaPolicy.kt` | D | Done |
| One active sound. Pause previous on takeover. Cancel preparation, resume, update progress, reset at end and stop on disposal. | `Features/Media/AudioPlayback.swift` | `media/SharedPlayback.kt` | D | Done |
| Full-screen black viewer, Done, permission-gated Share, pause inline sound, thumbnail preview, loading and original failure states. | `Features/Media/MediaViewer.swift` | `feature/media/MediaViewer.kt` | D | Done |
| Fit and centre. Pinch, bounded pan, double-tap zoom at point and reset. Refit after rotation. | `Features/Media/ZoomableImage.swift` | `feature/media/ZoomableImage.kt` | D | Done |
| Start video or round note with player controls. Loop animations silently. Release on exit. Handle playback 401. | `Features/Media/MediaViewer.swift` | `feature/media/ViewerPages.kt` | D | Done |
| Revalidate every file open. Safe components and basename, temporary download, replacement, cancellation and wipe on cache clear or exit. | `Media/FileStore.swift` | `media/MediaFiles.kt` | D | Done |
| Replace Quick Look with read-only Android document open. Handle missing app, missing file, disabled downloads and errors. | `Features/Chat/Cells/DocumentCell.swift`, `Features/Chat/ChatView.swift` | `media/MediaFileActions.kt` | D | Done |
| Lazy original, preview title and thumbnail or icon, MIME then extension fallback, chooser, temporary read grant and Save As. | `Features/Media/SharedMediaFile.swift` | `media/MediaFileActions.kt` | D | Done (Save As in the viewer, and in a chat with the download button or a long press of a document). Unlike iOS, Share downloads the whole original before the chooser opens, so a cancelled share has still downloaded it |
| Keep viewer or document handoff outside disposable rows. Retain selection through rotation and collapse. | `Features/Chat/ChatView.swift`, `Features/Media/MediaViewer.swift` | `ui/navigation/ArchiveShell.kt` | G | Done |

## Global search

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Always reachable search field, no correction, start help, loading, clear, retry, no matches and missing-index explanation. | `Features/Search/SearchView.swift` | `feature/search/SearchScreen.kt` | E | Done |
| Trim blank text, cap at 500 code points on grapheme boundary, debounce 300 ms, cancel stale query and avoid repeating applied search. | `Features/Search/SearchModel.swift` | `feature/search/SearchViewModel.kt` | E | Done |
| Page 20. Advance by raw result count. Dedupe by ref and ID. Stop on empty page and show advice past offset 5000. | `Features/Search/SearchModel.swift`, `API/Models/SearchResult.swift` | `feature/search/SearchViewModel.kt` | E | Done |
| Flatten whitespace, find alphanumeric word prefixes with case, width and accent folding. Window 180, lead 60, context 40 and clipping ellipses. | `Features/Search/SearchSnippet.swift` | `feature/search/SearchSnippet.kt` | E | Done |
| Highlight whole matching words. Three lines or six at large font. Avatar, title, deleted account marker, date, sender and topic. | `Features/Search/SearchView.swift` | `feature/search/SearchRow.kt` | E | Done |
| Separate deleted message badge, transcript hit and no-text fallback. Keep original message context. | `Features/Search/SearchView.swift` | `feature/search/SearchRow.kt` | E | Done |
| Open hit by chat ref and message ID even for forums. Preserve search selection, query and scroll on Back. | `Features/Search/SearchModel.swift`, `Features/Search/SearchView.swift` | `feature/search/SearchScreen.kt` | E | Done |

## Settings, demo and distribution

| iOS feature | iOS file(s) | Android screen or file | Lane | Status |
|---|---|---|---|---|
| Host, account, owner, viewer, link label without first token prefix, anonymous or demo and downloads-disabled indicator. | `Features/Settings/SettingsModel.swift`, `Features/Settings/SettingsView.swift` | `feature/settings/SettingsScreen.kt` | F | Done |
| Only show enabled stats and supplied counts, media and localized backup date. Load on open, pull or retry. Handle session loss. On Android the figures stand last on the page. | `API/Models/ArchiveStats.swift`, `Features/Settings/SettingsModel.swift` | `feature/settings/SettingsViewModel.kt` | F | Done |
| Clear Cache explanation and success check. Separate Sign Out and Disconnect confirmations with busy state. Immediate Exit Demo. | `Features/Settings/SettingsView.swift` | `feature/settings/SettingsScreen.kt` | F | Done |
| App name, icon, version and build, independent-project disclosure, public Android source, privacy policy and GPL links. | `Features/Settings/AboutView.swift` | `feature/about/AboutScreen.kt` | F | Done |
| Offline bundled chats, deleted accounts, folders and membership, archived list, topics, stats and local title filtering. | `Demo/DemoArchive.swift`, `Resources/DemoArchive/DemoArchive.json` | `demo/DemoArchiveRepository.kt` | F | Done |
| Same message cursors, topic filter, search through current and archived chats, topic titles, offsets and local missing responses. | `Demo/DemoArchive.swift` | `demo/DemoArchiveRepository.kt` | F | Done |
| All bundled photos, maps, stickers, videos, Ogg voice, documents and video stills resolve locally. Never fall through to HTTP. | `Demo/DemoArchive.swift`, `Media/PlayerFactory.swift` | `demo/DemoArchiveRepository.kt`, `ui/navigation/SessionImages.kt` | F | Done |
| Copy the entire synthetic archive and file set. Verify all available files and the deliberate missing ferry clip `434_video`. | `Resources/DemoArchive/DemoArchive.json` | `assets/DemoArchive/` | F | Done |
| Persistent invented-data banner, reachable Exit Demo and bounded layout at largest font. Leave titles, Back and search tappable. | `App/MainTabView.swift` | `ui/navigation/DemoBanner.kt` | G | Done |
| Port English, placeholders and plurals. Keep format arguments in parity. | `Resources/en.lproj/Localizable.strings`, `Resources/es.lproj/Localizable.strings` | `res/values/strings.xml` | H | Done |
| Port Spanish, all error paths, accessibility labels, large text and device-neutral help. | `Resources/es.lproj/Localizable.strings` | `res/values-es/strings.xml` | H | Done |
| Adapt LAN and photo-save explanations. Offer system default, English and Spanish through per-app languages. | `Resources/en.lproj/InfoPlist.strings`, `Resources/es.lproj/InfoPlist.strings` | `feature/settings/AppLanguage.kt` | H | Done (no photo-library prompt: Android saves through Save As) |
| Declare server-only data use, local cache, external actions and privacy policy. No analytics or tracking. | `Resources/PrivacyInfo.xcprivacy` | `PRIVACY.md` | I | Done |
| Use the archive project mark on adaptive Android launcher icons. | `Resources/Assets.xcassets/AppIcon.appiconset/AppIcon.png` | `res/mipmap-anydpi/ic_launcher.xml` | I | Done |
| Inventory sanitized fixtures and verify equivalent decode results per backend. Keep live credentials out of tests. | `../TGArchiveTests/DecodingTests.swift`, `../scripts/capture-fixtures.sh` | `app/src/test/java/io/github/geiserx/tgarchive/api/ArchiveDecoderTest.kt`, `app/src/test/resources/fixtures/` | I | Done |
| Open demo offline, read, play, search, jump and exit. Use simulated accounts for restricted and invalid login cases. | `../TGArchiveUITests/DemoModeTests.swift`, `../TGArchiveUITests/ViewerTests.swift` | `app/src/androidTest/java/io/github/geiserx/tgarchive/smoke/DemoSmokeTest.kt` | I | Done |
| Exercise phone, tablet, narrow panes, hinges, IME and repeated turns including both landscape sides. | `../TGArchiveUITests/SplitLayoutTests.swift`, `../TGArchiveUITests/SignInRotationTests.swift` | `app/src/androidTest/java/io/github/geiserx/tgarchive/ui/navigation/ArchiveShellTest.kt` | I | Partial: shell, rotation and IME tests cover phone and tablet widths; no foldable hinge posture test and no test that turns to both landscape sides |
| Capture and validate dark phone and tablet PNGs and recordings in portrait and landscape with invented data. | `../TGArchiveUITests/StoreScreenshotTests.swift`, `../scripts/check-ipad-store-screenshots.sh` | `fastlane/metadata/android/` | I | Partial: dark phone and tablet screenshots in portrait and landscape, and recordings, were captured by hand from invented data (docs/PROOF.md, `fastlane/metadata/android/`); no script captures or validates them yet |
| Independent checks, emulator stall retry, visible warnings, count floors and zero skips. | `../.github/workflows/ci.yml`, `../scripts/gate-test-results.sh` | `.github/workflows/ci.yml` | I | Done |
| Version and disclosure checks, signed tagged builds, source access, store metadata and proof assets. | `../.github/workflows/release.yml`, `../TGArchiveTests/StoreTextTests.swift` | `.github/workflows/release.yml` | I | Done (store screenshots in `fastlane/metadata/android/`, proof in docs/PROOF.md) |

## Deliberate limits

These are scope boundaries, decided on purpose. The rows above describe what the app does within them.

- iOS uses MapKit when an archived map is missing. Show coordinates and an explicit Maps action on Android. Automatic remote tiles disclose private places and would break the offline demo.
- Quick Look and the iOS photo-library prompt are platform features. Use Android viewers, the system chooser and Save As to let users choose where a file goes.
- Android removes install-private credentials at uninstall. The server may keep an abandoned session until expiry. There is no surviving Keychain record for reinstall cleanup.
- Keep Secure cookies on HTTPS even on a LAN. A server that marks its cookie Secure needs HTTPS. This matches the server's documented cookie policy.
- iOS shows TGS and WebM sticker alternatives. Retain these fallbacks to avoid a second animation runtime. Keep custom emoji characters in text. A custom reaction shows the ordinary emoji it stands for, and a glyph when the server does not name one, because its picture adds a request per emoji.
- Draw an album as one grid only when nothing would be lost in it; otherwise keep separate bubbles. Show a link preview as a card of text, without its picture. Defer rich block trees and spoiler animation because the reference reader displays captions and basic entities.
- Keep pinned and edited marks. Defer pinned lists, edit and reaction history, older poll and preview states, gallery, calendar, avatar history, chat stats and message filters. The iOS reader exposes no corresponding screens.
- Defer sockets, push, change feeds, tag pages, in-chat search and automatic refresh. Manual reload and global search cover the reader workflow.
- Exclude chat-wide export, transcription requests, administration, server-side file open and writing to Telegram. They exceed the read-only viewer scope. Individual file export stays available.
- Exclude proxy identity, browser SSO, simultaneous servers, QR scanning and automatic app links. The viewer supports one server chosen explicitly, and users control its domain.
- Exclude widgets, system indexing and an offline mirror because they would copy private content beyond the active session.
