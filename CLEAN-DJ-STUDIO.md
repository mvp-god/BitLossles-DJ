# BitChord DJ Clean

Based on 6fb4d648289d2b20b23ccd83c9c7fecaaa7c3d33, the DJ-only fork of upstream BitChord 06b658585891248bb7dafa117000b22540a96673, before the first custom suggestion engine. Restores upstream recommendations, autoplay, queue, YouTube Music data and UI. Only carries local FM DJ fixes, supported Android/Fish voice providers, local Audio Studio, pitch/speed and gain/compression/reverb, and necessary service/DSP/settings wiring. Original base and experimental branches preserved.

No custom Smart Radio, Soundalike, Last.fm, MusicBrainz, neural recommendation memory, external recommendation settings or experimental filters are included. Old preferences on an already installed device may remain on disk but are not used by this source. No deletion of user data is performed. CI runs unit tests and checks for experimental files before generating the ARM64 debug APK. Device behavior and actual voice output still need runtime validation.
