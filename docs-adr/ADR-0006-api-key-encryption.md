# ADR-0006: API Key Storage — DataStore + Tink + Android Keystore

## Status
Accepted

## Context
Phase 3 (Ask mode with web search) requires storing user-supplied API keys for search providers (Tavily, Exa, Brave, Serper). Keys must be encrypted at rest and never written to disk in plaintext.

The Jetpack Security Crypto library (`androidx.security:security-crypto`) previously provided `EncryptedSharedPreferences` and `MasterKey` for this purpose. However, **all APIs in `security-crypto` 1.1.0 (July 2025) are deprecated** in favor of platform APIs and direct Android Keystore usage (per [AndroidX Security release notes](https://developer.android.com/jetpack/androidx/releases/security)).

## Decision
Use a layered approach:
1. **Jetpack Preferences DataStore** — modern, coroutine-friendly, type-safe persistence for the ciphertext.
2. **Google Tink** — AEAD primitive (AES-256-GCM) for authenticated encryption of each key value before it enters DataStore.
3. **Android Keystore** — hardware-backed (TEE/StrongBox where available) master key that wraps the Tink keyset. The Tink keyset blob is persisted in SharedPreferences (per Tink's `AndroidKeysetManager` pattern); the master key itself never leaves the Keystore.

## Implementation
- `ApiKeyStore` interface in `:core` (provider-agnostic: `getKey`, `putKey`, `removeKey`, `hasKey`).
- `DataStoreApiKeyStore` implementation: Preferences DataStore stores Base64-encoded ciphertext + IV per provider; `KeystoreAesGcmCipher` wraps Tink's AEAD with a Keystore-anchored master key (`android-keystore://cogsack_master_key`).
- `KeystoreAesGcmCipher` generates/fetches a 256-bit AES-GCM key in the Android Keystore on first use; Tink handles IV generation (12 bytes) and authentication tags.
- Corrupted/undecryptable entries are purged on read (`getKey` returns null) so the user simply re-enters the key instead of hitting a crash loop.
- JVM unit tests use a software AES-GCM implementation (`SoftwareAesGcmCipher`) so the logic is exercised without Android dependencies.
- **Backup/device-transfer exclusion**: `dataExtractionRules.xml` excludes the DataStore preferences file (`datastore/preferences_*.xml`) and Tink keyset SharedPreferences (`tink_keyset_*.xml`). `AndroidManifest.xml` sets `android:fullBackupContent="@xml/data_extraction_rules"`. `android:allowBackup="false"` for the encrypted store context. Rationale: Keystore keys are device-bound and don't survive restore; a restored encrypted blob would be permanently unreadable, confusing users who expect their key to work.

## Consequences
**Positive:**
- No deprecated APIs; future-proof against `security-crypto` removal.
- Hardware-backed key protection on supported devices (most phones since 2018).
- Authenticated encryption (GCM) detects tampering.
- DataStore provides Flow-based reactive reads; no main-thread blocking.
- Clear separation of concerns: DataStore = persistence, Tink = crypto, Keystore = key protection.

**Negative:**
- More code than `EncryptedSharedPreferences` one-liner.
- Tink adds a dependency (`com.google.crypto.tink:tink-android:1.21.0`).
- Keyset rotation is manual (not needed for v1; user re-entry on device change is acceptable).

## Alternatives Considered
| Option | Rejected Because |
|--------|------------------|
| `androidx.security:security-crypto` (EncryptedSharedPreferences) | Deprecated in 1.1.0; maintenance mode only. |
| Plain `SharedPreferences` + manual AES-GCM | No Keystore integration; key in app memory. |
| Encrypted `DataStore` without Tink (raw `Cipher`) | Re-implementing AEAD correctly is error-prone; Tink is vetted. |
| `androidx.datastore:datastore-tink` (alpha) | Alpha as of 2026-12; prefer stable Tink + DataStore composition. |

## References
- AndroidX Security Crypto 1.1.0 deprecation announcement
- Tink AEAD primitive documentation
- Android Keystore AES-GCM guide
- "EncryptedSharedPreferences is Dead" (IncludeSecurity blog, 2026)
- "Finally The Official Way of Secure DataStore is Here!" (DevFeed, 2026-10)