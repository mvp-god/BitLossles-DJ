# BitChord DJ — first integration

Base: BitChord 1.10.1. Experimental dev flavor, independent package. Local Spanish TTS, 200 adapted phrases, persistent rotation, metadata/time, interval, speed, volume, music ducking. Disabled by default; no speech in exclusive output, casting, parties or transition handoffs.

Pending: Android compilation/device tests, Fish Audio and ElevenLabs, cached cloud clips, positive gain, backup integration. No claim of full Mochy parity. Run `./gradlew :app:testDevDebugUnitTest :app:assembleDevDebug -Pbitchord.bundleWear=false` with JDK 17 and Android SDK 37. Do not merge until tests pass.

## 1.2 experimental
Separate settings page, theme colors, actual 0–100% music volume, speech file playback with session-local gain, Android/Fish/ElevenLabs/OpenAI speech providers, Fish prefix cache, API preview and credentials stored through AuthStore. API compatibility custom endpoints and ZIP import are not implemented. Validate Android compilation and on-device behavior before merge; API calls require user credentials and may incur charges.
