package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.GoTemplate
import kotlin.test.Test
import kotlin.test.assertEquals

class GoTemplateTest {
    private val data = mapOf(
        "Keywords" to "big buck bunny",
        "Config" to mapOf("sort" to "seeders", "freeleech" to false),
        "Categories" to listOf("1", "5"),
    )

    @Test fun fieldsAndPipelines() {
        assertEquals("q=big buck bunny&s=seeders", GoTemplate.render("q={{ .Keywords }}&s={{ .Config.sort }}", data))
        assertEquals("BIG BUCK BUNNY", GoTemplate.render("{{ .Keywords | toupper }}", data))
    }

    @Test fun conditionsAndRange() {
        assertEquals("all", GoTemplate.render("{{ if .Config.freeleech }}free{{ else }}all{{ end }}", data))
        assertEquals("c=1;c=5;", GoTemplate.render("{{ range .Categories }}c={{ . }};{{ end }}", data))
        assertEquals("1,5", GoTemplate.render("{{ join .Categories \",\" }}", data))
    }

    @Test fun regexReplace() {
        assertEquals("big+buck+bunny", GoTemplate.render("{{ re_replace .Keywords \"\\\\s+\" \"+\" }}", data))
    }
}
