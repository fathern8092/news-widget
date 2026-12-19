# News Widget

A resizable Android home screen widget for [BBC News Top Stories](https://www.bbc.co.uk/news). It shows headlines, photos, short summaries and publication times in the BBC’s editorial order. This is an independent personal RSS reader and has no affiliation with the BBC.

[Download News Widget for Android](https://github.com/fathern8092/news-widget/releases/latest/download/Headlines.apk) · [All releases and checksums](https://github.com/fathern8092/news-widget/releases)

## Install and use

1. Open the signed APK on an Android 8 or newer phone. If Android asks, allow your browser or file manager to install this app.
2. Open **News Widget** and tap **Add widget**. You can also long-press a blank area of the home screen, choose **Widgets** and drag **News Widget** into place.
3. Start with a 4 × 5 space. Long-press the widget to resize it. Swipe vertically to browse. On narrow layouts the widget hides photos to make room for the text.
4. Tap a headline to open it in the UK BBC News app. When the app cannot handle the link, Android opens the web link with the default handler. The BBC News heading opens the news homepage. The sliders button opens settings.

On Android 12 and newer, the widget and settings automatically follow your system colour palette and light or dark mode. Older versions keep the original light and dark colours.

## Refresh

The circular arrow fetches the feed immediately. Background refresh defaults to 30 minutes. Choose 15 minutes, 30 minutes, 1 hour or Manual. Android may delay scheduled work to conserve power. The first widget fetches the feed if the cache is empty. Manual mode keeps the last successful list until refresh. Automatic refresh stops when you remove the last widget. Settings apply to all copies of the widget.

The app reads the [BBC News RSS feed](https://feeds.bbci.co.uk/news/rss.xml) directly. It keeps up to 25 articles and live news links, skipping unrelated destinations and promotions. If a refresh fails the previous stories stay visible. The cache and recent opened links stay on the phone. Turning off photos skips image downloads. GitHub is contacted only when you check for or download an app update. No personal token, analytics service or news server is needed.

## Update

Open **News Widget → Check for updates**. If a newer version is available, tap **Download update** and then **Install update**. On the first update, allow Android to install apps from News Widget and return to confirm installation. Android prompts for confirmation each time. There is no silent installation.

The APK keeps the filename `Headlines.apk` so earlier versions can still find updates. The app checks the stable GitHub release, file size, SHA-256 digest when available, package ID, increasing version code and signing certificate. It never needs your GitHub login. Keep the installed version if a file fails verification.

## Typography

Open **News Widget → Widget text** to choose a size (Small, Default, Large or XL) and a style (Regular, Bold, Italic or Serif). The preview and all home screen widgets update immediately. Choose **Default** and **Regular** to restore the original appearance. Android’s font size setting still applies.

The settings screen bundles Latin subsets of [Google Sans](https://github.com/google/fonts/tree/main/ofl/googlesans) under the [SIL Open Font License](app/src/main/assets/licenses/google-sans/OFL.txt). The home screen widget asks Android for the installed `google-sans` family. If the launcher cannot use that family, Android falls back to its default sans serif. Text stays readable by accessibility services and follows the phone’s font size.

## Development

Use JDK 17, Android SDK 36 and build tools 35.0.0. Run `./gradlew testDebugUnitTest assembleDebug` for development. Debug builds use a different certificate and cannot update a release installation.

Pushes to `main` run tests, build the release and publish a signed APK. A manual run of **Publish Headlines** on main also creates a release. The workflow run number supplies the version code and the last part of `v1.0.N`. Preserve the workflow identity and signing configuration. A retry uses the same version. A new run increments it.

Only the publish job receives the encrypted repository secret `HEADLINES_SIGNING_KEY`, a base64 PKCS#8 RSA key. The signing script pins its public key and uses fixed certificate fields so Android can verify upgrades. Keep write access restricted. GitHub does not reveal saved secret values. Deleting or replacing the signing key breaks in-place updates.

BBC articles and images remain the property of their respective owners. See [BBC terms of use](https://www.bbc.co.uk/usingthebbc/terms-of-use/#15metadataandrssfeeds) before reusing content.
