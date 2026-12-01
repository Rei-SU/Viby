# Ondavi Android distribution

Ondavi Android APKs that include NewPipe Extractor are conveyed under the GNU
General Public License version 3. NewPipe Extractor itself is GPL-3.0-or-later.
Preserve the Apache-2.0 terms and notices for the original Ondavi source and
the applicable notices for bundled libraries and assets. The application
packages these texts in [`assets/licenses`](app/src/main/assets/licenses).
See the [GPLv3 text](app/src/main/assets/licenses/GPL-3.0.txt) and
[Android notices](app/src/main/assets/licenses/NOTICE.txt).

## Corresponding Source

For each distributed APK, provide a free download of the complete
Corresponding Source, or clear links to it next to the APK download, under
GPLv3 section 6(d). Use the exact Ondavi build revision and the versions
actually resolved for that build. Maintain access to the source while
offering the APK.

- Include the Android source and resources, Gradle wrapper and build
  configuration, public build inputs, build instructions, and the Android
  changelog scripts and inputs from that revision. The Android build reads
  the shared version manifest and account configuration and uses scripts
  from the repository root. A snapshot limited to `mobile/` omits those inputs.
- Include the complete source and build files for the bundled NewPipe
  Extractor version and the other required bundled libraries. The Android
  notices identify the upstream source for the provider and its dependencies.
  Preserve upstream licenses and attributions, and include any local
  patches with the relevant change notices.
- Give recipients the exact source archive or revision and dependency source
  locations for the APK they received. Provide build instructions using the
  [Android setup](../README.md#android).

YouTube authorization for the existing catalog access, audio playback,
and offline downloads remains unresolved before public distribution.
