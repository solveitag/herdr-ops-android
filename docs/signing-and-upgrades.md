# Install and verify an official APK

Download only the signed release asset from [GitHub Releases](https://github.com/solveitag/herdr-ops-android/releases). Engineering Ops Mobile 0.1.25, build 42, is the [current published beta](https://github.com/solveitag/herdr-ops-android/releases/tag/v0.1.25). Only install a matching official signed APK once the maintainer publishes it; the latest source and the latest signed release may differ. Enable Android's permission to install apps from your chosen source only as necessary. The app requires Android 8.0 or newer.

The official Android package is `com.solveitag.herdropsmobile`. The public SHA-256 signing certificate fingerprint is:

```text
1f7d789a42bbbd7c60bbf0e35c596ee3bc86b8643e20b0c5d322fc5b84f73671
```

Verify the published SHA-256 checksum file against the APK and, if you have Android SDK build tools, inspect the signature (replace the example APK filename with your downloaded release filename):

```bash
sha256sum -c SHA256SUMS.txt
apksigner verify --verbose --print-certs engineering-ops-mobile-VERSION-buildNN.apk
```

Check the signer certificate SHA-256 matches the fingerprint above. An APK built independently from source is not the official signed release. The public repository contains no signing key or signing credentials. Official releases are signed separately and released by the maintainer.

Install newer official signed APKs over the existing app when Android offers Update. Do not uninstall or clear app data. The matching package and certificate preserve the app's saved pairing during ordinary upgrades. Stop if Android reports a signature mismatch; verify the download. Older private debug-signed builds used a different certificate and require a one-time reinstall and fresh enrollment.
