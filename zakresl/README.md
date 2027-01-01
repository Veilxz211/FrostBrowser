# Zakreśl

Circle to search for iPhone (iOS 18 or later). Circle, highlight or tap anything on the screen: pictures go to Google Lens, text to Google search. Text is read on the phone; only what you pick or type is sent to Google.

iOS lets no app draw over others or take over the side button. Instead a shortcut takes a screenshot and hands it to Zakreśl, which shows it full screen:

1. In Shortcuts, make a shortcut with **Take Screenshot** followed by **Zakreśl na ekranie**.
2. Assign it to the Action button, to Back Tap (Settings → Accessibility → Touch) or to Control Center.

## Building

CI builds an unsigned `Zakresl.ipa` on every change (the `Zakresl-ipa` artifact). Sign and install it with Sideloadly or AltStore. On a Mac: `brew install xcodegen && xcodegen`, then open `Zakresl.xcodeproj`.
