# Privacy, network and dependencies

Rivu keeps subscriptions, playlists, viewing history and recommendation signals locally. On-device AI uses video text metadata when a user enables an AI mode and installs its models. Model downloads require explicit approval and contact the model hosts; weights are not bundled in the APK. No thumbnail images are sent to the AI models.

Search, content retrieval, thumbnails and playback contact YouTube and its delivery hosts. These providers can see network addresses, requests and timing. A device's voice recognizer may have its own network policy. Rivu is not anonymous and does not send the local recommendation profile as a dataset.

Smart Discovery is a separate opt-in for background searches and channel requests. With AI enabled, bounded background jobs may prepare cached candidates on validated unmetered Wi-Fi and battery above 20%, subject to privacy, playback and device conditions. Android can defer the jobs. Private mode suspends persistent learning and scheduled discovery; explicit saves, downloads and subscriptions remain user actions.

Channel upload notifications periodically request public channel pages for locally subscribed channels. The first successful check establishes a baseline. Notifications require user permission on Android 13 and later and may be delayed by system scheduling and provider availability.

Android backup is disabled. A user-initiated library export can contain history and profile information; keep it private. Debug builds permit developer access through authorized ADB.

## Licenses and distribution

Rivu is GPL-3.0-or-later. See [third-party notices](docs/third-party-notices.md), [`app/src/ai/assets`](app/src/ai/assets), and [AI model setup](AI_MODEL_SETUP.md) for runtime and model sources. AI model downloads are separate from the APK. The supplied F-Droid file is an unsubmitted template; dependency provenance, reproducible builds and store review remain open.
