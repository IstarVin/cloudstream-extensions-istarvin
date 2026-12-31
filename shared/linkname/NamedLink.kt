package com.nropvox

import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.runBlocking

/**
 * A link of another extractor under [provider]'s name (see [LinkName]): `VidHide` → `MKVDrama VidHide`. Its `source`
 * stays, so source priorities keep working. For the callback of `loadExtractor`; DRM links go out as they are.
 */
fun ExtractorLink.named(provider: String, vararg labels: String?): ExtractorLink {
    val original = this
    if (original is DrmExtractorLink || original.name.startsWith(provider, ignoreCase = true)) return original
    // The builder only runs its initializer, so this never waits; the callback it is meant for can't suspend.
    return runBlocking {
        newExtractorLink(original.source, LinkName.of(provider, *labels, host = original.name), original.url, original.type) {
            referer = original.referer
            quality = original.quality
            headers = original.headers
            extractorData = original.extractorData
            audioTracks = original.audioTracks
        }
    }
}
