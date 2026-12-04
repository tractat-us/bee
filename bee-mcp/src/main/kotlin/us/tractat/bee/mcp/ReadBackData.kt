package us.tractat.bee.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.tractat.bee.a2ui.SurfaceFormat

/**
 * Data written in the shape `bee_board` reads it back. The board shows an append-only array, a
 * Poll's options or a Chat's messages, as a plain JSON array under `data`, so a holder that saves
 * what it read as its spec writes those arrays back as data. The bridge takes each one out of the
 * data write and treats it as the entries that collection holds: an entry already there is passed
 * over, and one that isn't is appended. So a surface read back, saved and written again,
 * opened anew or redrawn in place, comes out the same, and nothing is appended twice.
 */
internal object ReadBackData {
    /**
     * [value], to be written as data at [pointer], with each array it holds at one of
     * [collections] moved into [taken], under its pointer. Returns the rest, or null when nothing
     * is left to write. An object keeps its other keys, so it is still written as an object.
     */
    fun take(pointer: String, value: JsonElement, collections: Set<String>, taken: MutableList<Pair<String, JsonArray>>): JsonElement? {
        if (collections.isEmpty()) return value
        val at = normalized(pointer) ?: return value
        if (at in collections && value is JsonArray) {
            taken += at to value
            return null
        }
        if (value !is JsonObject || collections.none { it.startsWith("$at/") }) return value
        return JsonObject(
            value.entries.mapNotNull { (key, child) ->
                take("$at/${SurfaceFormat.escapeSegment(key)}", child, collections, taken)?.let { key to it }
            }.toMap(),
        )
    }

    /**
     * [value], to be written as data at [pointer], without any key of a Poll's answers at one of
     * [answers] but [own]'s. An answer is its peer's own (bee#214): a read-back holds every peer's,
     * and writing them back would undo any answer changed since, or cast it on a new surface. The
     * rest still writes, so a read-back redraws. Returns null when the write is to another peer's
     * answer itself. An answers object keeps [own]'s key only, so it is still written as an object.
     */
    fun ownAnswersOnly(pointer: String, value: JsonElement, answers: Set<String>, own: String): JsonElement? {
        if (answers.isEmpty()) return value
        val at = normalized(pointer) ?: return value
        answers.firstOrNull { at.startsWith("$it/") }?.let { poll ->
            return value.takeIf { SurfaceFormat.segments(at)[SurfaceFormat.segments(poll).size] == own }
        }
        if (value !is JsonObject) return value
        if (at in answers) return JsonObject(value.filterKeys { it == own })
        if (answers.none { it.startsWith("$at/") }) return value
        return JsonObject(
            value.entries.mapNotNull { (key, child) ->
                ownAnswersOnly("$at/${SurfaceFormat.escapeSegment(key)}", child, answers, own)?.let { key to it }
            }.toMap(),
        )
    }

    /** Of [entries], those [held] doesn't hold, in order: each entry held is matched once. */
    fun missing(entries: JsonArray, held: JsonArray?): List<JsonElement> {
        val unmatched = held.orEmpty().toMutableList()
        return entries.filterNot { unmatched.remove(it) }
    }

    /** The value [data] holds at [pointer], or null if it holds none. */
    fun valueAt(data: JsonObject, pointer: String): JsonElement? {
        val segments = try {
            SurfaceFormat.segments(pointer)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return segments.fold<String, JsonElement?>(data) { at, key -> (at as? JsonObject)?.get(key) }
    }

    private fun normalized(pointer: String): String? = try {
        SurfaceFormat.pointer(SurfaceFormat.segments(pointer))
    } catch (_: IllegalArgumentException) {
        null
    }
}
