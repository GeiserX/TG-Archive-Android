# Viewer HTTP contract

Use this contract for Android's `ArchiveApi` and `ArchiveRepository`.
[Endpoint.swift](https://github.com/GeiserX/TG-Archive-iOS/blob/01c778d/TGArchive/API/Endpoint.swift) defines 17 routes.
The [iOS models](https://github.com/GeiserX/TG-Archive-iOS/tree/01c778d/TGArchive/API/Models) and
[synthetic fixtures](https://github.com/GeiserX/TG-Archive-iOS/tree/01c778d/TGArchiveTests/Fixtures) define the fields the reader consumes.
Check server behavior against [9.14.2 API](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/docs/reference/api.md),
[access rules](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/docs/viewer/access.md)
and [handlers](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/telegram_archive/web/main.py).

## What changes in v10?

**No field type change is documented.** The [Rust plan](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/docs/rust-rewrite/PLAN.md)
uses 9.14.2 as the reference. It compares JSON types, nulls, missing fields, array order, status, cookies and range responses.
The [test inventory](https://github.com/GeiserX/Archive-TG/blob/ba390cd1/docs/rust-rewrite/TESTS.md) lists test cases and provides no alternate schema.
Expect the v9 shape for **every** field below on v10. Keep one decoder.
Label alternate fixtures synthetic until a Rust capture confirms a difference.
Record any measured divergence with its server commit and fixture here.

### Schema notation and tolerant decoding

The blocks describe JSON objects. Brackets mean Kotlin lists. The table maps each shorthand to a Kotlin type. `?` means missing or JSON null gives `null`.
`=false` means missing or null gives false. Other fields are required.
Use `@Serializable`, explicit `@SerialName` and `Json { ignoreUnknownKeys = true }`.
Give every optional Kotlin property its default. Use `JsonElement` at variable fields with custom serializers.
Preserve the distinction between absent and false when merging metadata.

| Field marker | Python 9.14.x (also expected on Rust) | Input Android also accepts and result |
|---|---|---|
| `S` | JSON string | Kotlin String. Preserve empty and whitespace in message bodies. |
| `T` | ISO 8601 string, often no offset | Instant. Accept T or space, optional seconds, fractional seconds, Z/z or signed offset with or without colon. Assume UTC if absent. Also accept finite epoch seconds including decimals. Treat absolute values ≥ 100000000000 as milliseconds for archive dates. Preserve fractional precision in cursors. |
| `B` | JSON boolean | Boolean. Accept 0/1 and trimmed case-insensitive strings `"true"`, `"false"`, `"0"`, `"1"`. |
| `F` | SQLite integer 0/1 or boolean depending on row/backend | Same as B. For display flags also accept any nonzero integer as true like iOS. |
| `I` | Integer ID | Signed Long. Also accept an exact decimal integer string. Reject overflow and fractions. Never pass through Double. |
| `K` | Opaque string, including ref and media.id | String. Preserve leading zeros and case. Accept a JSON integer as its exact decimal text. Never derive one ID from another. |
| `X` | Integer or string, including grouped_id and entity document_id | String using the K rule. These can exceed precise floating point range. |
| `N` | Integer count, length, size or position | Long or checked Int for UI indices and dimensions. Accept decimal integer strings. |
| `D` | Number, integer or fractional | Finite Double. Reject invalid coordinates and negative durations in the UI. |

Apply these rules at **each** occurrence, including nested lists and search summaries.
Require both auth flags. Reject malformed access flags. A bad `no_download` must never enable a file action.
Unknown roles have viewer privileges. Unknown media types map to Unsupported and keep the raw kind.
Treat a malformed preview, optional date, transcript, reaction, entity, snapshot or raw subtree as absent locally.
A malformed media subtree keeps its message: only its string `type` and `file_name` stay, with no key and not downloaded, so it shows as unavailable.
Keep its siblings. For a non-array messages response report a decoding error.
For an array decode each element separately. Count bad required rows in `MessagePage.dropped`.
Never log the payload, names, queries, headers or values in a decoding error. Report only schema paths and types.

## Requests and failure rules

Append the paths below to the validated server base, preserving its encoded path prefix.
Encode each variable as **one** path segment. Reject blank, dot and dot-dot segments.
Use `HttpUrl.Builder.addQueryParameter` once per value. Encode literal plus as `%2B`.
Strip user info, query, trailing slashes and fragment from the base. Keep an explicit port.
Only the share form consumes a raw `#token=` value. Never send it in a URL.
All GETs have no body. Unlisted query parameters are absent.
Use `Accept: application/json` on JSON routes and `Content-Type: application/json` for POST bodies.
Bypass storage for JSON. Use a 30 s request budget for JSON except 5 s for logout.
Use read timeouts for streaming so long playback can finish.
No API key, identity header or `X-Viewer-Only` header. Never follow redirects with credentials.

All routes below return 200 on normal success. Apply this table to every row, then its specific exceptions.
Treat `{"detail":"…"}` as optional. A validation error may have an array in `detail`. HTML or empty errors still map by status.

| Result | Action |
|---|---|
| 400 or 422 | Show invalid request. Keep the session. Check input and query bounds. |
| 401 on either login POST | Show wrong credentials or invalid, revoked or expired link respectively. Stay on the form. |
| 401 from an active session, including image, avatar, range or file | End that generation once. Wipe locally and return to Sign In. Ignore late failures from older generations. A probe has no session to end. |
| 403 | Show downloads disabled for media or access denied elsewhere. Keep login. Never substitute cached bytes. |
| 404 | Probe means wrong server. Chat detail, topics or messages mean unavailable or hidden. Close affected content and refresh lists. An absent file or thumbnail only changes its cell. |
| 429 on either login POST, or on the check right after it | Explain the shared budget of 15 account and token attempts per client address per five minutes. Ask the user to wait about five minutes. Disable both methods for 60 s. Never resubmit on a timer. |
| 429 elsewhere | Say that the server gets too many requests, and offer Retry. With `Retry-After`, Retry counts down first. This never starts the sign-in wait. |
| 503 or 500 with `detail` equal to `Database not available` | Show database unavailable and Retry. A configuration failure or `setup_required` shows setup help instead. |
| Other failures, including unexpected redirects | Show status or connection error and manual Retry when useful. Never echo server text. |
| Timeout, TLS, remote HTTP, offline, unreadable JSON | Separate localized messages. Retain a restored session and show a dismissible warning. Render screen-level retry too. Suppress cancellation. |

## Public routes and session lifecycle

| Method and path | Request | Response and action |
|---|---|---|
| GET `/api/health` | None | `Health`. Expect ok and connected. 503 gives degraded and unreachable. This is a diagnostics and fixture route. Connect uses auth check. |
| GET `/api/auth/check` | No cookie for discovery. Use the candidate or restored cookie for verification. | `AuthCheck`. A missing session normally returns 200 with false authenticated. A probe 404 or decode failure means this server cannot speak the viewer API. |
| POST `/api/login` | `{"username":S,"password":S}` | `LoginResponse` plus Set-Cookie for master or viewer. 400 missing input, 401 wrong login, 429 limited, 503 database or setup. Anonymous mode may return success and message without a cookie. |
| POST `/auth/token` | `{"token":S}` | `LoginResponse` plus Set-Cookie. This path sits outside `/api`. 400 empty, 401 invalid, 429 limited, 500 database unavailable. |
| POST `/api/logout` | `{}` with current cookie | `{"success":B,"logout_url":S?}`. Ignore optional OIDC URL. Server expires the cookie and sends `Clear-Site-Data: "cache"` when a session cookie was present. Always clear local state even on timeout. |

```text
Health        { status:S?, database:S? }
AuthCheck     { authenticated:B, auth_required:B, role:S?, username:S?,
                no_download:B?, setup_required:B?, proxy_auth:B?, oidc_enabled:B? }
LoginResponse { success:B?, role:S?, username:S?, no_download:B?, message:S? }
```

- Check setup and proxy flags first. Explain unsupported proxy identity. An OIDC hint alone does not prevent account login.
- With `auth_required=false` enter anonymous mode even if role is viewer. Otherwise show Sign In. Do not treat a probe as a signed-in cookie.
- A successful password response can omit `no_download`. Token usernames often begin with `token:`. Strip that prefix once for display only.
- Read only the nonempty `viewer_auth` cookie from the selected server. It is opaque, HttpOnly, SameSite=Lax, normally Path=/ with Max-Age (default 30 days). Honor Secure and expiry. Keep one private jar per active session. Scope it to the selected origin and prefix.
- Send `Cookie: viewer_auth=<opaque>` on every protected request, including byte ranges, and on verification and logout. Anonymous and demo requests have no cookie.
- Reject explicit failure and a missing cookie except the anonymous password response. Verify the latter with auth check. Verify a new cookie immediately. Only commit an authenticated result. Prefer check fields over login fields. Release a rejected candidate on a failed verification.
- On restore, `auth_required && !authenticated` ends the session. A server problem keeps it. Reuse one login because the eleventh session evicts the oldest. An expired link blocks future sign-ins. Revocation can also end an existing session.

## Chats and folders

All remaining routes require a viewer session or anonymous mode. Every `{ref}` also requires chat access.
The server applies account and chat grants. Duplicate private names may represent distinct accounts.

| Method and path | Query | Response |
|---|---|---|
| GET `/api/chats` | `limit=50` (1–1000), `offset=0` or higher, optional `search` and `folder_id`, `archived=false` or `true` | `ChatsPage`. Omitting archived includes both sets. Search matches titles, names and usernames with or without @. |
| GET `/api/chats/{ref}` | None | `Chat` without preview. Use its type and title in the thread. |
| GET `/api/folders` | None | `{folders:[Folder]}` with visible counts. A folder id is unique only within one Telegram account, and a folder row does not name its account ([Archive-TG#719](https://github.com/GeiserX/Archive-TG/issues/719)). The app shows folders that share an id as one combined filter, because `folder_id` returns the chats of all of them. |
| GET `/api/archived/count` | None | `{count:N}` for this login. |
| GET `/api/chats/{ref}/topics` | None | `{topics:[Topic]}`. Hide hidden topics and put pinned ones first. |

```text
ChatsPage { chats:[Chat], total:N?, limit:N?, offset:N?, has_more:B=false }
Chat      { ref:K, type:S?, title:S?, first_name:S?, last_name:S?, username:S?,
            is_forum:F=false, is_archived:F=false, accounts:[I]?, avatar_url:S?,
            account_deleted_at:T?, preview:Preview?,
            id:I?, account_id:I?, phone:S?, description:S?, participants_count:N?,
            avatar_photo_id:I?, last_synced_message_id:I?, created_at:T?,
            updated_at:T?, last_message_date:T? }
Preview   { message_id:I, date:T, text:S?, sender:S?, kind:S?, outgoing:B=false,
            action:S?, action_title:S? }
Folder    { id:I, title:S?, emoticon:S?, sort_order:N?, chat_count:N? }
Topic     { id:I, chat_id:I?, title:S?, icon_emoji:S?, icon_color:N?, icon_emoji_id:X?,
            is_closed:F=false, is_pinned:F=false, is_hidden:F=false,
            date:T?, message_count:N?, last_message_date:T? }
```

Use `ref` alone for chat identity. Ignore Telegram IDs for routing.
The server folds shared groups and channels and returns the contributing `accounts`.
Preview is the newest non-deleted message visible through that ref.
Its text is already single-line, shortened to 100 characters, and can be a poll question or service sentence.
Only localize a literal You with `outgoing=true`. Preserve null senders.
See [parity](PARITY.md) for the display rules.

## Messages

GET `/api/chats/{ref}/messages` returns a **bare array** `[Message]`, newest first.
Use `limit=50` (1–500) and an optional `topic_id` on every page.
The server also accepts `offset` (default 0), `search`, `deleted_only` and `edited_only` (default false).
Leave those four out. Pick exactly one cursor mode.

| Mode | Additional parameters | Meaning |
|---|---|---|
| Newest | None | Latest by date then ID descending. |
| Older | `before_date` and `before_id` | Strictly before the last tuple reached by date. That is not always the oldest visible one: a page by ID can bring an old date. Format its instant in UTC ISO 8601 with Z and preserve significant fractions. |
| Anchor | `before_id=hitId+1` only | IDs below the bound in descending order, including the hit. Check overflow before adding. |
| Newer | `after_id` only, with the last ID reached by ID | That is not always the highest loaded ID: an older page can bring a higher one. Nearest greater IDs up to limit. Server reverses that slice to newest first. |

Merge by ID within ref. Sort ascending by date then ID for display.
The anchor and newer modes page by ID, and the older mode pages by date then ID. The window stays contiguous while IDs follow date order, which Telegram keeps within a chat. Imported history can break that order (an old date on a new ID), and then a search window can miss a message next to the hit. The server offers no date-based newer cursor, so we accept that gap, as the iOS app does, until the server adds one ([Archive-TG#720](https://github.com/GeiserX/Archive-TG/issues/720)).
A page is full if kept plus dropped reaches the requested limit. Stop and expose Retry if a full page cannot advance the cursor.

```text
Message { id:I, date:T, text:S?, chat_id:I?, created_at:T?,
          sender_id:I?, sender_account_id:I?, sender_name:S?, first_name:S?,
          last_name:S?, username:S?, sender_avatar_url:S?, sender_account_deleted_at:T?,
          is_outgoing:F=false, is_deleted:F=false, is_pinned:F=false,
          deleted_at:T?, edit_date:T?, edit_hide:F?, version_count:N?,
          reply_to_msg_id:I?, reply_to_top_id:I?, reply_to_text:S?,
          reply_to_sender_name:S?, reply_to_media_type:S?, reply_to_media_title:S?,
          forward_from_id:I?, raw_data:RawData?, media:MessageMedia?,
          reactions:[Reaction]?, removed_reactions:[RemovedReaction]?,
          reaction_history:[ReactionState]?, reaction_history_omitted:N?, snapshots:Snapshots? }

MessageMedia { id:K?, type:S?, url:S?, file_name:S?, file_size:N?, mime_type:S?,
               width:N?, height:N?, duration:D?, downloaded:B=false, skip_reason:S?,
               no_download:B?, transcripts:[Transcript]?, transcript:Transcript?,
               file_path:S? }
Transcript { id:I?, status:S?, text:S?, language:S?, preset:S?, source:S?,
             engine_name:S?, engine_version:S?, requested_at:T?, completed_at:T?,
             confidence:D?, duration_s:D?, error:S?, turns:JsonElement? }
Reaction { emoji:S, count:N, user_ids:[I]? }
RemovedReaction { emoji:S, count:N, count_before:N?, removed_at:T?, back_at:T? }
ReactionState { emoji:S, count:N, previous_count:N?, observed_at:T?, source:S? }
Snapshots { poll:Snapshot<Poll>?, preview:Snapshot<Webpage>? }
Snapshot<P> { payload:P?, observed_at:T?, source:S?, count:N?, differs_from_first:B? }

RawData { entities:[Entity]?, forward_from_name:S?, grouped_id:X?,
          geo:GeoPoint?, venue:Venue?, geo_live:LiveLocation?, contact:Contact?,
          poll:Poll?, service_type:S?, action_type:S?, new_title:S?, sticker:Sticker?,
          forward_origin:ForwardOrigin?, post_author:S?, webpage:Webpage? }
ForwardOrigin { chat_id:I?, message_id:I? }
Webpage { url:S?, site_name:S?, title:S?, description:S? }
Entity { type:S, offset:N, length:N, url:S?, language:S?, document_id:X? }
GeoPoint { lat:D?, long:D?, accuracy_radius:N? }
Venue { title:S?, address:S?, lat:D?, long:D?, accuracy_radius:N?, provider:S?,
        venue_id:K?, venue_type:S? }
LiveLocation { lat:D?, long:D?, period:N?, heading:N?, accuracy_radius:N?,
               at:T?, earlier:[Position]? }
Position { lat:D?, long:D?, at:T? }
Contact { first_name:S?, last_name:S?, phone_number:S?, user_id:I?, vcard:S? }
Poll { question:S?, answers:[PollAnswer]?, closed:B?, public_voters:B?,
       multiple_choice:B?, quiz:B?, results:PollResults? }
PollAnswer { text:S?, option:S? }
PollResults { total_voters:N?, results:[PollOptionResult]? }
PollOptionResult { option:S?, voters:N?, correct:B? }
Sticker { emoji:S? }
```

The reader can ignore the extra forward metadata. A missing media row can still have structured `raw_data`.
Treat `file_path` as ignored. A null ID or type cannot address a file.
The type strings are `photo`, `video`, `video_note`, `voice`, `audio`, `animation`,
`document`, `sticker`, `geo`, `venue`, `geo_live`, `contact`, `poll`, `webpage`,
`dice`, `game`, `invoice`, `story`, `giveaway`, `giveaway_results` and `unsupported`.
Use UTF-16 code units for entity offsets. Preserve unknown text.
The newest poll snapshot overrides raw fields individually. A preview snapshot holds the whole state and replaces `raw_data.webpage`. Match vote results by option.
`edit_hide=null` counts as visible. Earlier versions count even if Telegram hides the edit.
`removed_reactions` reports latest decreases, including emoji that later came back.
Use the first nonblank done item of the newest-first `transcripts` array.

## Search and totals

| Method and path | Query | Response |
|---|---|---|
| GET `/api/search/messages` | `q` required (1–500 Unicode code points), `limit=20` (1–100), `offset=0` (0–5000) | `SearchPage`. Word prefixes across accessible chats, newest first. Show index guidance when indexed is false. |
| GET `/api/stats` | None | `ArchiveStats`. Show supplied totals and last backup only if show_stats is true. Counts reflect access. |

```text
SearchPage { query:S?, limit:N?, offset:N?, has_more:B=false, indexed:B=false,
             results:[SearchResult] }
SearchResult { id:I, date:T, text:S?, sender_name:S?, sender_account_id:I?,
               is_deleted:B=false, topic_title:S?, matched_in:S?, chat:SearchChat }
SearchChat { ref:K, title:S?, first_name:S?, last_name:S?, username:S?, type:S?,
             is_forum:B=false, account_deleted_at:T?, avatar_url:S? }
ArchiveStats { chats:N?, messages:N?, media_files:N?, last_backup_time:T?, show_stats:B?,
               total_size_mb:D?, stats_calculated_at:T?, last_backup_time_source:S?,
               timezone:S?, stats_calculation_hour:N?, listener_active:B?,
               listener_active_since:T?, backup_in_progress:B?, push_notifications:S?,
               push_enabled:B?, enable_notifications:B? }
```

A transcript-only hit has `matched_in=transcript`. The text may be empty.
A message hit uses `message`. A forum hit carries a topic title without an ID.
Jump by `(chat.ref,id)` and leave out `topic_id`.
Advance by the raw page length before deduplication. Stop on empty or `has_more=false`.
Show a narrowing hint if the next offset exceeds 5000.

## Binary routes

| Method and path | Query used by Android | Response and fallback |
|---|---|---|
| GET `/media/{ref}/{key}` | None. Server accepts `download=1` for attachment disposition. | Original file bytes. Handle inline and attachment. Unknown MIME defaults to application/octet-stream. 404 means missing file. |
| GET `/media/thumb/{size}/{ref}/{key}` | None | WebP thumbnail up to 320 px. iOS uses 400. Both 400 and 200 alias 320. Missing or unsupported previews can return 404. Keep the original playable. |
| GET `/media/avatar/{ref}` | None. Server also accepts `photo_id` for history. | Chat image bytes. Ask only when avatar_url exists. Fall back to initials. |
| GET `/media/avatar/{ref}/{message_id}` | None | Sender image bytes. Use the message ID and sender_avatar_url presence. Fall back to initials. |
| GET `/api/custom-emoji` | `ids`: 1–100 document ids, separated by commas | An object by id. `alt` is the ordinary emoji that the custom one stands for, and a reaction `custom_<id>` shows it. An unknown id is left out. A failure or an older server (404) leaves a common sign. The app does not fetch the pictures. |

Use `media.id` as the whole key, e.g. `7_video_note`.
Use supplied URL fields only as availability hints. Rebuild under the selected base.
The server can append a disposable `v` cache hint after edits. Revalidation covers replacement.
A map picture is an original file with a matching map filename.
When either download flag is true, request no original or thumbnail and expose no transcript or export.
The server can redact URL, path, transcripts and vCard, set downloaded false and reject bytes with 403.
Avatars remain allowed.

Full responses carry `Cache-Control: private, no-cache`, ETag and Last-Modified.
Reuse requires a conditional GET. On 304 the HTTP cache supplies the previous body.
Never serve stale data after denial. For playback send the requested Range and support 206
with Content-Range, 200 when the server supplies a complete file, and 416 for an unsatisfiable range.
Keep partial responses out of the full-object cache. See [media rules](DESIGN.md#media-and-files).

This is the iOS endpoint set, with `/api/custom-emoji` added. Fixtures for pinned lists, versions and per-chat stats exercise server data only.
The reader displays embedded marks and exports individual files locally. It never calls chat export, transcript creation, admin or host-open routes.
