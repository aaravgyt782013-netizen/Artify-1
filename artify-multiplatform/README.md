# Aaravune Multiplatform (Desktop + iOS)

The first Kotlin Multiplatform / **Compose Multiplatform** slice of Artify, sharing
the Android app's identity:

- **Signature theme** — blue `#4D9FFF` / yellow `#FFD34D` / green `#4CAF50` on black `#050505`, always black in both modes (same hexes as the Android default theme).
- **Real sign-in** — `POST auth/email/login` against the same Render API as Android; the token is persisted (file on desktop, `NSUserDefaults` on iOS).
- **Personalized config** — `GET config/me` renders the admin announcement for the signed-in user.
- **Your devices** — `GET auth/me/devices` shows where the account is signed in.
- **Splash + advancement** — the five taglines ("Feel Every Frequency" …) and the 3-tap logo toast "AARAVUNE — Your Universe, Unmuted." with the golden music note.

## Modules

```
artify-multiplatform/
  composeApp/
    src/commonMain  → shared UI + API + theme (all platforms)
    src/jvmMain     → desktop window (Windows / macOS / Linux)
    src/iosMain     → UIKit entry point (MainViewController) + Darwin engine
```

## Desktop

```bash
cd artify-multiplatform
gradle :composeApp:run                                  # run on the current OS
gradle :composeApp:packageReleaseDistributionForCurrentOS  # .deb/.rpm/AppImage/.msi/.exe/.dmg
```

CI (`.github/workflows/multiplatform.yml`) publishes all installers to the
GitHub Release **artify-multiplatform-v1**.

## iOS (Xcode integration)

1. Download `ArtifyKit.xcframework.zip` from the release and unzip.
2. In Xcode: **File → Add Files…** add `ArtifyKit.xcframework`, embed & sign (Embed & Sign is fine with the static framework; "Do Not Embed" also works since it is static).
3. Mount the Compose UI from SwiftUI:

```swift
import ArtifyKit
import SwiftUI

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
```

4. Run on the iOS simulator or device.

## Roadmap to full parity

- Google sign-in via browser OAuth (desktop) / `ASWebAuthenticationSession` (iOS)
- Music search + streaming engine behind platform abstractions
- Offline cache, miniplayer, admin panel parity
