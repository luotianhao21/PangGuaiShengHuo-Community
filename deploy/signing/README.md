# Release signing identity (public facts only)

The release keystore, its passwords and the private key live **outside the repository**:

| Item | Location |
| --- | --- |
| Keystore (PKCS#12) | `%USERPROFILE%\.config\pangguai\signing\pangguai-release.p12` |
| Credentials (owner-only ACL) | `%USERPROFILE%\.config\pangguai\signing\credentials.env` |
| Public certificate (PEM) | `%USERPROFILE%\.config\pangguai\signing\certificate.pem` |

Nothing in this directory contains a secret. Do not commit the `.p12`, `credentials.env`
or `certificate.pem`; `.gitignore` already covers `*.p12`, `*.jks`, `*.keystore`.

## Identity

| Field | Value |
| --- | --- |
| Alias | `pangguai-release` |
| Subject / Issuer | `CN=PangGuai Community, OU=Release Engineering, O=PangGuaiShengHuo-Community, L=Beijing, ST=Beijing, C=CN` (self-signed) |
| Key | RSA 4096, `SHA256withRSA` |
| Serial | `44D7DF878E2F1884` |
| Valid | 2026-12-20 → 2054-05-07 (10000 days) |
| **SHA-256 (cert)** | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA` |
| SHA-1 (cert) | `C5:11:03:FE:91:B3:48:80:CB:16:58:EE:1F:FC:A3:02:F7:10:69:47` |
| Certificate DER | 1485 bytes |

The fingerprint was read back twice: `keytool -list -v` and an independent SHA-256 over the
DER from `certificate.pem` — both produce the value above.

## How the build consumes it

Gradle property / environment variable names already used by `app/build.gradle.kts`:

```
PANGGUAI_KEYSTORE_FILE      absolute path to pangguai-release.p12
PANGGUAI_KEYSTORE_PASSWORD  keystore password
PANGGUAI_KEY_ALIAS          pangguai-release
PANGGUAI_KEY_PASSWORD       key password (same value for PKCS12)
```

Load them into the current session only (never echoed):

```powershell
. deploy\scripts\release-signing-env.ps1          # sets the four env vars in this shell
```

Then build the signed release:

```powershell
. deploy\scripts\android-env.ps1
gradle -p . :app:assembleRelease
```

## Creating the keystore from scratch (already done — kept for reproducibility)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\scripts\create-release-keystore.ps1
```

The script generates a 48-character CSPRNG password, passes it to `keytool` through
`-storepass:env` / `-keypass:env` (never on the command line), writes the credentials file
with an owner-only ACL, and prints only public facts.

Underlying `keytool` invocation:

```text
keytool -genkeypair -v -keystore <dir>\pangguai-release.p12 -storetype PKCS12 \
  -alias pangguai-release -keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
  -validity 10000 -noprompt \
  -dname "CN=PangGuai Community, OU=Release Engineering, O=PangGuaiShengHuo-Community, L=Beijing, ST=Beijing, C=CN" \
  -storepass:env PANGGUAI_KEYSTORE_PASSWORD -keypass:env PANGGUAI_KEY_PASSWORD
```

## Release package requirements (P0-1)

A publishable APK must satisfy all of:

1. `applicationId = io.github.luotianhao21.pangguai.community` (no `.debug` suffix)
2. `versionCode = 1`, `versionName = 0.1.0`
3. signer is this certificate, **not** `CN=Android Debug`
4. v2 and v3 signature schemes verified by `apksigner verify --print-certs`
5. `BuildConfig.SIGNING_MODE=keystore` (not `debug-fallback`)

`deploy/scripts/verify_release_apk.ps1` checks all five against a built APK.

## Rotation

A new key changes the signing identity: already-installed users cannot update over it and
`UpdateVerifier.verifyPackageIdentity` will (correctly) reject the new package. Rotating
therefore requires either an `apksigner rotate` lineage (v3 key rotation) or an explicit
migration plan. Re-run `create-release-keystore.ps1 -Force` only with that plan in hand, and
update `deploy/signing/release-certificate.json` in the same change.
