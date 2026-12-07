package com.componentvault.android.ui.screen

import com.componentvault.android.model.ComponentRecord
import com.componentvault.android.model.officialParameterSearchAliases
import java.text.Normalizer
import java.util.Locale

private val searchWhitespace = Regex("\\s+")
private val searchSeparators = Regex("[\\s_\\-/\\\\]+")
private val nonDecimalPoints = Regex("(?<!\\d)\\.|\\.(?!\\d)")

internal object InventorySearch {
    data class Term(val raw: String, val normalized: String, val compact: String, val searchable: Boolean)
    data class PreparedSearchQuery(val terms: List<Term>)
    data class ComponentSearchIndex(val category: String, val fields: List<Pair<String, String>>)

    fun prepare(query: String): PreparedSearchQuery = PreparedSearchQuery(
        Normalizer.normalize(query, Normalizer.Form.NFKC)
            .trim().split(searchWhitespace).filter(String::isNotBlank).map { term ->
                val needle = normalize(term)
                Term(term, needle, compact(needle), needle.any(Char::isLetterOrDigit))
            },
    )

    fun index(component: ComponentRecord): ComponentSearchIndex = ComponentSearchIndex(
        component.category,
        listOf(
            component.name, component.sku, component.category, component.packageName,
            component.location, component.description, component.officialParameterSearchAliases(),
        ).map { normalize(it).let { field -> field to compact(field) } },
    )

    fun matches(component: ComponentRecord, query: String): Boolean {
        val prepared = prepare(query)
        return prepared.terms.isEmpty() || matches(index(component), prepared)
    }

    fun matches(index: ComponentSearchIndex, query: PreparedSearchQuery): Boolean =
        query.terms.all { term ->
            term.searchable && (
                index.fields.any { (field, compactField) ->
                    field.contains(term.normalized) ||
                        (term.compact.isNotEmpty() && compactField.contains(term.compact))
                } || CategoryFilterSemantics.matchesSearch(index.category, term.raw)
            )
        }

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace("\u03bc", "u").replace("\u03c9", "ohm")

    private fun compact(value: String): String = value
        .replace(searchSeparators, "")
        .replace(nonDecimalPoints, "")
}
