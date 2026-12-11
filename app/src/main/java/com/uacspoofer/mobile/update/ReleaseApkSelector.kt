package com.uacspoofer.mobile.update

import java.util.zip.ZipFile

internal data class ReleaseApkAsset(
    val name: String,
    val url: String,
)

internal const val APK_VARIANT_ARM64 = "arm64-v8a"
internal const val APK_VARIANT_ARMEABI_V7A = "armeabi-v7a"
internal const val APK_VARIANT_X86_64 = "x86_64"
internal const val APK_VARIANT_X86 = "x86"
internal const val APK_VARIANT_UNIVERSAL = "universal"
internal const val APK_VARIANT_TV = "tv-armeabi-v7a"

internal val KNOWN_APK_ABIS = setOf(
    APK_VARIANT_ARM64,
    APK_VARIANT_ARMEABI_V7A,
    APK_VARIANT_X86_64,
    APK_VARIANT_X86,
)

internal fun variantFromPackedAbis(
    packed: Set<String>,
    supportedAbis: Array<String>,
    tvMode: Boolean,
): String {
    if (tvMode) return APK_VARIANT_TV
    return when {
        packed.size > 1 -> APK_VARIANT_UNIVERSAL
        packed.size == 1 -> packed.single()
        else -> supportedAbis.firstOrNull { it in KNOWN_APK_ABIS } ?: APK_VARIANT_ARM64
    }
}

/**
 * The APK this device should get from a release: MooshVpn publishes one APK per ABI
 * (armeabi-v7a and arm64-v8a). 64-bit ARM devices get arm64-v8a, 32-bit ARM devices armeabi-v7a.
 */
internal fun deviceApkVariant(supportedAbis: Array<String>): String = when {
    APK_VARIANT_ARM64 in supportedAbis -> APK_VARIANT_ARM64
    APK_VARIANT_ARMEABI_V7A in supportedAbis -> APK_VARIANT_ARMEABI_V7A
    else -> supportedAbis.firstOrNull { it in KNOWN_APK_ABIS } ?: APK_VARIANT_ARM64
}

internal fun abisPackedInApk(apkPath: String): Set<String> {
    val found = linkedSetOf<String>()
    ZipFile(apkPath).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name.replace('\\', '/')
            val abi = packedAbiFromZipEntry(name) ?: continue
            found += abi
        }
    }
    return found
}

internal fun packedAbiFromZipEntry(entryName: String): String? {
    val name = entryName.replace('\\', '/')
    if (!name.startsWith("lib/")) return null
    val abi = name.substringAfter('/').substringBefore('/')
    return abi.takeIf { it in KNOWN_APK_ABIS }
}

internal fun classifyApkAssetName(fileName: String): String? {
    val name = fileName.lowercase()
    if (!name.endsWith(".apk")) return null
    if ("unsigned" in name) return null
    if (name.contains("-tv-") || name.startsWith("app-tv") || name.contains("tv-armeabi")) {
        return APK_VARIANT_TV
    }
    return when {
        APK_VARIANT_ARM64 in name -> APK_VARIANT_ARM64
        APK_VARIANT_ARMEABI_V7A in name -> APK_VARIANT_ARMEABI_V7A
        APK_VARIANT_X86_64 in name -> APK_VARIANT_X86_64
        Regex("(^|[^a-z0-9])x86([^a-z0-9]|\\.apk$)").containsMatchIn(name) -> APK_VARIANT_X86
        APK_VARIANT_UNIVERSAL in name -> APK_VARIANT_UNIVERSAL
        name == "app-release.apk" || name == "mooshvpn.apk" -> APK_VARIANT_UNIVERSAL
        else -> null
    }
}

internal fun selectReleaseApk(
    assets: List<ReleaseApkAsset>,
    installedVariant: String,
): ReleaseApkAsset? {
    val variantsToTry = when (installedVariant) {
        APK_VARIANT_TV -> listOf(APK_VARIANT_TV, APK_VARIANT_ARMEABI_V7A)
        // A 64-bit ARM device also runs the 32-bit APK when a release only carries that one.
        APK_VARIANT_ARM64 -> listOf(APK_VARIANT_ARM64, APK_VARIANT_ARMEABI_V7A)
        else -> listOf(installedVariant)
    }
    for (variant in variantsToTry) {
        val best = assets.mapNotNull { asset ->
            val score = scoreReleaseApk(asset.name, variant)
            if (score > 0) asset to score else null
        }.maxWithOrNull(
            compareBy<Pair<ReleaseApkAsset, Int>> { it.second }
                .thenBy { it.first.name },
        )
        if (best != null) return best.first
    }
    return null
}

internal fun scoreReleaseApk(fileName: String, variant: String): Int {
    if (classifyApkAssetName(fileName) != variant) return 0
    val name = fileName.lowercase()
    var score = 100
    if (name.startsWith("mooshvpn-")) score += 20
    if (variant == APK_VARIANT_UNIVERSAL && APK_VARIANT_UNIVERSAL in name) score += 15
    if ("android7plus" in name) score -= 5
    return score
}

/** "https://github.com/o/r/releases/tag/v1.2.0" (the Location of /releases/latest) -> "v1.2.0". */
internal fun tagFromLatestRedirect(location: String?): String? {
    val path = location?.substringBefore('?')?.substringBefore('#')?.trimEnd('/') ?: return null
    if ("/releases/tag/" !in path) return null
    return java.net.URLDecoder.decode(path.substringAfterLast("/releases/tag/"), "UTF-8").takeIf { it.isNotBlank() && '/' !in it }
}

/** Asset name the release workflow publishes for a version and ABI: MooshVpn-1.2.0-arm64-v8a.apk. */
internal fun mooshvpnApkName(version: String, variant: String): String = "MooshVpn-$version-$variant.apk"

internal fun releaseDownloadUrl(repositoryUrl: String, tag: String, assetName: String): String =
    "$repositoryUrl/releases/download/" + java.net.URLEncoder.encode(tag, "UTF-8").replace("+", "%20") + "/$assetName"
