# Third-party notices

## Xray-core

- Version: `v26.7.28`
- Commit: `5ca6f4b7d4dc20a881d4330e498892697627ec0c`
- Purpose: SOCKS inbound and Trojan/WebSocket/TLS/finalmask outbound
- License: MPL-2.0
- Bundled license: `third_party/xray-LICENSE.txt`
- Upstream: https://github.com/XTLS/Xray-core

Bundled Android executable hashes:

```text
arm64-v8a   BA33E8A5518353DB9F5DEC80B3A4133063C3F5F71EB8E64D99DED4FA9DC0F458
armeabi-v7a FB910409903B4AF3A3A673489C27C99398C7D7A3C02C496ECD87698FF50EA735
x86_64      494154A10429A43494D14AC1A78F44870206121D6E8AFBEE6ED94CF3CF68999A
```

## flag-icons / FlagCDN

- Purpose: bundled ISO country flags (`res/drawable-nodpi/flag_*.webp`, rasterised from the flag-icons 4x3 SVGs) shown on the home card, location picker, servers, configs and SNI builder
- License: MIT, Copyright (c) 2013 Panayiotis Lipiridis
- Bundled license: `third_party/flag-icons-LICENSE.txt`
- Upstream: https://github.com/lipis/flag-icons
- Distribution endpoint: https://flagcdn.com/

## Vazirmatn UI FD

- Purpose: Persian Home interface typography with Farsi digits
- License: SIL Open Font License 1.1
- Bundled license: `third_party/vazirmatn-OFL.txt`
- Upstream: https://github.com/rastikerdar/vazirmatn

## hev-socks5-tunnel

- Purpose: lightweight TUN-to-SOCKS pipe for Tor and the PoW engine device tunnels
- License: MIT
- Bundled license: `third_party/hev-socks5-tunnel-LICENSE.txt`
- Upstream: https://github.com/heiher/hev-socks5-tunnel

## Zeptun

- Version: `1.1.3` at `32f5dde141b125ec0aea732b1c55937e7993b189`
- Purpose: optional native TUN-to-SOCKS processing for Android VPN sessions
- License: MIT
- Bundled license: `third_party/zeptun-LICENSE.txt`
- Build instructions: [Zeptun on Android](core/zeptun/README.md)
- Upstream: https://github.com/Noisemux/zeptun

## MooshVpn PoW · WARP core (vendored)

- Purpose: outer WARP / MASQUE / WireGuard hop for the the PoW engine engine
- License: GNU Affero GPL v3
- Bundled license and trademark notice: `core/aether/LICENSE` and `core/aether/TRADEMARK.md`
- Location: `core/aether/` (plus `core/quiche/` for QUIC)

## MooshVpn Direct Core

- Artifact: `libDirect.so` for Engine 4, with a separate Android JNI bridge
- Source attribution: includes transport primitives adapted from the Aether project
- Modifications: separated the Engine 4 route and Android entry point on 2026-11-21
- License: AGPL-3.0-only, full text in `core/direct/LICENSE`
- Corresponding source: `core/direct/`, shared transport sources in `core/aether/`,
  and the Android build scripts `core/build-android.ps1` and `core/build-android.sh`

## Cloudflare quiche

- Purpose: QUIC / HTTP/3 used by the WARP MASQUE path
- License: BSD-2-Clause
- Location: `core/quiche/`
- Upstream: https://github.com/cloudflare/quiche

## Psiphon tunnel-core

- Purpose: inner circumvention hop for the PoW engine (`psiphontunnel-2.0.39.aar`)
- License: GNU GPL v3
- Bundled AAR: `app/libs/psiphontunnel-2.0.39.aar`
- Upstream: https://github.com/Psiphon-Labs/psiphon-tunnel-core


## Engine 4 (Direct) method

The manual ClientHello fragmentation presets are adapted from [patterniha/Serverless-for-Iran](https://github.com/patterniha/Serverless-for-Iran). The app generates the Xray config in Kotlin.

## ByeDPI

- Version: `v0.17.3` at `7efde1b1296eaaa187b70e951894dde17527489c`
- Purpose: optional loopback SOCKS outbounds for OOB and SNI-aware TLS record fragmentation in Direct
- License: MIT
- Bundled license: `app/src/main/assets/byedpi-LICENSE.txt`
- Build script: `scripts/vendor-byedpi.ps1`
- Upstream: https://github.com/hufrea/byedpi

## sing-box (Vauth MASQUE fork)

- Version: `v1.0.0-masque`
- Commit: `9be46c8d5c37b5832a879ec78b2c8d75f3286c20`
- Purpose: MASQUE / HTTP CONNECT client for the Rubah engine, run as the separate executable `libfoxybox.so` (arm64-v8a), built in CI with tags `with_quic,with_utls`
- License: GPL-3.0-or-later
- Upstream: https://github.com/Vauth/sing-box (fork of https://github.com/SagerNet/sing-box)
- Source: the exact tag above; it is invoked as a separate process and is not linked into the app

## FoxyVPN

- Purpose: Firefox account sign-in, server directory and proxy pass flow used by the Rubah engine (adapted Kotlin code under `engine/foxy`)
- License: MIT
- Upstream: https://github.com/Vauth/FoxyVPN

## Geph 5 client (geph5-client)

- Version: tag `geph5-client-v0.5.5`
- Commit: `cf2d90fbbd933b145c6fe1e426b4c908cdb9ca35`
- Purpose: the Geph engine (engine 7), run as the separate executable `libgeph.so` (arm64-v8a, armeabi-v7a) with a loopback SOCKS5 and a unix-socket control channel; it is not linked into the app
- License: MPL-2.0 for `binaries/geph5-client` (its Cargo.toml), ISC for the workspace libraries it uses (sillad, picomux, mizaru2, geph5-misc-rpc, geph5-broker-protocol, nanorpc-sillad and the other `libraries/*` crates). The upstream repository ships no LICENSE file; the licences are the ones declared in its Cargo manifests. MPL-2.0 is file-level copyleft and compatible with this app's AGPL-3.0 (MPL-2.0 section 3.3).
- Bundled license: `third_party/geph5-LICENSE.txt` (MPL-2.0 text)
- Upstream: https://github.com/geph-official/geph5
- Source: built unmodified in CI (`.github/workflows/build.yml`, Rust + cargo-ndk, Android API 24) from the exact tag above; the source of every file is that tag. Its Rust dependencies keep their own licences (Cargo.lock at that tag), including OpenSSL (Apache-2.0, vendored by `native-tls`) and SQLite (public domain, bundled by `libsqlite3-sys`).
- Kotlin side (`engine/geph`): written for this app; the broker addresses and keys in `GephConfig.kt` are copied from upstream `binaries/geph5-app/default-config.yaml` at the same tag.
- Geph is a trademark of its owners; this app is not affiliated with or endorsed by Geph.

## Natural Earth

- Data: Admin 0 – Countries, 1:50m (`ne_50m_admin_0_countries`)
- Purpose: country shapes of the home-screen map, simplified and packed into `app/src/main/assets/map/world50.bin` by `scripts/gen_world_map.py`
- License: public domain ("Made with Natural Earth. Free vector and raster map data @ naturalearthdata.com")
- Upstream: https://www.naturalearthdata.com/

## Speed test and IP services (network endpoints, no code)

- Ookla Speedtest.net public server list and server endpoints (`/hello`, `/download`, `/upload`) for the international speed test
- Shatel LibreSpeed backend (`speed-interior.shatel.ir`) for the domestic speed test
- DB-IP free API (`api.db-ip.com/v2/free/self`) and Cloudflare `cdn-cgi/trace` for the exit IP and country check
- Proton VPN account API (`account.protonvpn.com/api`, only with the user's own signed-in session) and Windscribe's config generator page (opened in the browser) for the WireGuard engine
- Public DNS resolvers raced by Game DNS (listed in `engine/gamedns/GameDns.kt`) and Cloudflare's published IP ranges for the clean-IP scanner
