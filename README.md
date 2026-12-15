<p align="center">
  <img src="docs/images/banner.svg" alt="Archive-TG-Android" width="100%">
</p>

<h1 align="center">Archive-TG-Android</h1>

<p align="center">
  <a href="https://github.com/GeiserX/Archive-TG-Android/releases"><img src="https://img.shields.io/github/v/release/GeiserX/Archive-TG-Android?style=flat-square" alt="Release"></a>
  <a href="https://github.com/GeiserX/Archive-TG-Android/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/GeiserX/Archive-TG-Android/ci.yml?style=flat-square&label=CI" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/GeiserX/Archive-TG-Android?style=flat-square" alt="License"></a>
</p>

Archive TG is the Android reader for [Archive-TG](https://github.com/GeiserX/Archive-TG), the open-source server you run yourself to back up your chats. Point the app at your server, sign in, and read, search and open your archived chats on your Android phone or tablet. It is read-only: it never changes your archive.

Archive TG is part of the open-source Archive-TG project. It is independent of Telegram.

## Screenshots

Screenshots come with the first release.

## Features

The app is in early development: this build is the scaffold, and the features below arrive in the first release.

- The app talks only to the server address you enter. It has no analytics, ads or tracking.
- Sign in with a viewer account or a share link, or with no login when the server runs in anonymous mode.
- The chat list shows previews, folders, archived chats and forum topics, and you can search it by title.
- Messages show formatted text, replies, forwards, reactions, polls, locations, contacts, stickers and pinned messages.
- Photos, videos, round videos and voice notes open in the app. Documents open in a compatible app you choose.
- Search covers every message your login can see, and a result opens at its place in the chat.
- The app is native Kotlin and Jetpack Compose, for Android phones and tablets.

## Quick start

1. Run an Archive-TG server with its viewer turned on. The [Archive-TG documentation](https://github.com/GeiserX/Archive-TG) covers the install, viewer accounts and share links. A server outside your home network needs https.
2. Download the APK from [GitHub Releases](https://github.com/GeiserX/Archive-TG-Android/releases) and open it on your phone. Android asks you to allow installs from that source once. Google Play and F-Droid are planned.
3. Open Archive TG, enter your server's address or paste a share link, and sign in.

### Build from source

You need JDK 17 or later and the Android SDK (Android Studio installs both).

```bash
git clone https://github.com/GeiserX/Archive-TG-Android.git
cd Archive-TG-Android
./gradlew assembleDebug   # the APK lands in app/build/outputs/apk/debug/
```

## Documentation

- [Design](docs/DESIGN.md): the screens, the server routes each one uses, and the session rules.
- [Parity with iOS](docs/PARITY.md): which features of the iPhone app are in the Android app.
- [API](docs/API.md): the Archive-TG routes the app calls.
- [Agent and contributor notes](AGENTS.md): how to build, test and land a change.
- [Security policy](SECURITY.md).

## Related projects

- [Archive-TG](https://github.com/GeiserX/Archive-TG): the server that backs up your chats.
- [Archive-TG-iOS](https://github.com/GeiserX/Archive-TG-iOS): the same reader for iPhone and iPad.

## Useful tools & discounts

If you run an Archive-TG server for the app, these pair well with it:

- **[pCloud](https://partner.pcloud.com/r/159820)** — encrypted cloud storage for an off-site copy of your archive.
- **[Hostinger VPS](https://www.hostinger.com/vps-hosting?REFERRALCODE=ZETQINFOOMAB)** — a VPS to run an Archive-TG server; **up to 20% off** your first 12+ month plan (code `ZETQINFOOMAB`).
- **[CashPilot](https://github.com/GeiserX/CashPilot)** — another project by the same author: a self-hosted dashboard that puts idle homelab hardware to work.
- More tools and discounts across GeiserX projects: **[geiserx.github.io/referrals](https://geiserx.github.io/referrals/)**.

<sub>Some links above may be affiliate links — if you use them, the author may earn a small commission at no extra cost to you, which helps keep this project maintained. Direct support: [GitHub Sponsors](https://github.com/sponsors/geiserx) · [Buy Me a Coffee](https://www.buymeacoffee.com/geiser).</sub>

## License

[GPL-3.0-or-later](LICENSE)
