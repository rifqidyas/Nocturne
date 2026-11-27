package dev.spooteer.data.ytmusic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Small helpers for YouTube Music's deeply nested JSON. Every accessor returns
 * null/empty instead of throwing, so a layout change degrades to "item skipped",
 * never a crash.
 */

/** Walks a path of object keys (String) and array indexes (Int, negative = from the end). */
internal fun JsonElement?.at(vararg path: Any): JsonElement? {
    var cur: JsonElement? = this
    for (p in path) {
        cur = when (p) {
            is String -> (cur as? JsonObject)?.get(p)
            is Int -> (cur as? JsonArray)?.let { a -> a.getOrNull(if (p >= 0) p else a.size + p) }
            else -> null
        } ?: return null
    }
    return cur
}

internal val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement?.arr: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject

/** Text of a `{runs:[{text}]}` or `{simpleText}` object. */
internal fun JsonElement?.text(): String? {
    val runs = at("runs").arr
    if (runs.isNotEmpty()) return runs.joinToString("") { it.at("text").str.orEmpty() }.takeIf { it.isNotBlank() }
    return at("simpleText").str
}

/** First value stored under [key] anywhere below this element (depth-first). */
internal fun JsonElement?.findFirst(key: String): JsonElement? {
    when (this) {
        is JsonObject -> {
            this[key]?.let { return it }
            for (v in values) v.findFirst(key)?.let { return it }
        }
        is JsonArray -> for (v in this) v.findFirst(key)?.let { return it }
        else -> {}
    }
    return null
}

/** Every value stored under [key] below this element, in document order. */
internal fun JsonElement?.findAll(key: String, out: MutableList<JsonElement> = ArrayList()): List<JsonElement> {
    when (this) {
        is JsonObject -> for ((k, v) in this) {
            if (k == key) out += v
            v.findAll(key, out)
        }
        is JsonArray -> for (v in this) v.findAll(key, out)
        else -> {}
    }
    return out
}

/** The single renderer inside a wrapper like `{"musicShelfRenderer": {...}}`. */
internal fun JsonElement?.renderer(): Pair<String, JsonElement>? =
    (this as? JsonObject)?.entries?.firstOrNull()?.let { it.key to it.value }
