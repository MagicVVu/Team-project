package com.example.teamapp.ui

import java.io.BufferedReader
import java.text.Normalizer

internal const val ITEM_ICON_CATALOG_ASSET = "item_icons/catalog.tsv"
internal const val ITEM_ICON_FONT_ASSET = "item_icons/phosphor-regular.ttf"

private val itemNameSeparators = Regex("[^\\p{L}\\p{M}\\p{Nd}+#]+")

internal fun normalizeItemIconName(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKC)
    .lowercase()
    .replace(itemNameSeparators, " ")
    .trim()

internal data class ItemIcon(val name: String, val glyph: String)

internal class ItemIconCatalog private constructor(
    private val byName: Map<String, ItemIcon>,
    private val inventorySuffixes: List<Pair<String, ItemIcon>>
) {
    fun find(itemName: String): ItemIcon? {
        val name = normalizeItemIconName(itemName)
        return byName[name] ?: inventorySuffixes.firstOrNull { (suffix, _) ->
            name.endsWith(suffix)
        }?.second
    }

    companion object {
        fun read(reader: BufferedReader): ItemIconCatalog {
            val byName = mutableMapOf<String, ItemIcon>()
            val inventoryNames = mutableMapOf<String, ItemIcon>()
            reader.lineSequence().filter { it.isNotBlank() && !it.startsWith('#') }.forEach { line ->
                val columns = line.split('\t')
                require(columns.size in 3..5) { "Invalid item icon row: $line" }
                val (id, code, chineseName) = columns
                val icon = ItemIcon(id, String(Character.toChars(code.toInt(16))))
                val aliasNames = columns.getOrNull(3).orEmpty().split('|').filter(String::isNotBlank)
                val variantNames = columns.getOrNull(4).orEmpty().split('|').filter(String::isNotBlank)
                for (name in listOf(id, chineseName) + aliasNames + variantNames) {
                    val key = normalizeItemIconName(name)
                    val previous = byName.put(key, icon)
                    require(key.isNotEmpty() && (previous == null || previous == icon)) {
                        "Invalid or ambiguous item icon name '$name' in $id and ${previous?.name}"
                    }
                }
                variantNames.forEach { inventoryNames[normalizeItemIconName(it)] = icon }
            }
            return ItemIconCatalog(
                byName,
                inventoryNames.toList().sortedByDescending { (name, _) -> name.length }.map { (name, icon) ->
                    // English product names use separate words. Chinese compounds often omit spaces.
                    val suffix = if (name.any { it in '\u3400'..'\u9fff' }) name else " $name"
                    suffix to icon
                }
            )
        }
    }
}
