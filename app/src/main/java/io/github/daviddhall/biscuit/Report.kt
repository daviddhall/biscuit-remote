package io.github.daviddhall.biscuit

import java.net.URLEncoder

/** The form where people say how it went, with what the app already knows filled in. Biscuit itself never goes online: the browser opens this. */
object Report {
    private const val FORM = "https://docs.google.com/forms/d/e/1FAIpQLSdUG6JFYND1_R8pE3B5C-l_50KJAn7zCyjD5JuUr6JByuRSKA/viewform"

    // These have to match the form's own answers letter for letter, or the form ignores them.
    const val TV = "TV"
    const val HOTEL = "Hotel TV"
    const val BAR = "Soundbar or receiver"

    /** [now] and [all] are the code set in use and the ones there are. Only the start of a code goes along: whole recorded ones are too long for a link. */
    fun link(kind: String, brand: String, now: Map<String, String>, all: List<Map<String, String>>, phone: String, version: String?, firmware: String?): String {
        val details = listOfNotNull("Biscuit $version", firmware?.let { "puck firmware $it" }, "code ${all.indexOf(now) + 1} of ${all.size}",
            now["volup"]?.let { "volume up ${it.take(60)}" })
        return FORM + "?usp=pp_url" + listOf(1202628525 to kind, 1613539365 to brand, 189610833 to phone, 533917644 to details.joinToString(", "))
            .joinToString("") { (field, text) -> "&entry.$field=" + URLEncoder.encode(text, "UTF-8") }
    }
}
