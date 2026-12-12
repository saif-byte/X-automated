# X Lead Finder (Android)

Finds fresh X posts from people asking for a developer, drafts a reply with Groq or
OpenRouter, and opens X's reply box with the draft in it. **You tap Reply yourself.**
The app never taps Reply, Like, Follow or Message.

## Daily use
1. Open the app. The first time, sign in to X inside it (username or email and password;
   Google and Apple sign-in don't work inside apps).
2. It searches the last 24 hours, skips posts with more than 10 replies, sellers, job
   boards, and authors in India or Africa (by the location on their profile, or money
   signs and phone codes like ₹, ₦, +91, +234 in the post). Both lists are editable in
   Settings.
3. For each lead it shows the post and the draft, opens X's reply box with the draft,
   vibrates and beeps: **Draft ready, tap Reply**. Edit if you like, then tap Reply.
4. It notices the reply went out (it watches X's own post request), counts it, waits
   20 to 45 seconds, and opens the next one.
   Use **Skip** for a lead you don't want, **Stop** to end.

It also skips posts you've already replied to, in the app or anywhere else on X: it
reads your Replies tab at the start of each run, and looks under each post for a reply
from you before drafting.

At most 20 replies a day (you can set it lower in Settings). Only replies you actually
send count. Posts you sent or skipped don't come back. If you close the app halfway,
the next open picks up today's remaining leads.

## Settings
- **AI provider:** Groq or OpenRouter, each with its own API key (saved only on the
  phone) and model. "Choose from ...'s models" lists the models the provider offers.
- **System prompt:** the instructions the AI follows, editable, with a reset to the
  default. `{about_me}` and `{max_chars}` are filled in.
- **About you**, replies per day, the X searches, and starting by itself on open.

## Getting the APK
Every push to `main` runs **Build APK** in GitHub Actions. Download `XLeadFinder.apk`
from the **latest** release (or from the run's artifacts) and open it on the phone.
Android will ask to allow installs from your browser or file manager the first time.
Builds are signed with the same key (`app/debug.keystore`), so a new APK installs
over the old one without losing your settings.

## Build locally
JDK 17 and the Android SDK (platform 35): `./gradlew assembleDebug`.
