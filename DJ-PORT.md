# BitChord DJ — first integration

Base: BitChord 1.10.1. Experimental dev flavor, independent package. Local Spanish TTS, 200 adapted phrases, persistent rotation, metadata/time, interval, speed, volume, music ducking. Disabled by default; no speech in exclusive output, casting, parties or transition handoffs.

Pending: Android compilation/device tests, Fish Audio and ElevenLabs, cached cloud clips, positive gain, backup integration. No claim of full Mochy parity. Run `./gradlew :app:testDevDebugUnitTest :app:assembleDevDebug -Pbitchord.bundleWear=false` with JDK 17 and Android SDK 37. Do not merge until tests pass.
