package com.nropvox

import com.fasterxml.jackson.databind.ObjectMapper

/** Pure reading of the domain list, so the JVM tests can reach it. */
object FourKHDHubDomains {
    private val origin = Regex("""https://[a-z0-9-]+(\.[a-z0-9-]+)+""")

    /** The origin the domain list gives [site], or null when it has no usable one. */
    fun domain(json: String, site: String): String? = runCatching { ObjectMapper().readTree(json) }.getOrNull()
        ?.get(site)?.asText()?.trim()?.trimEnd('/')?.lowercase()?.takeIf { origin.matches(it) }
}
