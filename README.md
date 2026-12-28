# JSR Universal Remote

Android universal TV remote starter built with Kotlin and Jetpack Compose.

## Current status

This starter currently includes local-network service discovery scaffolding. It does not yet implement TV pairing or remote commands. Actual control depends on the TV model, firmware, supported network protocol, and pairing requirements.

## Build

GitHub Actions builds a debug APK using JDK 17 and Gradle 8.9. Open the Actions tab and download the `JSR-Universal-Remote-debug` artifact from a successful run.

## Next development step

Implement and test a Panasonic VIERA adapter for the exact TV model and firmware, then add other TV protocols incrementally.
